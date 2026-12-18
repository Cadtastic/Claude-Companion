package dev.companion.data.tools

import dev.companion.domain.model.ToolPermission
import dev.companion.domain.model.ToolRoute
import dev.companion.domain.model.ToolServer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** JSON form of the person's tool servers, sealed as one value by the on-device secret store (ADR-0016). */
public object ToolServersCodec {
    private val json = Json { ignoreUnknownKeys = true }

    public fun encode(servers: List<ToolServer>): String = json.encodeToString(
        Stored.serializer(),
        Stored(
            servers.map { server ->
                StoredServer(
                    id = server.id,
                    url = server.url,
                    token = server.token,
                    route = server.route.name,
                    permissions = server.permissions.mapValues { it.value.name },
                    defaultPermission = server.defaultPermission.name,
                    enabled = server.enabled,
                )
            },
        ),
    )

    /** Decodes [text]. Entries that are unreadable or no longer valid are dropped; a broken document reads as empty. */
    public fun decode(text: String): List<ToolServer> {
        val stored =
            try {
                json.decodeFromString(Stored.serializer(), text)
            } catch (_: SerializationException) {
                return emptyList()
            } catch (_: IllegalArgumentException) {
                return emptyList()
            }
        return stored.servers
            .mapNotNull { it.toServer() }
            .distinctBy { it.id }
    }

    private fun StoredServer.toServer(): ToolServer? = try {
        ToolServer(
            id = id,
            url = url,
            token = token?.takeIf { it.isNotEmpty() },
            route = ToolRoute.valueOf(route),
            permissions = permissions.mapNotNull { (tool, value) -> permission(value)?.let { tool to it } }.toMap(),
            defaultPermission = permission(defaultPermission) ?: ToolPermission.ASK,
            enabled = enabled,
        )
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun permission(value: String): ToolPermission? = ToolPermission.entries.firstOrNull { it.name == value }

    @Serializable
    private data class Stored(val version: Int = 1, val servers: List<StoredServer> = emptyList()) {
        constructor(servers: List<StoredServer>) : this(1, servers)
    }

    @Serializable
    private data class StoredServer(
        val id: String,
        val url: String,
        val token: String? = null,
        val route: String = ToolRoute.DEVICE.name,
        val permissions: Map<String, String> = emptyMap(),
        val defaultPermission: String = ToolPermission.ASK.name,
        val enabled: Boolean = true,
    )
}
