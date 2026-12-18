package dev.companion.data.camerareport

import dev.companion.domain.model.CameraReportSettings
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.MapNoteDraft
import dev.companion.domain.model.MapNotesError
import dev.companion.domain.model.MapNotesResult
import dev.companion.domain.model.NearbyNote
import dev.companion.domain.model.PostedNote
import dev.companion.domain.port.MapNotes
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
import okhttp3.HttpUrl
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
 * OpenStreetMap notes over API 0.6 (F15, ADR-0021). Notes are created
 * anonymously: no account, token or personal detail is sent, only the
 * position and the text the person confirmed. The service still sees the
 * device's IP address, as any website does.
 *
 * - HTTPS only, and redirects are never followed, so a note is never re-sent
 *   somewhere else.
 * - Bodies are capped, so a wrong base URL cannot exhaust memory on the R1.
 * - Calls are cancellable.
 */
public class OsmNotesClient(
    private val settings: SettingsRepository,
    client: OkHttpClient = OkHttpClient(),
    private val maxBodyBytes: Long = DEFAULT_MAX_BODY_BYTES,
) : MapNotes {
    private val client: OkHttpClient =
        client
            .newBuilder()
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(false)
            // A POST resent on a reset connection could create the same public note twice.
            .retryOnConnectionFailure(false)
            .followSslRedirects(false)
            .build()

    override suspend fun openNotesNear(point: GeoPoint, radiusMeters: Int): MapNotesResult<List<NearbyNote>> {
        require(radiusMeters > 0) { "radiusMeters must be positive" }
        val config = config()
        val base = base(config) ?: return MapNotesResult.Failed(MapNotesError.INVALID_DATA)
        val dLat = radiusMeters / METERS_PER_DEGREE
        val dLon = radiusMeters / (METERS_PER_DEGREE * cos(Math.toRadians(point.latitude)).coerceAtLeast(MIN_COS))
        val bbox =
            listOf(
                (point.longitude - dLon).coerceAtLeast(-180.0),
                (point.latitude - dLat).coerceAtLeast(-90.0),
                (point.longitude + dLon).coerceAtMost(180.0),
                (point.latitude + dLat).coerceAtMost(90.0),
            ).joinToString(",") { it.coordinate() }
        val url =
            base
                .newBuilder()
                .addPathSegment("notes.json")
                .addQueryParameter("bbox", bbox)
                // 0 = open notes only.
                .addQueryParameter("closed", "0")
                .addQueryParameter("limit", NEARBY_LIMIT.toString())
                .build()
        return when (val result = execute(request(url).get().build())) {
            is MapNotesResult.Failed -> result
            is MapNotesResult.Ok ->
                parseNearby(result.value)
                    ?.filter { Geo.distanceMeters(point, it.point) <= radiusMeters }
                    ?.let { MapNotesResult.Ok(it) }
                    ?: MapNotesResult.Failed(MapNotesError.INVALID_DATA)
        }
    }

    override suspend fun create(note: MapNoteDraft): MapNotesResult<PostedNote> {
        val config = config()
        val base = base(config) ?: return MapNotesResult.Failed(MapNotesError.INVALID_DATA)
        val url = base.newBuilder().addPathSegment("notes.json").build()
        val form =
            FormBody
                .Builder()
                .add("lat", note.point.latitude.coordinate())
                .add("lon", note.point.longitude.coordinate())
                .add("text", note.text)
                .build()
        return when (val result = execute(request(url).post(form).build())) {
            is MapNotesResult.Failed -> result
            // A 2xx means the note exists, even if its number can't be read: never report that as a failure.
            is MapNotesResult.Ok -> {
                val id = parseId(result.value)
                MapNotesResult.Ok(PostedNote(id, id?.let { config.noteWebUrl.trimEnd('/') + "/" + it }))
            }
        }
    }

    private suspend fun config(): CameraReportSettings = settings.settings.first().cameraReport

    private fun base(config: CameraReportSettings): HttpUrl? = config.apiBaseUrl.toHttpUrlOrNull()?.takeIf {
        it.isHttps
    }

    private fun request(url: HttpUrl): Request.Builder = Request
        .Builder()
        .url(url)
        .header("Accept", "application/json")
        // Generic on purpose: nothing that identifies the person or their device.
        .header("User-Agent", USER_AGENT)

    private suspend fun execute(request: Request): MapNotesResult<String> {
        val call = client.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        continuation.resume(MapNotesResult.Failed(MapNotesError.NETWORK))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val outcome =
                            try {
                                response.use(::read)
                            } catch (_: IOException) {
                                MapNotesResult.Failed(MapNotesError.NETWORK)
                            }
                        continuation.resume(outcome)
                    }
                },
            )
        }
    }

    private fun read(response: Response): MapNotesResult<String> {
        failure(response.code)?.let { return MapNotesResult.Failed(it) }
        val source = response.body?.source() ?: return MapNotesResult.Failed(MapNotesError.INVALID_DATA)
        // request() returns true when at least this many bytes are available: the body is too big.
        if (source.request(maxBodyBytes + 1)) return MapNotesResult.Failed(MapNotesError.INVALID_DATA)
        return MapNotesResult.Ok(source.buffer.readUtf8())
    }

    public companion object {
        public const val DEFAULT_MAX_BODY_BYTES: Long = 1024 * 1024
        private const val TIMEOUT_SECONDS = 20L
        private const val CALL_TIMEOUT_SECONDS = 45L
        private const val NEARBY_LIMIT = 100
        private const val METERS_PER_DEGREE = 111_195.0
        private const val MIN_COS = 0.01
        private const val MAX_NEARBY_TEXT = 500
        private const val USER_AGENT = "claude-companion-launcher"
        private val json = Json { ignoreUnknownKeys = true }

        /** OpenStreetMap stores 7 decimal places (about 1 cm); a dot, whatever the device locale. */
        private fun Double.coordinate(): String = String.format(Locale.ROOT, "%.7f", this)

        internal fun failure(code: Int): MapNotesError? = when (code) {
            in 200..299 -> null
            // 403: blocked address, or an anonymous note inside a moderation zone.
            401, 403 -> MapNotesError.BLOCKED
            429, 509 -> MapNotesError.RATE_LIMITED
            400, 404, 405, 409, 410, 413, 422 -> MapNotesError.REJECTED
            // 3xx: a redirect is never followed; the base URL is wrong.
            in 300..399 -> MapNotesError.INVALID_DATA
            in 500..599 -> MapNotesError.UNAVAILABLE
            else -> MapNotesError.REJECTED
        }

        /** Reads a GeoJSON FeatureCollection of notes; null when it is not one. */
        internal fun parseNearby(body: String): List<NearbyNote>? {
            val root = parse(body) as? JsonObject ?: return null
            val features = root["features"] as? JsonArray ?: return null
            return features.mapNotNull { (it as? JsonObject)?.toNearbyNote() }
        }

        /** The new note's id from a GeoJSON Feature; null when missing. */
        internal fun parseId(body: String): Long? {
            val feature = parse(body) as? JsonObject ?: return null
            val properties = feature["properties"] as? JsonObject ?: return null
            return (properties["id"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 }
        }

        private fun JsonObject.toNearbyNote(): NearbyNote? {
            val properties = this["properties"] as? JsonObject ?: return null
            val id = (properties["id"] as? JsonPrimitive)?.longOrNull ?: return null
            val coordinates = (this["geometry"] as? JsonObject)?.get("coordinates") as? JsonArray ?: return null
            val lon = (coordinates.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return null
            val lat = (coordinates.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            val text =
                (properties["comments"] as? JsonArray)
                    ?.mapNotNull { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.content }
                    ?.joinToString(" ")
                    .orEmpty()
                    .take(MAX_NEARBY_TEXT)
            return NearbyNote(id, GeoPoint(lat, lon), text)
        }

        private fun parse(body: String): JsonElement? = try {
            json.parseToJsonElement(body)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
