package dev.companion.domain.capture

import dev.companion.domain.model.Capture
import dev.companion.domain.model.CaptureError
import dev.companion.domain.model.CaptureItem
import dev.companion.domain.model.CaptureKind
import dev.companion.domain.model.CapturePhase
import dev.companion.domain.model.CaptureSettings
import dev.companion.domain.model.CaptureState
import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.model.OrganizeFailure
import dev.companion.domain.model.SinkOutcome
import dev.companion.domain.model.SinkReport
import dev.companion.domain.model.SinkType
import dev.companion.domain.port.CaptureInbox
import dev.companion.domain.port.CaptureOrganizer
import dev.companion.domain.port.CaptureSink
import dev.companion.domain.port.OrganizeResult
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.speech.Dictation
import dev.companion.domain.speech.DictationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Voice capture (F9, ARD §5, ADR-0012): hold PTT and ramble, release, and
 * Claude turns what was said into tasks and notes that go to the configured
 * sinks.
 *
 * Nothing said is lost once PTT is released:
 * - if Claude cannot organise the transcript, it is kept as one note;
 * - if no sink accepts the capture, it is saved in the local list.
 *
 * Presses are ignored while a capture is being organised or sent, so a second
 * press can never cancel the first capture's delivery. [cancel] only aborts
 * listening.
 *
 * Call [pttDown], [pttUp] and [cancel] from one thread (the UI thread). Work
 * runs in [scope], usually the ViewModel's.
 */
public class VoiceCapture(
    private val dictation: Dictation,
    private val organizer: CaptureOrganizer,
    private val sinks: List<CaptureSink>,
    private val inbox: CaptureInbox,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { java.util.UUID.randomUUID().toString() },
) {
    init {
        require(sinks.map { it.type }.toSet().size == sinks.size) { "one sink per type" }
    }

    private val mutableState = MutableStateFlow(CaptureState())
    public val state: StateFlow<CaptureState> = mutableState.asStateFlow()

    private var session: Job? = null
    private var release: CompletableDeferred<Unit>? = null

    /** PTT pressed: start listening, unless an earlier capture is still being organised or sent. */
    public fun pttDown() {
        if (mutableState.value.phase.isProcessing()) return
        release?.complete(Unit)
        session?.cancel()
        val released = CompletableDeferred<Unit>()
        release = released
        mutableState.value = CaptureState(phase = CapturePhase.LISTENING)
        session = scope.launch { run(released) }
    }

    /** PTT released: stop listening and organise what was heard. */
    public fun pttUp() {
        release?.complete(Unit)
    }

    /** Abandons a capture that is still listening. Organising and sending always finish. */
    public fun cancel() {
        if (mutableState.value.phase != CapturePhase.LISTENING) return
        release = null
        session?.cancel()
        session = null
        mutableState.value = CaptureState()
    }

    /** Back to idle after a finished capture, for example when the user dismisses the result. */
    public fun reset() {
        if (mutableState.value.phase == CapturePhase.DONE) mutableState.value = CaptureState()
    }

    private suspend fun run(released: CompletableDeferred<Unit>) {
        val current = settings.settings.first()
        val recorded =
            dictation.record(
                maxListenMs = current.speech.maxListenMs,
                awaitRelease = { released.await() },
                onProgress = { text -> mutableState.update { it.copy(transcript = text) } },
            )
        val transcript =
            when (recorded) {
                is DictationResult.Failed -> return finish(error = CaptureError.Speech(recorded.error))
                is DictationResult.Heard -> recorded.transcript.trim()
            }
        if (transcript.isEmpty()) return finish(error = CaptureError.NothingHeard)

        mutableState.update { it.copy(phase = CapturePhase.ORGANIZING, transcript = transcript) }
        val (capture, warning) = organize(transcript, current)

        mutableState.update { it.copy(phase = CapturePhase.SENDING, capture = capture) }
        val reports = deliver(capture, current.capture)
        val delivered = reports.any { it.outcome == SinkOutcome.Delivered }
        // Keep an undelivered capture on the device, unless the local list was one of the sinks that failed.
        val finalReports =
            if (delivered || SinkType.LOCAL in current.capture.sinks) {
                reports
            } else {
                reports + SinkReport(SinkType.LOCAL, keepLocally(capture, current.capture))
            }
        finish(
            capture = capture,
            reports = finalReports,
            error = if (delivered) warning else CaptureError.NotDelivered,
        )
    }

    private suspend fun organize(transcript: String, current: CompanionSettings): Pair<Capture, CaptureError?> {
        val config = current.capture
        val mode = config.modeId?.let(current::mode) ?: current.defaultMode
        val result =
            try {
                organizer.organize(transcript, mode, config.instructions, config.maxTokens)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // An organizer bug must not lose the user's words.
                OrganizeResult.Failed(OrganizeFailure.Unreadable)
            }
        val id = newId()
        val now = clock()
        return when (result) {
            is OrganizeResult.Organized ->
                if (result.items.isEmpty()) {
                    fallback(id, now, transcript) to null
                } else {
                    Capture(id, now, transcript, result.items) to null
                }
            is OrganizeResult.Failed -> fallback(id, now, transcript) to CaptureError.NotOrganized(result.reason)
        }
    }

    /** The whole transcript as one note, so a failed organise loses nothing. */
    private fun fallback(id: String, now: Long, transcript: String): Capture = Capture(
        id = id,
        createdAtMillis = now,
        transcript = transcript,
        items = listOf(CaptureItem(CaptureKind.NOTE, title = titleFrom(transcript), details = transcript)),
        structured = false,
    )

    private suspend fun deliver(capture: Capture, config: CaptureSettings): List<SinkReport> =
        config.sinks.map { type ->
            val sink = sinks.firstOrNull { it.type == type }
            val outcome =
                if (sink == null) {
                    SinkOutcome.Failed("not available on this device")
                } else {
                    try {
                        sink.deliver(capture)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        SinkOutcome.Failed(e.javaClass.simpleName)
                    }
                }
            SinkReport(type, outcome)
        }

    private suspend fun keepLocally(capture: Capture, config: CaptureSettings): SinkOutcome = try {
        inbox.add(capture, config.localMaxCaptures)
        SinkOutcome.Delivered
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SinkOutcome.Failed(e.javaClass.simpleName)
    }

    private fun finish(capture: Capture? = null, reports: List<SinkReport> = emptyList(), error: CaptureError?) {
        val phase = if (capture == null) CapturePhase.IDLE else CapturePhase.DONE
        mutableState.update { it.copy(phase = phase, capture = capture, reports = reports, error = error) }
    }

    private fun CapturePhase.isProcessing(): Boolean = this == CapturePhase.ORGANIZING || this == CapturePhase.SENDING

    public companion object {
        internal const val TITLE_LENGTH: Int = 60

        /** First words of [transcript], cut at a word boundary, for a fallback note's title. */
        internal fun titleFrom(transcript: String): String {
            val text = transcript.trim().replace(Regex("\\s+"), " ")
            if (text.length <= TITLE_LENGTH) return text
            val cut = text.take(TITLE_LENGTH).substringBeforeLast(' ').ifEmpty { text.take(TITLE_LENGTH) }
            return "$cut…"
        }
    }
}
