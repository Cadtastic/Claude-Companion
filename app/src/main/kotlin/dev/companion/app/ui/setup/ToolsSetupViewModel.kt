package dev.companion.app.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.data.config.ConfigException
import dev.companion.data.config.SettingsMerger
import dev.companion.data.config.SettingsOverrideStore
import dev.companion.data.config.ToolsLayer
import dev.companion.data.tools.StreamableHttpToolServerClient
import dev.companion.domain.model.McpTool
import dev.companion.domain.model.ToolError
import dev.companion.domain.model.ToolListing
import dev.companion.domain.model.ToolPermission
import dev.companion.domain.model.ToolRoute
import dev.companion.domain.model.ToolServer
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.ToolServerStore
import dev.companion.domain.tools.ToolCatalog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException

/**
 * "Your tools" (F10, ADR-0016): the master switch goes into the on-device
 * settings overrides; servers, tokens and per-tool permissions go into the
 * encrypted tool server store. None of it ever reaches the repo.
 */
@HiltViewModel
class ToolsSetupViewModel
@Inject
constructor(
    private val store: ToolServerStore,
    private val catalog: ToolCatalog,
    private val overrides: SettingsOverrideStore,
    private val settings: SettingsRepository,
) : ViewModel() {
    /** A server as listed, without its token. */
    data class ServerRow(
        val id: String,
        val url: String,
        val route: ToolRoute,
        val hasToken: Boolean,
        val enabled: Boolean,
    )

    /** The server being added or changed. [tools] is null until "Load tools" succeeds. */
    data class Editing(
        val originalId: String? = null,
        val id: String = "",
        val url: String = "",
        val route: ToolRoute = ToolRoute.DEVICE,
        val hasSavedToken: Boolean = false,
        val defaultPermission: ToolPermission = ToolPermission.ASK,
        val permissions: Map<String, ToolPermission> = emptyMap(),
        val tools: List<McpTool>? = null,
    )

    data class State(
        val enabled: Boolean = false,
        val servers: List<ServerRow> = emptyList(),
        val editing: Editing? = null,
        val busy: Boolean = true,
        val message: String? = null,
        val error: Boolean = false,
    )

    private val mutableState = MutableStateFlow(State())
    val state: StateFlow<State> = mutableState.asStateFlow()

    // Saved tokens stay in memory only while this screen is open, so editing a server need not re-enter them.
    private var savedServers: Map<String, ToolServer> = emptyMap()

    init {
        viewModelScope.launch { reload(message = null) }
    }

    fun setEnabled(enabled: Boolean) {
        run(if (enabled) "Tools are on." else "Tools are off; no server is contacted.") {
            val current = SettingsMerger.parse(overrides.overrides.first())
            val tools = (current.tools ?: ToolsLayer()).copy(enabled = enabled)
            overrides.save(SettingsMerger.encode(current.copy(tools = tools)))
        }
    }

    fun add() {
        mutableState.update { it.copy(editing = Editing(), message = null, error = false) }
    }

    fun edit(id: String) {
        viewModelScope.launch {
            val server = safeServers().firstOrNull { it.id == id } ?: return@launch
            mutableState.update {
                it.copy(
                    editing =
                    Editing(
                        originalId = server.id,
                        id = server.id,
                        url = server.url,
                        route = server.route,
                        hasSavedToken = server.token != null,
                        defaultPermission = server.defaultPermission,
                        permissions = server.permissions,
                    ),
                    message = null,
                    error = false,
                )
            }
        }
    }

    fun cancelEdit() {
        mutableState.update { it.copy(editing = null, message = null, error = false) }
    }

    fun update(change: (Editing) -> Editing) {
        mutableState.update { state -> state.copy(editing = state.editing?.let(change)) }
    }

    /** Cycles a tool's permission: ask, auto, off. On the connector route ask is skipped, since nobody can be asked. */
    fun cyclePermission(toolName: String) = update { editing ->
        val current = editing.permissions[toolName] ?: editing.defaultPermission
        editing.copy(permissions = editing.permissions + (toolName to next(current, editing.route)))
    }

    fun cycleDefault() = update { it.copy(defaultPermission = next(it.defaultPermission, it.route)) }

    /** Lists the server's tools with what is typed now, so permissions can be set per tool. */
    fun loadTools(typedToken: String) {
        val editing = mutableState.value.editing ?: return
        val server = build(editing, typedToken) ?: return
        mutableState.update { it.copy(busy = true, message = null, error = false) }
        viewModelScope.launch {
            when (val listing = catalog.list(server)) {
                is ToolListing.Listed -> {
                    update { it.copy(tools = listing.tools) }
                    done("Found ${listing.tools.size} tools.")
                }
                is ToolListing.Failed -> fail(listing.error.describe())
            }
        }
    }

    fun save(typedToken: String) {
        val editing = mutableState.value.editing ?: return
        val server = build(editing, typedToken) ?: return
        run("Saved. Claude can use it from the next question.") {
            val others = safeServers().filter { it.id != editing.originalId }
            if (others.any {
                    it.id == server.id
                }
            ) {
                throw IllegalArgumentException("A server named '${server.id}' already exists.")
            }
            store.save(others + server)
            catalog.invalidate()
            mutableState.update { it.copy(editing = null) }
        }
    }

    fun toggleServer(id: String) {
        run("Saved.") {
            store.save(safeServers().map { if (it.id == id) it.copy(enabled = !it.enabled) else it })
            catalog.invalidate()
        }
    }

    fun delete(id: String) {
        run("Server removed from this device.") {
            store.save(safeServers().filter { it.id != id })
            catalog.invalidate()
            mutableState.update { it.copy(editing = null) }
        }
    }

    /** The server from the form, keeping the saved token when nothing new was typed; null after showing why not. */
    private fun build(editing: Editing, typedToken: String): ToolServer? {
        val id = editing.id.trim()
        if (!ToolServer.ID_PATTERN.matches(id)) {
            fail("Name: lowercase letters, digits or '-', starting with a letter, at most 20.")
            return null
        }
        if (StreamableHttpToolServerClient.secureUrl(editing.url) == null) {
            fail("Use the server's https:// MCP address.")
            return null
        }
        val saved = editing.originalId?.let(savedServers::get)?.takeIf { editing.hasSavedToken }
        val typed = typedToken.trim().ifEmpty { null }
        // A saved token only ever goes back to the host it was typed for.
        if (typed == null &&
            saved?.token != null &&
            !StreamableHttpToolServerClient.sameOrigin(saved.url, editing.url)
        ) {
            fail("The address points to another server now: type its token again, or forget the saved one.")
            return null
        }
        val token = typed ?: saved?.token
        return ToolServer(
            id = id,
            url = editing.url.trim(),
            token = token,
            route = editing.route,
            permissions = editing.permissions,
            defaultPermission = editing.defaultPermission,
        )
    }

    private suspend fun safeServers(): List<ToolServer> = try {
        store.servers.first().also { list -> savedServers = list.associateBy { it.id } }
    } catch (e: IOException) {
        emptyList()
    } catch (e: ProviderException) {
        emptyList()
    }

    private fun next(current: ToolPermission, route: ToolRoute): ToolPermission = when (current) {
        ToolPermission.ASK -> ToolPermission.AUTO
        ToolPermission.AUTO -> ToolPermission.OFF
        ToolPermission.OFF -> if (route == ToolRoute.CONNECTOR) ToolPermission.AUTO else ToolPermission.ASK
    }

    private fun run(done: String, block: suspend () -> Unit) {
        mutableState.update { it.copy(busy = true, message = null, error = false) }
        viewModelScope.launch {
            try {
                block()
                reload(done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                fail(e.message ?: "Invalid server.")
            } catch (e: GeneralSecurityException) {
                fail("Could not store the server securely: ${e.javaClass.simpleName}")
            } catch (e: ProviderException) {
                fail("Could not store the server securely: ${e.javaClass.simpleName}")
            } catch (e: IOException) {
                fail("Could not save: ${e.javaClass.simpleName}")
            } catch (e: ConfigException) {
                fail("On-device settings are invalid: ${e.message}")
            }
        }
    }

    private suspend fun reload(message: String?) {
        val enabled = settings.settings.first().tools.enabled
        val rows = safeServers().map { ServerRow(it.id, it.url, it.route, it.token != null, it.enabled) }
        mutableState.update {
            it.copy(enabled = enabled, servers = rows, busy = false, message = message, error = false)
        }
    }

    private fun done(message: String) {
        mutableState.update { it.copy(busy = false, message = message, error = false) }
    }

    private fun fail(message: String) {
        mutableState.update { it.copy(busy = false, message = message, error = true) }
    }

    private fun ToolError.describe(): String = when (this) {
        ToolError.INSECURE_URL -> "Use the server's https:// MCP address."
        ToolError.UNAUTHORIZED -> "The server refused the token."
        ToolError.NETWORK -> "Could not reach the server."
        ToolError.PROTOCOL -> "The server did not answer like an MCP server. Check the address."
        ToolError.REDIRECTED -> "The server redirected. Use the final address; redirects are not followed."
    }
}
