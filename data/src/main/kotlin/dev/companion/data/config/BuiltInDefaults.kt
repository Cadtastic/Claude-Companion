package dev.companion.data.config

/**
 * Layer 1: safe, generic values compiled into the app (docs/configuration.md#layers).
 * Everything here can be overridden by the JSON files in `config/` and on-device settings.
 */
public object BuiltInDefaults {
    public val layer: SettingsLayer =
        SettingsLayer(
            keyMap =
            KeyMapLayer(
                wheelUp = KeyBinding("KEYCODE_VOLUME_UP"),
                wheelDown = KeyBinding("KEYCODE_VOLUME_DOWN"),
            ),
            integrations =
            IntegrationsLayer(
                duetBrowserPackage = "org.ironfoxoss.ironfox",
                duetUrl = "https://claude.ai/duet",
                duetNotificationOrigin = "claude.ai",
            ),
        )
}
