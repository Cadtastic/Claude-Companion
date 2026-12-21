package dev.companion.domain.display

import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.InMemoryTextScaleStore
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.DisplaySettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextSizeTest {
    private val settings = FakeSettingsRepository(testSettings())
    private val store = InMemoryTextScaleStore()
    private val textSize = TextSize(settings, store)

    @Test
    fun `starts larger than Material's own size by default`() = runTest {
        val state = textSize.state.first()

        assertEquals(DisplaySettings.DEFAULT_TEXT_SCALE, state.scale)
        assertEquals(130, state.percent)
        assertTrue(state.isDefault)
        assertTrue(state.scale > 1f)
    }

    @Test
    fun `steps through the configured sizes and remembers the pick`() = runTest {
        assertEquals(1.5f, textSize.larger().scale)
        assertEquals(1.75f, textSize.larger().scale)
        assertEquals(1.5f, textSize.smaller().scale)

        assertEquals(1.5f, store.textScale.value)
        assertFalse(textSize.state.first().isDefault)
    }

    @Test
    fun `stops at both ends without writing`() = runTest {
        store.set(2.0f)
        val top = textSize.larger()
        assertEquals(2.0f, top.scale)
        assertFalse(top.canGrow)

        store.set(1.0f)
        val bottom = textSize.smaller()
        assertEquals(1.0f, bottom.scale)
        assertFalse(bottom.canShrink)
    }

    @Test
    fun `reset returns to the configured default`() = runTest {
        textSize.larger()
        textSize.reset()

        assertNull(store.textScale.value)
        assertEquals(DisplaySettings.DEFAULT_TEXT_SCALE, textSize.state.first().scale)
    }

    @Test
    fun `a pick that is no longer a step snaps to the nearest one`() = runTest {
        store.set(1.4f)
        settings.settings.value =
            testSettings().copy(display = DisplaySettings(textScale = 1.0f, textScaleSteps = listOf(1.0f, 1.25f, 2.0f)))

        assertEquals(1.25f, textSize.state.first().scale)
    }

    @Test
    fun `a configured default follows config changes until the person picks`() = runTest {
        settings.settings.value =
            testSettings().copy(display = DisplaySettings(textScale = 1.5f))

        assertEquals(1.5f, textSize.state.first().scale)
    }

    @Test
    fun `invalid display settings are rejected`() {
        assertFailsWith<IllegalArgumentException> { DisplaySettings(textScaleSteps = emptyList()) }
        assertFailsWith<IllegalArgumentException> { DisplaySettings(textScale = 1.2f) }
        assertFailsWith<IllegalArgumentException> {
            DisplaySettings(textScale = 1.0f, textScaleSteps = listOf(1.0f, 1.0f))
        }
        assertFailsWith<IllegalArgumentException> { DisplaySettings(textScale = 5f, textScaleSteps = listOf(5f)) }
    }
}
