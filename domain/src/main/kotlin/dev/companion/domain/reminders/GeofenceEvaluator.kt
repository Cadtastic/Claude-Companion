package dev.companion.domain.reminders

import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.LocationReminder
import dev.companion.domain.model.Place
import dev.companion.domain.model.Presence
import dev.companion.domain.model.ReminderSettings
import dev.companion.domain.model.ReminderTrigger
import kotlin.math.abs

/** A reminder whose trigger matched, with its place. */
public data class FiredReminder(val reminder: LocationReminder, val place: Place)

/** What one fix means for the watched places. */
public data class GeofenceResult(
    /** New presence for every watched place the fix said something about. */
    val presence: Map<String, Presence>,
    val fired: List<FiredReminder>,
    /** Distance to the nearest watched circle's edge, in or out; null when nothing is watched. */
    val nearestEdgeMeters: Double?,
)

/**
 * Pure geofence logic (ADR-0017). A fix less accurate than
 * `maxFixAccuracyMeters` is ignored, and each decision accounts for the fix's
 * own error, so one poor fix can't flip a place:
 * - inside needs the fix within the radius and its error no larger than the
 *   radius;
 * - outside needs the whole error circle beyond radius + `exitHysteresisMeters`.
 * Anything else keeps the previous presence, so jitter at the edge never flaps.
 *
 * ARRIVE fires on OUTSIDE → INSIDE and LEAVE on INSIDE → OUTSIDE. The first
 * trusted fix for a place (from [Presence.UNKNOWN]) only records presence,
 * so a reminder never fires just because watching started.
 */
public object GeofenceEvaluator {
    /** Returns null when the fix is too inaccurate to use. */
    public fun evaluate(book: ReminderBook, fix: LocationFix, settings: ReminderSettings): GeofenceResult? {
        if (fix.accuracyMeters > settings.maxFixAccuracyMeters) return null
        val presence = mutableMapOf<String, Presence>()
        val fired = mutableListOf<FiredReminder>()
        var nearestEdge: Double? = null
        for (place in book.watchedPlaces) {
            val distance = Geo.distanceMeters(fix.point, place.center)
            val edge = abs(distance - place.radiusMeters)
            nearestEdge = nearestEdge?.coerceAtMost(edge) ?: edge
            val before = book.presenceOf(place.id)
            val accuracy = fix.accuracyMeters.toDouble()
            val after =
                when {
                    distance <= place.radiusMeters && accuracy <= place.radiusMeters -> Presence.INSIDE
                    distance - accuracy > place.radiusMeters + settings.exitHysteresisMeters -> Presence.OUTSIDE
                    // Too close to call: keep what was known (an unknown place stays unknown).
                    else -> before
                }
            if (after != before) presence[place.id] = after
            val trigger =
                when {
                    before == Presence.OUTSIDE && after == Presence.INSIDE -> ReminderTrigger.ARRIVE
                    before == Presence.INSIDE && after == Presence.OUTSIDE -> ReminderTrigger.LEAVE
                    else -> null
                }
            if (trigger != null) {
                book.remindersAt(place.id).filter {
                    it.trigger == trigger
                }.forEach { fired += FiredReminder(it, place) }
            }
        }
        return GeofenceResult(presence, fired, nearestEdge)
    }
}
