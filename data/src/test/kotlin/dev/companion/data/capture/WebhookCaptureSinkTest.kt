package dev.companion.data.capture

import dev.companion.domain.fake.FakeCaptureDestinationStore
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.Capture
import dev.companion.domain.model.CaptureDestinations
import dev.companion.domain.model.CaptureItem
import dev.companion.domain.model.CaptureKind
import dev.companion.domain.model.CaptureSettings
import dev.companion.domain.model.SinkOutcome
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WebhookCaptureSinkTest {
    private val capture =
        Capture(
            id = "c1",
            createdAtMillis = 0,
            transcript = "buy milk friday",
            items = listOf(CaptureItem(CaptureKind.TASK, "Buy milk", due = "Friday", tags = listOf("shopping"))),
        )

    private class RecordingPoster(var status: Int = 204, var failure: IOException? = null) : JsonPoster {
        val calls = mutableListOf<Triple<String, String, String?>>()

        override fun post(url: String, body: String, bearerToken: String?): Int {
            calls += Triple(url, body, bearerToken)
            failure?.let { throw it }
            return status
        }
    }

    private val destinations =
        FakeCaptureDestinationStore(CaptureDestinations(webhookUrl = "https://hooks.example/abc", webhookToken = "t0k"))
    private val settings = FakeSettingsRepository()

    private fun sink(poster: JsonPoster) = WebhookCaptureSink(destinations, settings, poster, EmptyCoroutineContext)

    @Test
    fun `posts the documented JSON with the bearer token`() = runTest {
        val poster = RecordingPoster()

        assertEquals(SinkOutcome.Delivered, sink(poster).deliver(capture))

        val (url, body, token) = poster.calls.single()
        assertEquals("https://hooks.example/abc", url)
        assertEquals("t0k", token)
        val json = Json.parseToJsonElement(body).jsonObject
        assertEquals("claude-companion", json["source"]!!.jsonPrimitive.content)
        assertEquals("1", json["version"]!!.jsonPrimitive.content)
        assertEquals("1970-01-01T00:00:00Z", json["createdAt"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, json["transcript"], "transcript is left out by default")
        val item = json["items"]!!.jsonArray.single() as JsonObject
        assertEquals("task", item["kind"]!!.jsonPrimitive.content)
        assertEquals("Friday", item["due"]!!.jsonPrimitive.content)
        assertEquals("shopping", item["tags"]!!.jsonArray.single().jsonPrimitive.content)
    }

    @Test
    fun `includes the transcript only when configured`() = runTest {
        settings.settings.value = testSettings(capture = CaptureSettings(includeTranscript = true))
        val poster = RecordingPoster()

        sink(poster).deliver(capture)

        val json = Json.parseToJsonElement(poster.calls.single().second).jsonObject
        assertEquals("buy milk friday", json["transcript"]!!.jsonPrimitive.content)
    }

    @Test
    fun `not configured without a URL`() = runTest {
        destinations.clear()
        val poster = RecordingPoster()

        assertEquals(SinkOutcome.NotConfigured, sink(poster).deliver(capture))
        assertTrue(poster.calls.isEmpty())
    }

    @Test
    fun `HTTP errors and network failures are reported`() = runTest {
        assertEquals(SinkOutcome.Failed("HTTP 500"), sink(RecordingPoster(status = 500)).deliver(capture))
        assertEquals(SinkOutcome.Failed("HTTP 302"), sink(RecordingPoster(status = 302)).deliver(capture))
        assertEquals(
            SinkOutcome.Failed("IOException"),
            sink(RecordingPoster(failure = IOException("offline"))).deliver(capture),
        )
    }

    @Test
    fun `the HTTPS poster refuses plain HTTP`() {
        assertFailsWith<IOException> { HttpsJsonPoster().post("http://hooks.example", "{}", null) }
    }
}

class CaptureDestinationsCodecTest {
    @Test
    fun `round trips and tolerates damage`() {
        val all = CaptureDestinations("https://hooks.example/x", "tok", "me@example.org")
        assertEquals(all, CaptureDestinationsCodec.decode(CaptureDestinationsCodec.encode(all)))
        assertEquals(
            CaptureDestinations(),
            CaptureDestinationsCodec.decode(CaptureDestinationsCodec.encode(CaptureDestinations())),
        )
        assertEquals(CaptureDestinations(), CaptureDestinationsCodec.decode("{ broken"))
        assertEquals(CaptureDestinations(), CaptureDestinationsCodec.decode("""{"webhookUrl":"http://insecure"}"""))
    }
}
