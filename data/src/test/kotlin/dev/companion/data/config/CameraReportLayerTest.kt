package dev.companion.data.config

import dev.companion.domain.model.CameraReportSettings
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class CameraReportLayerTest {
    private val modes = SettingsMerger.parse(
        """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" }, { "id": "b", "name": "B", "model": "m" } ] } }""",
    )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `missing section uses the domain defaults`() {
        assertEquals(CameraReportSettings(), merge().cameraReport)
    }

    @Test
    fun `fields override one by one and an empty mode means the default mode`() {
        val report =
            merge(
                """{ "cameraReport": { "modeId": "b", "maxFixAccuracyMeters": 15 } }""",
                """{ "cameraReport": { "enabled": false, "hashtags": "" } }""",
                """{ "cameraReport": { "modeId": "" } }""",
            ).cameraReport

        assertFalse(report.enabled)
        assertEquals(15, report.maxFixAccuracyMeters)
        assertEquals("", report.hashtags)
        assertEquals(CameraReportSettings.DEFAULT_DISCLOSURE, report.disclosure)
        assertNull(report.modeId)
    }

    @Test
    fun `the api address gets its trailing slash and must be https`() {
        val report =
            merge("""{ "cameraReport": { "apiBaseUrl": "https://master.apis.dev.openstreetmap.org/api/0.6" } }""")
                .cameraReport

        assertEquals("https://master.apis.dev.openstreetmap.org/api/0.6/", report.apiBaseUrl)
        assertFailsWith<ConfigException> {
            merge("""{ "cameraReport": { "apiBaseUrl": "http://api.openstreetmap.org/api/0.6/" } }""")
        }
    }

    @Test
    fun `an unknown mode is rejected`() {
        assertFailsWith<ConfigException> { merge("""{ "cameraReport": { "modeId": "nope" } }""") }
    }

    @Test
    fun `the committed json file matches the defaults`() {
        val dir = File(System.getProperty("companion.configDir"))
        val settings = merge(File(dir, "camerareport.json").readText().let { """{ "cameraReport": $it }""" })

        assertEquals(CameraReportSettings(), settings.cameraReport)
    }
}
