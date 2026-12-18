package dev.companion.domain.reminders

import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationReminder
import dev.companion.domain.model.Place
import dev.companion.domain.model.Presence
import dev.companion.domain.model.ReminderTrigger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReminderBookTest {
    private val office = Place("p1", "Office", GeoPoint(1.0, 1.0), 150)
    private val gym = Place("p2", "gym", GeoPoint(2.0, 2.0), 150)

    private fun reminder(id: String, placeId: String, trigger: ReminderTrigger = ReminderTrigger.ARRIVE) =
        LocationReminder(id, placeId, "do $id", trigger, 0L)

    @Test
    fun `finds places ignoring case, spacing and a leading article`() {
        val book = ReminderBook(places = listOf(office))
        assertEquals(office, book.findPlace("the  office"))
        assertEquals(office, book.findPlace("My Office "))
        assertNull(book.findPlace("home"))
    }

    @Test
    fun `rejects duplicate names and orphan reminders`() {
        assertFailsWith<IllegalArgumentException> {
            ReminderBook(places = listOf(office, office.copy(id = "x", name = "the office")))
        }
        assertFailsWith<IllegalArgumentException> { ReminderBook(reminders = listOf(reminder("r", "missing"))) }
    }

    @Test
    fun `saving an existing name moves it, keeps id and reminders, and forgets presence`() {
        val book =
            ReminderBook(listOf(office), listOf(reminder("r", "p1")), mapOf("p1" to Presence.INSIDE))
                .savePlace(Place("new", "OFFICE", GeoPoint(5.0, 5.0), 200))
        val saved = book.places.single()
        assertEquals("p1", saved.id)
        assertEquals(GeoPoint(5.0, 5.0), saved.center)
        assertEquals(1, book.reminders.size)
        assertEquals(Presence.UNKNOWN, book.presenceOf("p1"))
    }

    @Test
    fun `presence is kept only for watched places`() {
        val book =
            ReminderBook(listOf(office, gym), listOf(reminder("r", "p1")))
                .withPresence(mapOf("p1" to Presence.INSIDE, "p2" to Presence.INSIDE))
        assertEquals(Presence.INSIDE, book.presenceOf("p1"))
        assertEquals(Presence.UNKNOWN, book.presenceOf("p2"))
        assertEquals(listOf(office), book.watchedPlaces)
        assertEquals(Presence.UNKNOWN, book.removeReminders(setOf("r")).presenceOf("p1"))
    }

    @Test
    fun `a transient place goes when its last reminder does`() {
        val here = Place("h", "Here", GeoPoint(0.0, 0.0), 150, transient = true)
        val book = ReminderBook().savePlace(here).addReminder(reminder("r", "h", ReminderTrigger.LEAVE))
        assertTrue(book.isWatching)
        val after = book.removeReminders(setOf("r"))
        assertTrue(after.places.isEmpty())
        assertFalse(after.isWatching)
    }

    @Test
    fun `removing a place removes its reminders`() {
        val book = ReminderBook(listOf(office, gym), listOf(reminder("a", "p1"), reminder("b", "p2"))).removePlace("p1")
        assertEquals(listOf(gym), book.places)
        assertEquals(listOf("b"), book.reminders.map { it.id })
    }
}
