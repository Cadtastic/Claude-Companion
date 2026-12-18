package dev.companion.domain.fake

import dev.companion.domain.model.BleAdvert
import dev.companion.domain.model.ScanPower
import dev.companion.domain.model.ScannerStatus
import dev.companion.domain.model.SoundResult
import dev.companion.domain.model.SuspectTracker
import dev.companion.domain.port.TrackerAlerts
import dev.companion.domain.port.TrackerIgnoreStore
import dev.companion.domain.port.TrackerScanner
import dev.companion.domain.port.TrackerSoundPlayer
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile

/** Push adverts with [emit]; [end] completes the running scan as if Bluetooth went off. */
class FakeTrackerScanner(var status: ScannerStatus = ScannerStatus.READY) : TrackerScanner {
    /** Every scan started, with its power and report delay. */
    val scans = mutableListOf<Pair<ScanPower, Long>>()
    private var channel = Channel<BleAdvert?>(Channel.UNLIMITED)

    override fun status(): ScannerStatus = status

    override fun scan(power: ScanPower, reportDelayMs: Long): Flow<BleAdvert> = flow {
        scans += power to reportDelayMs
        channel = Channel(Channel.UNLIMITED)
        channel.consumeAsFlow().takeWhile { it != null }.collect { emit(it!!) }
    }

    fun emit(advert: BleAdvert) {
        channel.trySend(advert)
    }

    fun end() {
        channel.trySend(null)
    }
}

class RecordingTrackerAlerts : TrackerAlerts {
    val alerts = mutableListOf<SuspectTracker>()

    override suspend fun alert(suspect: SuspectTracker) {
        alerts += suspect
    }
}

class InMemoryTrackerIgnoreStore(initial: Set<String> = emptySet()) : TrackerIgnoreStore {
    override val ignored: MutableStateFlow<Set<String>> = MutableStateFlow(initial)
    var clears: Int = 0
        private set

    override suspend fun update(change: (Set<String>) -> Set<String>): Set<String> {
        val next = change(ignored.value)
        ignored.value = next
        return next
    }

    override suspend fun clearAll() {
        clears++
        ignored.value = emptySet()
    }
}

class FakeTrackerSoundPlayer(var result: SoundResult = SoundResult.STARTED) : TrackerSoundPlayer {
    val played = mutableListOf<String>()

    override suspend fun playSound(address: String): SoundResult {
        played += address
        return result
    }
}
