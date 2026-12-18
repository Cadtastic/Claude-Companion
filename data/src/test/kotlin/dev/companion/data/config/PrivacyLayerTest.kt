package dev.companion.data.config

import dev.companion.domain.model.GuardedSense
import dev.companion.domain.model.PrivacyGuardSettings
import dev.companion.domain.model.RedactionStyle
import dev.companion.domain.model.RegionKind
import dev.companion.domain.model.UnknownLocationPolicy
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PrivacyLayerTest {
    private val modes = SettingsMerger.parse(
        """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" } ] } }""",
    )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `missing privacy section uses the domain defaults`() {
        assertEquals(PrivacyGuardSettings(), merge().privacy)
    }

    @Test
    fun `fields override one by one and names are case-insensitive`() {
        val privacy =
            merge(
                """{ "privacy": { "style": "Pixelate", "redact": ["face"] } }""",
                """{ "privacy": { "blockInSensitivePlaces": ["camera", "MICROPHONE"], "whenLocationUnknown": "block" } }""",
            ).privacy

        assertEquals(RedactionStyle.PIXELATE, privacy.style)
        assertEquals(setOf(RegionKind.FACE), privacy.redact)
        assertEquals(GuardedSense.entries.toSet(), privacy.blockInSensitivePlaces)
        assertEquals(UnknownLocationPolicy.BLOCK, privacy.whenLocationUnknown)
        assertEquals(PrivacyGuardSettings().faceModel, privacy.faceModel)
    }

    @Test
    fun `a forker can point at their own model`() {
        val sha = "a".repeat(64)
        val privacy = merge(
            """{ "privacy": { "faceModel": { "url": "https://example.org/f.onnx", "sha256": "$sha" } } }""",
        ).privacy
        assertEquals("https://example.org/f.onnx", privacy.faceModel.url)
        assertEquals(sha, privacy.faceModel.sha256)
    }

    @Test
    fun `bad values are rejected`() {
        assertFailsWith<ConfigException> { merge("""{ "privacy": { "style": "blur" } }""") }
        assertFailsWith<ConfigException> { merge("""{ "privacy": { "redact": ["screen"] } }""") }
        assertFailsWith<ConfigException> { merge("""{ "privacy": { "marginPercent": 500 } }""") }
        assertFailsWith<ConfigException> {
            merge(
                """{ "privacy": { "plateModel": { "url": "http://example.org/p.onnx", "sha256": "${"a".repeat(
                    64,
                )}" } } }""",
            )
        }
        assertFailsWith<ConfigException> {
            merge("""{ "privacy": { "plateModel": { "url": "https://example.org/p.onnx", "sha256": "abc" } } }""")
        }
    }

    @Test
    fun `the committed json file matches the defaults`() {
        val dir = File(System.getProperty("companion.configDir"))
        val settings = merge(File(dir, "privacy.json").readText().let { """{ "privacy": $it }""" })
        assertEquals(PrivacyGuardSettings(), settings.privacy)
    }
}
