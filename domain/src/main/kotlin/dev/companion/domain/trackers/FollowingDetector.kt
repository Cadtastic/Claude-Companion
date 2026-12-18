package dev.companion.domain.trackers

import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.SuspectTracker
import dev.companion.domain.model.TrackerKind
import dev.companion.domain.model.TrackerSettings
import dev.companion.domain.model.TrackerSighting
import dev.companion.domain.reminders.Geo
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Decides which trackers are following you (F14, ADR-0026). Pure and
 * single-threaded: the caller serialises calls.
 *
 * Every tag heard becomes a track. A track collects the distinct places it
 * was heard at, using the device's own location fixes: a sighting takes the
 * latest fix if it is recent, and a new fix is given to every tag heard
 * recently. A tag is a suspect once it has been heard at
 * [TrackerSettings.minPlaces] places at least
 * [TrackerSettings.placeSeparationMeters] apart, spread over
 * [TrackerSettings.minSpreadMeters], across [TrackerSettings.minFollowMs].
 * A tag that sits still near you (a neighbour's keys) never gathers places,
 * so it never alerts.
 *
 * Tags that change address every few minutes are followed across a change
 * only when the link is unambiguous. A new address starts its own track; once
 * it has been heard for [TrackerSettings.linkGapMs], it takes over the history
 * of the one tag of the same kind that went quiet within
 * [TrackerSettings.linkGapMs] before it appeared and was never heard again,
 * provided no other tag of that kind was around then.
 */
public class FollowingDetector(private val settings: TrackerSettings) {
    private class Track(
        val id: String,
        val kind: TrackerKind,
        var address: String,
        var firstSeenMillis: Long,
        var lastSeenMillis: Long,
        var lastRssi: Int,
        var canPlaySound: Boolean,
        var rotatesOften: Boolean,
    ) {
        val addresses: LinkedHashSet<String> = linkedSetOf(address)
        val places: MutableList<GeoPoint> = mutableListOf()
        var spreadMeters: Double = 0.0
        var sightings: Int = 0
        var alertedAtMillis: Long? = null

        /** Whether this track has already looked for a predecessor to take over. */
        var linkChecked: Boolean = false
    }

    private val tracks = LinkedHashMap<String, Track>()
    private val byAddress = HashMap<String, Track>()
    private var lastFix: LocationFix? = null
    private var nextId = 0L

    /** Keys (`KIND:ADDRESS`) of tags the user ignored; a track matching any of its addresses never alerts. */
    public var ignored: Set<String> = emptySet()

    /** Records a sighting. Returns the tracks that should alert now. */
    public fun observe(sighting: TrackerSighting): List<SuspectTracker> {
        var track = byAddress[sighting.address] ?: newTrack(sighting)
        track = linkPredecessor(track, sighting.timeMillis)
        track.lastSeenMillis = maxOf(track.lastSeenMillis, sighting.timeMillis)
        track.lastRssi = sighting.rssi
        track.sightings++
        track.canPlaySound = sighting.dult
        track.rotatesOften = sighting.rotatesOften
        lastFix?.takeIf {
            abs(it.timeMillis - sighting.timeMillis) <= settings.maxFixAgeMs
        }?.let { addPlace(track, it) }
        return dueAlerts(sighting.timeMillis, listOf(track))
    }

    /** Records a location fix. Returns the tracks that should alert now. */
    public fun onFix(fix: LocationFix): List<SuspectTracker> {
        if (fix.accuracyMeters > settings.maxFixAccuracyMeters) return emptyList()
        if (lastFix?.let { it.timeMillis > fix.timeMillis } == true) return emptyList()
        lastFix = fix
        val near = tracks.values.filter { abs(it.lastSeenMillis - fix.timeMillis) <= settings.maxFixAgeMs }
        near.forEach { addPlace(it, fix) }
        return dueAlerts(fix.timeMillis, near)
    }

    /** True while any tag was heard recently enough that a location fix would help. */
    public fun wantsFixes(nowMillis: Long): Boolean =
        tracks.values.any { nowMillis - it.lastSeenMillis <= settings.maxFixAgeMs }

    /** Forgets tags not heard for [TrackerSettings.forgetAfterMs]. */
    public fun prune(nowMillis: Long) {
        val stale = tracks.values.filter { nowMillis - it.lastSeenMillis > settings.forgetAfterMs }
        stale.forEach(::remove)
    }

    /** Every track that meets the following rule and is not ignored, most recently heard first. */
    public fun suspects(): List<SuspectTracker> = tracks.values
        .filter { isFollowing(it) && !isIgnored(it) }
        .sortedByDescending { it.lastSeenMillis }
        .map { it.toSuspect() }

    /** Every ignore key for the track with [id]: one per address it has used. */
    public fun ignoreKeys(id: String): Set<String> =
        tracks[id]?.let { track -> track.addresses.mapTo(linkedSetOf()) { ignoreKey(track.kind, it) } } ?: emptySet()

    /**
     * Once [track] has been heard for the link gap, merges into it the one
     * same-kind track that went quiet just before it appeared and has stayed
     * quiet since. Returns the track to update (always [track]).
     */
    private fun linkPredecessor(track: Track, nowMillis: Long): Track {
        if (!track.rotatesOften || track.linkChecked || settings.linkGapMs == 0L) return track
        if (nowMillis - track.firstSeenMillis < settings.linkGapMs) return track
        track.linkChecked = true
        val windowStart = track.firstSeenMillis - settings.linkGapMs
        val around =
            tracks.values.filter {
                it !== track && it.kind == track.kind && it.lastSeenMillis >= windowStart
            }
        val predecessor = around.singleOrNull() ?: return track
        // Heard after the new address appeared: a different tag, not an address change.
        if (!predecessor.rotatesOften || predecessor.lastSeenMillis > track.firstSeenMillis) return track
        merge(predecessor, into = track)
        return track
    }

    private fun merge(old: Track, into: Track) {
        remove(old)
        into.firstSeenMillis = minOf(into.firstSeenMillis, old.firstSeenMillis)
        into.sightings += old.sightings
        into.alertedAtMillis = old.alertedAtMillis ?: into.alertedAtMillis
        val addresses = (old.addresses + into.addresses).toList().takeLast(MAX_ADDRESSES_PER_TRACK)
        into.addresses.clear()
        into.addresses += addresses
        addresses.forEach { byAddress[it] = into }
        val newer = into.places.toList()
        into.places.clear()
        into.spreadMeters = 0.0
        (old.places + newer).forEach { addPoint(into, it) }
    }

    private fun newTrack(sighting: TrackerSighting): Track {
        if (tracks.size >= settings.maxTracked) {
            tracks.values.minByOrNull { it.lastSeenMillis }?.let(::remove)
        }
        val track =
            Track(
                id = "t${nextId++}",
                kind = sighting.kind,
                address = sighting.address,
                firstSeenMillis = sighting.timeMillis,
                lastSeenMillis = sighting.timeMillis,
                lastRssi = sighting.rssi,
                canPlaySound = sighting.dult,
                rotatesOften = sighting.rotatesOften,
            )
        tracks[track.id] = track
        byAddress[sighting.address] = track
        return track
    }

    private fun remove(track: Track) {
        tracks.remove(track.id)
        track.addresses.forEach { if (byAddress[it] === track) byAddress.remove(it) }
    }

    private fun addPlace(track: Track, fix: LocationFix) = addPoint(track, fix.point)

    private fun addPoint(track: Track, point: GeoPoint) {
        if (track.places.size >= MAX_PLACES_PER_TRACK) return
        if (track.places.any { Geo.distanceMeters(it, point) < settings.placeSeparationMeters }) return
        track.places.forEach { track.spreadMeters = maxOf(track.spreadMeters, Geo.distanceMeters(it, point)) }
        track.places += point
    }

    private fun isFollowing(track: Track): Boolean = track.places.size >= settings.minPlaces &&
        track.spreadMeters >= settings.minSpreadMeters &&
        track.lastSeenMillis - track.firstSeenMillis >= settings.minFollowMs

    private fun isIgnored(track: Track): Boolean = track.addresses.any { ignoreKey(track.kind, it) in ignored }

    private fun dueAlerts(nowMillis: Long, candidates: List<Track>): List<SuspectTracker> = candidates
        .filter { track ->
            isFollowing(track) &&
                !isIgnored(track) &&
                track.alertedAtMillis.let { it == null || nowMillis - it >= settings.realertAfterMs }
        }.map { track ->
            track.alertedAtMillis = nowMillis
            track.toSuspect()
        }

    private fun Track.toSuspect() = SuspectTracker(
        id = id,
        kind = kind,
        address = address,
        firstSeenMillis = firstSeenMillis,
        lastSeenMillis = lastSeenMillis,
        places = places.size,
        spreadMeters = spreadMeters.roundToInt(),
        sightings = sightings,
        lastRssi = lastRssi,
        canPlaySound = canPlaySound,
    )

    public companion object {
        private const val MAX_PLACES_PER_TRACK = 20
        private const val MAX_ADDRESSES_PER_TRACK = 50

        /** How an ignored tag is stored: its kind and one address it used. */
        public fun ignoreKey(kind: TrackerKind, address: String): String = "${kind.name}:${address.uppercase()}"
    }
}
