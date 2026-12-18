package dev.companion.data.speech

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import javax.net.ssl.HttpsURLConnection

/** An open download: the body and its size in bytes, if the server sent one. */
public class Download(public val body: InputStream, public val contentLength: Long?) : Closeable {
    override fun close(): Unit = body.close()
}

/** Opens a model archive for reading. Blocking; call it on an IO dispatcher. */
public fun interface ModelDownloader {
    @Throws(IOException::class)
    public fun open(url: String): Download
}

/**
 * Downloads over HTTPS only, with the platform's certificate checks. Redirects
 * are followed only to other HTTPS URLs (the JDK and Android never follow a
 * redirect that changes protocol).
 */
public class HttpsModelDownloader(
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
) : ModelDownloader {
    override fun open(url: String): Download {
        if (!url.startsWith("https://")) throw IOException("Refusing to download a model over a non-HTTPS URL")
        val connection =
            URI(url).toURL().openConnection() as? HttpsURLConnection ?: throw IOException("Not an HTTPS URL")
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        connection.instanceFollowRedirects = true
        val code = connection.responseCode
        if (code != HttpURLConnection.HTTP_OK) {
            connection.disconnect()
            throw IOException("Model download failed with HTTP $code")
        }
        return Download(connection.inputStream, connection.contentLengthLong.takeIf { it > 0 })
    }

    public companion object {
        public const val DEFAULT_CONNECT_TIMEOUT_MS: Int = 15_000
        public const val DEFAULT_READ_TIMEOUT_MS: Int = 30_000
    }
}
