package dev.companion.data.config

import dev.companion.domain.model.GuardSettings
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GuardLayerTest {
    private val modes = SettingsMerger.parse(
        """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" } ] } }""",
    )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `missing guard section uses the domain defaults`() {
        assertEquals(GuardSettings(), merge().guard)
    }

    @Test
    fun `fields and feature switches override one by one`() {
        val guard =
            merge(
                """{ "guard": { "pauseInSaver": true, "features": { "alpr": false, "trackers": true } } }""",
                """{ "guard": { "awayGraceMs": 0, "features": { "trackers": false } } }""",
            ).guard

        assertTrue(guard.pauseInSaver)
        assertEquals(0, guard.awayGraceMs)
        assertEquals(mapOf("alpr" to false, "trackers" to false), guard.features)
        assertFalse(guard.featureEnabled("alpr"))
        assertTrue(guard.featureEnabled("hotel"))
    }

    @Test
    fun `invalid values are rejected`() {
        assertFailsWith<ConfigException> { merge("""{ "guard": { "homeCheckIntervalMs": 1000 } }""") }
        assertFailsWith<ConfigException> { merge("""{ "guard": { "homeRadiusMeters": 10 } }""") }
    }

    @Test
    fun `the committed json file matches the defaults`() {
        val dir = File(System.getProperty("companion.configDir"))
        val settings = merge(File(dir, "guard.json").readText().let { """{ "guard": $it }""" })

        assertEquals(GuardSettings(), settings.guard)
    }
}
