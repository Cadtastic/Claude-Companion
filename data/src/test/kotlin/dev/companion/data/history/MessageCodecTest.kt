package dev.companion.data.history

import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.Message
import dev.companion.domain.model.Role
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MessageCodecTest {
    private val image = ContentPart.Image(ImageBytes(byteArrayOf(1, 2, 3), "image/jpeg"))
    private val message = Message(Role.USER, listOf(ContentPart.Text("what is this?"), image))

    @Test
    fun `keeps images only when asked`() {
        assertEquals(message, MessageCodec.decode(MessageCodec.encode(message, storeImages = true)))

        val stripped = MessageCodec.decode(MessageCodec.encode(message, storeImages = false))
        assertEquals(
            listOf(ContentPart.Text("what is this?"), ContentPart.Text(MessageCodec.IMAGE_NOT_SAVED)),
            stripped.content,
        )
    }

    @Test
    fun `rejects bytes it does not understand`() {
        assertFailsWith<IllegalArgumentException> { MessageCodec.decode("not json".toByteArray()) }
        assertFailsWith<IllegalArgumentException> {
            MessageCodec.decode("""{"role":"SYSTEM","parts":[{"type":"text","text":"x"}]}""".toByteArray())
        }
    }
}
