package dev.companion.domain.model

import java.net.URI
import java.net.URISyntaxException

/**
 * Panic and duress button policy (F17, ADR-0023), from `config/panic.json`
 * (docs/configuration.md#panic-button). Contacts, PINs and the message are
 * never configuration: they are entered and sealed on the device.
 */
public data class PanicSettings(
    /** Master switch for the hardware trigger. Setup and test alerts still work when off. */
    val enabled: Boolean = true,
    /** PTT presses that start the countdown. Fewer than 4 makes accidental alerts too likely. */
    val triggerPresses: Int = 5,
    /** The presses must all fall inside this window. */
    val triggerWindowMs: Long = 3_000,
    /** Seconds to cancel before anything is sent. */
    val countdownSeconds: Int = 5,
    /** No vibration, and the screen goes back to where it was once the alert is sent. */
    val discreet: Boolean = false,
    /** How often a location update follows the first alert. */
    val updateIntervalSeconds: Int = 120,
    /** Updates stop after this long, even if nobody marked the alert safe. */
    val maxDurationMinutes: Int = 60,
    /** How long one update waits for a location fix before sending without one. */
    val fixTimeoutMs: Long = 20_000,
    /** First retry delay for a contact that could not be reached; doubles up to [maxRetryDelayMs]. */
    val retryDelayMs: Long = 5_000,
    val maxRetryDelayMs: Long = 60_000,
    /** Map link sent with a location; `{lat}` and `{lon}` are replaced. Empty sends no link. */
    val mapUrlTemplate: String = DEFAULT_MAP_URL_TEMPLATE,
    /** Adds the battery level to each message. */
    val includeBattery: Boolean = true,
    val maxContacts: Int = 5,
) {
    init {
        require(triggerPresses in MIN_TRIGGER_PRESSES..MAX_TRIGGER_PRESSES) {
            "panic triggerPresses must be between $MIN_TRIGGER_PRESSES and $MAX_TRIGGER_PRESSES"
        }
        require(triggerWindowMs in 500..10_000) { "panic triggerWindowMs must be between 500 and 10000" }
        require(countdownSeconds in 0..60) { "panic countdownSeconds must be between 0 and 60" }
        require(updateIntervalSeconds in 30..3_600) { "panic updateIntervalSeconds must be between 30 and 3600" }
        require(maxDurationMinutes in 1..1_440) { "panic maxDurationMinutes must be between 1 and 1440" }
        require(fixTimeoutMs in 1_000..120_000) { "panic fixTimeoutMs must be between 1000 and 120000" }
        require(retryDelayMs in 1_000..maxRetryDelayMs) {
            "panic retryDelayMs must be at least 1000 and at most maxRetryDelayMs"
        }
        require(maxRetryDelayMs <= 600_000) { "panic maxRetryDelayMs must be at most 600000" }
        require(mapUrlTemplate.isEmpty() || mapUrlTemplate.startsWith("https://")) {
            "panic mapUrlTemplate must be empty or an https URL"
        }
        require(maxContacts in 1..20) { "panic maxContacts must be between 1 and 20" }
    }

    public companion object {
        public const val MIN_TRIGGER_PRESSES: Int = 4
        public const val MAX_TRIGGER_PRESSES: Int = 10
        public const val DEFAULT_MAP_URL_TEMPLATE: String =
            "https://www.openstreetmap.org/?mlat={lat}&mlon={lon}#map=17/{lat}/{lon}"
    }
}

/** How a contact receives alerts. */
public enum class ContactKind {
    /** An ntfy topic URL (ntfy.sh or self-hosted): plain text with title, priority and tags headers. */
    NTFY,

    /** Any HTTPS endpoint that accepts the JSON body in docs/panic.md (Home Assistant, n8n, your own server). */
    JSON_WEBHOOK,
}

/** Someone, or something, that receives alerts. Lives only on the device, sealed (ADR-0023). */
public data class PanicContact(
    val id: String,
    /** A label for the setup screen, such as "Sam's phone". Never sent. */
    val label: String,
    val kind: ContactKind,
    val url: String,
    /** Optional bearer token (ntfy access token, webhook secret). */
    val token: String? = null,
) {
    init {
        require(id.isNotBlank()) { "contact id must not be blank" }
        require(label.isNotBlank()) { "contact label must not be blank" }
        require(isHttpsUrl(url)) { "contact url must be an https URL" }
        require(token == null || isValidToken(token)) { "contact token must be printable ASCII on one line" }
    }

    /** Hides the URL and token: an ntfy topic URL is itself the secret. */
    override fun toString(): String = "PanicContact(id=$id, kind=$kind)"

    public companion object {
        /** A well-formed `https://` URL with a host and no user info, so it can be sent as is. */
        public fun isHttpsUrl(url: String): Boolean {
            if (!url.startsWith("https://")) return false
            val uri =
                try {
                    URI(url)
                } catch (_: URISyntaxException) {
                    return false
                }
            return uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null
        }

        /** HTTP header values must be printable ASCII. */
        public fun isValidToken(token: String): Boolean = token.isNotBlank() && token.all { it.code in 0x21..0x7E }
    }
}

/** A one-way hash of a PIN, with its salt; made and checked by [dev.companion.domain.port.PinHasher]. */
public class PinHash(public val salt: ByteArray, public val hash: ByteArray, public val iterations: Int) {
    override fun equals(other: Any?): Boolean = other is PinHash &&
        salt.contentEquals(other.salt) &&
        hash.contentEquals(other.hash) &&
        iterations == other.iterations

    override fun hashCode(): Int = 31 * (31 * salt.contentHashCode() + hash.contentHashCode()) + iterations

    override fun toString(): String = "PinHash(redacted)"
}

/**
 * Everything the user sets on the device. Contacts, PINs and the message are
 * personal, so they live only in the sealed panic store, never in config.
 */
public data class PanicSetup(
    val contacts: List<PanicContact> = emptyList(),
    /** Your own words for the first alert, such as your name and what to do. Empty uses a built-in text. */
    val message: String = "",
    /** Ends an alert ("I'm safe"). Optional; without it a confirmation is enough. */
    val safePin: PinHash? = null,
    /**
     * Looks exactly like the safe PIN on the device, but tells contacts you
     * are being forced to cancel, and keeps sending location in secret.
     * Needs a [safePin].
     */
    val duressPin: PinHash? = null,
    /** On a duress PIN, also erase the launcher's own data (history, captures, places, keys). Off by default. */
    val wipeOnDuress: Boolean = false,
) {
    init {
        require(duressPin == null || safePin != null) { "a duress PIN needs a safe PIN" }
        require(!wipeOnDuress || duressPin != null) { "wipe on duress needs a duress PIN" }
        require(message.length <= MAX_MESSAGE_CHARS) { "message is longer than $MAX_MESSAGE_CHARS characters" }
    }

    val isReady: Boolean get() = contacts.isNotEmpty()

    public companion object {
        public const val MAX_MESSAGE_CHARS: Int = 500
        public const val MIN_PIN_DIGITS: Int = 4
        public const val MAX_PIN_DIGITS: Int = 8

        public fun isValidPin(pin: String): Boolean =
            pin.length in MIN_PIN_DIGITS..MAX_PIN_DIGITS && pin.all { it in '0'..'9' }
    }
}

/** What a message tells contacts. */
public enum class PanicEvent {
    /** The first message of an alert. */
    ALERT,

    /** A later location update. */
    UPDATE,

    /** The user ended the alert with the safe PIN (or a confirmation). */
    SAFE,

    /** Someone made the user cancel: the duress PIN was entered. Updates continue in secret. */
    DURESS,

    /** Updates stopped after the configured maximum duration. */
    EXPIRED,

    /** A setup test; nobody needs to act. */
    TEST,
}

/** One message to every contact. */
public data class PanicMessage(
    val alertId: String,
    val event: PanicEvent,
    /** 1 for the first message of an alert, then 2, 3… Lets receivers spot gaps and order. */
    val sequence: Int,
    val sentAtMillis: Long,
    val title: String,
    val text: String,
    val location: LocationFix? = null,
    val mapUrl: String? = null,
    val batteryPercent: Int? = null,
) {
    override fun toString(): String = "PanicMessage(alertId=$alertId, event=$event, sequence=$sequence)"
}

/** The alert in progress, persisted (sealed) so it survives the launcher restarting. */
public data class ActiveAlert(
    val id: String,
    val startedAtMillis: Long,
    /** The last sequence number used. */
    val sequence: Int = 0,
    /** A duress PIN was entered: the device shows no alert, but updates continue. */
    val duress: Boolean = false,
    val lastUpdateAtMillis: Long = startedAtMillis,
    /** At least one contact received the first alert. */
    val alertDelivered: Boolean = false,
    /** At least one contact received the duress message. If not, a restart sends it again. */
    val duressDelivered: Boolean = false,
    /** The alert ended; this closing message (safe or expired) is still owed. A restart sends it. */
    val pendingFinal: PanicEvent? = null,
)

/** The result of sending one message to one contact. */
public sealed interface DeliveryOutcome {
    public data object Delivered : DeliveryOutcome

    /** Worth trying again: no network, a timeout, a 5xx or 429. */
    public data class Retry(val reason: String) : DeliveryOutcome

    /** Never worth retrying as is: a 4xx such as a wrong topic or token. */
    public data class Rejected(val reason: String) : DeliveryOutcome
}

/** Per-contact progress of the latest message, for the panic screen. */
public data class ContactDelivery(val contactId: String, val label: String, val status: Status) {
    public enum class Status { SENDING, DELIVERED, RETRYING, REJECTED }
}

/** What the panic screen shows. */
public sealed interface PanicState {
    /** No contacts yet: the trigger does nothing but say so. */
    public data object NotSetUp : PanicState

    public data object Idle : PanicState

    /** The trigger fired; nothing is sent until [secondsLeft] reaches zero. */
    public data class CountingDown(val secondsLeft: Int, val discreet: Boolean) : PanicState

    /** Alerts are going out. [deliveries] tracks the latest message. */
    public data class Active(
        val alert: ActiveAlert,
        val deliveries: List<ContactDelivery>,
        val discreet: Boolean,
        val hasSafePin: Boolean,
        val located: Boolean,
    ) : PanicState
}

/** The answer to an "I'm safe" attempt. Deliberately the same for the safe and the duress PIN. */
public enum class EndResult {
    /** The alert ended, as far as anyone looking at the screen can tell. */
    ENDED,

    /** The PIN matched neither. The alert continues. */
    WRONG_PIN,

    /** No alert was running. */
    NOTHING_TO_END,
}
