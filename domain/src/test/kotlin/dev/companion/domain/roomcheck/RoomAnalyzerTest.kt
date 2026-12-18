package dev.companion.domain.roomcheck

import dev.companion.domain.model.CameraVendor
import dev.companion.domain.model.FindingConfidence
import dev.companion.domain.model.FindingKind
import dev.companion.domain.model.FindingReason
import dev.companion.domain.model.JoinedWifi
import dev.companion.domain.model.LanDevice
import dev.companion.domain.model.LanSource
import dev.companion.domain.model.NamePattern
import dev.companion.domain.model.RoomCheckSettings
import dev.companion.domain.model.WifiNetwork
import dev.companion.domain.model.WifiScan
import dev.companion.domain.model.WifiScanStatus
import dev.companion.domain.model.WifiSecurity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoomAnalyzerTest {
    private val settings =
        RoomCheckSettings(
            vendors =
            listOf(
                CameraVendor("CamCo", strong = true, ouis = setOf("00:aa:01")),
                CameraVendor("ChipCo", strong = false, ouis = setOf("00:aa:02")),
            ),
            namePatterns =
            listOf(
                NamePattern("EZVIZ set-up hotspot", "^EZVIZ_", strong = true),
                NamePattern("camera word", "camera|(^|[^a-z])cam([^a-z]|$)", strong = false),
            ),
            videoServiceTypes = setOf("_rtsp._tcp"),
        )
    private val analyzer = RoomAnalyzer(settings)

    private fun ap(ssid: String, bssid: String, security: WifiSecurity = WifiSecurity.PERSONAL, dbm: Int = -70) =
        WifiNetwork(ssid, bssid, security, dbm, 2437)

    private fun scan(vararg networks: WifiNetwork, joined: JoinedWifi? = null) =
        WifiScan(WifiScanStatus.FRESH, networks.toList(), joined)

    @Test
    fun `a camera maker's access point is a strong finding`() {
        val findings = analyzer.analyze(scan(ap("Room 12", "00:AA:01:12:34:56", dbm = -40)), emptyList())

        val finding = findings.single()
        assertEquals(FindingKind.CAMERA_NETWORK, finding.kind)
        assertEquals(FindingConfidence.HIGH, finding.confidence)
        assertEquals(listOf<FindingReason>(FindingReason.Vendor("CamCo", strong = true)), finding.reasons)
        assertEquals(-40, finding.signalDbm)
    }

    @Test
    fun `a chip maker alone is low confidence and adds up with a name match`() {
        val chipOnly = analyzer.analyze(scan(ap("Plug", "00:aa:02:00:00:01")), emptyList()).single()
        val chipAndName = analyzer.analyze(scan(ap("cam-42", "00:aa:02:00:00:01")), emptyList()).single()

        assertEquals(FindingConfidence.LOW, chipOnly.confidence)
        assertEquals(FindingConfidence.MEDIUM, chipAndName.confidence)
    }

    @Test
    fun `randomised addresses carry no maker but their names still count`() {
        // 0xA2 has the locally administered bit set.
        val findings = analyzer.analyze(
            scan(ap("Lobby", "a2:00:01:00:00:01"), ap("EZVIZ_C1234", "a2:00:01:00:00:02")),
            emptyList(),
        )

        assertEquals(listOf("EZVIZ_C1234"), findings.map { it.subject })
    }

    @Test
    fun `access points sharing a camera name become one finding with the strongest signal`() {
        val findings =
            analyzer.analyze(
                scan(ap("EZVIZ_1", "02:00:00:00:00:01", dbm = -80), ap("EZVIZ_1", "02:00:00:00:00:02", dbm = -50)),
                emptyList(),
            )

        assertEquals(-50, findings.single().signalDbm)
    }

    @Test
    fun `an open copy of the joined network is a strong look-alike`() {
        val findings =
            analyzer.analyze(
                scan(
                    ap("Hotel", "02:00:00:00:00:01", WifiSecurity.PERSONAL, -60),
                    ap("Hotel", "02:00:00:00:00:02", WifiSecurity.OPEN, -45),
                    joined = JoinedWifi("Hotel", "02:00:00:00:00:01"),
                ),
                emptyList(),
            )

        val finding = findings.single()
        assertEquals(FindingKind.LOOK_ALIKE_NETWORK, finding.kind)
        assertEquals(FindingConfidence.HIGH, finding.confidence)
        assertEquals(
            FindingReason.LookAlike("Hotel", WifiSecurity.PERSONAL, WifiSecurity.OPEN, joined = true),
            finding.reasons.single(),
        )
        assertEquals(-45, finding.signalDbm)
    }

    @Test
    fun `being connected to the open copy is called out, and copies of other networks are medium`() {
        val onCopy =
            analyzer.analyze(
                scan(
                    ap("Hotel", "02:00:00:00:00:01", WifiSecurity.PERSONAL),
                    ap("Hotel", "02:00:00:00:00:02", WifiSecurity.OPEN),
                    joined = JoinedWifi("Hotel", "02:00:00:00:00:02"),
                ),
                emptyList(),
            ).single()
        val elsewhere =
            analyzer.analyze(
                scan(
                    ap("Cafe", "02:00:00:00:00:01", WifiSecurity.PERSONAL),
                    ap("Cafe", "02:00:00:00:00:02", WifiSecurity.OPEN),
                ),
                emptyList(),
            ).single()

        assertTrue((onCopy.reasons.single() as FindingReason.LookAlike).connectedToWeaker)
        assertEquals(FindingConfidence.MEDIUM, elsewhere.confidence)
    }

    @Test
    fun `mixed security that anyone can join anyway is not a look-alike`() {
        val findings =
            analyzer.analyze(
                scan(
                    ap("Guest", "02:00:00:00:00:01", WifiSecurity.OPEN),
                    ap("Guest", "02:00:00:00:00:02", WifiSecurity.OWE),
                    ap("Staff", "02:00:00:00:00:03", WifiSecurity.PERSONAL),
                    ap("Staff", "02:00:00:00:00:04", WifiSecurity.PERSONAL),
                ),
                emptyList(),
            )

        assertTrue(findings.isEmpty())
    }

    @Test
    fun `personal copy of an enterprise network is a medium look-alike`() {
        val finding =
            analyzer.analyze(
                scan(
                    ap("Corp", "02:00:00:00:00:01", WifiSecurity.ENTERPRISE),
                    ap("Corp", "02:00:00:00:00:02", WifiSecurity.PERSONAL),
                ),
                emptyList(),
            ).single()

        assertEquals(FindingConfidence.MEDIUM, finding.confidence)
    }

    @Test
    fun `devices with video services or HomeKit camera categories are flagged, merged by address`() {
        val devices =
            listOf(
                LanDevice(LanSource.MDNS, "192.168.1.20", "Living", serviceTypes = setOf("_rtsp._tcp")),
                LanDevice(LanSource.SSDP, "192.168.1.20", "", server = "Linux UPnP/1.0 camera"),
                LanDevice(
                    LanSource.MDNS,
                    "192.168.1.21",
                    "Doorbell",
                    setOf("_hap._tcp"),
                    homeKitCategories = setOf("2", "18"),
                ),
                LanDevice(LanSource.MDNS, "192.168.1.22", "Lamp", setOf("_hap._tcp"), homeKitCategories = setOf("5")),
                LanDevice(LanSource.MDNS, "192.168.1.23", "Printer", setOf("_ipp._tcp")),
            )

        val findings = analyzer.analyze(scan(), devices)

        assertEquals(listOf("Living", "Doorbell"), findings.map { it.subject })
        assertTrue(findings.all { it.kind == FindingKind.CAMERA_DEVICE })
        assertEquals(2, findings.first().reasons.size)
        assertEquals(FindingReason.SaysCamera("HomeKit doorbell"), findings[1].reasons.single())
    }

    @Test
    fun `findings are ordered strongest first`() {
        val findings =
            analyzer.analyze(
                scan(ap("my cam", "02:00:00:00:00:01"), ap("Room", "00:aa:01:00:00:09")),
                emptyList(),
            )

        assertEquals(listOf(FindingConfidence.HIGH, FindingConfidence.LOW), findings.map { it.confidence })
    }

    @Test
    fun `nothing suspicious gives no findings`() {
        assertTrue(analyzer.analyze(scan(ap("Hotel", "02:00:00:00:00:01")), emptyList()).isEmpty())
    }

    @Test
    fun `capabilities strings map to security levels`() {
        assertEquals(WifiSecurity.PERSONAL, WifiSecurity.fromCapabilities("[WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS]"))
        assertEquals(WifiSecurity.PERSONAL, WifiSecurity.fromCapabilities("[RSN-SAE-CCMP][ESS]"))
        assertEquals(WifiSecurity.ENTERPRISE, WifiSecurity.fromCapabilities("[WPA2-EAP/SHA1-CCMP][ESS]"))
        assertEquals(WifiSecurity.OWE, WifiSecurity.fromCapabilities("[RSN-OWE-CCMP][ESS]"))
        assertEquals(WifiSecurity.WEP, WifiSecurity.fromCapabilities("[WEP][ESS]"))
        assertEquals(WifiSecurity.OPEN, WifiSecurity.fromCapabilities("[ESS]"))
    }

    @Test
    fun `locally administered bit is read from the first byte`() {
        assertTrue(RoomAnalyzer.isLocallyAdministered("02:11:22:33:44:55"))
        assertTrue(RoomAnalyzer.isLocallyAdministered("DA:11:22:33:44:55"))
        assertFalse(RoomAnalyzer.isLocallyAdministered("00:11:22:33:44:55"))
        assertTrue(RoomAnalyzer.isLocallyAdministered("zz"))
    }
}
