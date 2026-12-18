package dev.companion.domain.reminders

import dev.companion.domain.model.FixRequest
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.PowerStatus
import dev.companion.domain.model.ReminderSettings
import dev.companion.domain.port.LocationReminderStore
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.PowerMonitor
import dev.companion.domain.port.ReminderAlerts
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.TextToSpeech
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformWhile

/** Why [GeofenceMonitor.run] returned. */
public enum class WatchEnd {
    /** No reminder is waiting, or location reminders were switched off. */
    NOTHING_TO_WATCH,

    /** Location access was revoked or location was switched off. */
    LOCATION_UNAVAILABLE,
}

/**
 * Watches the saved places while any reminder waits (F11, ADR-0017). Each fix
 * goes through [GeofenceEvaluator]; matching reminders are announced through
 * [alerts] (and read aloud by [speech] when `speak` is on), then removed.
 *
 * The next fix is requested per [LocationPolicy]: rarely and coarsely while
 * every place is far, more often and precisely near an edge, and less often
 * on low battery. A new request replaces the old one only when it changes.
 *
 * A reminder is announced before it is removed, so a crash in between can
 * repeat it but never lose it.
 */
public class GeofenceMonitor(
    private val store: LocationReminderStore,
    private val location: LocationSource,
    private val power: PowerMonitor,
    private val alerts: ReminderAlerts,
    private val settings: SettingsRepository,
    private val speech: TextToSpeech? = null,
    private val onError: (Exception) -> Unit = {},
) {
    /** True while the watcher should run: reminders are on and at least one is waiting. */
    public val needed: Flow<Boolean> =
        combine(settings.settings.map { it.reminders.enabled }, store.book.map { it.isWatching }) { on, waiting ->
            on && waiting
        }.distinctUntilChanged()

    /** Watches until nothing is left to watch or location becomes unavailable. Cancel to stop early. */
    @OptIn(ExperimentalCoroutinesApi::class)
    public suspend fun run(): WatchEnd {
        // Distance to the nearest edge from the last fix, valid only for the places it was measured against.
        val edge = MutableStateFlow<Edge?>(null)
        val requests =
            combine(
                store.book,
                settings.settings.map { it.reminders },
                power.status.onStart { emit(PowerStatus.Unknown) },
                edge,
            ) { book, config, battery, lastEdge ->
                if (!config.enabled || !book.isWatching) {
                    null
                } else {
                    val key = watchKey(book)
                    Watch(LocationPolicy.next(lastEdge?.takeIf { it.key == key }?.meters, battery, config), config)
                }
            }.distinctUntilChanged()

        return requests
            .flatMapLatest { watch ->
                if (watch == null) {
                    flowOf(Signal.Stop(WatchEnd.NOTHING_TO_WATCH))
                } else {
                    location
                        .fixes(watch.request)
                        .map<LocationFix, Signal> { Signal.Fix(it, watch.settings) }
                        // A normal completion means location went away; a cancellation is just a new request.
                        .onCompletion { cause -> if (cause == null) emit(Signal.Stop(WatchEnd.LOCATION_UNAVAILABLE)) }
                }
            }.transformWhile { signal ->
                when (signal) {
                    is Signal.Stop -> {
                        emit(signal.end)
                        false
                    }
                    is Signal.Fix -> {
                        onFix(signal.fix, signal.settings, edge)
                        true
                    }
                }
            }.first()
    }

    private suspend fun onFix(fix: LocationFix, config: ReminderSettings, edge: MutableStateFlow<Edge?>) {
        try {
            val book = store.book.first()
            val result = GeofenceEvaluator.evaluate(book, fix, config) ?: return
            for (fired in result.fired) announce(fired, config)
            if (result.presence.isNotEmpty() || result.fired.isNotEmpty()) {
                val firedIds = result.fired.map { it.reminder.id }.toSet()
                store.update { current ->
                    // A place moved or resized since this fix was judged keeps its fresh UNKNOWN presence.
                    val stillValid =
                        result.presence.filterKeys { id ->
                            val then = book.places.firstOrNull { it.id == id }
                            val now = current.places.firstOrNull { it.id == id }
                            then != null &&
                                now != null &&
                                then.center == now.center &&
                                then.radiusMeters == now.radiusMeters
                        }
                    current.withPresence(stillValid).removeReminders(firedIds)
                }
            }
            edge.value = result.nearestEdgeMeters?.let { Edge(watchKey(book), it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A storage hiccup must not stop the watcher; the next fix tries again.
            onError(e)
        }
    }

    private suspend fun announce(fired: FiredReminder, config: ReminderSettings) {
        try {
            alerts.alert(fired.reminder, fired.place)
            if (config.speak) speech?.speak(spokenText(fired))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e)
        }
    }

    private data class Watch(val request: FixRequest, val settings: ReminderSettings)

    private data class Edge(val key: Set<Pair<GeoPoint, Int>>, val meters: Double)

    private sealed interface Signal {
        data class Fix(val fix: LocationFix, val settings: ReminderSettings) : Signal

        data class Stop(val end: WatchEnd) : Signal
    }

    public companion object {
        /** What a firing reminder sounds like. A "here" place has no name worth saying. */
        public fun spokenText(fired: FiredReminder): String = if (fired.place.transient) {
            "Reminder: ${fired.reminder.text}"
        } else {
            "Reminder for ${fired.place.name}: ${fired.reminder.text}"
        }

        private fun watchKey(book: ReminderBook): Set<Pair<GeoPoint, Int>> =
            book.watchedPlaces.map { it.center to it.radiusMeters }.toSet()
    }
}
