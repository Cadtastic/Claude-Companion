package dev.companion.domain.panic

import dev.companion.domain.fake.fixAt
import dev.companion.domain.model.PanicEvent
import dev.companion.domain.model.PanicSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PanicMessagesTest {
    private val fix = fixAt(51.50735, -0.12776, accuracy = 12.4f, time = 0)

    private fun build(event: PanicEvent, text: String = "", settings: PanicSettings = PanicSettings()) =
        PanicMessages.build("id", event, 1, 0, text, fix, 42, settings)

    @Test
    fun `the alert uses the user's words, says no emergency service was called and links a map`() {
        val message = build(PanicEvent.ALERT, text = "  Call me.  ")

        assertTrue(message.text.startsWith("Call me.\n"))
        assertTrue(PanicMessages.NO_EMERGENCY_SERVICES in message.text)
        assertTrue("51.50735, -0.12776 (within about 12 m" in message.text)
        assertEquals(
            "https://www.openstreetmap.org/?mlat=51.50735&mlon=-0.12776#map=17/51.50735/-0.12776",
            message.mapUrl,
        )
        assertTrue("Battery 42%." in message.text)
    }

    @Test
    fun `an empty message uses the built-in text`() {
        assertTrue(build(PanicEvent.ALERT).text.startsWith(PanicMessages.DEFAULT_ALERT_TEXT))
    }

    @Test
    fun `safe carries no location`() {
        val message = build(PanicEvent.SAFE)

        assertNull(message.location)
        assertNull(message.mapUrl)
        assertNull(message.batteryPercent)
        assertFalse("51.5" in message.text)
    }

    @Test
    fun `an empty template sends no map link and battery can be left out`() {
        val message = build(PanicEvent.UPDATE, settings = PanicSettings(mapUrlTemplate = "", includeBattery = false))

        assertNull(message.mapUrl)
        assertNull(message.batteryPercent)
        assertFalse("Battery" in message.text)
    }

    @Test
    fun `titles are ascii`() {
        PanicEvent.entries.forEach { event -> assertTrue(PanicMessages.title(event).all { it.code < 128 }) }
    }
}
