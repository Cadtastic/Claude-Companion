package dev.companion.data.config

import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException

/** Reads the committed repo defaults (layer 2), for example from Android assets. */
public fun interface ConfigSource {
    /** Contents of `config/<fileName>`, or null when the file does not exist. */
    public suspend fun read(fileName: String): String?
}

/** On-device overrides (layer 3), stored as one [SettingsLayer] JSON document. */
public interface SettingsOverrideStore {
    public val overrides: Flow<String?>

    public suspend fun save(json: String)
}

/**
 * Resolves [CompanionSettings] from built-in defaults, repo defaults and on-device
 * overrides. A broken on-device override is ignored rather than allowed to brick
 * the launcher; a broken repo default is a build problem and fails loudly.
 */
public class LayeredSettingsRepository(
    private val source: ConfigSource,
    private val overrideStore: SettingsOverrideStore,
    private val onInvalidOverride: (ConfigException) -> Unit = {},
) : SettingsRepository {
    override val settings: Flow<CompanionSettings> =
        overrideStore.overrides.map { overrideJson ->
            val base = listOf(BuiltInDefaults.layer) + repoLayers()
            // Validate the shipped defaults on their own first, so their errors are never blamed on the device.
            val defaults = SettingsMerger.merge(base)
            if (overrideJson.isNullOrBlank()) {
                defaults
            } else {
                try {
                    SettingsMerger.merge(base + SettingsMerger.parse(overrideJson))
                } catch (e: ConfigException) {
                    onInvalidOverride(e)
                    defaults
                }
            }
        }

    private suspend fun repoLayers(): List<SettingsLayer> = REPO_FILES.mapNotNull { (file, wrap) ->
        source.read(file)?.let(wrap)
    }

    public companion object {
        /** Repo default files and how each maps onto a [SettingsLayer]. */
        private val REPO_FILES: List<Pair<String, (String) -> SettingsLayer>> =
            listOf(
                "keymap.json" to
                    { text -> SettingsLayer(keyMap = decode(KeyMapLayer.serializer(), text, "keymap.json")) },
                "modes.json" to { text -> SettingsLayer(modes = decode(ModesLayer.serializer(), text, "modes.json")) },
                "integrations.json" to { text ->
                    SettingsLayer(integrations = decode(IntegrationsLayer.serializer(), text, "integrations.json"))
                },
                "history.json" to
                    { text -> SettingsLayer(history = decode(HistoryLayer.serializer(), text, "history.json")) },
                "speech.json" to
                    { text -> SettingsLayer(speech = decode(SpeechLayer.serializer(), text, "speech.json")) },
                "camera.json" to
                    { text -> SettingsLayer(camera = decode(CameraLayer.serializer(), text, "camera.json")) },
                "look.json" to { text -> SettingsLayer(look = decode(LookLayer.serializer(), text, "look.json")) },
                "dock.json" to { text -> SettingsLayer(dock = decode(DockLayer.serializer(), text, "dock.json")) },
                "gestures.json" to
                    { text -> SettingsLayer(gestures = decode(GesturesLayer.serializer(), text, "gestures.json")) },
                "capture.json" to
                    { text -> SettingsLayer(capture = decode(CaptureLayer.serializer(), text, "capture.json")) },
                "devpager.json" to
                    { text -> SettingsLayer(devPager = decode(DevPagerLayer.serializer(), text, "devpager.json")) },
                "network.json" to
                    { text -> SettingsLayer(network = decode(NetworkLayer.serializer(), text, "network.json")) },
                "reminders.json" to
                    { text -> SettingsLayer(reminders = decode(ReminderLayer.serializer(), text, "reminders.json")) },
                "tools.json" to { text -> SettingsLayer(tools = decode(ToolsLayer.serializer(), text, "tools.json")) },
                "power.json" to { text -> SettingsLayer(power = decode(PowerLayer.serializer(), text, "power.json")) },
                "guard.json" to { text -> SettingsLayer(guard = decode(GuardLayer.serializer(), text, "guard.json")) },
                "camerareport.json" to { text ->
                    SettingsLayer(cameraReport = decode(CameraReportLayer.serializer(), text, "camerareport.json"))
                },
                "roomcheck.json" to
                    { text -> SettingsLayer(roomCheck = decode(RoomCheckLayer.serializer(), text, "roomcheck.json")) },
                "trackers.json" to
                    { text -> SettingsLayer(trackers = decode(TrackersLayer.serializer(), text, "trackers.json")) },
                "alpr.json" to { text -> SettingsLayer(alpr = decode(AlprLayer.serializer(), text, "alpr.json")) },
                "panic.json" to { text -> SettingsLayer(panic = decode(PanicLayer.serializer(), text, "panic.json")) },
                "privacy.json" to
                    { text -> SettingsLayer(privacy = decode(PrivacyLayer.serializer(), text, "privacy.json")) },
                "display.json" to
                    { text -> SettingsLayer(display = decode(DisplayLayer.serializer(), text, "display.json")) },
            )

        public val REPO_FILE_NAMES: List<String> = REPO_FILES.map { it.first }

        private fun <T> decode(serializer: KSerializer<T>, text: String, file: String): T = try {
            SettingsMerger.json.decodeFromString(serializer, text)
        } catch (e: SerializationException) {
            throw ConfigException("config/$file is invalid: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw ConfigException("config/$file is invalid: ${e.message}", e)
        }
    }
}
