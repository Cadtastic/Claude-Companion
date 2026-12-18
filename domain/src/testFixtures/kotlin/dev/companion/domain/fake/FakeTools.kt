package dev.companion.domain.fake

import dev.companion.domain.model.McpTool
import dev.companion.domain.model.ToolListing
import dev.companion.domain.model.ToolResult
import dev.companion.domain.model.ToolServer
import dev.companion.domain.port.ToolServerClient
import dev.companion.domain.port.ToolServerStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** In-memory [ToolServerStore]. */
class FakeToolServerStore(initial: List<ToolServer> = emptyList()) : ToolServerStore {
    override val servers = MutableStateFlow(initial)

    override suspend fun save(servers: List<ToolServer>) {
        this.servers.value = servers
    }
}

/** Lists [listings] per server id and records every call; [results] maps tool names to results. */
class FakeToolServerClient(
    var listings: Map<String, ToolListing> = emptyMap(),
    var results: Map<String, ToolResult> = emptyMap(),
) : ToolServerClient {
    val lists = mutableListOf<String>()
    val calls = mutableListOf<Triple<String, String, String>>()

    /** Simulated time each listing takes, for deadline tests. */
    var listDelayMillis: Long = 0

    override suspend fun listTools(server: ToolServer): ToolListing {
        lists += server.id
        if (listDelayMillis > 0) delay(listDelayMillis)
        return listings[server.id] ?: ToolListing.Listed(emptyList())
    }

    override suspend fun callTool(server: ToolServer, tool: McpTool, argumentsJson: String): ToolResult {
        calls += Triple(server.id, tool.name, argumentsJson)
        return results[tool.name] ?: ToolResult("ok")
    }
}
