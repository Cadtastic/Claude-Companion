package dev.companion.data.roomcheck

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MdnsCodecTest {
    /** Writes DNS messages by hand, so the parser is tested against the wire format, not itself. */
    private class Packet(flags: Int, questions: Int = 0, answers: Int = 0) {
        val out = ByteArrayOutputStream()

        init {
            short(0)
            short(flags)
            short(questions)
            short(answers)
            short(0)
            short(0)
        }

        val size get() = out.size()

        fun short(v: Int) = apply {
            out.write(v shr 8 and 0xFF)
            out.write(v and 0xFF)
        }

        fun name(name: String) = apply {
            name.split('.').forEach {
                out.write(it.length)
                out.write(it.toByteArray())
            }
            out.write(0)
        }

        fun pointer(offset: Int) = short(0xC000 or offset)

        fun record(owner: String, type: Int, rdata: ByteArray) = apply {
            name(owner)
            short(type)
            short(1)
            short(0)
            short(120)
            short(rdata.size)
            out.write(rdata)
        }

        fun bytes() = out.toByteArray()

        companion object {
            fun rdataName(name: String) = Packet(0).run {
                out.reset()
                name(name)
                bytes()
            }
        }
    }

    @Test
    fun `query asks for each type as a PTR question`() {
        val query = MdnsCodec.query(listOf("_rtsp._tcp"))

        assertEquals(0, query[2].toInt() or query[3].toInt()) // standard query flags
        assertEquals(1, query[5].toInt())
        val expectedName = byteArrayOf(5) + "_rtsp".toByteArray() + byteArrayOf(4) + "_tcp".toByteArray() +
            byteArrayOf(5) + "local".toByteArray() + byteArrayOf(0)
        assertEquals(expectedName.toList(), query.copyOfRange(12, 12 + expectedName.size).toList())
        assertEquals(listOf<Byte>(0, 12, 0, 1), query.takeLast(4))
    }

    @Test
    fun `PTR, SRV and TXT records become service types, names and TXT`() {
        val srv = Packet(0).run {
            out.reset()
            short(0)
            short(0)
            short(554)
            name("cam-host.local")
            bytes()
        }
        val txt = byteArrayOf(5) + "ci=17".toByteArray() + byteArrayOf(4) + "MD=X".toByteArray()
        val packet =
            Packet(0x8400, answers = 5)
                .record("_services._dns-sd._udp.local", 12, Packet.rdataName("_hap._tcp.local"))
                .record("_rtsp._tcp.local", 12, Packet.rdataName("Bedroom._rtsp._tcp.local"))
                .record("Bedroom._rtsp._tcp.local", 33, srv)
                .record("Bedroom._hap._tcp.local", 16, txt)
                .record("Bedroom._http._tcp.local", 16, byteArrayOf(4) + "ci=2".toByteArray())
                .bytes()

        val answer = MdnsCodec.parse(packet)!!

        assertEquals(setOf("_hap._tcp", "_rtsp._tcp"), answer.serviceTypes)
        assertEquals(listOf("Bedroom", "cam-host"), answer.names)
        assertEquals(setOf("17"), answer.homeKitCategories)
    }

    @Test
    fun `compressed names are followed`() {
        val first = Packet(0x8400, answers = 2)
        val ownerOffset = first.size
        first.record("_rtsp._tcp.local", 12, Packet.rdataName("A._rtsp._tcp.local"))
        // Second record's owner is a pointer to the first owner name.
        first.pointer(ownerOffset).short(12).short(1).short(0).short(120)
        val rdata = byteArrayOf(1, 'B'.code.toByte(), 0xC0.toByte(), ownerOffset.toByte())
        first.short(rdata.size)
        first.out.write(rdata)

        val answer = MdnsCodec.parse(first.bytes())!!

        assertEquals(listOf("A", "B"), answer.names)
    }

    @Test
    fun `queries, truncated packets and pointer loops are ignored`() {
        assertNull(MdnsCodec.parse(MdnsCodec.query(listOf("_rtsp._tcp"))))
        assertNull(MdnsCodec.parse(byteArrayOf(0, 0, 0x84.toByte())))

        val loop = Packet(0x8400, answers = 1).bytes() + byteArrayOf(0xC0.toByte(), 12)
        assertNull(MdnsCodec.parse(loop))

        val truncated = Packet(
            0x8400,
            answers = 1,
        ).record("_rtsp._tcp.local", 12, Packet.rdataName("A._rtsp._tcp.local")).bytes()
        assertNull(MdnsCodec.parse(truncated, truncated.size - 3))
    }

    @Test
    fun `service types are read from instance and type names`() {
        assertEquals("_rtsp._tcp", MdnsCodec.serviceType("My Cam._rtsp._tcp.local"))
        assertEquals("_http._tcp", MdnsCodec.serviceType("_printer._sub._http._tcp.local."))
        assertEquals(MdnsCodec.SERVICE_ENUMERATION, MdnsCodec.serviceType("_services._dns-sd._udp.local"))
        assertNull(MdnsCodec.serviceType("host.local"))
        assertTrue(MdnsCodec.query(listOf(MdnsCodec.SERVICE_ENUMERATION, "_hap._tcp")).size > 12)
    }
}
