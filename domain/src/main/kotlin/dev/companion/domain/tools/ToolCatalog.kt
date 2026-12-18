package dev.companion.domain.tools

import dev.companion.domain.model.McpTool
import dev.companion.domain.model.RemoteToolServer
import dev.companion.domain.model.ToolError
import dev.companion.domain.model.ToolListing
import dev.companion.domain.model.ToolPermission
import dev.companion.domain.model.ToolResult
import dev.companion.domain.model.ToolRoute
import dev.companion.domain.model.ToolServer
import dev.companion.domain.model.ToolSettings
import dev.companion.domain.model.ToolSpec
import dev.companion.domain.port.ToolServerClient
import dev.companion.domain.port.ToolServerStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** One tool Claude may use in this answer, and whether the person must approve each use. */
public data class ToolEntry(val server: ToolServer, val tool: McpTool, val needsApproval: Boolean)

/**
 * The tools offered in one answer: [specs] run on the device, [remote] servers
 * are reached by the API's MCP connector. [unavailable] names servers whose
 * tools could not be listed this time.
 */
public class ToolSet internal constructor(
    public val specs: List<ToolSpec>,
    public val remote: List<RemoteToolServer>,
    public val unavailable: List<String>,
    private val entries: Map<String, ToolEntry>,
) {
    public val isEmpty: Boolean get() = specs.isEmpty() && remote.isEmpty()

    /** The tool behind a name Claude used, or null for a name this set never offered. */
    public fun resolve(name: String): ToolEntry? = entries[name]

    public companion object {
        public val EMPTY: ToolSet = ToolSet(emptyList(), emptyList(), emptyList(), emptyMap())
    }
}

/**
 * Builds the [ToolSet] for an answer from the person's servers (ADR-0016) and
 * runs the tools Claude picks.
 *
 * - Servers on the device route are listed in parallel; a list is reused for
 *   [ToolSettings.listCacheMinutes] so each question does not wait on every
 *   server. A server that cannot be listed is left out of that answer.
 * - Tool names are prefixed with the server id (`home__light_on`) so two
 *   servers can offer tools with the same name, and cleaned to what the API
 *   accepts.
 * - [ToolPermission.OFF] tools are never offered. Everything else is offered
 *   and marked with whether the person must approve it ([ToolPolicy]).
 */
public class ToolCatalog(
    private val store: ToolServerStore,
    private val client: ToolServerClient,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Longest wait for one server's list before a question; a slow server is left out of that answer. */
    private val listDeadlineMillis: Long = 4_000,
    /** How long an unreachable server is skipped before it is tried again. */
    private val failureCacheMillis: Long = 60_000,
) {
    private class Cached(val server: ToolServer, val listing: ToolListing, val atMillis: Long)

    private val mutex = Mutex()
    private val cache = mutableMapOf<String, Cached>()

    /** The tools to offer now; [ToolSet.EMPTY] when tools are turned off. */
    public suspend fun snapshot(settings: ToolSettings): ToolSet {
        if (!settings.enabled) return ToolSet.EMPTY
        val servers = store.servers.first().filter { it.enabled }
        if (servers.isEmpty()) return ToolSet.EMPTY

        val listings = listDeviceServers(servers.filter { it.route == ToolRoute.DEVICE }, settings)
        val specs = mutableListOf<ToolSpec>()
        val entries = mutableMapOf<String, ToolEntry>()
        val unavailable = mutableListOf<String>()
        for (server in servers) {
            when (server.route) {
                ToolRoute.DEVICE -> {
                    when (val listing = listings.getValue(server.id)) {
                        is ToolListing.Failed -> unavailable += server.id
                        is ToolListing.Listed -> addTools(server, listing.tools, settings, specs, entries)
                    }
                }
                ToolRoute.CONNECTOR -> Unit
            }
        }
        val remote = servers.filter { it.route == ToolRoute.CONNECTOR }.map(::toRemote).filter { it.hasEnabledTools }
        return ToolSet(specs, remote, unavailable, entries)
    }

    /** Runs [entry] with [argumentsJson]. Never throws for server failures. */
    public suspend fun call(entry: ToolEntry, argumentsJson: String): ToolResult =
        client.callTool(entry.server, entry.tool, argumentsJson)

    /** Lists one server's tools now, bypassing the cache (the setup screen's "Load tools"). */
    public suspend fun list(server: ToolServer): ToolListing {
        val listing = client.listTools(server)
        remember(server, listing)
        return listing
    }

    private suspend fun remember(server: ToolServer, listing: ToolListing) {
        mutex.withLock { cache[server.id] = Cached(server, listing, clock()) }
    }

    /** Forgets every cached list, for example after the servers changed. */
    public suspend fun invalidate() {
        mutex.withLock { cache.clear() }
    }

    private suspend fun listDeviceServers(servers: List<ToolServer>, settings: ToolSettings): Map<String, ToolListing> {
        val maxAgeMillis = settings.listCacheMinutes * MILLIS_PER_MINUTE
        val now = clock()
        val fresh =
            mutex.withLock {
                servers
                    .mapNotNull { server ->
                        cache[server.id]
                            ?.takeIf { it.server == server && now - it.atMillis < it.maxAge(maxAgeMillis) }
                            ?.let { server.id to it.listing }
                    }.toMap()
            }
        val stale = servers.filter { it.id !in fresh }
        val listed =
            coroutineScope {
                stale
                    .map { server ->
                        async {
                            val listing =
                                withTimeoutOrNull(listDeadlineMillis) { client.listTools(server) }
                                    ?: ToolListing.Failed(ToolError.NETWORK, "no answer in time")
                            remember(server, listing)
                            server.id to listing
                        }
                    }.awaitAll()
            }.toMap()
        return fresh + listed
    }

    private fun Cached.maxAge(listedMaxAgeMillis: Long): Long =
        if (listing is ToolListing.Listed) listedMaxAgeMillis else failureCacheMillis

    private fun addTools(
        server: ToolServer,
        tools: List<McpTool>,
        settings: ToolSettings,
        specs: MutableList<ToolSpec>,
        entries: MutableMap<String, ToolEntry>,
    ) {
        for (tool in tools) {
            val permission = server.permissionOf(tool.name)
            if (permission == ToolPermission.OFF) continue
            val name = ToolNames.unique(ToolNames.qualify(server.id, tool.name), entries.keys)
            entries[name] = ToolEntry(server, tool, ToolPolicy.needsApproval(permission, tool, settings))
            specs += ToolSpec(name, describe(server, tool), tool.inputSchemaJson)
        }
    }

    private fun describe(server: ToolServer, tool: McpTool): String {
        val text = buildString {
            append("[").append(server.id).append("] ")
            if (!tool.title.isNullOrBlank() && tool.title != tool.name) append(tool.title).append(". ")
            append(tool.description.ifBlank { tool.name })
        }
        return text.take(MAX_DESCRIPTION_CHARS)
    }

    private fun toRemote(server: ToolServer): RemoteToolServer = RemoteToolServer(
        name = server.id,
        url = server.url.trim(),
        token = server.token,
        // No one can be asked on this route, so only AUTO turns a tool on (ADR-0016).
        defaultEnabled = server.defaultPermission == ToolPermission.AUTO,
        toolEnabled = server.permissions.mapValues { (_, permission) -> permission == ToolPermission.AUTO },
    )

    private companion object {
        const val MILLIS_PER_MINUTE = 60_000L
        const val MAX_DESCRIPTION_CHARS = 1_024
    }
}

/** Who approves what (ADR-0016). */
public object ToolPolicy {
    public fun needsApproval(permission: ToolPermission, tool: McpTool, settings: ToolSettings): Boolean =
        when (permission) {
            ToolPermission.AUTO -> false
            ToolPermission.OFF -> true
            ToolPermission.ASK -> !(settings.trustReadOnlyHints && tool.readOnlyHint && !tool.destructiveHint)
        }
}

/** Tool names as the Claude API accepts them: 1-64 of `a-z A-Z 0-9 _ -`. */
public object ToolNames {
    private const val MAX_LENGTH = 64
    private const val SEPARATOR = "__"
    private val INVALID = Regex("[^a-zA-Z0-9_-]")

    public fun qualify(serverId: String, toolName: String): String {
        val cleaned = INVALID.replace(toolName, "_").ifEmpty { "tool" }
        return (serverId + SEPARATOR + cleaned).take(MAX_LENGTH)
    }

    /** [name], or [name] with a numeric suffix when it is already [taken]. */
    public fun unique(name: String, taken: Set<String>): String {
        if (name !in taken) return name
        var n = 2
        while (true) {
            val suffix = "_$n"
            val candidate = name.take(MAX_LENGTH - suffix.length) + suffix
            if (candidate !in taken) return candidate
            n++
        }
    }
}
