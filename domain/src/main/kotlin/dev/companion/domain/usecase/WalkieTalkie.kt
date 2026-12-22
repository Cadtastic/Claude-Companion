package dev.companion.domain.usecase

import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.Message
import dev.companion.domain.model.Mode
import dev.companion.domain.model.QuestionOrigin
import dev.companion.domain.model.SpeechError
import dev.companion.domain.model.SpeechResult
import dev.companion.domain.model.TalkError
import dev.companion.domain.model.TalkPhase
import dev.companion.domain.model.TalkState
import dev.companion.domain.model.ToolApproval
import dev.companion.domain.model.ToolProgress
import dev.companion.domain.network.OfflineQueue
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.SpeechToText
import dev.companion.domain.port.TextToSpeech
import dev.companion.domain.port.ToolApprover
import dev.companion.domain.speech.SentenceChunker
import dev.companion.domain.tools.ToolArguments
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The walkie-talkie flow (F1, ARD §5): hold PTT and speak, release, and Claude's
 * answer streams in and is read aloud sentence by sentence.
 *
 * A new PTT press interrupts whatever is happening: speech stops, any answer in
 * flight is cancelled, and a new capture starts. The one exception is a tool
 * confirmation (F10, ADR-0016): while [TalkPhase.CONFIRMING], a PTT press
 * means "yes" and [answerTool] with `false` (the wheel) means "no".
 *
 * With a [queue] (F7, ADR-0018), a question asked while offline, or one whose
 * request fails for lack of a connection before any answer arrives, is kept
 * and asked once the device is back online; [showQueuedAnswer] shows the
 * answer when it comes.
 *
 * Call [pttDown], [pttUp] and [cancel] from one thread (the UI thread). Work runs
 * in [scope], usually the ViewModel's.
 */
public class WalkieTalkie(
    private val speechToText: SpeechToText,
    private val textToSpeech: TextToSpeech,
    private val askClaude: AskClaude,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    private val conversationId: String = DEFAULT_CONVERSATION_ID,
    private val queue: OfflineQueue? = null,
) {
    private val mutableState = MutableStateFlow(TalkState())
    public val state: StateFlow<TalkState> = mutableState.asStateFlow()

    private var session: Job? = null
    private var release: CompletableDeferred<Unit>? = null
    private var decision: CompletableDeferred<Boolean>? = null

    // Only an armed confirmation accepts "allow": not before the card has been up for a moment
    // and the question has been spoken, so a press meant to interrupt can never approve.
    private var armed = false
    private var ignoreNextPttUp = false

    /** True while a tool confirmation waits for an answer. */
    public val isConfirming: Boolean get() = decision != null

    /**
     * PTT pressed: interrupt anything in progress and start listening, using
     * [modeId] or the default mode. During a tool confirmation it allows the
     * tool instead.
     */
    public fun pttDown(modeId: String? = null) {
        if (decision != null) {
            // An early press is swallowed; it neither allows nor interrupts the confirmation.
            answerTool(allow = true)
            ignoreNextPttUp = true
            return
        }
        textToSpeech.stop()
        release?.complete(Unit)
        val released = CompletableDeferred<Unit>()
        release = released
        val previous = session
        // Wait for the old exchange to unwind so its last state update cannot overwrite the new one.
        session = scope.launch {
            previous?.cancelAndJoin()
            converse(modeId, released)
        }
    }

    /** PTT released: stop capturing and send what was heard. */
    public fun pttUp() {
        if (ignoreNextPttUp) {
            ignoreNextPttUp = false
            return
        }
        release?.complete(Unit)
    }

    /**
     * Answers the pending tool confirmation. Returns false when nothing was waiting, or when
     * [allow] comes before the question was fully shown and spoken. "Skip" is accepted at once.
     */
    public fun answerTool(allow: Boolean): Boolean {
        val pending = decision ?: return false
        if (allow && !armed) return false
        return pending.complete(allow)
    }

    /** Stops listening, answering and speaking, without sending anything. */
    public fun cancel() {
        release?.complete(Unit)
        session?.cancel()
        session = null
        textToSpeech.stop()
        ignoreNextPttUp = false
        mutableState.update { it.copy(phase = TalkPhase.IDLE, approval = null) }
    }

    private suspend fun converse(modeId: String?, released: CompletableDeferred<Unit>) {
        val current = settings.settings.first()
        val mode = modeId?.let(current::mode) ?: current.defaultMode
        mutableState.value = TalkState(phase = TalkPhase.LISTENING)

        val transcript = listen(current.speech.maxListenMs, released) ?: return
        if (transcript.isBlank()) {
            finish(TalkError.NothingHeard)
            return
        }
        mutableState.update { it.copy(phase = TalkPhase.THINKING, transcript = transcript) }
        if (queue != null && !queue.isOnline()) {
            // No point waiting for a request to time out: keep the question for later straight away.
            finish(enqueue(transcript, mode) ?: TalkError.Llm(LlmError.Network))
            return
        }
        answer(transcript, mode)
    }

    /**
     * Clears the last exchange from the screen (transcript, answer, error and
     * tool line), so the home screen shows its buttons again. Does nothing
     * unless idle: an exchange in progress or a waiting confirmation stays.
     * Returns true when something was cleared. History is untouched.
     */
    public fun dismiss(): Boolean {
        val current = mutableState.value
        if (current.phase != TalkPhase.IDLE || decision != null) return false
        if (current == TalkState()) return false
        textToSpeech.stop()
        mutableState.value = TalkState()
        return true
    }

    /**
     * Shows the answer to a question queued earlier, unless an exchange is in
     * progress. Returns false when it was not shown, so the caller can try
     * again later. Queued answers are shown, not spoken: they arrive at a
     * moment the user didn't choose.
     */
    public fun showQueuedAnswer(question: String, answer: String): Boolean {
        if (mutableState.value.phase != TalkPhase.IDLE) return false
        mutableState.value = TalkState(transcript = question, answer = answer, fromQueue = true)
        return true
    }

    /** Returns [TalkError.Queued] once the question is stored, or null when it could not be. */
    private suspend fun enqueue(transcript: String, mode: Mode): TalkError? {
        val stored = queue?.offerQuestion(conversationId, Message.user(transcript), mode.id, QuestionOrigin.TALK)
        return if (stored == true) TalkError.Queued else null
    }

    /** Returns the transcript, or null after reporting a speech error. */
    private suspend fun listen(maxListenMs: Long, released: CompletableDeferred<Unit>): String? {
        val finals = mutableListOf<String>()
        var error: SpeechError? = null
        speechToText
            .listen { withTimeoutOrNull(maxListenMs) { released.await() } }
            .collect { result ->
                when (result) {
                    is SpeechResult.Partial -> showTranscript(finals, result.text)
                    is SpeechResult.Final -> {
                        if (result.text.isNotBlank()) finals += result.text.trim()
                        showTranscript(finals, partial = "")
                    }
                    is SpeechResult.Error -> error = result.reason
                }
            }
        error?.let {
            finish(TalkError.Speech(it))
            return null
        }
        return finals.joinToString(" ")
    }

    private fun showTranscript(finals: List<String>, partial: String) {
        val text = (finals + partial.trim()).filter { it.isNotEmpty() }.joinToString(" ")
        mutableState.update { it.copy(transcript = text) }
    }

    private suspend fun answer(transcript: String, mode: Mode) = coroutineScope {
        val sentences = Channel<String>(Channel.UNLIMITED)
        val speaker =
            if (mode.speak) {
                launch { for (sentence in sentences) textToSpeech.speak(sentence) }
            } else {
                null
            }
        val chunker = SentenceChunker()
        var error: TalkError? = null
        val speakQuestions = mode.speak && settings.settings.first().tools.speakConfirmations
        val approver =
            ToolApprover { approval ->
                // Drop the rest of the answer so far: the question must be heard now, not after it.
                chunker.flush()
                while (sentences.tryReceive().isSuccess) Unit
                textToSpeech.stop()
                confirm(approval, spoken = if (speakQuestions) question(approval) else null)
            }

        askClaude(conversationId, Message.user(transcript), mode.id, approver).collect { delta ->
            when (delta) {
                is ChatDelta.Text -> {
                    mutableState.update { it.copy(phase = TalkPhase.ANSWERING, answer = it.answer + delta.text) }
                    chunker.add(delta.text).forEach { sentences.send(it) }
                }
                is ChatDelta.Completed -> chunker.flush()?.let { sentences.send(it) }
                is ChatDelta.Refused -> error = TalkError.Refused(delta.category)
                is ChatDelta.Failed -> error = TalkError.Llm(delta.error)
                is ChatDelta.ToolActivity ->
                    mutableState.update { it.copy(tool = ToolProgress(delta.title, delta.stage)) }
            }
        }
        if (error == TalkError.Llm(LlmError.Network) && mutableState.value.answer.isEmpty()) {
            enqueue(transcript, mode)?.let { error = it }
        }
        sentences.close()
        if (speaker != null && error == null) {
            mutableState.update { it.copy(phase = TalkPhase.SPEAKING) }
            speaker.join()
        } else {
            speaker?.cancel()
        }
        finish(error)
    }

    /**
     * Shows [approval], speaks [spoken] if given, then waits up to [ToolApproval.timeoutMillis]
     * for [answerTool]. "Allow" is only accepted after that, and at least [MIN_SHOW_MILLIS] after
     * the card appears. Cancellation (timeout, leaving) counts as "no".
     */
    private suspend fun confirm(approval: ToolApproval, spoken: String?): Boolean {
        val pending = CompletableDeferred<Boolean>()
        decision = pending
        armed = false
        val before = mutableState.value.phase
        mutableState.update { it.copy(phase = TalkPhase.CONFIRMING, approval = approval) }
        try {
            coroutineScope {
                val arming =
                    launch {
                        val shown = launch { delay(MIN_SHOW_MILLIS) }
                        spoken?.let { textToSpeech.speak(it) }
                        shown.join()
                    }
                // A skip while the question is still being read ends it at once.
                val early = pending.invokeOnCompletion { arming.cancel() }
                arming.join()
                early.dispose()
            }
            if (pending.isCompleted) {
                textToSpeech.stop()
                return pending.await()
            }
            armed = true
            return withTimeoutOrNull(approval.timeoutMillis) { pending.await() } ?: false
        } finally {
            if (decision === pending) decision = null
            armed = false
            mutableState.update {
                if (it.approval === approval) it.copy(phase = before, approval = null) else it
            }
        }
    }

    private fun question(approval: ToolApproval): String {
        val what = ToolArguments.spoken(approval.details).let { if (it.isEmpty()) "" else ", $it" }
        return "Allow ${approval.title}, from ${approval.serverId}$what? Press to allow, or turn the wheel to skip."
    }

    private fun finish(error: TalkError?) {
        mutableState.update { it.copy(phase = TalkPhase.IDLE, error = error, approval = null) }
    }

    public companion object {
        /** History thread used for walkie-talkie exchanges. */
        public const val DEFAULT_CONVERSATION_ID: String = "walkie-talkie"

        /** Shortest time a confirmation card is up before "allow" counts. */
        public const val MIN_SHOW_MILLIS: Long = 700
    }
}
