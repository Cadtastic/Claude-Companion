package dev.companion.domain.trackers

import dev.companion.domain.model.BleAdvert
import dev.companion.domain.model.TrackerKind
import dev.companion.domain.model.TrackerSighting

/**
 * Recognises location trackers from their public Bluetooth LE advertisements
 * (F14, ADR-0026). Pure: written from the published formats, not from any
 * other detector's code.
 *
 * | Family | Where | Match | Owner state |
 * |--------|-------|-------|-------------|
 * | DULT (any maker) | service data `0xFCB2` | byte 0 network id (1 Apple, 2 Google, 3 Samsung, 4 Amazon), byte 1 bit 0 near-owner | yes |
 * | Apple Find My | manufacturer `0x004C` | type `0x12`; length `0x19` = separated, `0x02` = owner nearby | yes |
 * | Google Find Hub | service data `0xFEAA` | frame `0x41` = unwanted-tracking protection (separated), `0x40` = normal | yes |
 * | Samsung SmartTag | service data `0xFD5A` | present | no |
 * | Tile | service UUID or data `0xFEED` | present | no |
 *
 * Sources: IETF draft-ledvina-apple-google-unwanted-trackers (DULT),
 * Google's Find Hub Network accessory specification, and the published
 * research on Apple's offline finding, SmartTag and Tile.
 */
public object TrackerAdvertParser {
    public const val DULT_SERVICE_UUID: Int = 0xFCB2
    public const val APPLE_COMPANY_ID: Int = 0x004C
    public const val APPLE_OFFLINE_FINDING_TYPE: Int = 0x12
    public const val APPLE_SEPARATED_LENGTH: Int = 0x19
    public const val APPLE_NEAR_OWNER_LENGTH: Int = 0x02
    public const val FIND_HUB_SERVICE_UUID: Int = 0xFEAA
    public const val FIND_HUB_FRAME: Int = 0x40
    public const val FIND_HUB_PROTECTED_FRAME: Int = 0x41
    public const val SMARTTAG_SERVICE_UUID: Int = 0xFD5A
    public const val TILE_SERVICE_UUID: Int = 0xFEED

    private const val DULT_NETWORK_APPLE = 0x01
    private const val DULT_NETWORK_GOOGLE = 0x02
    private const val DULT_NETWORK_SAMSUNG = 0x03

    /** The tracker [advert] comes from, or null when it is not a known tracker format. */
    public fun parse(advert: BleAdvert): TrackerSighting? =
        dult(advert) ?: findMy(advert) ?: findHub(advert) ?: smartTag(advert) ?: tile(advert)

    private fun dult(advert: BleAdvert): TrackerSighting? {
        val data = advert.serviceData[DULT_SERVICE_UUID] ?: return null
        if (data.size < 2) return null
        val kind =
            when (data[0].toUnsigned()) {
                DULT_NETWORK_APPLE -> TrackerKind.FIND_MY
                DULT_NETWORK_GOOGLE -> TrackerKind.FIND_HUB
                DULT_NETWORK_SAMSUNG -> TrackerKind.SMARTTAG
                else -> TrackerKind.DULT
            }
        val nearOwner = data[1].toUnsigned() and 0x01 == 1
        // Separated DULT tags keep their address for 24 hours; near the owner it changes every 15 minutes.
        return sighting(advert, kind, separated = !nearOwner, dult = true, rotatesOften = nearOwner)
    }

    private fun findMy(advert: BleAdvert): TrackerSighting? {
        val data = advert.manufacturerData[APPLE_COMPANY_ID] ?: return null
        if (data.size < 2 || data[0].toUnsigned() != APPLE_OFFLINE_FINDING_TYPE) return null
        val separated =
            when (data[1].toUnsigned()) {
                APPLE_SEPARATED_LENGTH -> true
                APPLE_NEAR_OWNER_LENGTH -> false
                else -> return null
            }
        // Separated Find My devices change address once a day; near the owner, every 15 minutes.
        return sighting(advert, TrackerKind.FIND_MY, separated, dult = false, rotatesOften = !separated)
    }

    private fun findHub(advert: BleAdvert): TrackerSighting? {
        val data = advert.serviceData[FIND_HUB_SERVICE_UUID] ?: return null
        if (data.isEmpty()) return null
        // Other frame types on 0xFEAA are Eddystone beacons, not trackers.
        val separated =
            when (data[0].toUnsigned()) {
                FIND_HUB_PROTECTED_FRAME -> true
                FIND_HUB_FRAME -> false
                else -> return null
            }
        // In protection mode the address is kept for up to a day; otherwise it changes about every 17 minutes.
        return sighting(advert, TrackerKind.FIND_HUB, separated, dult = false, rotatesOften = !separated)
    }

    private fun smartTag(advert: BleAdvert): TrackerSighting? {
        if (!advert.serviceData.containsKey(SMARTTAG_SERVICE_UUID)) return null
        return sighting(advert, TrackerKind.SMARTTAG, separated = null, dult = false, rotatesOften = true)
    }

    private fun tile(advert: BleAdvert): TrackerSighting? {
        if (TILE_SERVICE_UUID !in advert.serviceUuids && !advert.serviceData.containsKey(TILE_SERVICE_UUID)) {
            return null
        }
        // Tiles keep a fixed address.
        return sighting(advert, TrackerKind.TILE, separated = null, dult = false, rotatesOften = false)
    }

    private fun sighting(
        advert: BleAdvert,
        kind: TrackerKind,
        separated: Boolean?,
        dult: Boolean,
        rotatesOften: Boolean,
    ) = TrackerSighting(
        address = advert.address,
        kind = kind,
        separated = separated,
        dult = dult,
        rotatesOften = rotatesOften,
        rssi = advert.rssi,
        timeMillis = advert.timeMillis,
    )

    private fun Byte.toUnsigned(): Int = toInt() and 0xFF
}
