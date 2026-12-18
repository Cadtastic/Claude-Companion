package dev.companion.data.config

import dev.companion.domain.model.DevAskSettings
import dev.companion.domain.model.DevPagerSettings
import dev.companion.domain.model.RepoRef
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DevPagerLayerTest {
    private val modes =
        SettingsMerger.parse(
            """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" }, { "id": "b", "name": "B", "model": "n" } ] } }""",
        )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `a missing section uses the domain defaults`() {
        assertEquals(DevPagerSettings(), merge().devPager)
    }

    @Test
    fun `lists replace and nested fields override one by one`() {
        val pager =
            merge(
                """{ "devPager": { "repos": ["octo/app", "octo/lib"], "ask": { "modeId": "b", "logTailLines": 10 } } }""",
                """{ "devPager": { "repos": ["octo/web"], "apiBaseUrl": "https://ghe.example/api/v3/", "ask": { "includeLogTail": false } } }""",
            ).devPager

        assertEquals(listOf(RepoRef("octo", "web")), pager.repos)
        assertEquals("https://ghe.example/api/v3", pager.apiBaseUrl)
        assertEquals("b", pager.ask.modeId)
        assertEquals(10, pager.ask.logTailLines)
        assertEquals(false, pager.ask.includeLogTail)
        assertEquals(DevAskSettings.DEFAULT_PROMPT, pager.ask.prompt)
    }

    @Test
    fun `rejects bad values`() {
        assertFailsWith<ConfigException> { merge("""{ "devPager": { "repos": ["not a repo"] } }""") }
        assertFailsWith<ConfigException> { merge("""{ "devPager": { "apiBaseUrl": "http://api.github.com" } }""") }
        assertFailsWith<ConfigException> { merge("""{ "devPager": { "ask": { "modeId": "missing" } } }""") }
        assertFailsWith<ConfigException> { merge("""{ "devPager": { "refreshMinutes": 0 } }""") }
    }

    @Test
    fun `the committed defaults match the built-in defaults and name no repo or token`() {
        val text = File(System.getProperty("companion.configDir"), "devpager.json").readText()
        val pager =
            SettingsMerger.merge(
                listOf(
                    BuiltInDefaults.layer,
                    modes,
                    SettingsLayer(devPager = SettingsMerger.json.decodeFromString(text)),
                ),
            ).devPager
        assertEquals(DevPagerSettings(), pager)
        assertTrue(
            listOf("\"token\"", "ghp_", "github_pat_").none { it in text.lowercase() },
            "devpager.json must not hold a token",
        )
        assertTrue(pager.repos.isEmpty(), "devpager.json must not name anyone's repositories")
    }
}
