package dev.companion.domain.model

/**
 * Work kept until the device is back online (F7, ADR-0018). Entries are
 * stored encrypted and removed once sent, dropped or expired.
 */
public data class OutboxEntry(
    val id: String,
    val createdAtMillis: Long,
    val payload: OutboxPayload,
    /** Sends that failed while online. */
    val attempts: Int = 0,
) {
    init {
        require(id.isNotBlank()) { "outbox entry id must not be blank" }
        require(attempts >= 0) { "attempts must not be negative" }
    }

    public val hasPhoto: Boolean
        get() = payload is OutboxPayload.Question && payload.message.content.any { it is ContentPart.Image }
}

public sealed interface OutboxPayload {
    /**
     * A question for Claude, asked in [conversationId] with [modeId] once
     * online. [origin] says which screen asked it, so the answer can be shown
     * with the right context.
     */
    public data class Question(
        val conversationId: String,
        val message: Message,
        val modeId: String?,
        val origin: QuestionOrigin,
    ) : OutboxPayload {
        init {
            require(message.role == Role.USER) { "a queued question must be a user message" }
        }
    }

    /**
     * A voice capture (F9) whose delivery or organising needs a connection.
     * [sinks] are the sinks still owed the capture. [reorganize] asks Claude
     * to organise the transcript again, because the first try had no
     * connection. [keptLocally] is true when the capture sits in the local
     * list, which is then updated in place.
     */
    public data class CaptureRetry(
        val capture: Capture,
        val sinks: List<SinkType>,
        val reorganize: Boolean,
        val keptLocally: Boolean,
    ) : OutboxPayload {
        init {
            require(sinks.isNotEmpty() || reorganize) { "a capture retry needs a sink or a reorganise" }
            require(SinkType.EMAIL !in sinks) { "email drafts need the user and are never retried" }
        }
    }
}

public enum class QuestionOrigin {
    TALK,
    LOOK,
}

/** What the queue did with an entry, for the screens that show it. */
public sealed interface OutboxEvent {
    public val entry: OutboxEntry

    /** A queued question was answered. The exchange is also saved in history like any other. */
    public data class Answered(override val entry: OutboxEntry, val question: String, val answer: String) :
        OutboxEvent

    /** A queued capture reached every sink still owed it. */
    public data class CaptureSent(override val entry: OutboxEntry, val capture: Capture) : OutboxEvent

    /** The entry was given up. */
    public data class Dropped(override val entry: OutboxEntry, val reason: DropReason) : OutboxEvent
}

public sealed interface DropReason {
    /** Older than `outbox.maxAgeHours`. */
    public data object Expired : DropReason

    /** Failed `outbox.maxAttempts` times. */
    public data class TooManyAttempts(val last: LlmError?) : DropReason

    /** Claude or a sink rejected it in a way no retry fixes. */
    public data class Rejected(val detail: String) : DropReason
}
