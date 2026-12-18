package dev.companion.data.config

import dev.companion.domain.model.Button
import dev.companion.domain.model.SttEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LayeredSettingsRepositoryTest {
    /** The committed config/ directory, passed in by the Gradle test task. */
    private val repoConfig =
        ConfigSource { name ->
            File(System.getProperty("companion.configDir"), name).takeIf { it.exists() }?.readText()
        }

    private class MemoryOverrides(initial: String? = null) : SettingsOverrideStore {
        val state = MutableStateFlow(initial)
        override val overrides: Flow<String?> = state

        override suspend fun save(json: String) {
            state.value = json
        }
    }

    @Test
    fun `committed repo defaults parse and are valid`() = runTest {
        val settings = LayeredSettingsRepository(repoConfig, MemoryOverrides()).settings.first()

        assertTrue(settings.modes.isNotEmpty())
        assertEquals("KEYCODE_VOLUME_UP", settings.keyMap.keyCodeFor(Button.WHEEL_UP))
        assertNull(settings.integrations.proxyBaseUrl)
        assertEquals(SttEngine.VOSK, settings.speech.sttEngine)
        for (file in LayeredSettingsRepository.REPO_FILE_NAMES) {
            assertTrue(File(System.getProperty("companion.configDir"), file).exists(), "config/$file missing")
        }
    }

    @Test
    fun `device overrides apply and update live`() = runTest {
        val overrides = MemoryOverrides()
        val repository = LayeredSettingsRepository(repoConfig, overrides)

        overrides.save("""{ "keyMap": { "ptt": { "keyCode": "KEYCODE_CAMERA" } } }""")

        assertEquals("KEYCODE_CAMERA", repository.settings.first().keyMap.keyCodeFor(Button.PTT))
    }

    @Test
    fun `a broken device override is reported and ignored`() = runTest {
        val reported = mutableListOf<ConfigException>()
        val repository =
            LayeredSettingsRepository(repoConfig, MemoryOverrides("{ broken"), onInvalidOverride = {
                reported += it
            })

        val settings = repository.settings.first()

        assertEquals(1, reported.size)
        assertTrue(settings.modes.isNotEmpty())
    }

    @Test
    fun `a broken repo default fails loudly`() = runTest {
        val broken = ConfigSource { name -> if (name == "modes.json") "{ broken" else null }
        assertFailsWith<ConfigException> {
            LayeredSettingsRepository(broken, MemoryOverrides()).settings.first()
        }
    }

    @Test
    fun `an invalid merged repo default is not blamed on the device override`() = runTest {
        val reported = mutableListOf<ConfigException>()
        val badDefault =
            ConfigSource { name ->
                if (name ==
                    "modes.json"
                ) {
                    """{ "defaultMode": "missing", "modes": [ { "id": "a", "name": "A", "model": "m" } ] }"""
                } else {
                    null
                }
            }
        val repository = LayeredSettingsRepository(badDefault, MemoryOverrides("{}"), onInvalidOverride = {
            reported +=
                it
        })

        assertFailsWith<ConfigException> { repository.settings.first() }
        assertTrue(reported.isEmpty())
    }
}
