package dev.companion.domain.tools

import dev.companion.domain.fake.FakeToolServerClient
import dev.companion.domain.fake.FakeToolServerStore
import dev.companion.domain.model.McpTool
import dev.companion.domain.model.ToolError
import dev.companion.domain.model.ToolListing
import dev.companion.domain.model.ToolPermission
import dev.companion.domain.model.ToolRoute
import dev.companion.domain.model.ToolServer
import dev.companion.domain.model.ToolSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ToolCatalogTest {
    private val on = ToolSettings(enabled = true)
    private val lights = McpTool("light.turn_on", title = "Turn on a light", description = "Turns on a light.")
    private val state =
        McpTool("get_state", description = "Reads a state.", readOnlyHint = true, destructiveHint = false)
    private val reboot = McpTool("reboot", description = "Reboots.")
    private var now = 0L

    private val home =
        ToolServer(
            id = "home",
            url = "https://home.example/api/mcp",
            token = "secret",
            permissions = mapOf("reboot" to ToolPermission.OFF, "get_state" to ToolPermission.AUTO),
        )
    private val store = FakeToolServerStore(listOf(home))
    private val client = FakeToolServerClient(mapOf("home" to ToolListing.Listed(listOf(lights, state, reboot))))
    private val catalog = ToolCatalog(store, client, clock = { now })

    @Test
    fun `offers nothing and contacts no server when tools are off`() = runTest {
        assertSame(ToolSet.EMPTY, catalog.snapshot(ToolSettings(enabled = false)))
        assertEquals(emptyList(), client.lists)
    }

    @Test
    fun `prefixes names with the server, cleans them and leaves out tools that are off`() = runTest {
        val set = catalog.snapshot(on)

        assertEquals(listOf("home__light_turn_on", "home__get_state"), set.specs.map { it.name })
        assertEquals("[home] Turn on a light. Turns on a light.", set.specs.first().description)
        assertEquals(lights, set.resolve("home__light_turn_on")?.tool)
        assertNull(set.resolve("home__reboot"))
    }

    @Test
    fun `ask tools need approval and auto tools do not`() = runTest {
        val set = catalog.snapshot(on)

        assertTrue(set.resolve("home__light_turn_on")!!.needsApproval)
        assertFalse(set.resolve("home__get_state")!!.needsApproval)
    }

    @Test
    fun `read-only hints only skip approval when the person trusts them`() = runTest {
        store.servers.value = listOf(home.copy(permissions = emptyMap()))

        assertTrue(catalog.snapshot(on).resolve("home__get_state")!!.needsApproval)
        catalog.invalidate()
        assertFalse(catalog.snapshot(on.copy(trustReadOnlyHints = true)).resolve("home__get_state")!!.needsApproval)
        // A tool that may be destructive is always asked about.
        assertTrue(catalog.snapshot(on.copy(trustReadOnlyHints = true)).resolve("home__reboot")!!.needsApproval)
    }

    @Test
    fun `reuses a tool list until it expires or the server changes`() = runTest {
        catalog.snapshot(on)
        now += 9 * 60_000L
        catalog.snapshot(on)
        assertEquals(1, client.lists.size)

        now += 2 * 60_000L
        catalog.snapshot(on)
        assertEquals(2, client.lists.size)

        store.servers.value = listOf(home.copy(token = "new"))
        catalog.snapshot(on)
        assertEquals(3, client.lists.size)
    }

    @Test
    fun `a server that cannot be listed is left out`() = runTest {
        client.listings = mapOf("home" to ToolListing.Failed(ToolError.NETWORK))

        val set = catalog.snapshot(on)

        assertTrue(set.isEmpty)
        assertEquals(listOf("home"), set.unavailable)
    }

    @Test
    fun `connector servers enable only tools set to auto and are never listed by the device`() = runTest {
        val remote =
            ToolServer(
                id = "work",
                url = "https://work.example/mcp",
                route = ToolRoute.CONNECTOR,
                permissions = mapOf("search" to ToolPermission.AUTO, "send" to ToolPermission.ASK),
            )
        store.servers.value = listOf(remote, remote.copy(id = "idle", permissions = emptyMap()))

        val set = catalog.snapshot(on)

        assertEquals(emptyList(), client.lists)
        val server = set.remote.single()
        assertEquals("work", server.name)
        assertFalse(server.defaultEnabled)
        assertEquals(mapOf("search" to true, "send" to false), server.toolEnabled)
        assertFalse(server.toString().contains("secret"))
    }

    @Test
    fun `disabled servers are skipped`() = runTest {
        store.servers.value = listOf(home.copy(enabled = false))

        assertTrue(catalog.snapshot(on).isEmpty)
        assertEquals(emptyList(), client.lists)
    }

    @Test
    fun `names stay within the API limit and unique`() {
        val long = ToolNames.qualify("home", "x".repeat(100))
        assertEquals(64, long.length)
        assertEquals(long.take(62) + "_2", ToolNames.unique(long, setOf(long)))
        assertEquals("home__a_b_c", ToolNames.qualify("home", "a.b c"))
    }

    @Test
    fun `server tokens are not printed`() {
        assertFalse(home.toString().contains("secret"))
    }

    @Test
    fun `an unreachable server is skipped for a minute instead of slowing every question`() = runTest {
        client.listings = mapOf("home" to ToolListing.Failed(ToolError.NETWORK))

        assertEquals(listOf("home"), catalog.snapshot(on).unavailable)
        now += 30_000
        assertEquals(listOf("home"), catalog.snapshot(on).unavailable)
        assertEquals(1, client.lists.size)

        now += 31_000
        catalog.snapshot(on)
        assertEquals(2, client.lists.size)
    }

    @Test
    fun `a slow server is left out of this answer once the deadline passes`() = runTest {
        client.listDelayMillis = 10_000

        val set = catalog.snapshot(on)

        assertEquals(listOf("home"), set.unavailable)
        assertTrue(set.specs.isEmpty())
    }
}
