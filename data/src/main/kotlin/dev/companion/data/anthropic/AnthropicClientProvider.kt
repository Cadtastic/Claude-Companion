package dev.companion.data.anthropic

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient

/** Builds (and reuses) SDK clients for a given key and optional base URL (proxy, ADR-0004). */
public fun interface AnthropicClientProvider {
    public fun client(apiKey: String, baseUrl: String?): AnthropicClient
}

/**
 * Default provider. Reuses one client per key/base URL pair and closes the
 * previous client when either changes (for example after the key is replaced).
 * The API key is always passed explicitly, so the SDK never falls back to
 * environment variables or profiles on the device.
 */
public class CachingAnthropicClientProvider : AnthropicClientProvider {
    private var cached: Pair<Pair<String, String?>, AnthropicClient>? = null

    @Synchronized
    override fun client(apiKey: String, baseUrl: String?): AnthropicClient {
        val cacheKey = apiKey to baseUrl
        cached?.let { (key, client) -> if (key == cacheKey) return client }
        cached?.second?.close()
        val client =
            AnthropicOkHttpClient
                .builder()
                .apiKey(apiKey)
                .apply { if (baseUrl != null) baseUrl(baseUrl) }
                .build()
        cached = cacheKey to client
        return client
    }
}
