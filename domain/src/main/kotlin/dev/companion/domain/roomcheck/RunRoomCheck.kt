package dev.companion.domain.roomcheck

import dev.companion.domain.model.RoomReport
import dev.companion.domain.port.LanDiscovery
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.WifiScanner
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first

/**
 * One room check (F18, ADR-0024): a Wi-Fi scan and a listen on the joined
 * network, side by side, then [RoomAnalyzer]. Runs only when the user asks;
 * nothing keeps scanning afterwards.
 */
public class RunRoomCheck(
    private val wifi: WifiScanner,
    private val lan: LanDiscovery,
    private val settings: SettingsRepository,
) {
    public suspend operator fun invoke(): RoomReport = coroutineScope {
        val config = settings.settings.first().roomCheck
        val wifiScan = async { wifi.scan(config.wifiScanTimeoutMs) }
        val lanScan = async {
            lan.discover(
                config.listenMs,
                config.sendDiscoveryQueries,
                config.videoServiceTypes + RoomAnalyzer.HOMEKIT_SERVICE,
            )
        }
        val wifiResult = wifiScan.await()
        val lanResult = lanScan.await()
        RoomReport(
            findings = RoomAnalyzer(config).analyze(wifiResult, lanResult.devices),
            wifi = wifiResult,
            lan = lanResult,
        )
    }
}
