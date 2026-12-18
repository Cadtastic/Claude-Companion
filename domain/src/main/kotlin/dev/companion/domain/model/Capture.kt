package dev.companion.domain.model

/** What Claude made of one part of a ramble (F9). */
public enum class CaptureKind {
    /** Something to do. */
    TASK,

    /** Something to remember. */
    NOTE,
}

/** One task or note pulled out of a voice capture. */
public data class CaptureItem(
    val kind: CaptureKind,
    /** Short, glanceable summary. */
    val title: String,
    /** Anything else worth keeping; may be empty. */
    val details: String = "",
    /** When it is due, in the speaker's own words ("Friday", "after lunch"); `null` when none was said. */
    val due: String? = null,
    val tags: List<String> = emptyList(),
) {
    init {
        require(title.isNotBlank()) { "capture item title must not be blank" }
        require(due == null || due.isNotBlank()) { "due must be null or non-blank" }
    }
}

/**
 * The result of one voice capture: what was said and the tasks and notes made
 * from it. [structured] is false when Claude could not organise the ramble and
 * the transcript was kept as a single note instead, so nothing is lost.
 */
public data class Capture(
    val id: String,
    val createdAtMillis: Long,
    val transcript: String,
    val items: List<CaptureItem>,
    val structured: Boolean = true,
) {
    init {
        require(id.isNotBlank()) { "capture id must not be blank" }
        require(items.isNotEmpty()) { "a capture needs at least one item" }
    }
}

/** Where captures can be sent (docs/configuration.md#voice-capture). */
public enum class SinkType {
    /** The encrypted list on the device, shown on the capture screen. */
    LOCAL,

    /** An HTTPS POST of JSON to a URL set on the device. */
    WEBHOOK,

    /** A pre-filled email in the device's mail app, sent by the user. */
    EMAIL,
}

/** How one sink handled a capture. */
public sealed interface SinkOutcome {
    public data object Delivered : SinkOutcome

    /** The sink is enabled in config but its destination has not been set on the device. */
    public data object NotConfigured : SinkOutcome

    public data class Failed(val detail: String) : SinkOutcome
}

public data class SinkReport(val sink: SinkType, val outcome: SinkOutcome)

/**
 * Voice capture configuration (docs/configuration.md#voice-capture). Contains no
 * destinations: webhook URLs, tokens and email addresses are personal and live
 * only on the device ([CaptureDestinations]).
 */
public data class CaptureSettings(
    /** Mode whose model, effort and token limit organise captures; `null` uses the default mode. */
    val modeId: String? = null,
    /** Extra guidance added to the built-in organising prompt, for example a language or tag list. */
    val instructions: String = "",
    /** Sinks each capture is sent to, in order. */
    val sinks: List<SinkType> = listOf(SinkType.LOCAL),
    /** Oldest captures are dropped from the local list beyond this many. */
    val localMaxCaptures: Int = DEFAULT_LOCAL_MAX_CAPTURES,
    /** Send the raw transcript with the items to the webhook and email sinks. */
    val includeTranscript: Boolean = false,
    /** Upper bound on the organising answer's length. */
    val maxTokens: Long = DEFAULT_MAX_TOKENS,
    /** Longest single ramble; longer than a walkie-talkie question, but a stuck PTT still stops. */
    val maxListenMs: Long = DEFAULT_MAX_LISTEN_MS,
) {
    init {
        require(sinks.isNotEmpty()) { "at least one capture sink is required" }
        require(sinks.toSet().size == sinks.size) { "capture sinks must not repeat" }
        require(localMaxCaptures in 1..MAX_LOCAL_CAPTURES) {
            "localMaxCaptures must be between 1 and $MAX_LOCAL_CAPTURES"
        }
        require(maxTokens > 0) { "capture maxTokens must be positive" }
        require(maxListenMs > 0) { "capture maxListenMs must be positive" }
    }

    public companion object {
        public const val DEFAULT_LOCAL_MAX_CAPTURES: Int = 200
        public const val MAX_LOCAL_CAPTURES: Int = 2_000
        public const val DEFAULT_MAX_TOKENS: Long = 4_096
        public const val DEFAULT_MAX_LISTEN_MS: Long = 180_000
    }
}

/**
 * Personal destinations for captures, entered on the device and stored
 * encrypted (docs/configuration.md#secrets). Never part of the repo config.
 */
public data class CaptureDestinations(
    /** HTTPS endpoint for the webhook sink; `null` when not set. */
    val webhookUrl: String? = null,
    /** Sent as `Authorization: Bearer <token>` when set. */
    val webhookToken: String? = null,
    /** Address the email sink pre-fills; `null` when not set. */
    val emailTo: String? = null,
) {
    init {
        require(webhookUrl == null || isHttpsUrl(webhookUrl)) { "webhookUrl must be an https URL" }
        require(webhookToken == null || webhookToken.isNotBlank()) { "webhookToken must be null or non-blank" }
        require(webhookToken == null || webhookToken.none { it == '\r' || it == '\n' }) {
            "webhookToken must be a single line"
        }
        require(emailTo == null || EMAIL.matches(emailTo)) { "emailTo must be one email address" }
    }

    public companion object {
        private val EMAIL = Regex("[^@\\s,;<>]+@[^@\\s,;<>]+\\.[^@\\s,;<>]+")

        /** True for `https://host...` with a non-empty host and no whitespace. */
        public fun isHttpsUrl(value: String): Boolean {
            if (!value.startsWith("https://") || value.any { it.isWhitespace() }) return false
            val host = value.removePrefix("https://").substringBefore('/').substringBefore('?').substringBefore('#')
            return host.isNotEmpty() && !host.contains('@')
        }

        /** True for something shaped like a single email address. */
        public fun isEmail(value: String): Boolean = EMAIL.matches(value)
    }
}

/** What the voice capture flow is doing, for the capture screen. */
public data class CaptureState(
    val phase: CapturePhase = CapturePhase.IDLE,
    /** Words heard so far, including the current partial guess. */
    val transcript: String = "",
    /** The last capture, once organised. */
    val capture: Capture? = null,
    val reports: List<SinkReport> = emptyList(),
    val error: CaptureError? = null,
)

public enum class CapturePhase {
    IDLE,

    /** PTT is held and speech is being captured. */
    LISTENING,

    /** Claude is turning the transcript into tasks and notes. */
    ORGANIZING,

    /** The capture is being sent to the configured sinks. */
    SENDING,

    /** Finished; [CaptureState.capture] and [CaptureState.reports] describe the result. */
    DONE,
}

/** Why a capture ended early, or a warning about how it finished. */
public sealed interface CaptureError {
    /** Capture ended without any recognised words. */
    public data object NothingHeard : CaptureError

    public data class Speech(val error: SpeechError) : CaptureError

    /**
     * Claude could not organise the ramble, so it was saved as one note with
     * the transcript. A warning, not a loss: the capture was still delivered.
     */
    public data class NotOrganized(val reason: OrganizeFailure) : CaptureError

    /** No sink accepted the capture, so it was kept in the local list instead. */
    public data object KeptOnDevice : CaptureError

    /** Nothing accepted the capture, not even the local list. The result on screen is the only copy. */
    public data object NotDelivered : CaptureError

    /**
     * No connection: the capture is queued and will be organised or sent once
     * back online (F7). A warning, not a loss.
     */
    public data object Queued : CaptureError
}

/** Why organising a transcript failed. */
public sealed interface OrganizeFailure {
    public data class Llm(val error: LlmError) : OrganizeFailure

    public data class Refused(val category: String?) : OrganizeFailure

    /** Claude answered, but not in the expected shape. */
    public data object Unreadable : OrganizeFailure
}
