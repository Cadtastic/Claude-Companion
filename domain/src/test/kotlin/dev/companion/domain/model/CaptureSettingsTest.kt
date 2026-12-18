package dev.companion.domain.model

import dev.companion.domain.fake.testSettings
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CaptureSettingsTest {
    @Test
    fun `defaults keep captures on the device only`() {
        val settings = CaptureSettings()
        assertTrue(settings.sinks == listOf(SinkType.LOCAL))
        assertFalse(settings.webhookIncludeTranscript)
    }

    @Test
    fun `rejects empty or repeated sinks and silly limits`() {
        assertFailsWith<IllegalArgumentException> { CaptureSettings(sinks = emptyList()) }
        assertFailsWith<IllegalArgumentException> { CaptureSettings(sinks = listOf(SinkType.LOCAL, SinkType.LOCAL)) }
        assertFailsWith<IllegalArgumentException> { CaptureSettings(localMaxCaptures = 0) }
        assertFailsWith<IllegalArgumentException> { CaptureSettings(maxTokens = 0) }
    }

    @Test
    fun `capture mode must exist`() {
        assertFailsWith<IllegalArgumentException> { testSettings(capture = CaptureSettings(modeId = "missing")) }
        testSettings(capture = CaptureSettings(modeId = "deep"))
    }

    @Test
    fun `destinations accept only https webhooks and one email address`() {
        CaptureDestinations(webhookUrl = "https://hooks.example/abc", webhookToken = "t", emailTo = "me@example.org")
        assertFailsWith<IllegalArgumentException> { CaptureDestinations(webhookUrl = "http://hooks.example") }
        assertFailsWith<IllegalArgumentException> { CaptureDestinations(webhookUrl = "https://") }
        assertFailsWith<IllegalArgumentException> { CaptureDestinations(webhookUrl = "https://user:pw@hooks.example") }
        assertFailsWith<IllegalArgumentException> { CaptureDestinations(webhookUrl = "https://a b.example") }
        assertFailsWith<IllegalArgumentException> { CaptureDestinations(webhookToken = "a\nb") }
        assertFailsWith<IllegalArgumentException> { CaptureDestinations(emailTo = "a@example.org, b@example.org") }
        assertFailsWith<IllegalArgumentException> { CaptureDestinations(emailTo = "not-an-address") }
    }

    @Test
    fun `items need a title`() {
        assertFailsWith<IllegalArgumentException> { CaptureItem(CaptureKind.NOTE, " ") }
        assertFailsWith<IllegalArgumentException> { CaptureItem(CaptureKind.NOTE, "x", due = "") }
    }
}
