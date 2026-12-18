package dev.companion.data.config

import dev.companion.domain.model.CaptureSettings
import dev.companion.domain.model.SinkType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class CaptureLayerTest {
    private val modes =
        SettingsMerger.parse(
            """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" }, { "id": "b", "name": "B", "model": "n" } ] } }""",
        )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `missing capture section uses the domain defaults`() {
        assertEquals(CaptureSettings(), merge().capture)
    }

    @Test
    fun `fields override one by one and sinks replace the list`() {
        val capture =
            merge(
                """{ "capture": { "modeId": "b", "sinks": ["local", "webhook"], "instructions": " Tag work items " } }""",
                """{ "capture": { "sinks": ["Email"], "localMaxCaptures": 5, "webhookIncludeTranscript": true } }""",
            ).capture

        assertEquals("b", capture.modeId)
        assertEquals("Tag work items", capture.instructions)
        assertEquals(listOf(SinkType.EMAIL), capture.sinks)
        assertEquals(5, capture.localMaxCaptures)
        assertEquals(true, capture.webhookIncludeTranscript)
    }

    @Test
    fun `empty mode id means the default mode`() {
        assertNull(merge("""{ "capture": { "modeId": " " } }""").capture.modeId)
    }

    @Test
    fun `unknown sinks and modes are rejected`() {
        assertFailsWith<ConfigException> { merge("""{ "capture": { "sinks": ["fax"] } }""") }
        assertFailsWith<ConfigException> { merge("""{ "capture": { "modeId": "nope" } }""") }
        assertFailsWith<ConfigException> { merge("""{ "capture": { "sinks": [] } }""") }
    }
}
