package dev.companion.app.ui.talk

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.domain.hardware.SimulatedButtonSource
import dev.companion.domain.model.Button
import dev.companion.domain.model.ButtonInput
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.SpeechModelState
import dev.companion.domain.model.TalkState
import dev.companion.domain.port.HardwareInput
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.SpeechModelRepository
import dev.companion.domain.port.SpeechToText
import dev.companion.domain.port.TextToSpeech
import dev.companion.domain.usecase.AskClaude
import dev.companion.domain.usecase.WalkieTalkie
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Backs the walkie-talkie screen (F1): the physical PTT button, or the
 * on-screen pad, drives [WalkieTalkie]. PTT is only handled while the screen is
 * visible, so pressing it on the debug screen does not start a conversation.
 * A double PTT press opens the Duet pager.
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
) : ViewModel() {
    private val talk = WalkieTalkie(speechToText, textToSpeech, askClaude, settings, viewModelScope)

    val state: StateFlow<TalkState> = talk.state
    val model: StateFlow<SpeechModelState> = models.state

    private val mutableOpenDuetPager = Channel<Unit>(Channel.CONFLATED)

    /** Fires when a double PTT press asks for the Duet pager (F5). */
    val openDuetPager: Flow<Unit> = mutableOpenDuetPager.receiveAsFlow()

    private var visible = false
    private var prepareJob: Job? = null

    init {
        viewModelScope.launch {
            hardware.events.collect { event ->
                if (!visible) return@collect
                when (event) {
                    HardwareEvent.PttDown -> talk.pttDown()
                    HardwareEvent.PttUp -> talk.pttUp()
                    // The first press of a double press already began an exchange; drop it and open the pager.
                    HardwareEvent.DoublePtt -> {
                        talk.cancel()
                        mutableOpenDuetPager.trySend(Unit)
                    }
                    else -> Unit
                }
            }
        }
        prepareSpeech()
    }

    /** Called by the screen as it appears and disappears. Leaving the screen stops any exchange. */
    fun setVisible(isVisible: Boolean) {
        visible = isVisible
        if (!isVisible) talk.cancel()
    }

    /** Downloads (on first run) and loads the speech model. Safe to call again to retry. */
    fun prepareSpeech() {
        if (prepareJob?.isActive == true) return
        prepareJob = viewModelScope.launch { speechToText.prepare() }
    }

    fun pressPtt() = simulator.press(Button.PTT, ButtonInput.Action.DOWN)

    fun releasePtt() = simulator.press(Button.PTT, ButtonInput.Action.UP)

    override fun onCleared() {
        textToSpeech.stop()
    }
}
