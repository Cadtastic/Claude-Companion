package dev.companion.domain.port

import dev.companion.domain.model.Connectivity
import dev.companion.domain.model.OutboxEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** The device's default network (F7, ADR-0018). */
public interface ConnectivityMonitor {
    /** Current state; starts with the best guess available and updates on every change. */
    public val connectivity: StateFlow<Connectivity>
}

/**
 * Durable storage for the offline queue (ADR-0018), oldest entry first.
 * Stored encrypted, since entries hold questions and photos.
 */
public interface Outbox {
    public val entries: Flow<List<OutboxEntry>>

    /** Appends [entry]. Callers enforce limits beforehand ([dev.companion.domain.network.OfflineQueue]). */
    public suspend fun add(entry: OutboxEntry)

    /** Replaces the entry with the same id, if it is still queued. */
    public suspend fun update(entry: OutboxEntry)

    public suspend fun remove(id: String)

    /** Deletes every entry and destroys the encryption key. */
    public suspend fun clearAll()
}
