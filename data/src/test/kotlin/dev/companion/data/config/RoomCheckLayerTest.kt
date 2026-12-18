package dev.companion.data.config

import dev.companion.domain.model.RoomCheckSettings
import dev.companion.domain.roomcheck.RoomAnalyzer
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoomCheckLayerTest {
    private val modes = SettingsMerger.parse(
        """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" } ] } }""",
    )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `missing section uses the domain defaults`() {
        assertEquals(RoomCheckSettings(), merge().roomCheck)
    }

    @Test
    fun `fields override one by one and lists replace as a whole`() {
        val roomCheck =
            merge(
                """{ "roomCheck": { "listenMs": 3000, "vendors": [ { "name": "A", "ouis": ["00-AA-01"] } ] } }""",
                """{ "roomCheck": { "shareNamesWithClaude": true, "vendors": [ { "name": "B", "confidence": "weak", "ouis": [] } ] } }""",
            ).roomCheck

        assertEquals(3000, roomCheck.listenMs)
        assertTrue(roomCheck.shareNamesWithClaude)
        assertEquals(listOf("B"), roomCheck.vendors.map { it.name })
        assertFalse(roomCheck.vendors.single().strong)
    }

    @Test
    fun `bad values are rejected`() {
        assertFailsWith<ConfigException> { merge("""{ "roomCheck": { "listenMs": 10 } }""") }
        assertFailsWith<ConfigException> { merge("""{ "roomCheck": { "videoServiceTypes": ["rtsp"] } }""") }
        assertFailsWith<ConfigException> { merge("""{ "roomCheck": { "modeId": "nope" } }""") }
        assertFailsWith<ConfigException> {
            merge("""{ "roomCheck": { "namePatterns": [ { "label": "x", "regex": "(" } ] } }""")
        }
        assertFailsWith<ConfigException> {
            merge("""{ "roomCheck": { "vendors": [ { "name": "x", "confidence": "maybe" } ] } }""")
        }
        assertFailsWith<ConfigException> {
            merge("""{ "roomCheck": { "vendors": [ { "name": "x", "ouis": ["zz"] } ] } }""")
        }
    }

    @Test
    fun `the committed roomcheck json parses and has no randomised prefixes`() {
        val text = File(System.getProperty("companion.configDir"), "roomcheck.json").readText()
        val roomCheck = merge("""{ "roomCheck": $text }""").roomCheck

        assertEquals(
            RoomCheckSettings().copy(
                vendors = roomCheck.vendors,
                namePatterns = roomCheck.namePatterns,
                videoServiceTypes = roomCheck.videoServiceTypes,
            ),
            roomCheck,
        )
        assertTrue(roomCheck.vendors.size > 10)
        assertTrue(roomCheck.vendors.flatMap { it.ouis }.none(RoomAnalyzer::isLocallyAdministered))
        assertTrue("_rtsp._tcp" in roomCheck.videoServiceTypes)
        assertTrue(roomCheck.namePatterns.any { it.compiled.containsMatchIn("EZVIZ_D12345678") })
        assertTrue(roomCheck.namePatterns.any { it.compiled.containsMatchIn("MV28604495") })
    }
}
