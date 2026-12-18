package dev.companion.domain.port

import dev.companion.domain.model.LanScan
import dev.companion.domain.model.WifiScan

/** Lists nearby Wi-Fi access points (F18, ADR-0024). An ordinary scan: it never joins or contacts a network. */
public interface WifiScanner {
    /**
     * Asks for a fresh scan and waits up to [timeoutMs] for it. When Android
     * throttles scans, returns the last results it has with
     * [dev.companion.domain.model.WifiScanStatus.CACHED].
     */
    public suspend fun scan(timeoutMs: Long): WifiScan
}

/**
 * Collects mDNS and SSDP announcements on the joined Wi-Fi network for
 * [listenMs] (F18, ADR-0024). With [sendQueries] it also sends the standard
 * multicast discovery queries, asking for the mDNS [serviceTypes] by name
 * (for example `_rtsp._tcp`). It never opens a connection to a device.
 */
public interface LanDiscovery {
    public suspend fun discover(listenMs: Long, sendQueries: Boolean, serviceTypes: Set<String>): LanScan
}
