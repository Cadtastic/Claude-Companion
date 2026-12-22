package dev.companion.data.config

import dev.companion.domain.model.Button
import dev.companion.domain.model.DuetOpenAs
import dev.companion.domain.model.Effort
import dev.companion.domain.model.HistorySettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SettingsMergerTest {
    private val repo =
        SettingsMerger.parse(
            """
            {
              "keyMap": { "ptt": { "keyCode": "KEYCODE_TBD" }, "longPressMs": 600 },
              "modes": {
                "defaultMode": "b",
                "modes": [
                  { "id": "a", "name": "A", "model": "model-a" },
                  { "id": "b", "name": "B", "model": "model-b", "effort": "HIGH", "maxTokens": 1000 }
                ]
              }
            }
            """.trimIndent(),
        )

    @Test
    fun `built-in defaults fill what the repo layer leaves out`() {
        val settings = SettingsMerger.merge(listOf(BuiltInDefaults.layer, repo))

        assertNull(settings.keyMap.keyCodeFor(Button.PTT), "KEYCODE_TBD means unmapped")
        assertEquals("KEYCODE_VOLUME_UP", settings.keyMap.keyCodeFor(Button.WHEEL_UP))
        assertEquals(600, settings.keyMap.longPressMs)
        assertEquals("org.ironfoxoss.ironfox", settings.integrations.duetBrowserPackage)
        assertEquals("b", settings.defaultMode.id)
        assertEquals(Effort.HIGH, settings.defaultMode.effort)
        assertEquals(1000, settings.defaultMode.maxTokens)
    }

    @Test
    fun `later layers win field by field and a mode list replaces the previous one`() {
        val device =
            SettingsMerger.parse(
                """
                {
                  "keyMap": { "ptt": { "keyCode": "KEYCODE_CAMERA" } },
                  "modes": { "modes": [ { "id": "b", "name": "Mine", "model": "model-x" } ] },
                  "integrations": { "proxyBaseUrl": "https://proxy.example" }
                }
                """.trimIndent(),
            )

        val settings = SettingsMerger.merge(listOf(BuiltInDefaults.layer, repo, device))

        assertEquals("KEYCODE_CAMERA", settings.keyMap.keyCodeFor(Button.PTT))
        assertEquals(600, settings.keyMap.longPressMs)
        assertEquals(listOf("b"), settings.modes.map { it.id })
        assertEquals("model-x", settings.defaultMode.model)
        assertEquals("https://proxy.example", settings.integrations.proxyBaseUrl)
        assertEquals("org.ironfoxoss.ironfox", settings.integrations.duetBrowserPackage)
    }

    @Test
    fun `duet opens as a panel by default and can open the full browser`() {
        val defaults = SettingsMerger.merge(listOf(BuiltInDefaults.layer, repo))
        assertEquals(DuetOpenAs.PANEL, defaults.integrations.duetOpenAs)
        val browser = SettingsMerger.parse("""{ "integrations": { "duetOpenAs": "Browser" } }""")
        assertEquals(
            DuetOpenAs.BROWSER,
            SettingsMerger.merge(listOf(BuiltInDefaults.layer, repo, browser)).integrations.duetOpenAs,
        )
        val unknown = SettingsMerger.parse("""{ "integrations": { "duetOpenAs": "webview" } }""")
        assertFailsWith<ConfigException> { SettingsMerger.merge(listOf(BuiltInDefaults.layer, repo, unknown)) }
    }

    @Test
    fun `blank proxy url means direct api`() {
        val layer = SettingsMerger.parse("""{ "integrations": { "proxyBaseUrl": "  " } }""")
        assertNull(SettingsMerger.merge(listOf(BuiltInDefaults.layer, repo, layer)).integrations.proxyBaseUrl)
    }

    @Test
    fun `invalid input is reported as ConfigException`() {
        assertFailsWith<ConfigException> { SettingsMerger.parse("{ not json") }
        assertFailsWith<ConfigException> { SettingsMerger.merge(listOf(BuiltInDefaults.layer)) }
        val insecureDuet = SettingsMerger.parse("""{ "integrations": { "duetUrl": "http://claude.ai/duet" } }""")
        assertFailsWith<ConfigException> { SettingsMerger.merge(listOf(BuiltInDefaults.layer, repo, insecureDuet)) }
        val badEffort = SettingsMerger.parse(
            """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m", "effort": "huge" } ] } }""",
        )
        assertFailsWith<ConfigException> { SettingsMerger.merge(listOf(BuiltInDefaults.layer, badEffort)) }
    }

    @Test
    fun `history settings default to minimal retention and merge field by field`() {
        assertEquals(HistorySettings(), SettingsMerger.merge(listOf(BuiltInDefaults.layer, repo)).history)

        val repoHistory = SettingsMerger.parse("""{ "history": { "retentionDays": 30, "storeImages": true } }""")
        val device = SettingsMerger.parse("""{ "history": { "persist": false } }""")
        val history = SettingsMerger.merge(listOf(BuiltInDefaults.layer, repo, repoHistory, device)).history

        assertEquals(HistorySettings(persist = false, retentionDays = 30, storeImages = true), history)

        val zeroDays = SettingsMerger.parse("""{ "history": { "retentionDays": 0 } }""")
        assertFailsWith<ConfigException> { SettingsMerger.merge(listOf(BuiltInDefaults.layer, repo, zeroDays)) }
    }

    @Test
    fun `layers round-trip through encode and parse`() {
        assertEquals(repo, SettingsMerger.parse(SettingsMerger.encode(repo)))
    }
}
