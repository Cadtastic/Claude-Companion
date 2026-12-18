package dev.companion.domain.model

/** Who authored a [Message]. */
public enum class Role { USER, ASSISTANT }

/** One piece of message content. Kept transport-neutral so adapters can map it to any API. */
public sealed interface ContentPart {
    public data class Text(val text: String) : ContentPart

    /** An encoded image, for example a JPEG frame from the camera. */
    public class Image(public val image: ImageBytes) : ContentPart {
        override fun equals(other: Any?): Boolean = other is Image && other.image == image

        override fun hashCode(): Int = image.hashCode()

        override fun toString(): String = "Image(${image.mediaType}, ${image.bytes.size} bytes)"
    }

    /** The result of a tool Claude asked for, answering the call with id [toolUseId]. */
    public data class ToolOutput(val toolUseId: String, val result: ToolResult) : ContentPart

    /**
     * A block of an assistant turn in the gateway's own format (thinking, tool
     * calls, server tool results), sent back unchanged while one answer is
     * still in progress. Only the [dev.companion.domain.port.LlmGateway] that
     * produced it reads [json]; it is never stored in history.
     */
    public data class Replay(val json: String) : ContentPart
}

/** A single turn in a conversation. */
public data class Message(val role: Role, val content: List<ContentPart>) {
    init {
        require(content.isNotEmpty()) { "A message needs at least one content part" }
    }

    public companion object {
        public fun user(text: String): Message = Message(Role.USER, listOf(ContentPart.Text(text)))

        public fun assistant(text: String): Message = Message(Role.ASSISTANT, listOf(ContentPart.Text(text)))
    }
}

/** An ordered conversation history. */
public data class Conversation(val id: String, val messages: List<Message> = emptyList()) {
    public fun append(message: Message): Conversation = copy(messages = messages + message)

    /** The last [count] messages, never starting with an assistant turn (the API expects a user turn first). */
    public fun recent(count: Int): List<Message> {
        require(count >= 0) { "count must not be negative" }
        val tail = messages.takeLast(count)
        return tail.dropWhile { it.role == Role.ASSISTANT }
    }
}
