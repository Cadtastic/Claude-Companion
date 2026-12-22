package dev.companion.app.ui.talk

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.domain.hardware.SimulatedButtonSource
import dev.companion.domain.mode.DialPosition
import dev.companion.domain.mode.ModeDial
import dev.companion.domain.model.Button
import dev.companion.domain.model.ButtonInput
import dev.companion.domain.model.DisplaySettings
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.NetworkStatus
import dev.companion.domain.model.OutboxEvent
import dev.companion.domain.model.OutboxPayload
import dev.companion.domain.model.QuestionOrigin
import dev.companion.domain.model.SpeechModelState
import dev.companion.domain.model.TalkPhase
import dev.companion.domain.model.TalkState
import dev.companion.domain.network.NetworkPolicy
import dev.companion.domain.network.OfflineQueue
import dev.companion.domain.network.OutboxDrainer
import dev.companion.domain.network.networkStatus
import dev.companion.domain.port.ApiKeyStatus
import dev.companion.domain.port.ConnectivityMonitor
import dev.companion.domain.port.HardwareInput
import dev.companion.domain.port.Outbox
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.SpeechModelRepository
import dev.companion.domain.port.SpeechToText
import dev.companion.domain.port.TextToSpeech
import dev.companion.domain.port.hasKey
import dev.companion.domain.usecase.AskClaude
import dev.companion.domain.usecase.WalkieTalkie
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

private const val TAG = "Companion"

/**
 * Backs the walkie-talkie screen (F1): the physical PTT button, or the
 * on-screen pad, drives [WalkieTalkie]. PTT is only handled while the screen is
 * visible, so pressing it on the debug screen does not start a conversation.
 * A double PTT press opens the Duet pager.
 *
 * The scroll wheel turns the mode dial (F3): wheel down picks the next mode,
 * wheel up the previous one, and the next PTT press uses the mode shown.
 *
 * Away from Wi-Fi (F7, ADR-0018) the header shows the connection and the
 * offline queue, questions asked offline are queued, and their answers (and
 * those to queued Look photos) show here once they arrive. The speech model
 * download waits for Wi-Fi and starts by itself when Wi-Fi comes back.
 *
 * While a tool waits for approval (F10), PTT allows it and the wheel skips it
 * instead of turning the dial.
 *
 * Without an API key (ADR-0030) PTT and the wheel do nothing here, except that
 * a double PTT press still opens the Duet pager.
 */
@HiltViewModel
class TalkViewModel
@Inject
constructor(
    hardware: HardwareInput,
    askClaude: AskClaude,
    settings: SettingsRepository,
    models: SpeechModelRepository,
    private val speechToText: SpeechToText,
    private val textToSpeech: TextToSpeech,
    private val simulator: SimulatedButtonSource,
    private val modeDial: ModeDial,
    connectivity: ConnectivityMonitor,
    outbox: Outbox,
    queue: OfflineQueue,
    private val drainer: OutboxDrainer,
    apiKey: ApiKeyStatus,
) : ViewModel() {
    private val talk = WalkieTalkie(speechToText, textToSpeech, askClaude, settings, viewModelScope, queue = queue)

    val state: StateFlow<TalkState> = talk.state
    val model: StateFlow<SpeechModelState> = models.state

    /** Connection, data saver and queue length for the header; `null` until known. */
    val network: StateFlow<NetworkStatus?> =
        networkStatus(settings, connectivity, outbox).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Answers to queued questions not shown yet. */
    val waitingAnswers: StateFlow<Int> =
        drainer.answers.map { it.size }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    /** Queued answers on screen now, so a later one is added to them rather than replacing them. */
    private var shownQueued: List<Pair<String, String>> = emptyList()

    /** The home screen's buttons and grid columns (config/display.json). */
    val display: StateFlow<DisplaySettings> =
        settings.settings
            .map { it.display }
            .distinctUntilChanged()
            // A broken config must not take the HOME screen's buttons with it: keep the defaults.
            .catch { e -> Log.w(TAG, "Could not read the display settings: ${e.javaClass.simpleName}") }
            .stateIn(viewModelScope, SharingStarted.Eagerly, DisplaySettings())

    /** The mode the next PTT press uses; `null` until settings have loaded. */
    val dial: StateFlow<DialPosition?> = modeDial.position.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val mutableOpenDuetPager = Channel<Unit>(Channel.CONFLATED)

    /** Fires when a double PTT press asks for the Duet pager (F5). */
    val openDuetPager: Flow<Unit> = mutableOpenDuetPager.receiveAsFlow()

    private val canTalk: StateFlow<Boolean> = apiKey.hasKey.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private var visible = false
    private var prepareJob: Job? = null

    init {
        viewModelScope.launch {
            hardware.events.collect { event ->
                if (!visible) return@collect
                when (event) {
                    // Read synchronously so the mode is the one on screen at the moment of the press.
                    HardwareEvent.PttDown -> if (canTalk.value) talk.pttDown(dial.value?.mode?.id)
                    HardwareEvent.PttUp -> talk.pttUp()
                    // The first press of a double press already began an exchange; drop it and open the pager.
                    HardwareEvent.DoublePtt -> {
                        talk.cancel()
                        mutableOpenDuetPager.trySend(Unit)
                    }
                    HardwareEvent.WheelUp, HardwareEvent.WheelDown ->
                        if (canTalk.value && !talk.answerTool(allow = false)) {
                            turnDial(if (event == HardwareEvent.WheelUp) -1 else +1)
                        }
                    HardwareEvent.PttLongPress, HardwareEvent.WheelPress -> Unit
                }
            }
        }
        viewModelScope.launch { drainer.answers.collect { showQueuedAnswers(force = false) } }
        // The speech model waits for Wi-Fi (F7): start it as soon as a download is allowed.
        viewModelScope.launch {
            combine(settings.settings, connectivity.connectivity, models.state) { current, network, model ->
                model == SpeechModelState.WaitingForWifi &&
                    NetworkPolicy.allowsLargeDownload(network, current.network)
            }.collect { ready -> if (ready) prepareSpeech() }
        }
        prepareSpeech()
    }

    /** Called by the screen as it appears and disappears. Leaving the screen stops any exchange. */
    fun setVisible(isVisible: Boolean) {
        visible = isVisible
        if (!isVisible) talk.cancel() else showQueuedAnswers(force = false)
    }

    /**
     * Shows answers to questions queued while offline (F7). On its own this
     * only happens while the screen is empty or already showing queued
     * answers, so it never replaces an answer the user is reading; [force]
     * (the header's "answers" button) shows them anyway.
     */
    fun showQueuedAnswers(force: Boolean = true) {
        val answers = drainer.answers.value
        if (answers.isEmpty() || !visible) return
        val current = talk.state.value
        val blank = current.phase == TalkPhase.IDLE && current.transcript.isEmpty() && current.answer.isEmpty()
        if (!force && !blank && !current.fromQueue) return
        val all = (if (current.fromQueue) shownQueued else emptyList()) + answers.map { it.question() to it.answer }
        val (question, answer) =
            all.singleOrNull()
                ?: ("Answers to earlier questions" to all.joinToString("\n\n") { (q, a) -> "› $q\n$a" })
        if (talk.showQueuedAnswer(question, answer)) {
            shownQueued = all
            answers.forEach { drainer.acknowledge(it.entry.id) }
        }
    }

    private fun OutboxEvent.Answered.question(): String {
        val origin = (entry.payload as? OutboxPayload.Question)?.origin
        return if (origin == QuestionOrigin.LOOK) "Look: $question" else question
    }

    /** Downloads (on first run) and loads the speech model. Safe to call again to retry. */
    fun prepareSpeech() {
        if (prepareJob?.isActive == true) return
        prepareJob = viewModelScope.launch { speechToText.prepare() }
    }

    /** Turns the mode dial; also the touch equivalent of the wheel (tap the mode name). */
    fun turnDial(steps: Int) {
        // Until settings load there is nothing to turn; skipping keeps ticks from queueing behind a missing config.
        if (dial.value == null) return
        viewModelScope.launch {
            try {
                modeDial.turn(steps)
            } catch (e: IOException) {
                // A failed write leaves the dial where it was; a HOME app must not crash over it.
                Log.w(TAG, "Could not save the selected mode", e)
            }
        }
    }

    /** The touch equivalent of PTT (allow) or the wheel (skip) on a tool confirmation. */
    fun answerTool(allow: Boolean) {
        talk.answerTool(allow)
    }

    /** Clears the last answer from the home screen so its buttons come back. History is kept. */
    fun dismiss() {
        // Answers that arrived while another was on screen show next, instead of waiting behind a button.
        if (talk.dismiss()) showQueuedAnswers(force = false)
    }

    fun pressPtt() = simulator.press(Button.PTT, ButtonInput.Action.DOWN)

    fun releasePtt() = simulator.press(Button.PTT, ButtonInput.Action.UP)

    override fun onCleared() {
        textToSpeech.stop()
    }
}
