package dev.companion.domain.usecase

import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.Message
import dev.companion.domain.model.Mode
import dev.companion.domain.model.SpeechError
import dev.companion.domain.model.SpeechResult
import dev.companion.domain.model.TalkError
import dev.companion.domain.model.TalkPhase
import dev.companion.domain.model.TalkState
import dev.companion.domain.model.ToolApproval
import dev.companion.domain.model.ToolProgress
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.SpeechToText
import dev.companion.domain.port.TextToSpeech
import dev.companion.domain.port.ToolApprover
import dev.companion.domain.speech.SentenceChunker
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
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
) {
    private val mutableState = MutableStateFlow(TalkState())
    public val state: StateFlow<TalkState> = mutableState.asStateFlow()

    private var session: Job? = null
    private var release: CompletableDeferred<Unit>? = null
    private var decision: CompletableDeferred<Boolean>? = null
    private var ignoreNextPttUp = false

    /** True while a tool confirmation waits for an answer. */
    public val isConfirming: Boolean get() = decision != null

    /**
     * PTT pressed: interrupt anything in progress and start listening, using
     * [modeId] or the default mode. During a tool confirmation it allows the
     * tool instead.
     */
    public fun pttDown(modeId: String? = null) {
        if (answerTool(allow = true)) {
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

    /** Answers the pending tool confirmation. Returns false when nothing was waiting. */
    public fun answerTool(allow: Boolean): Boolean {
        val pending = decision ?: return false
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
        answer(transcript, mode)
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
                chunker.flush()?.let { sentences.send(it) }
                if (speakQuestions) sentences.send(question(approval))
                confirm(approval)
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
        sentences.close()
        if (speaker != null && error == null) {
            mutableState.update { it.copy(phase = TalkPhase.SPEAKING) }
            speaker.join()
        } else {
            speaker?.cancel()
        }
        finish(error)
    }

    /** Shows [approval] and waits for [answerTool]. Cancellation (timeout, new press, leaving) counts as "no". */
    private suspend fun confirm(approval: ToolApproval): Boolean {
        val pending = CompletableDeferred<Boolean>()
        decision = pending
        val before = mutableState.value.phase
        mutableState.update { it.copy(phase = TalkPhase.CONFIRMING, approval = approval) }
        try {
            return pending.await()
        } finally {
            if (decision === pending) decision = null
            mutableState.update {
                if (it.approval === approval) it.copy(phase = before, approval = null) else it
            }
        }
    }

    private fun question(approval: ToolApproval): String =
        "Allow ${approval.title}? Press to allow, or turn the wheel to skip."

    private fun finish(error: TalkError?) {
        mutableState.update { it.copy(phase = TalkPhase.IDLE, error = error, approval = null) }
    }

    public companion object {
        /** History thread used for walkie-talkie exchanges. */
        public const val DEFAULT_CONVERSATION_ID: String = "walkie-talkie"
    }
}
