package dev.companion.data.config

import kotlinx.serialization.Serializable

/*
 * JSON shapes for one configuration layer (docs/configuration.md). Every field
 * is optional: a layer only states what it overrides. The repo defaults in
 * JSON files in config/ and the on-device overrides use the same shapes.
 */

/** One file's worth of overrides, or the merged on-device override document. */
@Serializable
public data class SettingsLayer(
    val keyMap: KeyMapLayer? = null,
    val modes: ModesLayer? = null,
    val integrations: IntegrationsLayer? = null,
    val history: HistoryLayer? = null,
    val speech: SpeechLayer? = null,
)

/** `config/keymap.json`. A key code of [KeyMapLayer.UNMAPPED] or an empty string means "not mapped". */
@Serializable
public data class KeyMapLayer(
    val ptt: KeyBinding? = null,
    val wheelUp: KeyBinding? = null,
    val wheelDown: KeyBinding? = null,
    val wheelPress: KeyBinding? = null,
    val doublePressWindowMs: Long? = null,
    val longPressMs: Long? = null,
) {
    public companion object {
        public const val UNMAPPED: String = "KEYCODE_TBD"
    }
}

@Serializable
public data class KeyBinding(val keyCode: String)

/** `config/modes.json`. A layer that lists [modes] replaces the whole list. */
@Serializable
public data class ModesLayer(val defaultMode: String? = null, val modes: List<ModeConfig>? = null)

@Serializable
public data class ModeConfig(
    val id: String,
    val name: String,
    val model: String,
    val systemPrompt: String = "",
    val speak: Boolean = true,
    /** One of `low`, `medium`, `high`, `xhigh`, `max`; omitted uses the model default. */
    val effort: String? = null,
    val maxTokens: Long? = null,
    /** Ask the API to retry a refused request on a fallback model. Set false for models without fallback support. */
    val refusalFallback: Boolean = true,
)

/** `config/integrations.json`. An empty [proxyBaseUrl] means "call the Claude API directly". */
@Serializable
public data class IntegrationsLayer(
    val duetBrowserPackage: String? = null,
    val duetUrl: String? = null,
    val duetNotificationOrigin: String? = null,
    val proxyBaseUrl: String? = null,
)

/** `config/history.json`. Omitted fields keep the built-in defaults in [dev.companion.domain.model.HistorySettings]. */
@Serializable
public data class HistoryLayer(
    val persist: Boolean? = null,
    val retentionDays: Int? = null,
    val maxMessagesPerConversation: Int? = null,
    val storeImages: Boolean? = null,
)

/**
 * `config/speech.json` (docs/configuration.md#speech). [sttEngine] is `vosk` or
 * `none`; an empty [ttsEngine] means the system default text-to-speech engine.
 */
@Serializable
public data class SpeechLayer(
    val sttEngine: String? = null,
    val modelUrl: String? = null,
    val modelSha256: String? = null,
    val maxListenMs: Long? = null,
    val ttsEngine: String? = null,
    val ttsRate: Float? = null,
)
