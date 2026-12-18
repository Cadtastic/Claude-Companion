package dev.companion.domain.fake

import dev.companion.domain.model.Connectivity
import dev.companion.domain.model.OutboxEntry
import dev.companion.domain.port.ConnectivityMonitor
import dev.companion.domain.port.Outbox
import kotlinx.coroutines.flow.MutableStateFlow

/** Set [connectivity] to move the device between networks. */
class FakeConnectivityMonitor(initial: Connectivity = Connectivity.WIFI) : ConnectivityMonitor {
    override val connectivity: MutableStateFlow<Connectivity> = MutableStateFlow(initial)
}

/** In-memory [Outbox]. Set [failWrites] to simulate a storage failure. */
class InMemoryOutbox(initial: List<OutboxEntry> = emptyList()) : Outbox {
    override val entries: MutableStateFlow<List<OutboxEntry>> = MutableStateFlow(initial)
    var failWrites: Boolean = false
    var cleared: Boolean = false

    override suspend fun add(entry: OutboxEntry) {
        check(!failWrites) { "storage failed" }
        entries.value = entries.value + entry
    }

    override suspend fun update(entry: OutboxEntry) {
        entries.value = entries.value.map { if (it.id == entry.id) entry else it }
    }

    override suspend fun remove(id: String) {
        entries.value = entries.value.filterNot { it.id == id }
    }

    override suspend fun clearAll() {
        cleared = true
        entries.value = emptyList()
    }
}
