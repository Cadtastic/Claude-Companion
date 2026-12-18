package dev.companion.data.history

import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.Message
import dev.companion.domain.model.Role
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.util.Base64

/** Turns a [Message] into the plaintext that gets sealed, and back. */
internal object MessageCodec {
    /** Stands in for an image that was not saved (`history.storeImages` off). */
    const val IMAGE_NOT_SAVED: String = "[image not saved]"

    /** Stands in for tool calls and results, which history never keeps. */
    const val TOOL_DATA_NOT_SAVED: String = "[tool data not saved]"

    private val json = Json { ignoreUnknownKeys = true }

    fun encode(message: Message, storeImages: Boolean): ByteArray {
        val parts =
            message.content.map { part ->
                when (part) {
                    is ContentPart.Text -> StoredPart.Text(part.text)
                    is ContentPart.Image ->
                        if (storeImages) {
                            StoredPart.Image(part.image.mediaType, Base64.getEncoder().encodeToString(part.image.bytes))
                        } else {
                            StoredPart.Text(IMAGE_NOT_SAVED)
                        }
                    // Tool traffic is never saved (ADR-0016); these only appear if a caller misuses the store.
                    is ContentPart.ToolOutput, is ContentPart.Replay -> StoredPart.Text(TOOL_DATA_NOT_SAVED)
                }
            }
        val stored = StoredMessage(role = message.role.name, parts = parts)
        return json.encodeToString(StoredMessage.serializer(), stored).toByteArray(Charsets.UTF_8)
    }

    /** @throws IllegalArgumentException when the bytes are not a message this version understands. */
    fun decode(bytes: ByteArray): Message {
        val stored =
            try {
                json.decodeFromString(StoredMessage.serializer(), bytes.toString(Charsets.UTF_8))
            } catch (e: SerializationException) {
                throw IllegalArgumentException("unreadable history message", e)
            }
        val role = Role.entries.firstOrNull { it.name == stored.role }
        requireNotNull(role) { "unknown role ${stored.role}" }
        val content =
            stored.parts.map { part ->
                when (part) {
                    is StoredPart.Text -> ContentPart.Text(part.text)
                    is StoredPart.Image ->
                        ContentPart.Image(ImageBytes(Base64.getDecoder().decode(part.data), part.mediaType))
                }
            }
        return Message(role, content)
    }

    @Serializable
    private data class StoredMessage(val role: String, val parts: List<StoredPart>)

    @Serializable
    private sealed interface StoredPart {
        @Serializable
        @SerialName("text")
        data class Text(val text: String) : StoredPart

        @Serializable
        @SerialName("image")
        data class Image(val mediaType: String, val data: String) : StoredPart
    }
}
