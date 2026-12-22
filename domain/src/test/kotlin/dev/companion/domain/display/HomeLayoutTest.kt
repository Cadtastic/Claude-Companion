package dev.companion.domain.display

import dev.companion.domain.model.DisplaySettings
import dev.companion.domain.model.HomeButton
import dev.companion.domain.model.TalkError
import dev.companion.domain.model.TalkPhase
import dev.companion.domain.model.TalkState
import dev.companion.domain.model.ToolProgress
import dev.companion.domain.model.ToolStage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class HomeLayoutTest {
    @Test
    fun `an empty idle screen shows the buttons`() {
        assertEquals(HomeView.BUTTONS, HomeLayout.view(TalkState(), waitingAnswers = 0))
    }

    @Test
    fun `anything to read or answer folds the buttons away`() {
        val busy =
            listOf(
                TalkState(phase = TalkPhase.LISTENING),
                TalkState(phase = TalkPhase.THINKING),
                TalkState(transcript = "hello"),
                TalkState(answer = "Hi"),
                TalkState(error = TalkError.NothingHeard),
                TalkState(tool = ToolProgress("Search", ToolStage.DONE)),
                TalkState(fromQueue = true),
            )
        busy.forEach { assertEquals(HomeView.MESSAGES, HomeLayout.view(it, waitingAnswers = 0), "$it") }
        assertEquals(HomeView.MESSAGES, HomeLayout.view(TalkState(), waitingAnswers = 1))
    }

    @Test
    fun `whitespace alone is not something to read`() {
        assertEquals(HomeView.BUTTONS, HomeLayout.view(TalkState(transcript = " ", answer = "\n"), 0))
    }

    @Test
    fun `default buttons fit a two-column grid with settings last`() {
        val display = DisplaySettings()
        assertEquals(2, display.homeColumns)
        assertEquals(HomeButton.SETTINGS, display.homeButtons.last())
    }

    @Test
    fun `home buttons must keep settings, not repeat and have sane columns`() {
        assertFailsWith<IllegalArgumentException> { DisplaySettings(homeButtons = listOf(HomeButton.LOOK)) }
        assertFailsWith<IllegalArgumentException> {
            DisplaySettings(homeButtons = listOf(HomeButton.SETTINGS, HomeButton.SETTINGS))
        }
        assertFailsWith<IllegalArgumentException> { DisplaySettings(homeButtons = emptyList()) }
        assertFailsWith<IllegalArgumentException> { DisplaySettings(homeColumns = 0) }
        assertFailsWith<IllegalArgumentException> { DisplaySettings(homeColumns = 5) }
    }

    @Test
    fun `button ids are matched loosely and unknown ids are null`() {
        assertEquals(HomeButton.DUET, HomeButton.fromId(" Duet "))
        assertNull(HomeButton.fromId("browser"))
    }

    @Test
    fun `without an api key only the buttons that need one are hidden`() {
        val configured = DisplaySettings().homeButtons

        assertEquals(configured, HomeLayout.buttons(configured, hasApiKey = true))
        assertEquals(
            listOf(HomeButton.NOTE, HomeButton.DUET, HomeButton.DEV, HomeButton.SETTINGS),
            HomeLayout.buttons(configured, hasApiKey = false),
        )
    }
}
