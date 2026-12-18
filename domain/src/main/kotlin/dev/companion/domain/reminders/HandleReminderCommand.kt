package dev.companion.domain.reminders

import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.LocationReminder
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.Place
import dev.companion.domain.model.Presence
import dev.companion.domain.model.ReminderCommand
import dev.companion.domain.model.ReminderOutcome
import dev.companion.domain.model.ReminderSettings
import dev.companion.domain.port.LocationReminderStore
import dev.companion.domain.port.LocationSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * Carries out one [ReminderCommand] against the saved places (F11, ADR-0017).
 * Places are only ever saved from a fix taken on the device, never from an
 * address, so no geocoding service learns where the user goes.
 */
public class HandleReminderCommand(
    private val store: LocationReminderStore,
    private val location: LocationSource,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { java.util.UUID.randomUUID().toString() },
) {
    public suspend operator fun invoke(command: ReminderCommand, settings: ReminderSettings): ReminderOutcome {
        if (!settings.enabled) return ReminderOutcome.Disabled
        return try {
            when (command) {
                is ReminderCommand.Remind ->
                    if (command.placeName ==
                        null
                    ) {
                        remindHere(command, settings)
                    } else {
                        remindAt(command, command.placeName, settings)
                    }
                is ReminderCommand.SavePlace -> savePlace(command.name, settings)
                is ReminderCommand.ForgetPlace -> forget(command.name)
                is ReminderCommand.Cancel -> cancel(command.placeName)
                ReminderCommand.Unclear -> ReminderOutcome.NotUnderstood
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Keystore or storage trouble: report it rather than crash the launcher.
            ReminderOutcome.NotSaved
        }
    }

    private suspend fun remindAt(
        command: ReminderCommand.Remind,
        name: String,
        settings: ReminderSettings,
    ): ReminderOutcome {
        val book = store.book.first()
        val place = book.findPlace(name) ?: return unknown(name, book)
        if (book.reminders.size >=
            settings.maxReminders
        ) {
            return ReminderOutcome.LimitReached(settings.maxReminders, places = false)
        }
        val reminder = newReminder(place.id, command)
        val saved = store.update { current ->
            if (current.places.any { it.id == place.id }) current.addReminder(reminder) else current
        }
        return if (saved.reminders.any {
                it.id == reminder.id
            }
        ) {
            ReminderOutcome.ReminderSet(reminder, place)
        } else {
            unknown(name, saved)
        }
    }

    /** "When I leave here": a transient place at the current position, already known to be inside. */
    private suspend fun remindHere(command: ReminderCommand.Remind, settings: ReminderSettings): ReminderOutcome {
        val before = store.book.first()
        if (before.reminders.size >=
            settings.maxReminders
        ) {
            return ReminderOutcome.LimitReached(settings.maxReminders, places = false)
        }
        if (before.places.size >=
            settings.maxPlaces
        ) {
            return ReminderOutcome.LimitReached(settings.maxPlaces, places = true)
        }
        val fix = when (val result = takeFix(settings)) {
            is FixResult.Taken -> result.fix
            is FixResult.Failed -> return result.outcome
        }
        val placeId = newId()
        val reminder = newReminder(placeId, command)
        lateinit var place: Place
        store.update { current ->
            // The centre is itself a fix: widen the circle by its error so standing still never counts as leaving.
            val radius =
                maxOf(settings.defaultRadiusMeters, fix.accuracyMeters.toInt() * 2)
                    .coerceIn(ReminderSettings.RADIUS_RANGE)
            place = Place(placeId, freeHereName(current), fix.point, radius, transient = true)
            current.savePlace(place).addReminder(reminder).withPresence(mapOf(placeId to Presence.INSIDE))
        }
        return ReminderOutcome.ReminderSet(reminder, place)
    }

    private suspend fun savePlace(spokenName: String, settings: ReminderSettings): ReminderOutcome {
        val name = spokenName.trim().replace(Regex("\\s+"), " ").take(Place.MAX_NAME_LENGTH)
        if (name.isEmpty()) return ReminderOutcome.NotUnderstood
        val before = store.book.first()
        val existing = before.findPlace(name)
        if (existing == null && before.places.size >= settings.maxPlaces) {
            return ReminderOutcome.LimitReached(settings.maxPlaces, places = true)
        }
        val fix = when (val result = takeFix(settings)) {
            is FixResult.Taken -> result.fix
            is FixResult.Failed -> return result.outcome
        }
        val place = Place(existing?.id ?: newId(), existing?.name ?: name, fix.point, settings.defaultRadiusMeters)
        val saved = store.update { it.savePlace(place) }
        return ReminderOutcome.PlaceSaved(saved.findPlace(place.name) ?: place, replaced = existing != null)
    }

    private suspend fun forget(name: String): ReminderOutcome {
        val book = store.book.first()
        val place = book.findPlace(name) ?: return unknown(name, book)
        val removed = book.remindersAt(place.id).size
        store.update { it.removePlace(place.id) }
        return ReminderOutcome.PlaceForgotten(place.name, removed)
    }

    private suspend fun cancel(name: String?): ReminderOutcome {
        val book = store.book.first()
        val place = name?.let { book.findPlace(it) ?: return unknown(it, book) }
        val ids = (if (place == null) book.reminders else book.remindersAt(place.id)).map { it.id }.toSet()
        if (ids.isNotEmpty()) store.update { it.removeReminders(ids) }
        return ReminderOutcome.Cancelled(place?.name, ids.size)
    }

    private suspend fun takeFix(settings: ReminderSettings): FixResult {
        val status = location.status()
        if (status != LocationStatus.READY) return FixResult.Failed(ReminderOutcome.LocationUnavailable(status))
        val fix = location.currentFix(settings.fixTimeoutMs)
        return if (fix == null || fix.accuracyMeters > settings.maxFixAccuracyMeters) {
            FixResult.Failed(ReminderOutcome.NoFix)
        } else {
            FixResult.Taken(fix)
        }
    }

    private fun newReminder(placeId: String, command: ReminderCommand.Remind) = LocationReminder(
        id = newId(),
        placeId = placeId,
        text = command.text.trim().take(LocationReminder.MAX_TEXT_LENGTH),
        trigger = command.trigger,
        createdAtMillis = clock(),
    )

    private fun unknown(name: String, book: ReminderBook) =
        ReminderOutcome.UnknownPlace(name, book.places.filterNot { it.transient }.map { it.name })

    private sealed interface FixResult {
        data class Taken(val fix: LocationFix) : FixResult

        data class Failed(val outcome: ReminderOutcome) : FixResult
    }

    public companion object {
        internal const val HERE: String = "Here"

        /** "Here", then "Here 2", "Here 3"…, so several "when I leave here" places can coexist. */
        internal fun freeHereName(book: ReminderBook): String = generateSequence(1) { it + 1 }
            .map { if (it == 1) HERE else "$HERE $it" }
            .first { book.findPlace(it) == null }
    }
}
