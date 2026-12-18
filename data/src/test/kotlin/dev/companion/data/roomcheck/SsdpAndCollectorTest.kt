package dev.companion.data.roomcheck

import dev.companion.domain.model.LanSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SsdpAndCollectorTest {
    private fun bytes(text: String) = text.replace("\n", "\r\n").toByteArray()

    @Test
    fun `search request is a standard M-SEARCH for everything`() {
        val text = String(SsdpCodec.search(2))

        assertTrue(text.startsWith("M-SEARCH * HTTP/1.1\r\n"))
        assertTrue("MAN: \"ssdp:discover\"\r\n" in text)
        assertTrue("ST: ssdp:all\r\n" in text)
        assertTrue(text.endsWith("\r\n\r\n"))
    }

    @Test
    fun `responses and notifies are read, LOCATION is not kept`() {
        val response =
            SsdpCodec.parse(
                bytes(
                    """
                    HTTP/1.1 200 OK
                    server: Linux/3.10 UPnP/1.0 IPCamera/1.0
                    ST: urn:schemas-upnp-org:device:Basic:1
                    USN: uuid:1234::urn:schemas-upnp-org:device:Basic:1
                    LOCATION: http://10.0.0.5:80/desc.xml
                    """.trimIndent(),
                ),
            )
        val notify = SsdpCodec.parse(bytes("NOTIFY * HTTP/1.1\nNT: upnp:rootdevice\nNTS: ssdp:alive\nUSN: uuid:9\n"))

        assertEquals(
            SsdpAnnouncement("urn:schemas-upnp-org:device:Basic:1", "Linux/3.10 UPnP/1.0 IPCamera/1.0", "uuid:1234"),
            response,
        )
        assertEquals(SsdpAnnouncement("upnp:rootdevice", null, "uuid:9"), notify)
    }

    @Test
    fun `searches from others, byebyes and junk are ignored`() {
        assertNull(SsdpCodec.parse(SsdpCodec.search(1)))
        assertNull(SsdpCodec.parse(bytes("NOTIFY * HTTP/1.1\nNT: upnp:rootdevice\nNTS: ssdp:byebye\n")))
        assertNull(SsdpCodec.parse(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun `collector merges by address and source, and stops at its limit`() {
        val collector = LanDeviceCollector(maxDevices = 2)
        collector.add("10.0.0.1", MdnsAnswer(setOf("_rtsp._tcp"), listOf("Cam"), setOf("2")))
        collector.add("10.0.0.1", MdnsAnswer(setOf("_hap._tcp"), listOf("Other"), setOf("17")))
        collector.add("10.0.0.1", SsdpAnnouncement("upnp:rootdevice", "IPCamera", "uuid:1"))
        collector.add("10.0.0.2", SsdpAnnouncement("upnp:rootdevice", null, null))

        val devices = collector.devices()

        assertEquals(2, devices.size)
        val mdns = devices.first { it.source == LanSource.MDNS }
        assertEquals("Cam", mdns.name)
        assertEquals(setOf("_rtsp._tcp", "_hap._tcp"), mdns.serviceTypes)
        assertEquals(setOf("2", "17"), mdns.homeKitCategories)
        val ssdp = devices.first { it.source == LanSource.SSDP }
        assertEquals("IPCamera", ssdp.server)
        assertEquals("", ssdp.name)
    }
}
