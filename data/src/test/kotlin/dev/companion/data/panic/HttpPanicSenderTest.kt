package dev.companion.data.panic

import dev.companion.domain.model.ContactKind
import dev.companion.domain.model.DeliveryOutcome
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.PanicContact
import dev.companion.domain.model.PanicEvent
import dev.companion.domain.model.PanicMessage
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

class HttpPanicSenderTest {
    private class RecordingHttp(var status: Int = 200, var failure: IOException? = null) : PanicHttp {
        var url: String? = null
        var headers: Map<String, String> = emptyMap()
        var body: String = ""

        override fun post(url: String, headers: Map<String, String>, body: ByteArray): Int {
            failure?.let { throw it }
            this.url = url
            this.headers = headers
            this.body = String(body, Charsets.UTF_8)
            return status
        }
    }

    private val message =
        PanicMessage(
            alertId = "alert-1",
            event = PanicEvent.ALERT,
            sequence = 1,
            sentAtMillis = 0,
            title = "EMERGENCY ALERT",
            text = "Help, I'm at the café",
            location = LocationFix(GeoPoint(51.5, -0.12), 8f, 1_000),
            mapUrl = "https://map.example/?lat=51.5",
            batteryPercent = 30,
        )

    private val ntfy = PanicContact("n", "Sam", ContactKind.NTFY, "https://ntfy.sh/topic", "tk_1")
    private val webhook = PanicContact("w", "Home", ContactKind.JSON_WEBHOOK, "https://hooks.example/x")

    @Test
    fun `ntfy gets text with urgent priority, title, tags, click and the token`() = runTest {
        val http = RecordingHttp()
        val outcome = HttpPanicSender(http, EmptyCoroutineContext).send(ntfy, message)

        assertEquals(DeliveryOutcome.Delivered, outcome)
        assertEquals("https://ntfy.sh/topic", http.url)
        assertEquals("Help, I'm at the café", http.body)
        assertEquals("urgent", http.headers["Priority"])
        assertEquals("EMERGENCY ALERT", http.headers["Title"])
        assertEquals("rotating_light,sos", http.headers["Tags"])
        assertEquals("https://map.example/?lat=51.5", http.headers["Click"])
        assertEquals("Bearer tk_1", http.headers["Authorization"])
    }

    @Test
    fun `json webhooks get the documented body without a token header when none is set`() = runTest {
        val http = RecordingHttp()
        HttpPanicSender(http, EmptyCoroutineContext).send(webhook, message)

        assertNull(http.headers["Authorization"])
        val body = Json.parseToJsonElement(http.body).jsonObject
        assertEquals("panic", body["type"]!!.jsonPrimitive.content)
        assertEquals("alert", body["event"]!!.jsonPrimitive.content)
        assertEquals(1, body["sequence"]!!.jsonPrimitive.int)
        assertEquals(false, body["emergencyServicesContacted"]!!.jsonPrimitive.boolean)
        assertEquals(51.5, body["location"]!!.jsonObject["latitude"]!!.jsonPrimitive.double)
        assertEquals("1970-01-01T00:00:01Z", body["location"]!!.jsonObject["fixedAt"]!!.jsonPrimitive.content)
    }

    @Test
    fun `server errors and network failures are retried, client errors are rejected`() = runTest {
        val http = RecordingHttp()
        val sender = HttpPanicSender(http, EmptyCoroutineContext)

        http.status = 503
        assertIs<DeliveryOutcome.Retry>(sender.send(ntfy, message))
        http.status = 429
        assertIs<DeliveryOutcome.Retry>(sender.send(ntfy, message))
        http.status = 403
        assertIs<DeliveryOutcome.Rejected>(sender.send(ntfy, message))
        http.failure = IOException("offline")
        assertIs<DeliveryOutcome.Retry>(sender.send(ntfy, message))
    }

    @Test
    fun `plain http and malformed urls are refused before connecting`() {
        assertFailsWith<MalformedRequestException> {
            HttpsPanicHttp().post("http://ntfy.sh/topic", emptyMap(), ByteArray(0))
        }
        assertFailsWith<MalformedRequestException> {
            HttpsPanicHttp().post("https://ntfy.sh/a topic", emptyMap(), ByteArray(0))
        }
    }

    @Test
    fun `a malformed request is rejected, not retried`() = runTest {
        val http = RecordingHttp(failure = MalformedRequestException("bad"))

        assertIs<DeliveryOutcome.Rejected>(HttpPanicSender(http, EmptyCoroutineContext).send(ntfy, message))
    }
}
