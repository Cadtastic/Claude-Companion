package dev.companion.data.roomcheck

import dev.companion.domain.model.LanDevice
import dev.companion.domain.model.LanSource

/**
 * Folds mDNS answers and SSDP announcements into one [LanDevice] per address
 * and source. Bounded, because a busy or hostile network can send a lot.
 */
public class LanDeviceCollector(private val maxDevices: Int = DEFAULT_MAX_DEVICES) {
    private val devices = linkedMapOf<Pair<String, LanSource>, LanDevice>()

    public fun add(address: String, answer: MdnsAnswer) {
        merge(address, LanSource.MDNS) { current ->
            current.copy(
                name = current.name.ifEmpty { answer.names.firstOrNull().orEmpty() },
                serviceTypes = (current.serviceTypes + answer.serviceTypes).take(MAX_TYPES).toSet(),
                txt = (answer.txt + current.txt).entries.take(MAX_TXT).associate { it.key to it.value },
            )
        }
    }

    public fun add(address: String, announcement: SsdpAnnouncement) {
        merge(address, LanSource.SSDP) { current ->
            current.copy(
                name = current.name.ifEmpty { announcement.usn.orEmpty() },
                serviceTypes = (current.serviceTypes + listOfNotNull(announcement.type)).take(MAX_TYPES).toSet(),
                server = current.server ?: announcement.server,
            )
        }
    }

    public fun devices(): List<LanDevice> = devices.values.toList()

    private fun merge(address: String, source: LanSource, update: (LanDevice) -> LanDevice) {
        val key = address to source
        val current = devices[key] ?: if (devices.size >= maxDevices) return else LanDevice(source, address, "")
        devices[key] = update(current)
    }

    private companion object {
        const val DEFAULT_MAX_DEVICES = 200
        const val MAX_TYPES = 32
        const val MAX_TXT = 32
    }
}
