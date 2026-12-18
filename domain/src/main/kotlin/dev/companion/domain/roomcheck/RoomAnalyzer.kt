package dev.companion.domain.roomcheck

import dev.companion.domain.model.CameraVendor
import dev.companion.domain.model.Finding
import dev.companion.domain.model.FindingKind
import dev.companion.domain.model.FindingReason
import dev.companion.domain.model.LanDevice
import dev.companion.domain.model.RoomCheckSettings
import dev.companion.domain.model.WifiNetwork
import dev.companion.domain.model.WifiScan
import dev.companion.domain.model.WifiSecurity

/**
 * Turns what a room check saw into findings (F18, ADR-0024). Pure: the same
 * scan and settings always give the same findings, strongest first.
 *
 * - **Camera networks:** an access point whose MAC prefix belongs to a camera
 *   or camera-chip maker, or whose name matches a camera pattern (many
 *   cameras run their own hotspot for set-up). Randomised MAC addresses
 *   carry no maker, so only their names are checked.
 * - **Camera devices:** something on the joined network that offers a video
 *   service, calls itself a camera, or has a camera-like name.
 * - **Look-alike networks:** one name, two kinds of security. An open copy of
 *   a password-protected network is the classic evil twin.
 */
public class RoomAnalyzer(private val settings: RoomCheckSettings) {
    private val vendorsByOui: Map<String, CameraVendor> =
        buildMap { settings.vendors.forEach { vendor -> vendor.ouis.forEach { putIfAbsent(it, vendor) } } }

    public fun analyze(wifi: WifiScan, devices: List<LanDevice>): List<Finding> =
        (cameraNetworks(wifi.networks) + lookAlikes(wifi) + cameraDevices(devices))
            .sortedWith(
                compareByDescending<Finding> { it.confidence }
                    .thenBy { it.kind.ordinal }
                    .thenByDescending { it.signalDbm ?: Int.MIN_VALUE },
            )

    private fun cameraNetworks(networks: List<WifiNetwork>): List<Finding> = networks
        .groupBy { it.ssid.ifEmpty { "\u0000" + it.bssid } }
        .mapNotNull { (_, aps) ->
            val reasons = aps.flatMap(::networkReasons).distinct()
            if (reasons.isEmpty()) {
                null
            } else {
                Finding(
                    kind = FindingKind.CAMERA_NETWORK,
                    subject = aps.first().ssid,
                    reasons = reasons,
                    signalDbm = aps.maxOf { it.signalDbm },
                )
            }
        }

    private fun networkReasons(network: WifiNetwork): List<FindingReason> {
        val vendor =
            network.bssid
                .takeUnless(::isLocallyAdministered)
                ?.let { vendorsByOui[ouiOf(it)] }
                ?.let { FindingReason.Vendor(it.name, it.strong) }
        return listOfNotNull(vendor) + nameReasons(network.ssid)
    }

    private fun lookAlikes(wifi: WifiScan): List<Finding> = wifi.networks
        .filter { it.ssid.isNotEmpty() }
        .groupBy { it.ssid }
        .mapNotNull { (ssid, aps) ->
            val stronger = aps.maxOf { it.security }
            val weaker = aps.minOf { it.security }
            if (!differsInWayThatMatters(weaker, stronger)) return@mapNotNull null
            val joined = wifi.joined?.takeIf { it.ssid == ssid }
            val joinedBssid = joined?.bssid?.lowercase()
            val onWeaker = joinedBssid != null && aps.any { it.bssid == joinedBssid && it.security == weaker }
            Finding(
                kind = FindingKind.LOOK_ALIKE_NETWORK,
                subject = ssid,
                reasons = listOf(
                    FindingReason.LookAlike(
                        ssid,
                        stronger,
                        weaker,
                        joined = joined != null,
                        connectedToWeaker = onWeaker,
                    ),
                ),
                signalDbm = aps.filter { it.security == weaker }.maxOf { it.signalDbm },
            )
        }

    private fun cameraDevices(devices: List<LanDevice>): List<Finding> = devices
        .groupBy { it.address }
        .mapNotNull { (_, announcements) ->
            val reasons = announcements.flatMap(::deviceReasons).distinct()
            if (reasons.isEmpty()) {
                null
            } else {
                Finding(
                    kind = FindingKind.CAMERA_DEVICE,
                    subject = announcements.map { it.name }.firstOrNull { it.isNotBlank() }.orEmpty(),
                    reasons = reasons,
                )
            }
        }

    private fun deviceReasons(device: LanDevice): List<FindingReason> {
        val video =
            device.serviceTypes
                .map { it.lowercase().removeSuffix(".").removeSuffix(".local") }
                .filter { it in settings.videoServiceTypes }
                .map { FindingReason.VideoService(it) }
        val homeKit =
            device.homeKitCategories
                .mapNotNull { HOMEKIT_CAMERA_CATEGORIES[it.trim()] }
                .distinct()
                .map { FindingReason.SaysCamera(it) }
        return video + homeKit + nameReasons(device.name) + nameReasons(device.server.orEmpty())
    }

    private fun nameReasons(name: String): List<FindingReason> = if (name.isBlank()) {
        emptyList()
    } else {
        settings.namePatterns
            .filter { it.compiled.containsMatchIn(name) }
            .map { FindingReason.NameMatch(it.label, it.strong) }
    }

    public companion object {
        /** HomeKit accessory category identifiers that mean a camera (HAP `ci` TXT key). */
        private val HOMEKIT_CAMERA_CATEGORIES = mapOf("17" to "HomeKit camera", "18" to "HomeKit doorbell")

        /** HomeKit accessories advertise this mDNS type; the `ci` TXT key says what they are. */
        public const val HOMEKIT_SERVICE: String = "_hap._tcp"

        /** The first three bytes of a MAC address, `aa:bb:cc`. */
        public fun ouiOf(mac: String): String = mac.lowercase().replace('-', ':').take(OUI_LENGTH)

        /**
         * The locally administered bit (second-lowest bit of the first byte) is
         * set on randomised addresses, which belong to no maker.
         */
        public fun isLocallyAdministered(mac: String): Boolean =
            mac.take(2).toIntOrNull(HEX)?.let { it and LOCAL_BIT != 0 } ?: true

        /**
         * Open versus protected always matters. Personal versus Enterprise is
         * kept too: an impostor of a work network often asks for a password
         * instead. Open versus Enhanced Open does not: anyone can join both.
         */
        internal fun differsInWayThatMatters(weaker: WifiSecurity, stronger: WifiSecurity): Boolean =
            weaker != stronger &&
                (weaker.isOpenToAnyone != stronger.isOpenToAnyone || stronger == WifiSecurity.ENTERPRISE)

        private const val OUI_LENGTH = 8
        private const val HEX = 16
        private const val LOCAL_BIT = 0x02
    }
}
