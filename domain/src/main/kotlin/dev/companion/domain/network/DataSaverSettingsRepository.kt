package dev.companion.domain.network

import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.model.NetworkStatus
import dev.companion.domain.port.ConnectivityMonitor
import dev.companion.domain.port.Outbox
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Settings as they apply right now: [base] adjusted by the data saver
 * ([NetworkPolicy.effectiveSettings]) whenever the network changes. Features
 * read this like any other [SettingsRepository] and never need to know about
 * the network, so Look's camera shrinks photos on mobile data without Look
 * changing (ADR-0018).
 */
public class DataSaverSettingsRepository(
    private val base: SettingsRepository,
    private val monitor: ConnectivityMonitor,
) : SettingsRepository {
    override val settings: Flow<CompanionSettings> =
        combine(base.settings, monitor.connectivity, NetworkPolicy::effectiveSettings).distinctUntilChanged()
}

/** The connection, data saver and queue length together, for the header and the debug screen. */
public fun networkStatus(
    settings: SettingsRepository,
    monitor: ConnectivityMonitor,
    outbox: Outbox,
): Flow<NetworkStatus> = combine(settings.settings, monitor.connectivity, outbox.entries) { current, network, queue ->
    NetworkStatus(
        connectivity = network,
        online = NetworkPolicy.isOnline(network, current.network),
        dataSaver = NetworkPolicy.isSavingData(network, current.network),
        queued = queue.size,
    )
}.distinctUntilChanged()
