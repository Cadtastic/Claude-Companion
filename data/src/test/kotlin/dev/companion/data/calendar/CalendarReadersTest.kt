package dev.companion.data.calendar

import dev.companion.domain.model.CalendarAccount
import dev.companion.domain.model.CalendarError
import dev.companion.domain.model.CalendarResult
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import java.net.InetAddress
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CalendarReadersTest {
    private val from = Instant.parse("2026-12-18T00:00:00Z")
    private val until = Instant.parse("2026-12-19T00:00:00Z")
    private lateinit var server: MockWebServer
    private lateinit var http: CalendarHttp

    private val ics =
        """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//test//EN
        BEGIN:VEVENT
        UID:1
        SUMMARY:Standup
        DTSTART:20261218T090000Z
        DTEND:20261218T091500Z
        END:VEVENT
        END:VCALENDAR
        """.trimIndent().replace("\n", "\r\n")

    @BeforeEach
    fun setUp() {
        // A local HTTPS server with a throwaway certificate, since the readers refuse plain HTTP.
        val localhost = InetAddress.getByName("localhost").canonicalHostName
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName(localhost).build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false) }
        server.start()
        http =
            CalendarHttp(
                OkHttpClient.Builder()
                    .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
                    .build(),
                maxBodyBytes = 64 * 1024,
            )
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private fun account(path: String = "/cal.ics", user: String? = null) =
        CalendarAccount(server.url(path).toString(), user, if (user != null) "app-password" else null)

    @Test
    fun `ics reader downloads and parses the subscription`() {
        server.enqueue(MockResponse().setBody(ics))

        val result = IcsCalendarReader(http).read(account(), from, until, ZoneOffset.UTC)

        assertEquals(listOf("Standup"), assertIs<CalendarResult.Events>(result).events.map { it.title })
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertNull(request.getHeader("Authorization"))
    }

    @Test
    fun `maps http failures`() {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setBody("<html>not a calendar</html>"))
        server.enqueue(MockResponse().setBody("x".repeat(70 * 1024)))
        val reader = IcsCalendarReader(http)

        val errors = List(5) { (reader.read(account(), from, until, ZoneOffset.UTC) as CalendarResult.Failed).error }

        assertEquals(
            listOf(
                CalendarError.UNAUTHORIZED,
                CalendarError.NOT_FOUND,
                CalendarError.NETWORK,
                CalendarError.INVALID_DATA,
                CalendarError.INVALID_DATA,
            ),
            errors,
        )
    }

    @Test
    fun `caldav does not follow redirects, which would turn the report into a get`() {
        server.enqueue(MockResponse().setResponseCode(301).setHeader("Location", server.url("/cal/").toString()))

        val result = CalDavCalendarReader(http).read(account("/cal", user = "me"), from, until, ZoneOffset.UTC)

        assertEquals(CalendarResult.Failed(CalendarError.REDIRECTED), result)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `ics follows a same-scheme redirect`() {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/moved.ics").toString()))
        server.enqueue(MockResponse().setBody(ics))

        val result = IcsCalendarReader(http).read(account(), from, until, ZoneOffset.UTC)

        assertEquals(listOf("Standup"), assertIs<CalendarResult.Events>(result).events.map { it.title })
    }

    @Test
    fun `refuses plain http before any request`() {
        val insecure = CalendarAccount("http://calendar.example/cal.ics")
        val result = IcsCalendarReader(http).read(insecure, from, until, ZoneOffset.UTC)
        assertEquals(CalendarResult.Failed(CalendarError.INSECURE_URL), result)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `secure url accepts https and webcal only`() {
        assertEquals("https://cal.example/a.ics", CalendarHttp.secureUrl("webcal://cal.example/a.ics"))
        assertEquals("https://cal.example/a.ics", CalendarHttp.secureUrl(" https://cal.example/a.ics "))
        assertNull(CalendarHttp.secureUrl("http://cal.example/a.ics"))
        assertNull(CalendarHttp.secureUrl("file:///sdcard/a.ics"))
        assertNull(CalendarHttp.secureUrl("not a url"))
    }

    @Test
    fun `caldav reader sends an expanding time-range report with basic auth`() {
        val multistatus =
            """
            <?xml version="1.0" encoding="utf-8"?>
            <d:multistatus xmlns:d="DAV:" xmlns:cal="urn:ietf:params:xml:ns:caldav">
              <d:response>
                <d:href>/cal/1.ics</d:href>
                <d:propstat>
                  <d:prop><cal:calendar-data>ICS</cal:calendar-data></d:prop>
                  <d:status>HTTP/1.1 200 OK</d:status>
                </d:propstat>
              </d:response>
              <d:response>
                <d:href>/cal/2.ics</d:href>
                <d:propstat>
                  <d:prop><cal:calendar-data/></d:prop>
                  <d:status>HTTP/1.1 404 Not Found</d:status>
                </d:propstat>
              </d:response>
            </d:multistatus>
            """.trimIndent().replace("ICS", ics)
        server.enqueue(MockResponse().setResponseCode(207).setBody(multistatus))

        val result = CalDavCalendarReader(http).read(account("/cal/", user = "me"), from, until, ZoneOffset.UTC)

        assertEquals(listOf("Standup"), assertIs<CalendarResult.Events>(result).events.map { it.title })
        val request = server.takeRequest()
        assertEquals("REPORT", request.method)
        assertEquals("1", request.getHeader("Depth"))
        assertTrue(request.getHeader("Authorization")!!.startsWith("Basic "))
        val body = request.body.readUtf8()
        assertTrue("""<C:expand start="20261218T000000Z" end="20261219T000000Z"/>""" in body, body)
        assertTrue("""<C:time-range start="20261218T000000Z" end="20261219T000000Z"/>""" in body, body)
    }

    @Test
    fun `caldav reader rejects documents with a doctype`() {
        val hostile =
            """<?xml version="1.0"?><!doctype d [<!ENTITY x SYSTEM "file:///etc/passwd">]>""" +
                """<d:multistatus xmlns:d="DAV:"><d:response>&x;</d:response></d:multistatus>"""
        server.enqueue(MockResponse().setResponseCode(207).setBody(hostile))

        val result = CalDavCalendarReader(http).read(account("/cal/", user = "me"), from, until, ZoneOffset.UTC)

        assertEquals(CalendarResult.Failed(CalendarError.INVALID_DATA), result)
    }
}
