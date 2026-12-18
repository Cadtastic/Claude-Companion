package dev.companion.domain.alpr

import dev.companion.domain.model.AlprAlert
import dev.companion.domain.model.DistanceUnits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AlprMessagesTest {
    @Test
    fun `single camera with maker, facing you`() {
        val alert = AlprAlert(camera(300.0, manufacturer = "Flock Safety"), 312.0, facingYou = true)
        assertEquals(
            "Flock Safety plate reader ahead, 300 metres, facing you.",
            AlprMessages.spoken(alert, DistanceUnits.METRIC),
        )
    }

    @Test
    fun `several cameras, imperial`() {
        val alert = AlprAlert(camera(300.0), 200.0, facingYou = false, count = 3)
        assertEquals("3 plate readers ahead, nearest 650 feet.", AlprMessages.spoken(alert, DistanceUnits.IMPERIAL))
    }

    @Test
    fun `no maker starts with a capital`() {
        val alert = AlprAlert(camera(300.0), 1_500.0, facingYou = false)
        assertEquals("Plate reader ahead, 1.5 kilometres.", AlprMessages.spoken(alert, DistanceUnits.METRIC))
        assertEquals("Plate reader ahead, 0.9 miles.", AlprMessages.spoken(alert, DistanceUnits.IMPERIAL))
    }

    @Test
    fun `map text is cleaned before it is spoken`() {
        assertEquals("Evil Corp", AlprMessages.cleanName("Evil\u0000 <Corp>"))
        assertNull(AlprMessages.cleanName("<<>>"))
        assertEquals(40, AlprMessages.cleanName("x".repeat(200))!!.length)
    }
}
