package dev.companion.domain.model

import dev.companion.domain.fake.testSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ModelValidationTest {
    @Test
    fun `settings reject an unknown default mode`() {
        assertFailsWith<IllegalArgumentException> { testSettings(defaultModeId = "missing") }
    }

    @Test
    fun `settings reject duplicate mode ids`() {
        val mode = Mode("a", "A", "m", "")
        assertFailsWith<IllegalArgumentException> { testSettings(modes = listOf(mode, mode), defaultModeId = "a") }
    }

    @Test
    fun `key map rejects one key code bound to two buttons`() {
        assertFailsWith<IllegalArgumentException> {
            KeyMap(mapOf(Button.PTT to "KEYCODE_A", Button.WHEEL_UP to "KEYCODE_A"))
        }
    }

    @Test
    fun `key map reverse lookup`() {
        val keyMap = testSettings().keyMap
        assertEquals(Button.WHEEL_UP, keyMap.buttonFor("KEYCODE_VOLUME_UP"))
        assertEquals(Button.WHEEL_UP, keyMap.buttonFor("24", "KEYCODE_VOLUME_UP"))
        assertEquals(null, keyMap.buttonFor("KEYCODE_UNKNOWN"))
        assertEquals(null, keyMap.buttonFor(), "unmapped buttons never match")
    }

    @Test
    fun `chat request must start with a user message`() {
        assertFailsWith<IllegalArgumentException> {
            ChatRequest("m", null, listOf(Message.assistant("hi")), maxTokens = 10)
        }
    }

    @Test
    fun `conversation recent never starts with an assistant turn`() {
        val conversation =
            Conversation("c")
                .append(Message.user("1"))
                .append(Message.assistant("2"))
                .append(Message.user("3"))
        assertEquals(listOf(Message.user("3")), conversation.recent(2))
    }

    @Test
    fun `image rejects unsupported media types`() {
        assertFailsWith<IllegalArgumentException> { ImageBytes(byteArrayOf(), "image/bmp") }
    }
}
