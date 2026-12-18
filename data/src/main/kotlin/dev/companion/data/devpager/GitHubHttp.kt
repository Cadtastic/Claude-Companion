package dev.companion.data.devpager

import dev.companion.domain.model.CodeHostError
import dev.companion.domain.model.CodeHostToken
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.BufferedSource
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** Outcome of one GitHub request. */
internal sealed interface GhOutcome<out T> {
    data class Ok<T>(val value: T) : GhOutcome<T>

    data class Failed(val error: CodeHostError) : GhOutcome<Nothing>
}

/**
 * HTTPS-only access to the GitHub REST API with a bearer token.
 *
 * - Redirects are followed only on HTTPS. OkHttp removes the `Authorization`
 *   header when a redirect leaves the API host, which is what job log
 *   downloads do (they redirect to a short-lived storage URL).
 * - JSON bodies are capped, so a wrong base URL cannot exhaust memory on the R1.
 * - Responses are revalidated with their ETag; GitHub does not count a
 *   `304 Not Modified` against the rate limit, so polling stays cheap. The
 *   cache is bounded by size, and large bodies are not cached.
 * - Calls are cancellable: cancelling the coroutine cancels the HTTP call.
 */
public class GitHubHttp(
    client: OkHttpClient = OkHttpClient(),
    private val maxBodyBytes: Long = DEFAULT_MAX_BODY_BYTES,
) {
    private val client: OkHttpClient =
        client
            .newBuilder()
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            // Never follow a redirect from HTTPS down to HTTP.
            .followSslRedirects(false)
            .build()

    private val cache = EtagCache(CACHE_MAX_CHARS, CACHE_MAX_ENTRY_CHARS)

    /** GETs JSON text from [url]. */
    internal suspend fun getJson(url: HttpUrl, token: CodeHostToken, apiVersion: String): GhOutcome<String> {
        if (!url.isHttps) return GhOutcome.Failed(CodeHostError.INVALID_DATA)
        val tokenId = fingerprint(token)
        val cached = cache.get(url.toString(), tokenId)
        val builder = request(url, token, apiVersion).header("Accept", JSON)
        cached?.let { builder.header("If-None-Match", it.etag) }
        return execute(builder.build()) { response ->
            if (response.code == NOT_MODIFIED && cached != null) return@execute GhOutcome.Ok(cached.body)
            failure(response)?.let { return@execute it }
            val source = response.body?.source() ?: return@execute GhOutcome.Failed(CodeHostError.INVALID_DATA)
            // request() returns true when at least this many bytes are available: the body is too big.
            if (source.request(maxBodyBytes + 1)) return@execute GhOutcome.Failed(CodeHostError.INVALID_DATA)
            val body = source.buffer.readUtf8()
            response.header("ETag")?.let { cache.put(url.toString(), tokenId, it, body) }
            GhOutcome.Ok(body)
        }
    }

    /** GETs [url] and hands the streamed body to [read], on OkHttp's thread. Used for job logs, which can be large. */
    internal suspend fun <T> stream(
        url: HttpUrl,
        token: CodeHostToken,
        apiVersion: String,
        read: (BufferedSource) -> T,
    ): GhOutcome<T> {
        if (!url.isHttps) return GhOutcome.Failed(CodeHostError.INVALID_DATA)
        return execute(request(url, token, apiVersion).build()) { response ->
            failure(response)?.let { return@execute it }
            val source = response.body?.source() ?: return@execute GhOutcome.Failed(CodeHostError.INVALID_DATA)
            GhOutcome.Ok(read(source))
        }
    }

    private fun request(url: HttpUrl, token: CodeHostToken, apiVersion: String): Request.Builder = Request
        .Builder()
        .url(url)
        .header("Authorization", "Bearer ${token.value}")
        .header("X-GitHub-Api-Version", apiVersion)
        .header("User-Agent", USER_AGENT)

    private suspend fun <T> execute(request: Request, handle: (Response) -> GhOutcome<T>): GhOutcome<T> {
        val call = client.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            // Cancelling closes the socket, which also ends a body read in progress.
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        continuation.resume(GhOutcome.Failed(CodeHostError.NETWORK))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val outcome =
                            try {
                                response.use(handle)
                            } catch (_: IOException) {
                                GhOutcome.Failed(CodeHostError.NETWORK)
                            } catch (_: IllegalArgumentException) {
                                GhOutcome.Failed(CodeHostError.INVALID_DATA)
                            }
                        continuation.resume(outcome)
                    }
                },
            )
        }
    }

    private fun failure(response: Response): GhOutcome.Failed? {
        val error =
            when (response.code) {
                in 200..299 -> return null
                401 -> CodeHostError.UNAUTHORIZED
                403 ->
                    if (response.header("x-ratelimit-remaining") == "0" || response.header("retry-after") != null) {
                        CodeHostError.RATE_LIMITED
                    } else {
                        CodeHostError.FORBIDDEN
                    }
                429 -> CodeHostError.RATE_LIMITED
                // For example an unsupported X-GitHub-Api-Version: a configuration problem, not the network.
                400 -> CodeHostError.INVALID_DATA
                404, 410, 422 -> CodeHostError.NOT_FOUND
                // An unfollowed redirect (HTTPS to HTTP) or anything else unexpected.
                in 300..399 -> CodeHostError.INVALID_DATA
                else -> CodeHostError.NETWORK
            }
        return GhOutcome.Failed(error)
    }

    /** Keeps cached bodies apart per token without holding the token itself. */
    private fun fingerprint(token: CodeHostToken): String = MessageDigest
        .getInstance("SHA-256")
        .digest(token.value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    /** Least recently used entries go first once the bodies together exceed [maxChars]. */
    private class EtagCache(private val maxChars: Long, private val maxEntryChars: Int) {
        data class Entry(val tokenId: String, val etag: String, val body: String)

        private val entries = LinkedHashMap<String, Entry>(INITIAL_CAPACITY, LOAD_FACTOR, true)
        private var chars = 0L

        @Synchronized
        fun get(url: String, tokenId: String): Entry? = entries[url]?.takeIf { it.tokenId == tokenId }

        @Synchronized
        fun put(url: String, tokenId: String, etag: String, body: String) {
            entries.remove(url)?.let { chars -= it.body.length }
            if (body.length > maxEntryChars) return
            entries[url] = Entry(tokenId, etag, body)
            chars += body.length
            val oldest = entries.entries.iterator()
            while (chars > maxChars && oldest.hasNext()) {
                chars -= oldest.next().value.body.length
                oldest.remove()
            }
        }
    }

    public companion object {
        public const val DEFAULT_MAX_BODY_BYTES: Long = 2L * 1024 * 1024
        private const val TIMEOUT_SECONDS = 20L
        private const val CALL_TIMEOUT_SECONDS = 90L
        private const val CACHE_MAX_CHARS = 4L * 1024 * 1024
        private const val CACHE_MAX_ENTRY_CHARS = 256 * 1024
        private const val INITIAL_CAPACITY = 64
        private const val LOAD_FACTOR = 0.75f
        private const val NOT_MODIFIED = 304
        private const val JSON = "application/vnd.github+json"
        private const val USER_AGENT = "claude-companion-launcher"
    }
}
