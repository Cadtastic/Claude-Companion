package dev.companion.domain.port

import dev.companion.domain.model.McpTool
import dev.companion.domain.model.ToolApproval
import dev.companion.domain.model.ToolListing
import dev.companion.domain.model.ToolResult
import dev.companion.domain.model.ToolServer
import kotlinx.coroutines.flow.Flow

/** The person's MCP servers, sealed on the device (ADR-0016). */
public interface ToolServerStore {
    /** Servers in the order the person added them; empty when none are set or the stored value is unreadable. */
    public val servers: Flow<List<ToolServer>>

    /** Replaces the whole list. Ids must be unique. */
    public suspend fun save(servers: List<ToolServer>)
}

/**
 * Talks MCP to one server. Implementations never throw for server or network
 * failures: listing returns [ToolListing.Failed] and calls return an error
 * [ToolResult].
 */
public interface ToolServerClient {
    public suspend fun listTools(server: ToolServer): ToolListing

    /** Runs [tool] with [argumentsJson] (a JSON object). */
    public suspend fun callTool(server: ToolServer, tool: McpTool, argumentsJson: String): ToolResult
}

/**
 * Asks the person whether a tool may run. Returns false for "no", for no answer, and when nobody can be asked.
 * An implementation declines once [ToolApproval.timeoutMillis] has passed after the question was fully
 * presented; the caller only adds a generous outer guard.
 */
public fun interface ToolApprover {
    public suspend fun approve(approval: ToolApproval): Boolean

    public companion object {
        /** For flows with nobody to ask: every tool that needs approval is declined. */
        public val DENY_ALL: ToolApprover = ToolApprover { false }
    }
}
