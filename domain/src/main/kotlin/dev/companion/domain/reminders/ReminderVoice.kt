package dev.companion.domain.reminders

import dev.companion.domain.model.InterpretFailure
import dev.companion.domain.model.ReminderOutcome
import dev.companion.domain.model.ReminderPhase
import dev.companion.domain.model.ReminderVoiceState
import dev.companion.domain.model.SpeechError
import dev.companion.domain.port.InterpretResult
import dev.companion.domain.port.LocationReminderStore
import dev.companion.domain.port.ReminderInterpreter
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
 * Hold PTT and say "when I get to the office, remind me to call Sam" (F11,
 * ARD §5, ADR-0017). Claude reads the request; [HandleReminderCommand] acts on it.
 *
 * Only the transcript and the names of saved places go to Claude. Once PTT
 * is released the request always finishes; [cancel] only aborts while PTT is
 * held. Call [pttDown], [pttUp] and [cancel] from one thread.
 */
public class ReminderVoice(
    private val dictation: Dictation,
    private val interpreter: ReminderInterpreter,
    private val handle: HandleReminderCommand,
    private val store: LocationReminderStore,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow(ReminderVoiceState())
    public val state: StateFlow<ReminderVoiceState> = mutableState.asStateFlow()

    private var session: Job? = null
    private var release: CompletableDeferred<Unit>? = null

    public fun pttDown() {
        if (isCommitted()) return
        session?.cancel()
        val released = CompletableDeferred<Unit>()
        release = released
        mutableState.value = ReminderVoiceState(phase = ReminderPhase.LISTENING)
        session = scope.launch { run(released) }
    }

    public fun pttUp() {
        release?.complete(Unit)
    }

    /** Abandons a request whose PTT is still held. */
    public fun cancel() {
        if (mutableState.value.phase != ReminderPhase.LISTENING || isCommitted()) return
        release = null
        session?.cancel()
        session = null
        mutableState.value = ReminderVoiceState()
    }

    /** Back to idle after a finished request. */
    public fun reset() {
        if (mutableState.value.phase == ReminderPhase.DONE) mutableState.value = ReminderVoiceState()
    }

    private fun isCommitted(): Boolean = mutableState.value.phase == ReminderPhase.WORKING ||
        (session?.isActive == true && release?.isCompleted == true)

    private suspend fun run(released: CompletableDeferred<Unit>) {
        val outcome =
            try {
                request(released)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ReminderOutcome.Speech(SpeechError.Engine(e.javaClass.simpleName))
            }
        mutableState.update { it.copy(phase = ReminderPhase.DONE, outcome = outcome) }
    }

    private suspend fun request(released: CompletableDeferred<Unit>): ReminderOutcome {
        val current = settings.settings.first()
        val config = current.reminders
        if (!config.enabled) return ReminderOutcome.Disabled
        val recorded =
            dictation.record(
                maxListenMs = config.maxListenMs,
                awaitRelease = { released.await() },
                onProgress = { text -> mutableState.update { it.copy(transcript = text) } },
            )
        val transcript =
            when (recorded) {
                is DictationResult.Failed -> return ReminderOutcome.Speech(recorded.error)
                is DictationResult.Heard -> recorded.transcript.trim()
            }
        if (transcript.isEmpty()) return ReminderOutcome.NothingHeard
        mutableState.update { it.copy(phase = ReminderPhase.WORKING, transcript = transcript) }

        val names = store.book.first().places.filterNot { it.transient }.map { it.name }
        val mode = config.modeId?.let(current::mode) ?: current.defaultMode
        val result =
            try {
                interpreter.interpret(transcript, names, mode, config.maxTokens)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                InterpretResult.Failed(InterpretFailure.Unreadable)
            }
        return when (result) {
            is InterpretResult.Failed -> ReminderOutcome.NotRead(result.reason)
            is InterpretResult.Understood -> handle(result.command, config)
        }
    }
}
