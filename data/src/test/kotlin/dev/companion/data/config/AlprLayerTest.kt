package dev.companion.data.config

import dev.companion.domain.model.AlprSettings
import dev.companion.domain.model.DistanceUnits
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AlprLayerTest {
    private val modes = SettingsMerger.parse(
        """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" } ] } }""",
    )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `missing section uses the domain defaults`() {
        assertEquals(AlprSettings(), merge().alpr)
    }

    @Test
    fun `fields override one by one and lists replace`() {
        val alpr =
            merge(
                """{ "alpr": { "alertDistanceMeters": 600, "manufacturers": ["Flock"], "units": "metric" } }""",
                """{ "alpr": { "speak": false, "manufacturers": [" Motorola ", ""] } }""",
            ).alpr

        assertEquals(600, alpr.alertDistanceMeters)
        assertEquals(false, alpr.speak)
        assertEquals(listOf("Motorola"), alpr.manufacturers)
        assertEquals(DistanceUnits.METRIC, alpr.units)
    }

    @Test
    fun `invalid values are rejected`() {
        assertFailsWith<ConfigException> { merge("""{ "alpr": { "overpassUrl": "http://example.com" } }""") }
        assertFailsWith<ConfigException> { merge("""{ "alpr": { "units": "furlongs" } }""") }
        assertFailsWith<ConfigException> { merge("""{ "alpr": { "areaGridMeters": 20000 } }""") }
        assertFailsWith<ConfigException> { merge("""{ "alpr": { "facingToleranceDegrees": 200 } }""") }
    }

    @Test
    fun `the committed json file matches the defaults`() {
        val dir = File(System.getProperty("companion.configDir"))
        val settings = merge(File(dir, "alpr.json").readText().let { """{ "alpr": $it }""" })

        assertEquals(AlprSettings(), settings.alpr)
    }
}
