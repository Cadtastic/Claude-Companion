package dev.companion.domain.privacy

import dev.companion.domain.model.GuardedSense
import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.PlaceVerdict
import dev.companion.domain.model.PrivacyGuardSettings
import dev.companion.domain.model.UnknownLocationPolicy
import dev.companion.domain.port.LocationReminderStore
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.SensitivePlaceMarks
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.reminders.Geo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Says whether a guarded sense may be used here (F16, ADR-0022).
 *
 * Location is asked for only when a sense is about to be used and at least
 * one saved place is marked sensitive: there is no background watcher, so the
 * guard costs no battery while idle. A recent fix is reused, so pressing PTT
 * twice in a row asks the GPS once.
 *
 * Deciding errs towards blocking: a fix counts as inside a place when its
 * accuracy circle reaches the place's circle at all, and a reused fix's
 * circle grows with its age, as if the user had walked on since.
 */
public class SensitivePlaceCheck(
    private val settings: SettingsRepository,
    private val location: LocationSource,
    private val places: LocationReminderStore,
    private val marks: SensitivePlaceMarks,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private var lastFix: LocationFix? = null

    public suspend fun check(sense: GuardedSense): PlaceVerdict {
        val guard = settings.settings.first().privacy
        if (!guard.sensitivePlaces || sense !in guard.blockInSensitivePlaces) return PlaceVerdict.Allowed
        val marked = marks.marked.first()
        if (marked.isEmpty()) return PlaceVerdict.Allowed
        val sensitive = places.book.first().places.filter { it.id in marked }
        if (sensitive.isEmpty()) return PlaceVerdict.Allowed
        val fix = usableFix(guard) ?: return unknown(guard)
        val uncertainty = fix.accuracyMeters + ageSeconds(fix) * PrivacyGuardSettings.STALE_FIX_GROWTH_MPS
        val inside =
            sensitive.firstOrNull { place ->
                Geo.distanceMeters(fix.point, place.center) - uncertainty <= place.radiusMeters
            }
        return if (inside != null) PlaceVerdict.Blocked(inside.name) else PlaceVerdict.Allowed
    }

    private fun unknown(guard: PrivacyGuardSettings): PlaceVerdict = when (guard.whenLocationUnknown) {
        UnknownLocationPolicy.ALLOW -> PlaceVerdict.Allowed
        UnknownLocationPolicy.BLOCK -> PlaceVerdict.Blocked(null)
    }

    private suspend fun usableFix(guard: PrivacyGuardSettings): LocationFix? = mutex.withLock {
        lastFix?.takeIf { usable(it, guard) }?.let { return@withLock it }
        if (location.status() != LocationStatus.READY) return@withLock null
        val fresh =
            try {
                location.currentFix(guard.fixTimeoutMs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A provider failure is an unknown location; the policy decides.
                null
            }
        fresh?.takeIf { usable(it, guard) }?.also { lastFix = it }
    }

    private fun ageSeconds(fix: LocationFix): Double = (clock() - fix.timeMillis).coerceAtLeast(0) / MILLIS_PER_SECOND

    private fun usable(fix: LocationFix, guard: PrivacyGuardSettings): Boolean =
        fix.accuracyMeters <= guard.maxFixAccuracyMeters && clock() - fix.timeMillis <= guard.maxFixAgeMs

    private companion object {
        const val MILLIS_PER_SECOND = 1_000.0
    }
}
