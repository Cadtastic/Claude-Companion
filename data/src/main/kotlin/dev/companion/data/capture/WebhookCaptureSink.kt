package dev.companion.data.capture

import dev.companion.domain.model.Capture
import dev.companion.domain.model.CaptureDestinations
import dev.companion.domain.model.SinkOutcome
import dev.companion.domain.model.SinkType
import dev.companion.domain.port.CaptureDestinationStore
import dev.companion.domain.port.CaptureSink
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.URI
import java.time.Instant
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.CoroutineContext

/** Sends one JSON body to a URL. Blocking implementations are fine: the sink calls it on an IO context. */
public fun interface JsonPoster {
    /** Returns the HTTP status code. @throws IOException on network failure. */
    @Throws(IOException::class)
    public fun post(url: String, body: String, bearerToken: String?): Int
}

/**
 * POSTs a capture as JSON to the webhook set on the device (F9,
 * docs/configuration.md#voice-capture). The body is documented there and kept
 * stable with a `version` field. The transcript is left out unless
 * `webhookIncludeTranscript` is on.
 */
public class WebhookCaptureSink(
    private val destinations: CaptureDestinationStore,
    private val settings: SettingsRepository,
    private val poster: JsonPoster = HttpsJsonPoster(),
    private val ioContext: CoroutineContext = Dispatchers.IO,
) : CaptureSink {
    override val type: SinkType = SinkType.WEBHOOK

    override suspend fun deliver(capture: Capture): SinkOutcome {
        val target: CaptureDestinations = destinations.destinations.first()
        val url = target.webhookUrl ?: return SinkOutcome.NotConfigured
        val includeTranscript = settings.settings.first().capture.webhookIncludeTranscript
        val body = encode(capture, includeTranscript)
        return withContext(ioContext) {
            try {
                val status = poster.post(url, body, target.webhookToken)
                if (status in 200..299) SinkOutcome.Delivered else SinkOutcome.Failed("HTTP $status")
            } catch (e: IOException) {
                SinkOutcome.Failed(e.javaClass.simpleName)
            }
        }
    }

    public companion object {
        public const val PAYLOAD_VERSION: Int = 1

        private val json = Json {
            encodeDefaults = true
            explicitNulls = true
        }

        internal fun encode(capture: Capture, includeTranscript: Boolean): String = json.encodeToString(
            WebhookPayload.serializer(),
            WebhookPayload(
                version = PAYLOAD_VERSION,
                id = capture.id,
                createdAt = Instant.ofEpochMilli(capture.createdAtMillis).toString(),
                structured = capture.structured,
                transcript = if (includeTranscript) capture.transcript else null,
                items =
                capture.items.map {
                    WebhookItem(it.kind.name.lowercase(), it.title, it.details, it.due, it.tags)
                },
            ),
        )
    }
}

@Serializable
internal data class WebhookPayload(
    val source: String = "claude-companion",
    val version: Int,
    val id: String,
    val createdAt: String,
    val structured: Boolean,
    val transcript: String?,
    val items: List<WebhookItem>,
)

@Serializable
internal data class WebhookItem(
    val kind: String,
    val title: String,
    val details: String,
    val due: String?,
    val tags: List<String>,
)

/**
 * HTTPS only, with the platform's certificate checks. Redirects are not
 * followed, so a body (and token) is never re-sent somewhere else.
 */
public class HttpsJsonPoster(
    private val connectTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
) : JsonPoster {
    override fun post(url: String, body: String, bearerToken: String?): Int {
        if (!CaptureDestinations.isHttpsUrl(url)) throw IOException("Refusing to post to a non-HTTPS URL")
        val connection = URI(url).toURL().openConnection() as? HttpsURLConnection ?: throw IOException("Not HTTPS")
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            bearerToken?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            val bytes = body.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            return connection.responseCode
        } finally {
            connection.disconnect()
        }
    }

    public companion object {
        public const val DEFAULT_TIMEOUT_MS: Int = 15_000
    }
}
