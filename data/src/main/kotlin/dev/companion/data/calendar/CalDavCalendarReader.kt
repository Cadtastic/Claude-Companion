package dev.companion.data.calendar

import dev.companion.domain.model.CalendarAccount
import dev.companion.domain.model.CalendarError
import dev.companion.domain.model.CalendarResult
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.IOException
import java.io.StringReader
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException

/**
 * A CalDAV calendar collection (RFC 4791). Sends one `calendar-query` REPORT
 * for the window and asks the server to expand recurring events, so only the
 * occurrences in range come back. Any recurrence the server leaves unexpanded
 * is expanded locally by [IcsParser].
 *
 * The account URL must point at the calendar collection itself (for example
 * `https://cloud.example/remote.php/dav/calendars/<user>/<calendar>/`), not at
 * the server root; discovery is out of scope.
 */
public class CalDavCalendarReader(private val http: CalendarHttp) : CalendarReader {
    override fun read(account: CalendarAccount, from: Instant, until: Instant, zone: ZoneId): CalendarResult {
        val body = query(from, until).toRequestBody("application/xml; charset=utf-8".toMediaType())
        val outcome = http.send(account, "REPORT", body, mapOf("Depth" to "1"))
        return when (outcome) {
            is HttpOutcome.Failed -> CalendarResult.Failed(outcome.error)
            is HttpOutcome.Body ->
                try {
                    val events =
                        calendarData(outcome.text)
                            .flatMap { IcsParser.events(it, from, until, zone) }
                            .distinct()
                            .sortedWith(compareBy({ it.start }, { it.title }))
                    CalendarResult.Events(events)
                } catch (_: InvalidCalendarException) {
                    CalendarResult.Failed(CalendarError.INVALID_DATA)
                }
        }
    }

    public companion object {
        private val UTC_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern(
            "yyyyMMdd'T'HHmmss'Z'",
        ).withZone(ZoneOffset.UTC)
        private const val DAV = "DAV:"
        private const val CALDAV = "urn:ietf:params:xml:ns:caldav"

        internal fun query(from: Instant, until: Instant): String {
            val start = UTC_STAMP.format(from)
            val end = UTC_STAMP.format(until)
            return """
                <?xml version="1.0" encoding="utf-8"?>
                <C:calendar-query xmlns:D="DAV:" xmlns:C="urn:ietf:params:xml:ns:caldav">
                  <D:prop>
                    <C:calendar-data>
                      <C:expand start="$start" end="$end"/>
                    </C:calendar-data>
                  </D:prop>
                  <C:filter>
                    <C:comp-filter name="VCALENDAR">
                      <C:comp-filter name="VEVENT">
                        <C:time-range start="$start" end="$end"/>
                      </C:comp-filter>
                    </C:comp-filter>
                  </C:filter>
                </C:calendar-query>
            """.trimIndent()
        }

        /** The iCalendar text of every `calendar-data` element in a successful multistatus response. */
        @Throws(InvalidCalendarException::class)
        internal fun calendarData(multistatus: String): List<String> {
            // Android's parser ignores the hardening features below, so refuse any DTD up front:
            // no external entities and no entity expansion bombs from a hostile server.
            if (multistatus.contains("<!DOCTYPE", ignoreCase = true)) {
                throw InvalidCalendarException("WebDAV responses must not contain a DTD")
            }
            val document =
                try {
                    secureFactory().newDocumentBuilder().parse(InputSource(StringReader(multistatus)))
                } catch (e: SAXException) {
                    throw InvalidCalendarException("Not a WebDAV response", e)
                } catch (e: IOException) {
                    throw InvalidCalendarException("Not a WebDAV response", e)
                } catch (e: ParserConfigurationException) {
                    throw InvalidCalendarException("No XML parser", e)
                }
            val root = document.documentElement
            if (root == null || root.namespaceURI != DAV || root.localName != "multistatus") {
                throw InvalidCalendarException("Not a WebDAV multistatus response")
            }
            val nodes = root.getElementsByTagNameNS(CALDAV, "calendar-data")
            return (0 until nodes.length)
                .map { nodes.item(it) as Element }
                .filter { it.isInSuccessfulPropstat() }
                .map { it.textContent.trim() }
                .filter { it.isNotEmpty() }
        }

        private fun Element.isInSuccessfulPropstat(): Boolean {
            var node = parentNode
            while (node != null && !(node is Element && node.namespaceURI == DAV && node.localName == "propstat")) {
                node = node.parentNode
            }
            val propstat = node as? Element ?: return true
            val status = propstat.getElementsByTagNameNS(DAV, "status")
            return status.length == 0 || " 200 " in status.item(0).textContent
        }

        /** Defence in depth on the JVM; [calendarData] already rejects any DTD before parsing. */
        private fun secureFactory(): DocumentBuilderFactory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            isXIncludeAware = false
            setFeatureIfSupported("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeatureIfSupported("http://xml.org/sax/features/external-general-entities", false)
            setFeatureIfSupported("http://xml.org/sax/features/external-parameter-entities", false)
            setFeatureIfSupported(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        }

        private fun DocumentBuilderFactory.setFeatureIfSupported(name: String, value: Boolean) {
            try {
                setFeature(name, value)
            } catch (_: ParserConfigurationException) {
                // Android's parser supports few features; the DTD check in calendarData covers it.
            }
        }
    }
}
