package dev.companion.domain.display

import dev.companion.domain.model.HomeButton
import dev.companion.domain.model.TalkPhase
import dev.companion.domain.model.TalkState

/** What the home screen's main area shows. */
public enum class HomeView {
    /** Nothing to read: the buttons fill the screen. */
    BUTTONS,

    /** An exchange, an answer, an error or a notice is up: the buttons fold into the ☰ menu. */
    MESSAGES,
}

/**
 * Decides when the home screen's button grid gives way to messages. The
 * buttons only fold away while there is something to read or answer, and
 * come back as soon as the screen is clear again.
 */
public object HomeLayout {
    /** The [configured] buttons that work now: without an API key, those that need one are left out. */
    public fun buttons(configured: List<HomeButton>, hasApiKey: Boolean): List<HomeButton> =
        configured.filter { hasApiKey || !it.needsApiKey }

    public fun view(talk: TalkState, waitingAnswers: Int): HomeView {
        val busy =
            talk.phase != TalkPhase.IDLE ||
                talk.transcript.isNotBlank() ||
                talk.answer.isNotBlank() ||
                talk.error != null ||
                talk.approval != null ||
                talk.tool != null ||
                talk.fromQueue ||
                waitingAnswers > 0
        return if (busy) HomeView.MESSAGES else HomeView.BUTTONS
    }
}
