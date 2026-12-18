package dev.companion.data.alpr

import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.AlprMapError
import dev.companion.domain.model.AlprMapResult
import dev.companion.domain.model.AlprSettings
import dev.companion.domain.model.GeoPoint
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

class OverpassAlprMapTest {
    private lateinit var server: MockWebServer
    private lateinit var http: OkHttpClient
    private lateinit var map: OverpassAlprMap
    private val center = GeoPoint(40.0, -75.0)

    @BeforeEach
    fun setUp() {
        val localhost = InetAddress.getByName("localhost").canonicalHostName
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName(localhost).build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false) }
        server.start()
        http = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        val settings =
            FakeSettingsRepository(
                testSettings(alpr = AlprSettings(overpassUrl = server.url("/api/interpreter").toString())),
            )
        map = OverpassAlprMap(settings, http, maxBodyBytes = 16 * 1024)
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private val answer =
        """
        {"version":0.6,"elements":[
          {"type":"node","id":1,"lat":40.001,"lon":-75.0,
           "tags":{"man_made":"surveillance","surveillance:type":"ALPR","direction":"180","manufacturer":"Flock Safety","operator":"Town"}},
          {"type":"way","id":2,"center":{"lat":40.002,"lon":-75.001},"tags":{"camera:direction":"N"}},
          {"type":"node","id":3,"lat":95.0,"lon":0.0},
          {"type":"node","id":4,"lat":41.0,"lon":-75.0},
          {"type":"node","id":1,"lat":40.001,"lon":-75.0},
          {"type":"area","id":5,"lat":40.0,"lon":-75.0}
        ]}
        """.trimIndent()

    @Test
    fun `posts an ALPR query for a box and reads cameras`() = runTest {
        server.enqueue(MockResponse().setBody(answer))

        val result = assertIs<AlprMapResult.Ok>(map.camerasNear(center, 5_000))

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("claude-companion-launcher", request.getHeader("User-Agent"))
        val query = URLDecoder.decode(request.body.readUtf8().removePrefix("data="), "UTF-8")
        assertTrue(query.contains("[\"surveillance:type\"=\"ALPR\"]"))
        assertTrue(query.contains("out center tags;"))
        // Only the cameras inside the circle, each once; the bad latitude and the unknown type are dropped.
        assertEquals(listOf("node/1", "way/2"), result.cameras.map { it.id })
        val first = result.cameras.first()
        assertEquals(listOf(180.0), first.facing)
        assertEquals("Flock Safety", first.manufacturer)
        assertEquals("Town", first.operator)
        assertEquals(listOf(0.0), result.cameras[1].facing)
    }

    @Test
    fun `server errors map to reasons`() = runTest {
        server.enqueue(MockResponse().setResponseCode(429))
        assertEquals(AlprMapResult.Failed(AlprMapError.BUSY), map.camerasNear(center, 5_000))
        server.enqueue(MockResponse().setResponseCode(400))
        assertEquals(AlprMapResult.Failed(AlprMapError.REJECTED), map.camerasNear(center, 5_000))
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "https://elsewhere.example/"))
        assertEquals(AlprMapResult.Failed(AlprMapError.INVALID_DATA), map.camerasNear(center, 5_000))
        server.enqueue(MockResponse().setBody("<html>busy</html>"))
        assertEquals(AlprMapResult.Failed(AlprMapError.INVALID_DATA), map.camerasNear(center, 5_000))
    }

    @Test
    fun `a runtime error remark is busy, not an empty area`() = runTest {
        server.enqueue(MockResponse().setBody("{\"elements\":[],\"remark\":\"runtime error: Query timed out\"}"))
        assertEquals(AlprMapResult.Failed(AlprMapError.BUSY), map.camerasNear(center, 5_000))
    }

    @Test
    fun `a bad direction never fails the area`() {
        val body =
            """{"elements":[{"type":"node","id":7,"lat":40.0,"lon":-75.0,"tags":{"direction":"-1e-20"}}]}"""
        assertEquals(listOf(0.0), OverpassAlprMap.parse(body)!!.single().facing)
    }

    @Test
    fun `oversized answers are refused`() = runTest {
        server.enqueue(MockResponse().setBody("{\"elements\":[" + " ".repeat(20 * 1024) + "]}"))
        assertEquals(AlprMapResult.Failed(AlprMapError.INVALID_DATA), map.camerasNear(center, 5_000))
    }

    @Test
    fun `answers that are not overpass json are refused`() {
        assertNull(OverpassAlprMap.parse("{}"))
        assertNull(OverpassAlprMap.parse("[]"))
        assertNull(OverpassAlprMap.parse("not json"))
        assertEquals(emptyList(), OverpassAlprMap.parse("{\"elements\":[]}"))
    }

    @Test
    fun `query box is clamped at the poles`() {
        val query = OverpassAlprMap.query(GeoPoint(89.99, 0.0), 10_000)
        assertTrue(query.contains("90.00000"))
    }
}
