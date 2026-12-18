package dev.companion.data.config

import dev.companion.domain.model.ToolSettings
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ToolsLayerTest {
    private val modes = SettingsMerger.parse(
        """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" } ] } }""",
    )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `missing tools section keeps tools off with the domain defaults`() {
        assertEquals(ToolSettings(), merge().tools)
        assertFalse(merge().tools.enabled)
    }

    @Test
    fun `fields override one by one and empty instructions add nothing`() {
        val tools =
            merge(
                """{ "tools": { "enabled": true, "maxRoundsPerAnswer": 2, "instructions": "" } }""",
                """{ "tools": { "trustReadOnlyHints": true } }""",
            ).tools

        assertTrue(tools.enabled)
        assertEquals(2, tools.maxRoundsPerAnswer)
        assertTrue(tools.trustReadOnlyHints)
        assertEquals("", tools.instructions)
        assertEquals(ToolSettings().confirmTimeoutSeconds, tools.confirmTimeoutSeconds)
    }

    @Test
    fun `out of range values are rejected`() {
        assertFailsWith<ConfigException> { merge("""{ "tools": { "maxRoundsPerAnswer": 0 } }""") }
        assertFailsWith<ConfigException> { merge("""{ "tools": { "confirmTimeoutSeconds": 1 } }""") }
    }

    @Test
    fun `the committed tools json parses and keeps tools off`() {
        val dir = File(System.getProperty("companion.configDir"))
        val tools = merge(File(dir, "tools.json").readText().let { """{ "tools": $it }""" }).tools

        assertFalse(tools.enabled)
        assertEquals(ToolSettings(), tools)
    }
}
