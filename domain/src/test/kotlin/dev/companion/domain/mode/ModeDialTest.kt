package dev.companion.domain.mode

import app.cash.turbine.test
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.InMemoryModeSelectionStore
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.Mode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModeDialTest {
    private val modes =
        listOf("quick", "deep", "coder", "coach").map { id ->
            Mode(id = id, name = id.uppercase(), model = "m-$id", systemPrompt = "")
        }
    private val settings = FakeSettingsRepository(testSettings(modes = modes, defaultModeId = "deep"))
    private val store = InMemoryModeSelectionStore()
    private val dial = ModeDial(settings, store)

    @Test
    fun `starts on the default mode when nothing was selected`() = runTest {
        val position = dial.position.first()

        assertEquals("deep", position.mode.id)
        assertEquals(1, position.index)
        assertEquals("2/4", position.label)
    }

    @Test
    fun `turning moves through the list in order and persists the choice`() = runTest {
        assertEquals("coder", dial.turn(1).id)
        assertEquals("coach", dial.turn(1).id)
        assertEquals("coder", dial.turn(-1).id)

        assertEquals(listOf("coder", "coach", "coder"), store.selections)
        assertEquals("coder", dial.active().id)
    }

    @Test
    fun `wraps around at both ends`() = runTest {
        store.select("coach")
        assertEquals("quick", dial.turn(1).id)
        assertEquals("coach", dial.turn(-1).id)
        assertEquals("deep", dial.turn(-6).id)
    }

    @Test
    fun `a single mode stays put and writes nothing`() = runTest {
        val solo = ModeDial(FakeSettingsRepository(testSettings(modes = modes.take(1), defaultModeId = "quick")), store)

        assertEquals("quick", solo.turn(1).id)
        assertTrue(store.selections.isEmpty())
    }

    @Test
    fun `falls back to the default mode when the saved mode was removed from config`() = runTest {
        store.select("coach")
        settings.settings.value = testSettings(modes = modes.take(2), defaultModeId = "quick")

        assertEquals("quick", dial.active().id)
        assertEquals("deep", dial.turn(1).id)
    }

    @Test
    fun `select accepts known modes only`() = runTest {
        assertTrue(dial.select("coach"))
        assertFalse(dial.select("missing"))

        assertEquals("coach", dial.active().id)
    }

    @Test
    fun `concurrent ticks are not lost`() = runTest {
        store.select("quick")
        (1..3).map { async { dial.turn(1) } }.awaitAll()

        assertEquals("coach", dial.active().id)
    }

    @Test
    fun `position follows config and selection changes`() = runTest {
        dial.position.test {
            assertEquals("deep", awaitItem().mode.id)
            dial.turn(1)
            assertEquals("coder", awaitItem().mode.id)
            settings.settings.value = testSettings(modes = modes.reversed(), defaultModeId = "deep")
            assertEquals(1, awaitItem().index)
        }
    }
}
