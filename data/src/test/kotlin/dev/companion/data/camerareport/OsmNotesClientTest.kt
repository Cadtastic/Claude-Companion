package dev.companion.data.camerareport

import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.CameraReportSettings
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.MapNoteDraft
import dev.companion.domain.model.MapNotesError
import dev.companion.domain.model.MapNotesResult
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import java.net.InetAddress
import java.net.URLDecoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OsmNotesClientTest {
    private lateinit var server: MockWebServer
    private lateinit var http: OkHttpClient
    private lateinit var settings: FakeSettingsRepository
    private lateinit var client: OsmNotesClient
    private val here = GeoPoint(40.0, -75.0)

    @BeforeEach
    fun setUp() {
        val localhost = InetAddress.getByName("localhost").canonicalHostName
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName(localhost).build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false) }
        server.start()
        http = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        settings =
            FakeSettingsRepository(
                testSettings(
                    cameraReport =
                    CameraReportSettings(
                        apiBaseUrl = server.url("/api/0.6/").toString(),
                        noteWebUrl = "https://map.example/note/",
                    ),
                ),
            )
        client = OsmNotesClient(settings, http, maxBodyBytes = 16 * 1024)
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `posts lat, lon and text as a form and returns the note link`() = runTest {
        server.enqueue(MockResponse().setBody("""{"type":"Feature","properties":{"id":4242,"status":"open"}}"""))

        val result = client.create(MapNoteDraft(here, "Surveillance camera here (CCTV).\n#surveillance"))

        val posted = assertIs<MapNotesResult.Ok<*>>(result).value
        assertEquals("https://map.example/note/4242", (posted as dev.companion.domain.model.PostedNote).url)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/0.6/notes.json", request.path)
        assertNull(request.getHeader("Authorization"))
        assertEquals("claude-companion-launcher", request.getHeader("User-Agent"))
        val form =
            request.body.readUtf8().split("&").associate {
                val (k, v) = it.split("=")
                k to URLDecoder.decode(v, Charsets.UTF_8)
            }
        assertEquals("40.0000000", form["lat"])
        assertEquals("-75.0000000", form["lon"])
        assertEquals("Surveillance camera here (CCTV).\n#surveillance", form["text"])
    }

    @Test
    fun `looks up open notes in a box and keeps only those within the radius`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {"type":"FeatureCollection","features":[
                  {"type":"Feature","geometry":{"type":"Point","coordinates":[-75.0001,40.0001]},
                   "properties":{"id":1,"status":"open","comments":[{"text":"ALPR on pole"},{"text":"agreed"}]}},
                  {"type":"Feature","geometry":{"type":"Point","coordinates":[-75.0005,40.0005]},
                   "properties":{"id":2,"status":"open","comments":[]}},
                  {"type":"Feature","geometry":{"type":"Point","coordinates":"bad"},"properties":{"id":3}}
                ]}
                """.trimIndent(),
            ),
        )

        val result = assertIs<MapNotesResult.Ok<*>>(client.openNotesNear(here, 50))

        @Suppress("UNCHECKED_CAST")
        val notes = result.value as List<dev.companion.domain.model.NearbyNote>
        assertEquals(listOf(1L), notes.map { it.id })
        assertEquals("ALPR on pole agreed", notes.single().text)
        assertTrue(notes.single().mentionsCamera)
        val url = server.takeRequest().requestUrl!!
        assertEquals("0", url.queryParameter("closed"))
        val box = url.queryParameter("bbox")!!.split(",").map(String::toDouble)
        assertTrue(box[0] < -75.0 && box[2] > -75.0 && box[1] < 40.0 && box[3] > 40.0)
        assertTrue(box[3] - box[1] < 0.001)
    }

    @Test
    fun `service answers map to errors`() = runTest {
        suspend fun statusOf(code: Int): MapNotesResult<*> {
            server.enqueue(MockResponse().setResponseCode(code))
            return client.create(MapNoteDraft(here, "x"))
        }

        assertEquals(MapNotesResult.Failed(MapNotesError.BLOCKED), statusOf(403))
        assertEquals(MapNotesResult.Failed(MapNotesError.RATE_LIMITED), statusOf(429))
        assertEquals(MapNotesResult.Failed(MapNotesError.REJECTED), statusOf(400))
        assertEquals(MapNotesResult.Failed(MapNotesError.UNAVAILABLE), statusOf(503))
    }

    @Test
    fun `a redirect is never followed`() = runTest {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/elsewhere")))

        assertEquals(MapNotesResult.Failed(MapNotesError.INVALID_DATA), client.create(MapNoteDraft(here, "x")))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `an oversized or unreadable body is invalid data`() = runTest {
        server.enqueue(MockResponse().setBody("x".repeat(20 * 1024)))
        assertEquals(MapNotesResult.Failed(MapNotesError.INVALID_DATA), client.openNotesNear(here, 50))

        // Accepted but unreadable: the note exists, so this is never reported as a failure.
        server.enqueue(MockResponse().setBody("""{"type":"Feature","properties":{}}"""))
        assertEquals(
            MapNotesResult.Ok(dev.companion.domain.model.PostedNote(null, null)),
            client.create(MapNoteDraft(here, "x")),
        )
    }

    @Test
    fun `a dropped connection is a network error`() = runTest {
        server.shutdown()

        assertEquals(MapNotesResult.Failed(MapNotesError.NETWORK), client.create(MapNoteDraft(here, "x")))
    }
}
