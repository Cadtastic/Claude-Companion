package dev.companion.app.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.companion.data.android.roomcheck.AndroidMulticastAccess
import dev.companion.data.roomcheck.MulticastLanDiscovery
import dev.companion.domain.port.ApiKeyStatus
import dev.companion.domain.port.HardwareInput
import dev.companion.domain.port.LanDiscovery
import dev.companion.domain.port.LlmGateway
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.WifiScanner
import dev.companion.domain.roomcheck.ExplainRoomReport
import dev.companion.domain.roomcheck.RunRoomCheck
import dev.companion.feature.roomcheck.RoomCheckViewModel
import dev.companion.hardware.roomcheck.AndroidWifiScanner

/** Hotel room check (F18, ADR-0024). Nothing here runs until the user starts a check. */
@Module
@InstallIn(SingletonComponent::class)
object RoomCheckModule {
    @Provides
    fun wifiScanner(@ApplicationContext context: Context): WifiScanner = AndroidWifiScanner(context)

    @Provides
    fun lanDiscovery(@ApplicationContext context: Context): LanDiscovery =
        MulticastLanDiscovery(AndroidMulticastAccess(context))

    // Built here rather than with @HiltViewModel so :feature-roomcheck needs no DI framework.
    @Provides
    fun roomCheckViewModel(
        hardware: HardwareInput,
        wifi: WifiScanner,
        lan: LanDiscovery,
        llm: LlmGateway,
        settings: SettingsRepository,
        apiKey: ApiKeyStatus,
    ): RoomCheckViewModel = RoomCheckViewModel(
        hardware,
        RunRoomCheck(wifi, lan, settings),
        ExplainRoomReport(llm, settings),
        settings,
        apiKey,
    )
}
