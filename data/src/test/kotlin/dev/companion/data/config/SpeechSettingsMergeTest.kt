package dev.companion.data.config

import dev.companion.domain.model.SpeechSettings
import dev.companion.domain.model.SttEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SpeechSettingsMergeTest {
    private val modes = SettingsMerger.parse(
        """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" } ] } }""",
    )
    private val sha = "ab".repeat(32)

    @Test
    fun `speech is off unless configured`() {
        val settings = SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes))

        assertEquals(SpeechSettings(), settings.speech)
        assertEquals(SttEngine.NONE, settings.speech.sttEngine)
    }

    @Test
    fun `speech fields merge field by field`() {
        val repo =
            SettingsMerger.parse(
                """
                { "speech": { "sttEngine": "vosk", "modelUrl": "https://m.example/a.zip", "modelSha256": "$sha",
                  "ttsEngine": "", "ttsRate": 1.2 } }
                """.trimIndent(),
            )
        val device = SettingsMerger.parse("""{ "speech": { "ttsEngine": "org.example.tts", "maxListenMs": 9000 } }""")

        val speech = SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes, repo, device)).speech

        assertEquals(SttEngine.VOSK, speech.sttEngine)
        assertEquals("https://m.example/a.zip", speech.modelUrl)
        assertEquals(sha, speech.modelSha256)
        assertEquals(9000, speech.maxListenMs)
        assertEquals("org.example.tts", speech.ttsEngine)
        assertEquals(1.2f, speech.ttsRate)
    }

    @Test
    fun `blank tts engine means the system default and hashes are case-insensitive`() {
        val repo =
            SettingsMerger.parse(
                """
                { "speech": { "sttEngine": "VOSK", "modelUrl": "https://m.example/a.zip",
                  "modelSha256": "${sha.uppercase()}", "ttsEngine": " " } }
                """.trimIndent(),
            )

        val speech = SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes, repo)).speech

        assertNull(speech.ttsEngine)
        assertEquals(sha, speech.modelSha256)
    }

    @Test
    fun `invalid speech settings are reported as ConfigException`() {
        val unknownEngine = SettingsMerger.parse("""{ "speech": { "sttEngine": "cloud" } }""")
        val missingHash = SettingsMerger.parse(
            """{ "speech": { "sttEngine": "vosk", "modelUrl": "https://m/a.zip" } }""",
        )

        assertFailsWith<ConfigException> { SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes, unknownEngine)) }
        assertFailsWith<ConfigException> { SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes, missingHash)) }
    }

    private companion object {
        const val MODES = """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" } ] } }"""
    }
}
