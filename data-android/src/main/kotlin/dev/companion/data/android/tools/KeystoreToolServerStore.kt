package dev.companion.data.android.tools

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.companion.data.android.KeystoreStringSealer
import dev.companion.data.tools.ToolServersCodec
import dev.companion.domain.model.ToolServer
import dev.companion.domain.port.ToolServerStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException

/**
 * The person's MCP servers (F10, ADR-0016): URLs, tokens and per-tool
 * permissions, sealed together under their own Keystore key in the secrets
 * DataStore, which is excluded from backups (docs/configuration.md#secrets).
 */
class KeystoreToolServerStore(private val dataStore: DataStore<Preferences>) : ToolServerStore {
    private val sealer = KeystoreStringSealer(KEY_ALIAS)

    override val servers: Flow<List<ToolServer>> =
        dataStore.data
            .map { prefs -> prefs[SERVERS]?.let(::open).orEmpty() }
            .flowOn(Dispatchers.IO)
            .distinctUntilChanged()

    override suspend fun save(servers: List<ToolServer>) {
        require(servers.map { it.id }.toSet().size == servers.size) { "server ids must be unique" }
        if (servers.isEmpty()) {
            dataStore.edit { it.remove(SERVERS) }
            return
        }
        val sealed = withContext(Dispatchers.IO) { sealer.seal(ToolServersCodec.encode(servers)) }
        dataStore.edit { it[SERVERS] = sealed }
    }

    /** An unreadable value (key invalidated, data damaged) reads as "no servers"; the person adds them again. */
    private fun open(stored: String): List<ToolServer> = try {
        ToolServersCodec.decode(sealer.open(stored))
    } catch (_: GeneralSecurityException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    private companion object {
        const val KEY_ALIAS = "companion_tool_servers"
        val SERVERS = stringPreferencesKey("tool_servers_encrypted")
    }
}
