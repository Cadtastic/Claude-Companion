package dev.companion.data.calendar

import dev.companion.domain.model.CalendarAccount
import dev.companion.domain.model.CalendarError
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.util.concurrent.TimeUnit

/** Outcome of one calendar HTTP request. */
internal sealed interface HttpOutcome {
    data class Body(val text: String) : HttpOutcome

    data class Failed(val error: CalendarError) : HttpOutcome
}

/**
 * HTTPS-only fetching for calendar sources. Credentials go out as HTTP Basic
 * auth (what CalDAV servers and app passwords expect) and only over TLS.
 * Bodies are capped so a wrong URL cannot exhaust memory on the R1.
 */
public class CalendarHttp(
    client: OkHttpClient = OkHttpClient(),
    private val maxBodyBytes: Long = DEFAULT_MAX_BODY_BYTES,
) {
    private val client: OkHttpClient =
        client
            .newBuilder()
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            // Never follow a redirect from HTTPS down to HTTP. OkHttp drops credentials on cross-host redirects.
            .followSslRedirects(false)
            .build()

    // OkHttp turns a redirected REPORT into a body-less GET, so other methods never follow redirects.
    private val noRedirectClient: OkHttpClient = this.client.newBuilder().followRedirects(false).build()

    /** Sends [method] to the account's URL. Blocking; call it on an IO dispatcher. */
    internal fun send(
        account: CalendarAccount,
        method: String,
        body: RequestBody? = null,
        headers: Map<String, String> = emptyMap(),
    ): HttpOutcome {
        val url = secureUrl(account.url) ?: return HttpOutcome.Failed(CalendarError.INSECURE_URL)
        val builder = Request.Builder().url(url).method(method, body)
        headers.forEach { (name, value) -> builder.header(name, value) }
        val username = account.username
        if (!username.isNullOrEmpty()) {
            builder.header("Authorization", Credentials.basic(username, account.password.orEmpty(), Charsets.UTF_8))
        }
        return try {
            val caller = if (method == "GET") client else noRedirectClient
            caller.newCall(builder.build()).execute().use(::read)
        } catch (_: IOException) {
            HttpOutcome.Failed(CalendarError.NETWORK)
        } catch (_: IllegalArgumentException) {
            HttpOutcome.Failed(CalendarError.INSECURE_URL)
        }
    }

    private fun read(response: Response): HttpOutcome {
        when (response.code) {
            401, 403 -> return HttpOutcome.Failed(CalendarError.UNAUTHORIZED)
            404, 410 -> return HttpOutcome.Failed(CalendarError.NOT_FOUND)
            in 300..399 -> return HttpOutcome.Failed(CalendarError.REDIRECTED)
        }
        if (!response.isSuccessful) return HttpOutcome.Failed(CalendarError.NETWORK)
        val source = response.body?.source() ?: return HttpOutcome.Failed(CalendarError.INVALID_DATA)
        // request() returns true when at least this many bytes are available: the body is too big.
        if (source.request(maxBodyBytes + 1)) return HttpOutcome.Failed(CalendarError.INVALID_DATA)
        return HttpOutcome.Body(source.buffer.readUtf8())
    }

    public companion object {
        public const val DEFAULT_MAX_BODY_BYTES: Long = 5L * 1024 * 1024
        private const val TIMEOUT_SECONDS = 20L
        private const val CALL_TIMEOUT_SECONDS = 60L

        /**
         * Returns an `https://` URL, turning `webcal://` (the usual scheme of
         * calendar subscription links) into `https://`, or `null` for any
         * other scheme.
         */
        public fun secureUrl(url: String): String? {
            val trimmed = url.trim()
            val uri =
                try {
                    URI(trimmed)
                } catch (_: URISyntaxException) {
                    return null
                }
            if (uri.host.isNullOrEmpty()) return null
            return when (uri.scheme?.lowercase()) {
                "https" -> trimmed
                "webcal", "webcals" -> "https" + trimmed.substring(trimmed.indexOf(':'))
                else -> null
            }
        }
    }
}
