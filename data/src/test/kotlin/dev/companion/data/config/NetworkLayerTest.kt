package dev.companion.data.config

import dev.companion.domain.model.DataSaverMode
import dev.companion.domain.model.NetworkSettings
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NetworkLayerTest {
    private val modes =
        SettingsMerger.parse(
            """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" }, { "id": "b", "name": "B", "model": "n" } ] } }""",
        )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `missing network section uses the domain defaults`() {
        assertEquals(NetworkSettings(), merge().network)
    }

    @Test
    fun `nested sections override field by field`() {
        val network =
            merge(
                """{ "network": { "dataSaver": "Always", "saver": { "maxLongEdgePx": 800, "modeId": "b" } } }""",
                """{ "network": { "saver": { "jpegQuality": 60 }, "outbox": { "maxItems": 3, "maxPhotos": 1 } } }""",
                """{ "network": { "requireValidated": false, "outbox": { "queueLook": false } } }""",
            ).network

        assertEquals(DataSaverMode.ALWAYS, network.dataSaver)
        assertEquals(800, network.saver.maxLongEdgePx)
        assertEquals(60, network.saver.jpegQuality)
        assertEquals("b", network.saver.modeId)
        assertEquals(3, network.outbox.maxItems)
        assertEquals(1, network.outbox.maxPhotos)
        assertFalse(network.outbox.queueLook)
        assertTrue(network.outbox.queueQuestions)
        assertFalse(network.requireValidated)
    }

    @Test
    fun `empty saver mode keeps the default mode`() {
        assertNull(merge("""{ "network": { "saver": { "modeId": " " } } }""").network.saver.modeId)
    }

    @Test
    fun `bad values are rejected`() {
        assertFailsWith<ConfigException> { merge("""{ "network": { "dataSaver": "sometimes" } }""") }
        assertFailsWith<ConfigException> { merge("""{ "network": { "saver": { "modeId": "nope" } } }""") }
        assertFailsWith<ConfigException> { merge("""{ "network": { "outbox": { "maxItems": 2, "maxPhotos": 3 } } }""") }
    }

    @Test
    fun `the committed network json parses to the defaults`() {
        val dir = File(System.getProperty("companion.configDir"))
        val layer =
            SettingsLayer(
                network = SettingsMerger.json.decodeFromString(
                    NetworkLayer.serializer(),
                    File(dir, "network.json").readText(),
                ),
            )
        assertEquals(NetworkSettings(), SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes, layer)).network)
    }
}
