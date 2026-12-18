package dev.companion.data.panic

import dev.companion.domain.model.ContactKind
import dev.companion.domain.model.DeliveryOutcome
import dev.companion.domain.model.PanicContact
import dev.companion.domain.model.PanicEvent
import dev.companion.domain.model.PanicMessage
import dev.companion.domain.port.PanicSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.MalformedURLException
import java.net.URI
import java.net.URISyntaxException
import java.time.Instant
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.CoroutineContext

/** One HTTPS POST. Blocking implementations are fine: the sender calls it on an IO context. */
public fun interface PanicHttp {
    /** Returns the HTTP status code. @throws IOException on network failure. */
    @Throws(IOException::class)
    public fun post(url: String, headers: Map<String, String>, body: ByteArray): Int
}

/**
 * Sends panic messages over data (F17, ADR-0023): plain text with ntfy's
 * headers to an ntfy topic, or the JSON body in docs/panic.md to any HTTPS
 * webhook. There is no SMS or phone call: the R1 is data-only.
 *
 * Network failures, timeouts, 408, 425, 429 and 5xx are worth retrying;
 * any other non-2xx (a wrong topic or token) is reported as rejected so the
 * setup screen can say so.
 */
public class HttpPanicSender(
    private val http: PanicHttp = HttpsPanicHttp(),
    private val ioContext: CoroutineContext = Dispatchers.IO,
) : PanicSender {
    override suspend fun send(contact: PanicContact, message: PanicMessage): DeliveryOutcome {
        val headers = mutableMapOf<String, String>()
        contact.token?.let { headers["Authorization"] = "Bearer $it" }
        val body: ByteArray =
            when (contact.kind) {
                ContactKind.NTFY -> {
                    headers["Content-Type"] = "text/plain; charset=utf-8"
                    headers["Title"] = message.title
                    headers["Priority"] = ntfyPriority(message.event)
                    headers["Tags"] = ntfyTags(message.event)
                    message.mapUrl?.let { headers["Click"] = it }
                    message.text.toByteArray(Charsets.UTF_8)
                }
                ContactKind.JSON_WEBHOOK -> {
                    headers["Content-Type"] = "application/json; charset=utf-8"
                    encodeJson(message).toByteArray(Charsets.UTF_8)
                }
            }
        return withContext(ioContext) {
            try {
                outcomeOf(http.post(contact.url, headers, body))
            } catch (e: MalformedRequestException) {
                // Retrying can never fix a bad address or token: show it as refused so the user fixes the contact.
                DeliveryOutcome.Rejected(e.message ?: "Malformed request")
            } catch (e: IOException) {
                DeliveryOutcome.Retry(e.javaClass.simpleName)
            }
        }
    }

    public companion object {
        public const val PAYLOAD_VERSION: Int = 1

        private val json = Json {
            encodeDefaults = true
            explicitNulls = true
        }

        internal fun outcomeOf(status: Int): DeliveryOutcome = when {
            status in 200..299 -> DeliveryOutcome.Delivered
            status == 408 || status == 425 || status == 429 || status >= 500 -> DeliveryOutcome.Retry("HTTP $status")
            else -> DeliveryOutcome.Rejected("HTTP $status")
        }

        internal fun ntfyPriority(event: PanicEvent): String = when (event) {
            PanicEvent.ALERT, PanicEvent.DURESS -> "urgent"
            PanicEvent.UPDATE, PanicEvent.EXPIRED -> "high"
            PanicEvent.SAFE, PanicEvent.TEST -> "default"
        }

        // ntfy shows known tag names as emoji.
        internal fun ntfyTags(event: PanicEvent): String = when (event) {
            PanicEvent.ALERT, PanicEvent.DURESS -> "rotating_light,sos"
            PanicEvent.UPDATE -> "round_pushpin"
            PanicEvent.EXPIRED -> "warning"
            PanicEvent.SAFE -> "white_check_mark"
            PanicEvent.TEST -> "test_tube"
        }

        internal fun encodeJson(message: PanicMessage): String = json.encodeToString(
            PanicPayload.serializer(),
            PanicPayload(
                version = PAYLOAD_VERSION,
                alertId = message.alertId,
                event = message.event.name.lowercase(),
                sequence = message.sequence,
                sentAt = Instant.ofEpochMilli(message.sentAtMillis).toString(),
                title = message.title,
                text = message.text,
                location =
                message.location?.let {
                    PanicPayloadLocation(
                        latitude = it.point.latitude,
                        longitude = it.point.longitude,
                        accuracyMeters = it.accuracyMeters.toDouble(),
                        fixedAt = Instant.ofEpochMilli(it.timeMillis).toString(),
                    )
                },
                mapUrl = message.mapUrl,
                batteryPercent = message.batteryPercent,
            ),
        )
    }
}

@Serializable
internal data class PanicPayload(
    val source: String = "claude-companion",
    val type: String = "panic",
    val version: Int,
    val alertId: String,
    val event: String,
    val sequence: Int,
    val sentAt: String,
    val title: String,
    val text: String,
    val location: PanicPayloadLocation?,
    val mapUrl: String?,
    val batteryPercent: Int?,
    /** Always false: the device cannot call or text anyone. Receivers must not assume help is coming. */
    val emergencyServicesContacted: Boolean = false,
)

@Serializable
internal data class PanicPayloadLocation(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val fixedAt: String,
)

/** The URL or a header can never be sent as is. Not worth retrying. */
public class MalformedRequestException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * HTTPS only, with the platform's certificate checks. Redirects are not
 * followed, so a message (and token) is never re-sent somewhere else.
 */
public class HttpsPanicHttp(
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
) : PanicHttp {
    override fun post(url: String, headers: Map<String, String>, body: ByteArray): Int {
        if (!PanicContact.isHttpsUrl(url)) throw MalformedRequestException("Not a valid https URL")
        val target =
            try {
                URI(url).toURL()
            } catch (e: URISyntaxException) {
                throw MalformedRequestException("Not a valid https URL", e)
            } catch (e: MalformedURLException) {
                throw MalformedRequestException("Not a valid https URL", e)
            } catch (e: IllegalArgumentException) {
                throw MalformedRequestException("Not a valid https URL", e)
            }
        val connection = target.openConnection() as? HttpsURLConnection ?: throw MalformedRequestException("Not HTTPS")
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.doOutput = true
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            return connection.responseCode
        } catch (e: IllegalArgumentException) {
            // A header value the platform refuses: never fixed by retrying.
            throw MalformedRequestException("Invalid header", e)
        } finally {
            connection.disconnect()
        }
    }

    public companion object {
        public const val DEFAULT_CONNECT_TIMEOUT_MS: Int = 10_000
        public const val DEFAULT_READ_TIMEOUT_MS: Int = 15_000
    }
}
