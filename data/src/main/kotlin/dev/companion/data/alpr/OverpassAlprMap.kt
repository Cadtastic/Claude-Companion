package dev.companion.data.alpr

import dev.companion.domain.model.AlprCamera
import dev.companion.domain.model.AlprMapError
import dev.companion.domain.model.AlprMapResult
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.port.AlprMap
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.reminders.Geo
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.cos

/**
 * Plate readers from OpenStreetMap through an Overpass API server (F13,
 * ADR-0027). The query asks for `man_made=surveillance` +
 * `surveillance:type=ALPR` in a bounding box around a grid point; no
 * account, token or personal detail is sent.
 *
 * - HTTPS only; redirects are never followed.
 * - Bodies are capped, so a wrong URL or a huge answer cannot exhaust memory.
 * - Calls are cancellable.
 * - Everything in the answer is treated as untrusted: elements with bad
 *   coordinates are dropped and text tags are length-limited.
 */
public class OverpassAlprMap(
    private val settings: SettingsRepository,
    client: OkHttpClient = OkHttpClient(),
    private val maxBodyBytes: Long = DEFAULT_MAX_BODY_BYTES,
) : AlprMap {
    private val client: OkHttpClient =
        client
            .newBuilder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

    override suspend fun camerasNear(center: GeoPoint, radiusMeters: Int): AlprMapResult {
        require(radiusMeters > 0) { "radiusMeters must be positive" }
        val config = settings.settings.first().alpr
        val url = config.overpassUrl.toHttpUrlOrNull()?.takeIf { it.isHttps }
            ?: return AlprMapResult.Failed(AlprMapError.INVALID_DATA)
        val request =
            Request
                .Builder()
                .url(url)
                .header("Accept", "application/json")
                // Generic on purpose: nothing that identifies the person or their device.
                .header("User-Agent", USER_AGENT)
                .post(FormBody.Builder().add("data", query(center, radiusMeters)).build())
                .build()
        return when (val body = execute(request)) {
            is Body.Failed -> AlprMapResult.Failed(body.error)
            is Body.Ok ->
                if (isRuntimeError(body.text)) {
                    // Overpass answers a timeout or memory limit mid-query with 200 and a partial list: never cache that.
                    AlprMapResult.Failed(AlprMapError.BUSY)
                } else {
                    parse(body.text)
                        ?.filter { Geo.distanceMeters(center, it.point) <= radiusMeters }
                        ?.let { AlprMapResult.Ok(it) }
                        ?: AlprMapResult.Failed(AlprMapError.INVALID_DATA)
                }
        }
    }

    private sealed interface Body {
        data class Ok(val text: String) : Body

        data class Failed(val error: AlprMapError) : Body
    }

    private suspend fun execute(request: Request): Body {
        val call = client.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        continuation.resume(Body.Failed(AlprMapError.NETWORK))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val outcome =
                            try {
                                response.use(::read)
                            } catch (_: IOException) {
                                Body.Failed(AlprMapError.NETWORK)
                            }
                        continuation.resume(outcome)
                    }
                },
            )
        }
    }

    private fun read(response: Response): Body {
        failure(response.code)?.let { return Body.Failed(it) }
        val source = response.body?.source() ?: return Body.Failed(AlprMapError.INVALID_DATA)
        // request() returns true when at least this many bytes are available: the body is too big.
        if (source.request(maxBodyBytes + 1)) return Body.Failed(AlprMapError.INVALID_DATA)
        return Body.Ok(source.buffer.readUtf8())
    }

    public companion object {
        public const val DEFAULT_MAX_BODY_BYTES: Long = 8L * 1024 * 1024
        private const val CONNECT_TIMEOUT_SECONDS = 20L
        private const val READ_TIMEOUT_SECONDS = 60L
        private const val CALL_TIMEOUT_SECONDS = 90L
        private const val SERVER_TIMEOUT_SECONDS = 60
        private const val METERS_PER_DEGREE = 111_195.0
        private const val MIN_COS = 0.01
        private const val MAX_TEXT = 80
        private const val USER_AGENT = "claude-companion-launcher"
        private val json = Json { ignoreUnknownKeys = true }

        /** Overpass QL for every ALPR element in the box around [center]; ways and relations report their centre. */
        internal fun query(center: GeoPoint, radiusMeters: Int): String {
            val dLat = radiusMeters / METERS_PER_DEGREE
            val dLon = radiusMeters / (METERS_PER_DEGREE * cos(Math.toRadians(center.latitude)).coerceAtLeast(MIN_COS))
            val south = (center.latitude - dLat).coerceAtLeast(-90.0)
            val north = (center.latitude + dLat).coerceAtMost(90.0)
            val west = (center.longitude - dLon).coerceAtLeast(-180.0)
            val east = (center.longitude + dLon).coerceAtMost(180.0)
            val box = listOf(south, west, north, east).joinToString(",") { String.format(Locale.ROOT, "%.5f", it) }
            return "[out:json][timeout:$SERVER_TIMEOUT_SECONDS];" +
                "nwr[\"man_made\"=\"surveillance\"][\"surveillance:type\"=\"ALPR\"]($box);" +
                "out center tags;"
        }

        internal fun failure(code: Int): AlprMapError? = when (code) {
            in 200..299 -> null
            // Overpass answers 429 when the slot limit is reached and 504 when it is overloaded.
            429, 503, 504 -> AlprMapError.BUSY
            // 3xx: a redirect is never followed; the URL is wrong.
            in 300..399 -> AlprMapError.INVALID_DATA
            in 500..599 -> AlprMapError.BUSY
            else -> AlprMapError.REJECTED
        }

        /** True when Overpass reports a runtime error (timeout, out of memory) in its `remark`. */
        internal fun isRuntimeError(body: String): Boolean {
            val remark = ((parseJson(body) as? JsonObject)?.get("remark") as? JsonPrimitive)?.content ?: return false
            return remark.contains("runtime error", ignoreCase = true)
        }

        /** Reads an Overpass JSON answer; null when it is not one. Elements that make no sense are skipped. */
        internal fun parse(body: String): List<AlprCamera>? {
            val root = parseJson(body) as? JsonObject ?: return null
            val elements = root["elements"] as? JsonArray ?: return null
            return elements.mapNotNull { (it as? JsonObject)?.toCamera() }.distinctBy { it.id }
        }

        private fun JsonObject.toCamera(): AlprCamera? {
            val type = (this["type"] as? JsonPrimitive)?.content?.takeIf { it in TYPES } ?: return null
            val id = (this["id"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 } ?: return null
            val position = if (type == "node") this else this["center"] as? JsonObject ?: return null
            val lat = (position["lat"] as? JsonPrimitive)?.doubleOrNull ?: return null
            val lon = (position["lon"] as? JsonPrimitive)?.doubleOrNull ?: return null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            val tags = this["tags"] as? JsonObject
            fun tag(key: String): String? =
                (tags?.get(key) as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_TEXT)
            // Some mappers use camera:direction; the wiki prefers direction.
            val facing = OsmDirection.parse(tag("direction") ?: tag("camera:direction"))
            // One odd element must never fail the whole area.
            return runCatching {
                AlprCamera(
                    id = "$type/$id",
                    point = GeoPoint(lat, lon),
                    facing = facing,
                    manufacturer = tag("manufacturer") ?: tag("brand"),
                    operator = tag("operator"),
                )
            }.getOrNull()
        }

        private val TYPES = setOf("node", "way", "relation")

        private fun parseJson(body: String): JsonElement? = try {
            json.parseToJsonElement(body)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
