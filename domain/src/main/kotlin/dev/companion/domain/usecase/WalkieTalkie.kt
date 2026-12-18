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
import dev.companion.domain.network.OfflineQueue
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.SpeechToText
import dev.companion.domain.port.TextToSpeech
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
 * flight is cancelled, and a new capture starts.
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

    /** PTT pressed: interrupt anything in progress and start listening, using [modeId] or the default mode. */
    public fun pttDown(modeId: String? = null) {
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
        release?.complete(Unit)
    }

    /** Stops listening, answering and speaking, without sending anything. */
    public fun cancel() {
        release?.complete(Unit)
        session?.cancel()
        session = null
        textToSpeech.stop()
        mutableState.update { it.copy(phase = TalkPhase.IDLE) }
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

        askClaude(conversationId, Message.user(transcript), mode.id).collect { delta ->
            when (delta) {
                is ChatDelta.Text -> {
                    mutableState.update { it.copy(phase = TalkPhase.ANSWERING, answer = it.answer + delta.text) }
                    chunker.add(delta.text).forEach { sentences.send(it) }
                }
                is ChatDelta.Completed -> chunker.flush()?.let { sentences.send(it) }
                is ChatDelta.Refused -> error = TalkError.Refused(delta.category)
                is ChatDelta.Failed -> error = TalkError.Llm(delta.error)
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

    private fun finish(error: TalkError?) {
        mutableState.update { it.copy(phase = TalkPhase.IDLE, error = error) }
    }

    public companion object {
        /** History thread used for walkie-talkie exchanges. */
        public const val DEFAULT_CONVERSATION_ID: String = "walkie-talkie"
    }
}
