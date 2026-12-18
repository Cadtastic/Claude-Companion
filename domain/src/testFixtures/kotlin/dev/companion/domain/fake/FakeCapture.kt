package dev.companion.domain.fake

import dev.companion.domain.model.Capture
import dev.companion.domain.model.CaptureDestinations
import dev.companion.domain.model.CaptureItem
import dev.companion.domain.model.CaptureKind
import dev.companion.domain.model.Mode
import dev.companion.domain.model.SinkOutcome
import dev.companion.domain.model.SinkType
import dev.companion.domain.port.CaptureDestinationStore
import dev.companion.domain.port.CaptureInbox
import dev.companion.domain.port.CaptureOrganizer
import dev.companion.domain.port.CaptureSink
import dev.companion.domain.port.OrganizeResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow

/** Returns [result] and records each call. Set [gate] to hold the call until the test completes it. */
class FakeCaptureOrganizer(
    var result: OrganizeResult =
        OrganizeResult.Organized(listOf(CaptureItem(CaptureKind.TASK, "Buy milk"))),
) : CaptureOrganizer {
    data class Call(val transcript: String, val mode: Mode, val instructions: String, val maxTokens: Long)

    val calls = mutableListOf<Call>()
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun organize(
        transcript: String,
        mode: Mode,
        instructions: String,
        maxTokens: Long,
    ): OrganizeResult {
        calls += Call(transcript, mode, instructions, maxTokens)
        gate?.await()
        return result
    }
}

/** Records delivered captures and answers with [outcome]. */
class FakeCaptureSink(override val type: SinkType, var outcome: SinkOutcome = SinkOutcome.Delivered) : CaptureSink {
    val delivered = mutableListOf<Capture>()

    override suspend fun deliver(capture: Capture): SinkOutcome {
        delivered += capture
        return outcome
    }
}

class InMemoryCaptureInbox : CaptureInbox {
    override val captures: MutableStateFlow<List<Capture>> = MutableStateFlow(emptyList())
    var clears: Int = 0
        private set

    /** Simulates a broken store. */
    var failAdds: Boolean = false

    override suspend fun add(capture: Capture, maxCaptures: Int) {
        check(!failAdds) { "store unavailable" }
        captures.value = (listOf(capture) + captures.value.filterNot { it.id == capture.id }).take(maxCaptures)
    }

    override suspend fun remove(id: String) {
        captures.value = captures.value.filterNot { it.id == id }
    }

    override suspend fun clearAll() {
        clears++
        captures.value = emptyList()
    }
}

class FakeCaptureDestinationStore(initial: CaptureDestinations = CaptureDestinations()) : CaptureDestinationStore {
    override val destinations: MutableStateFlow<CaptureDestinations> = MutableStateFlow(initial)

    override suspend fun save(destinations: CaptureDestinations) {
        this.destinations.value = destinations
    }

    override suspend fun clear() {
        destinations.value = CaptureDestinations()
    }
}
