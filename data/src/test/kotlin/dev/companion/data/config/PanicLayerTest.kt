package dev.companion.data.config

import dev.companion.domain.model.PanicSettings
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PanicLayerTest {
    private val modes = SettingsMerger.parse(
        """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" } ] } }""",
    )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `missing panic section uses the domain defaults`() {
        assertEquals(PanicSettings(), merge().panic)
    }

    @Test
    fun `panic fields override one by one and an empty map template turns links off`() {
        val panic =
            merge(
                """{ "panic": { "triggerPresses": 6, "mapUrlTemplate": "" } }""",
                """{ "panic": { "discreet": true } }""",
            ).panic

        assertEquals(6, panic.triggerPresses)
        assertEquals("", panic.mapUrlTemplate)
        assertTrue(panic.discreet)
        assertEquals(PanicSettings().countdownSeconds, panic.countdownSeconds)
    }

    @Test
    fun `too few presses or a non https map link are rejected`() {
        assertFailsWith<ConfigException> { merge("""{ "panic": { "triggerPresses": 2 } }""") }
        assertFailsWith<ConfigException> { merge("""{ "panic": { "mapUrlTemplate": "http://maps.example/{lat}" } }""") }
    }

    @Test
    fun `the committed json matches the defaults`() {
        val dir = File(System.getProperty("companion.configDir"))
        val settings = merge(File(dir, "panic.json").readText().let { """{ "panic": $it }""" })

        assertEquals(PanicSettings(), settings.panic)
    }
}
