package dev.companion.domain.fake

import dev.companion.domain.model.FixRequest
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.LocationReminder
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.Mode
import dev.companion.domain.model.Place
import dev.companion.domain.model.ReminderCommand
import dev.companion.domain.port.InterpretResult
import dev.companion.domain.port.LocationReminderStore
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.ReminderAlerts
import dev.companion.domain.port.ReminderInterpreter
import dev.companion.domain.reminders.ReminderBook
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile

/**
 * Hands out fixes the test pushes with [push]. Each [fixes] collection records
 * its request in [requests]; [endUpdates] completes the current collection as
 * if location were switched off.
 */
class FakeLocationSource(
    var status: LocationStatus = LocationStatus.READY,
    var current: LocationFix? = fixAt(0.0, 0.0),
) : LocationSource {
    val requests = mutableListOf<FixRequest>()
    var currentFixCalls: Int = 0
        private set
    private var channel = Channel<LocationFix?>(Channel.UNLIMITED)

    override fun status(): LocationStatus = status

    /** Push a value here to simulate a settings change; [status] is what [statusChanges] starts from. */
    val statusFlow = MutableStateFlow(status)

    override fun statusChanges(): Flow<LocationStatus> = statusFlow

    override fun fixes(request: FixRequest): Flow<LocationFix> = flow {
        requests += request
        channel = Channel(Channel.UNLIMITED)
        channel.consumeAsFlow().takeWhile { it != null }.collect { emit(it!!) }
    }

    override suspend fun currentFix(timeoutMs: Long): LocationFix? {
        currentFixCalls++
        return current
    }

    fun push(fix: LocationFix) {
        channel.trySend(fix)
    }

    fun endUpdates() {
        channel.trySend(null)
    }
}

/** A fix at the given coordinates with [accuracy] metres of uncertainty. */
fun fixAt(latitude: Double, longitude: Double, accuracy: Float = 10f, time: Long = 0L): LocationFix =
    LocationFix(GeoPoint(latitude, longitude), accuracy, time)

/** About 111.2 km per degree of latitude. */
const val METERS_PER_DEGREE_LAT: Double = 111_195.0

/** A fix [meters] due north of [origin]. */
fun northOf(origin: GeoPoint, meters: Double, accuracy: Float = 10f): LocationFix =
    LocationFix(GeoPoint(origin.latitude + meters / METERS_PER_DEGREE_LAT, origin.longitude), accuracy, 0L)

class InMemoryLocationReminderStore(initial: ReminderBook = ReminderBook()) : LocationReminderStore {
    override val book: MutableStateFlow<ReminderBook> = MutableStateFlow(initial)
    var clears: Int = 0
        private set

    /** Simulates a broken store. */
    var failUpdates: Boolean = false

    override suspend fun update(change: (ReminderBook) -> ReminderBook): ReminderBook {
        check(!failUpdates) { "store unavailable" }
        val next = change(book.value)
        book.value = next
        return next
    }

    override suspend fun clearAll() {
        clears++
        book.value = ReminderBook()
    }
}

class FakeReminderInterpreter(var result: InterpretResult = InterpretResult.Understood(ReminderCommand.Unclear)) :
    ReminderInterpreter {
    data class Call(val transcript: String, val placeNames: List<String>, val mode: Mode, val maxTokens: Long)

    val calls = mutableListOf<Call>()

    override suspend fun interpret(
        transcript: String,
        placeNames: List<String>,
        mode: Mode,
        maxTokens: Long,
    ): InterpretResult {
        calls += Call(transcript, placeNames, mode, maxTokens)
        return result
    }
}

class RecordingReminderAlerts : ReminderAlerts {
    val alerted = mutableListOf<Pair<LocationReminder, Place>>()
    var fail: Boolean = false

    override suspend fun alert(reminder: LocationReminder, place: Place) {
        check(!fail) { "notifications unavailable" }
        alerted += reminder to place
    }
}
