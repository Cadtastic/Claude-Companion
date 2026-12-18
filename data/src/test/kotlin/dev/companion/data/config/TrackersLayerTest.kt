package dev.companion.data.config

import dev.companion.domain.model.ScanPower
import dev.companion.domain.model.TrackerKind
import dev.companion.domain.model.TrackerSettings
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TrackersLayerTest {
    private val modes = SettingsMerger.parse(
        """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" } ] } }""",
    )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `missing trackers section uses the domain defaults`() {
        assertEquals(TrackerSettings(), merge().trackers)
    }

    @Test
    fun `fields override one by one and kinds replace the whole list`() {
        val trackers =
            merge(
                """{ "trackers": { "kinds": ["tile", "find_my"], "scanPower": "balanced", "minPlaces": 4 } }""",
                """{ "trackers": { "kinds": ["SmartTag"], "includeNearOwner": true } }""",
            ).trackers

        assertEquals(setOf(TrackerKind.SMARTTAG), trackers.kinds)
        assertEquals(ScanPower.BALANCED, trackers.scanPower)
        assertEquals(4, trackers.minPlaces)
        assertTrue(trackers.includeNearOwner)
    }

    @Test
    fun `invalid values are rejected`() {
        assertFailsWith<ConfigException> { merge("""{ "trackers": { "kinds": ["airtag"] } }""") }
        assertFailsWith<ConfigException> { merge("""{ "trackers": { "scanPower": "max" } }""") }
        assertFailsWith<ConfigException> { merge("""{ "trackers": { "minPlaces": 1 } }""") }
        assertFailsWith<ConfigException> { merge("""{ "trackers": { "scanWindowMs": 1000 } }""") }
        assertFailsWith<ConfigException> { merge("""{ "trackers": { "minRssiDbm": 10 } }""") }
    }

    @Test
    fun `the committed json file matches the defaults`() {
        val dir = File(System.getProperty("companion.configDir"))
        val settings = merge(File(dir, "trackers.json").readText().let { """{ "trackers": $it }""" })

        assertEquals(TrackerSettings(), settings.trackers)
    }
}
