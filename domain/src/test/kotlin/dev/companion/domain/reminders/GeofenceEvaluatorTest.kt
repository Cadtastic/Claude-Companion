package dev.companion.domain.reminders

import dev.companion.domain.fake.northOf
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationReminder
import dev.companion.domain.model.Place
import dev.companion.domain.model.Presence
import dev.companion.domain.model.ReminderSettings
import dev.companion.domain.model.ReminderTrigger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GeofenceEvaluatorTest {
    private val center = GeoPoint(47.0, 8.0)
    private val place = Place("p", "Office", center, 150)
    private val arrive = LocationReminder("a", "p", "call Sam", ReminderTrigger.ARRIVE, 0L)
    private val leave = LocationReminder("l", "p", "take keys", ReminderTrigger.LEAVE, 0L)
    private val settings = ReminderSettings(exitHysteresisMeters = 50, maxFixAccuracyMeters = 100)

    private fun book(presence: Presence) =
        ReminderBook(listOf(place), listOf(arrive, leave)).withPresence(mapOf("p" to presence))

    @Test
    fun `distance is about right`() {
        val d = Geo.distanceMeters(center, northOf(center, 1_000.0).point)
        assertTrue(d in 995.0..1_005.0, "got $d")
    }

    @Test
    fun `arriving fires arrive reminders only`() {
        val result = GeofenceEvaluator.evaluate(book(Presence.OUTSIDE), northOf(center, 100.0), settings)!!
        assertEquals(listOf(arrive), result.fired.map { it.reminder })
        assertEquals(mapOf("p" to Presence.INSIDE), result.presence)
        assertEquals(50.0, result.nearestEdgeMeters!!, 2.0)
    }

    @Test
    fun `leaving needs to pass the hysteresis band`() {
        val inBand = GeofenceEvaluator.evaluate(book(Presence.INSIDE), northOf(center, 180.0), settings)!!
        assertTrue(inBand.fired.isEmpty())
        assertTrue(inBand.presence.isEmpty())
        val out = GeofenceEvaluator.evaluate(book(Presence.INSIDE), northOf(center, 220.0), settings)!!
        assertEquals(listOf(leave), out.fired.map { it.reminder })
    }

    @Test
    fun `a first fix only records presence`() {
        val inside = GeofenceEvaluator.evaluate(book(Presence.UNKNOWN), northOf(center, 10.0), settings)!!
        assertTrue(inside.fired.isEmpty())
        assertEquals(mapOf("p" to Presence.INSIDE), inside.presence)
        val band = GeofenceEvaluator.evaluate(book(Presence.UNKNOWN), northOf(center, 180.0), settings)!!
        assertTrue(band.presence.isEmpty())
        val far = GeofenceEvaluator.evaluate(book(Presence.UNKNOWN), northOf(center, 500.0), settings)!!
        assertEquals(mapOf("p" to Presence.OUTSIDE), far.presence)
        assertTrue(far.fired.isEmpty())
    }

    @Test
    fun `a fix's own error can't flip a place`() {
        // 230 m out, but with 90 m of error the device may still be within 200 m.
        val leave = GeofenceEvaluator.evaluate(
            book(Presence.INSIDE),
            northOf(center, 230.0, accuracy = 90f),
            settings,
        )!!
        assertTrue(leave.fired.isEmpty())
        // Lenient settings: a point inside a 150 m circle with 160 m of error says nothing.
        val loose = settings.copy(maxFixAccuracyMeters = 500)
        val arrive = GeofenceEvaluator.evaluate(book(Presence.OUTSIDE), northOf(center, 50.0, accuracy = 160f), loose)!!
        assertTrue(arrive.fired.isEmpty())
    }

    @Test
    fun `inaccurate fixes are ignored`() {
        assertNull(GeofenceEvaluator.evaluate(book(Presence.OUTSIDE), northOf(center, 0.0, accuracy = 150f), settings))
    }

    @Test
    fun `places without reminders are not checked`() {
        val result = GeofenceEvaluator.evaluate(ReminderBook(listOf(place)), northOf(center, 0.0), settings)!!
        assertTrue(result.presence.isEmpty())
        assertNull(result.nearestEdgeMeters)
    }
}
