package dev.companion.domain.trackers

import dev.companion.domain.model.BleAdvert
import dev.companion.domain.model.TrackerKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackerAdvertParserTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun advert(
        manufacturer: Map<Int, ByteArray> = emptyMap(),
        service: Map<Int, ByteArray> = emptyMap(),
        uuids: Set<Int> = emptySet(),
    ) = BleAdvert("AA:BB:CC:DD:EE:FF", -60, 1_000, manufacturer, service, uuids)

    @Test
    fun `a separated Find My advert is a separated Find My tag`() {
        val payload = bytes(0x12, 0x19, 0x10, *IntArray(25) { it })
        val sighting = TrackerAdvertParser.parse(advert(manufacturer = mapOf(0x004C to payload)))!!
        assertEquals(TrackerKind.FIND_MY, sighting.kind)
        assertEquals(true, sighting.separated)
        assertFalse(sighting.rotatesOften)
        assertFalse(sighting.dult)
        assertEquals(-60, sighting.rssi)
        assertEquals(1_000, sighting.timeMillis)
    }

    @Test
    fun `a near-owner Find My advert says the owner is nearby`() {
        val sighting = TrackerAdvertParser.parse(
            advert(manufacturer = mapOf(0x004C to bytes(0x12, 0x02, 0x00, 0x01))),
        )!!
        assertEquals(false, sighting.separated)
        assertTrue(sighting.rotatesOften)
    }

    @Test
    fun `other Apple adverts are not trackers`() {
        // iBeacon (0x02 0x15) and Nearby (0x10) share the company id.
        assertNull(TrackerAdvertParser.parse(advert(manufacturer = mapOf(0x004C to bytes(0x02, 0x15, 0x00)))))
        assertNull(TrackerAdvertParser.parse(advert(manufacturer = mapOf(0x004C to bytes(0x10, 0x05, 0x01)))))
        assertNull(TrackerAdvertParser.parse(advert(manufacturer = mapOf(0x004C to bytes(0x12)))))
        assertNull(TrackerAdvertParser.parse(advert(manufacturer = mapOf(0x004C to bytes(0x12, 0x07)))))
    }

    @Test
    fun `DULT adverts carry the network and the near-owner bit`() {
        val separated = TrackerAdvertParser.parse(advert(service = mapOf(0xFCB2 to bytes(0x02, 0x00))))!!
        assertEquals(TrackerKind.FIND_HUB, separated.kind)
        assertEquals(true, separated.separated)
        assertTrue(separated.dult)
        assertFalse(separated.rotatesOften)

        val nearOwner = TrackerAdvertParser.parse(advert(service = mapOf(0xFCB2 to bytes(0x03, 0x01))))!!
        assertEquals(TrackerKind.SMARTTAG, nearOwner.kind)
        assertEquals(false, nearOwner.separated)
        assertTrue(nearOwner.rotatesOften)

        assertEquals(
            TrackerKind.FIND_MY,
            TrackerAdvertParser.parse(advert(service = mapOf(0xFCB2 to bytes(0x01, 0xFE))))!!.kind,
        )
        assertEquals(
            TrackerKind.DULT,
            TrackerAdvertParser.parse(advert(service = mapOf(0xFCB2 to bytes(0x04, 0x00))))!!.kind,
        )
        assertNull(TrackerAdvertParser.parse(advert(service = mapOf(0xFCB2 to bytes(0x01)))))
    }

    @Test
    fun `DULT wins over the maker's own format in the same advert`() {
        val sighting =
            TrackerAdvertParser.parse(
                advert(
                    manufacturer = mapOf(0x004C to bytes(0x12, 0x02, 0x00, 0x00)),
                    service = mapOf(0xFCB2 to bytes(0x01, 0x00)),
                ),
            )!!
        assertEquals(true, sighting.separated)
        assertTrue(sighting.dult)
    }

    @Test
    fun `Find Hub frames tell protection mode apart from Eddystone`() {
        val protected = TrackerAdvertParser.parse(advert(service = mapOf(0xFEAA to bytes(0x41, 0x00))))!!
        assertEquals(TrackerKind.FIND_HUB, protected.kind)
        assertEquals(true, protected.separated)
        assertEquals(false, TrackerAdvertParser.parse(advert(service = mapOf(0xFEAA to bytes(0x40))))!!.separated)
        // Eddystone UID and URL frames.
        assertNull(TrackerAdvertParser.parse(advert(service = mapOf(0xFEAA to bytes(0x00, 0x01)))))
        assertNull(TrackerAdvertParser.parse(advert(service = mapOf(0xFEAA to bytes(0x10, 0x01)))))
        assertNull(TrackerAdvertParser.parse(advert(service = mapOf(0xFEAA to ByteArray(0)))))
    }

    @Test
    fun `SmartTag and Tile are recognised without an owner state`() {
        val smartTag = TrackerAdvertParser.parse(advert(service = mapOf(0xFD5A to bytes(0x42, 0x00))))!!
        assertEquals(TrackerKind.SMARTTAG, smartTag.kind)
        assertNull(smartTag.separated)
        assertTrue(smartTag.rotatesOften)

        val tileByUuid = TrackerAdvertParser.parse(advert(uuids = setOf(0xFEED)))!!
        assertEquals(TrackerKind.TILE, tileByUuid.kind)
        assertNull(tileByUuid.separated)
        assertFalse(tileByUuid.rotatesOften)
        assertEquals(TrackerKind.TILE, TrackerAdvertParser.parse(advert(service = mapOf(0xFEED to bytes(0x02))))!!.kind)
    }

    @Test
    fun `unrelated adverts are ignored`() {
        assertNull(TrackerAdvertParser.parse(advert()))
        assertNull(
            TrackerAdvertParser.parse(advert(manufacturer = mapOf(0x0075 to bytes(0x42, 0x04)), uuids = setOf(0x180F))),
        )
    }
}
