package dev.companion.domain.capture

import dev.companion.domain.model.Capture
import dev.companion.domain.model.CaptureError
import dev.companion.domain.model.CaptureItem
import dev.companion.domain.model.CaptureKind
import dev.companion.domain.model.CapturePhase
import dev.companion.domain.model.CaptureSettings
import dev.companion.domain.model.CaptureState
import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.OrganizeFailure
import dev.companion.domain.model.SinkOutcome
import dev.companion.domain.model.SinkReport
import dev.companion.domain.model.SinkType
import dev.companion.domain.model.SpeechError
import dev.companion.domain.network.OfflineQueue
import dev.companion.domain.port.ApiKeyStatus
import dev.companion.domain.port.CaptureInbox
import dev.companion.domain.port.CaptureOrganizer
import dev.companion.domain.port.CaptureSink
import dev.companion.domain.port.OrganizeResult
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.hasKeyNow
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
 * Voice capture (F9, ARD §5, ADR-0013): hold PTT and ramble, release, and
 * Claude turns what was said into tasks and notes that go to the configured
 * sinks.
 *
 * Nothing said is lost once PTT is released:
 * - the transcript is saved to the local list as a draft before Claude sees it;
 * - if Claude cannot organise the transcript, it is kept as one note;
 * - unless the local list or a webhook took the capture, it stays in the local
 *   list (an email draft can still be discarded, so it doesn't count).
 *
 * With a [queue] (F7, ADR-0018), a capture made offline is kept as one note
 * and organised once back online, and a webhook that could not be reached is
 * retried; the local list is updated in place when that happens.
 *
 * After release, presses and [cancel] are ignored until the capture is done,
 * so nothing can cancel it. [cancel] only aborts a capture whose PTT is held.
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
    private val apiKey: ApiKeyStatus,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { java.util.UUID.randomUUID().toString() },
    private val queue: OfflineQueue? = null,
) {
    init {
        require(sinks.map { it.type }.toSet().size == sinks.size) { "one sink per type" }
    }

    private val mutableState = MutableStateFlow(CaptureState())
    public val state: StateFlow<CaptureState> = mutableState.asStateFlow()

    private var session: Job? = null
    private var release: CompletableDeferred<Unit>? = null

    /** PTT pressed: start listening, unless an earlier capture is still being finished, organised or sent. */
    public fun pttDown() {
        if (isCommitted()) return
        release?.complete(Unit)
        session?.cancel()
        val released = CompletableDeferred<Unit>()
        release = released
        mutableState.value = CaptureState(phase = CapturePhase.LISTENING)
        session = scope.launch { run(released) }
    }

    /** PTT released: stop listening and organise what was heard. From here on the capture always finishes. */
    public fun pttUp() {
        release?.complete(Unit)
    }

    /** Abandons a capture whose PTT is still held. Once released, a capture always finishes. */
    public fun cancel() {
        if (mutableState.value.phase != CapturePhase.LISTENING || isCommitted()) return
        release = null
        session?.cancel()
        session = null
        mutableState.value = CaptureState()
    }

    /** Back to idle after a finished capture, for example when the user dismisses the result. */
    public fun reset() {
        if (mutableState.value.phase == CapturePhase.DONE) mutableState.value = CaptureState()
    }

    /**
     * True once PTT was released (the recogniser may still be producing the
     * final words) or the capture is being organised or sent. Cancelling then
     * would lose what was said.
     */
    private fun isCommitted(): Boolean =
        mutableState.value.phase.isProcessing() || (session?.isActive == true && release?.isCompleted == true)

    private suspend fun run(released: CompletableDeferred<Unit>) {
        try {
            capture(released)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A launcher must not crash on an adapter bug; report it like a speech failure.
            finish(error = CaptureError.Speech(SpeechError.Engine(e.javaClass.simpleName)))
        }
    }

    private suspend fun capture(released: CompletableDeferred<Unit>) {
        val current = settings.settings.first()
        val recorded =
            dictation.record(
                maxListenMs = current.capture.maxListenMs,
                awaitRelease = { released.await() },
                onProgress = { text -> mutableState.update { it.copy(transcript = text) } },
            )
        val transcript =
            when (recorded) {
                is DictationResult.Failed -> return finish(error = CaptureError.Speech(recorded.error))
                is DictationResult.Heard -> recorded.transcript.trim()
            }
        if (transcript.isEmpty()) return finish(error = CaptureError.NothingHeard)

        val config = current.capture
        val id = newId()
        val now = clock()
        mutableState.update { it.copy(phase = CapturePhase.ORGANIZING, transcript = transcript) }
        // Save the raw words first, so a process death while organising or sending loses nothing.
        // Later writes reuse the id and replace this draft.
        val draftSaved = keepLocally(fallback(id, now, transcript), config) == SinkOutcome.Delivered
        val offline = queue != null && !queue.isOnline()
        val (capture, warning) =
            when {
                // Without an API key (ADR-0030) a plain note is the expected result, not a failure.
                !apiKey.hasKeyNow() -> fallback(id, now, transcript) to null
                // Offline, Claude can't be reached: keep the words as one note now and organise them later.
                offline ->
                    fallback(id, now, transcript) to CaptureError.NotOrganized(OrganizeFailure.Llm(LlmError.Network))
                else -> organize(id, now, transcript, current)
            }
        val reorganize = warning.isConnectionFailure()

        mutableState.update { it.copy(phase = CapturePhase.SENDING, capture = capture) }
        val reports = deliver(capture, config)
        val delivered = reports.any { it.outcome == SinkOutcome.Delivered }
        // An email draft can still be discarded, so only the local list or a webhook count as kept.
        val durable = reports.any { it.outcome == SinkOutcome.Delivered && it.sink != SinkType.EMAIL }
        val finalReports =
            when {
                SinkType.LOCAL in config.sinks -> reports
                durable -> {
                    if (draftSaved) discardDraft(id)
                    reports
                }
                else -> reports + SinkReport(SinkType.LOCAL, keepLocally(capture, config))
            }
        val keptOnDevice = finalReports.any { it.sink == SinkType.LOCAL && it.outcome == SinkOutcome.Delivered }
        // Only webhooks are retried: the local list was just written and an email draft needs the user.
        val unreached = reports.filter {
            it.sink == SinkType.WEBHOOK && it.outcome is SinkOutcome.Failed
        }.map { it.sink }
        // Organising later only helps a capture that is kept somewhere it can be updated: the local list,
        // or a webhook still owed it. Otherwise "it goes out later" would not be true.
        val worthQueueing = unreached.isNotEmpty() || (reorganize && keptOnDevice)
        val queued = worthQueueing && queue?.offerCapture(capture, unreached, reorganize, keptOnDevice) == true
        val error =
            when {
                queued -> CaptureError.Queued
                delivered -> warning
                keptOnDevice -> CaptureError.KeptOnDevice
                else -> CaptureError.NotDelivered
            }
        finish(capture = capture, reports = finalReports, error = error)
    }

    private suspend fun discardDraft(id: String) {
        try {
            inbox.remove(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The draft stays in the local list; a duplicate is better than a loss.
        }
    }

    private suspend fun organize(
        id: String,
        now: Long,
        transcript: String,
        current: CompanionSettings,
    ): Pair<Capture, CaptureError?> {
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

    private fun CaptureError?.isConnectionFailure(): Boolean =
        this is CaptureError.NotOrganized && reason == OrganizeFailure.Llm(LlmError.Network)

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
