package dev.companion.domain.fake

import dev.companion.domain.model.LanScan
import dev.companion.domain.model.LanScanStatus
import dev.companion.domain.model.WifiScan
import dev.companion.domain.model.WifiScanStatus
import dev.companion.domain.port.LanDiscovery
import dev.companion.domain.port.WifiScanner

/** Returns [result] and records each timeout it was asked for. */
class FakeWifiScanner(var result: WifiScan = WifiScan(WifiScanStatus.FRESH)) : WifiScanner {
    val timeouts = mutableListOf<Long>()

    override suspend fun scan(timeoutMs: Long): WifiScan {
        timeouts += timeoutMs
        return result
    }
}

/** Returns [result] and records each request. */
class FakeLanDiscovery(var result: LanScan = LanScan(LanScanStatus.DONE)) : LanDiscovery {
    data class Request(val listenMs: Long, val sendQueries: Boolean, val serviceTypes: Set<String>)

    val requests = mutableListOf<Request>()

    override suspend fun discover(listenMs: Long, sendQueries: Boolean, serviceTypes: Set<String>): LanScan {
        requests += Request(listenMs, sendQueries, serviceTypes)
        return result
    }
}
