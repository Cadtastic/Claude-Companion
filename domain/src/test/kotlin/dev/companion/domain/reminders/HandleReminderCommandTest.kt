package dev.companion.domain.reminders

import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.InMemoryLocationReminderStore
import dev.companion.domain.fake.fixAt
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.Place
import dev.companion.domain.model.Presence
import dev.companion.domain.model.ReminderCommand
import dev.companion.domain.model.ReminderOutcome
import dev.companion.domain.model.ReminderSettings
import dev.companion.domain.model.ReminderTrigger
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HandleReminderCommandTest {
    private val office = Place("office", "Office", GeoPoint(1.0, 1.0), 150)
    private val store = InMemoryLocationReminderStore(ReminderBook(places = listOf(office)))
    private val location = FakeLocationSource(current = fixAt(3.0, 4.0, accuracy = 20f))
    private var ids = 0
    private val handle = HandleReminderCommand(store, location, clock = { 42L }, newId = { "id${++ids}" })
    private val settings = ReminderSettings(defaultRadiusMeters = 120, maxPlaces = 3, maxReminders = 2)

    @Test
    fun `sets a reminder at a saved place`() = runTest {
        val outcome = handle(ReminderCommand.Remind("the office", "call Sam", ReminderTrigger.ARRIVE), settings)
        val set = assertIs<ReminderOutcome.ReminderSet>(outcome)
        assertEquals(office, set.place)
        assertEquals("call Sam", set.reminder.text)
        assertEquals(42L, set.reminder.createdAtMillis)
        assertEquals(listOf(set.reminder), store.book.value.reminders)
        assertEquals(0, location.currentFixCalls)
    }

    @Test
    fun `an unknown place lists the saved ones`() = runTest {
        val outcome = handle(ReminderCommand.Remind("gym", "stretch", ReminderTrigger.ARRIVE), settings)
        assertEquals(ReminderOutcome.UnknownPlace("gym", listOf("Office")), outcome)
    }

    @Test
    fun `here makes a transient place already inside`() = runTest {
        val outcome = handle(ReminderCommand.Remind(null, "take keys", ReminderTrigger.LEAVE), settings)
        val set = assertIs<ReminderOutcome.ReminderSet>(outcome)
        assertTrue(set.place.transient)
        assertEquals("Here", set.place.name)
        assertEquals(GeoPoint(3.0, 4.0), set.place.center)
        // 20 m of fix error is below the configured radius, so the radius stays.
        assertEquals(120, set.place.radiusMeters)
        assertEquals(Presence.INSIDE, store.book.value.presenceOf(set.place.id))
        val second = handle(ReminderCommand.Remind(null, "lock door", ReminderTrigger.LEAVE), settings)
        assertEquals("Here 2", assertIs<ReminderOutcome.ReminderSet>(second).place.name)
    }

    @Test
    fun `saves the current position and replaces a place with the same name`() = runTest {
        val saved = assertIs<ReminderOutcome.PlaceSaved>(handle(ReminderCommand.SavePlace("gym"), settings))
        assertEquals("gym", saved.place.name)
        assertEquals(false, saved.replaced)
        val moved = assertIs<ReminderOutcome.PlaceSaved>(handle(ReminderCommand.SavePlace("OFFICE"), settings))
        assertTrue(moved.replaced)
        assertEquals("office", moved.place.id)
        assertEquals("Office", moved.place.name)
        assertEquals(GeoPoint(3.0, 4.0), store.book.value.findPlace("office")!!.center)
    }

    @Test
    fun `no fix or no permission saves nothing`() = runTest {
        location.current = fixAt(3.0, 4.0, accuracy = 900f)
        assertEquals(ReminderOutcome.NoFix, handle(ReminderCommand.SavePlace("gym"), settings))
        location.status = LocationStatus.NO_PERMISSION
        assertEquals(
            ReminderOutcome.LocationUnavailable(LocationStatus.NO_PERMISSION),
            handle(ReminderCommand.SavePlace("gym"), settings),
        )
        assertEquals(1, store.book.value.places.size)
    }

    @Test
    fun `limits are enforced`() = runTest {
        repeat(2) { handle(ReminderCommand.Remind("office", "r$it", ReminderTrigger.ARRIVE), settings) }
        assertEquals(
            ReminderOutcome.LimitReached(2, places = false),
            handle(ReminderCommand.Remind("office", "one more", ReminderTrigger.ARRIVE), settings),
        )
        handle(ReminderCommand.SavePlace("a"), settings)
        handle(ReminderCommand.SavePlace("b"), settings)
        assertEquals(ReminderOutcome.LimitReached(3, places = true), handle(ReminderCommand.SavePlace("c"), settings))
    }

    @Test
    fun `forget and cancel`() = runTest {
        handle(ReminderCommand.Remind("office", "a", ReminderTrigger.ARRIVE), settings)
        assertEquals(ReminderOutcome.Cancelled("Office", 1), handle(ReminderCommand.Cancel("office"), settings))
        handle(ReminderCommand.Remind("office", "b", ReminderTrigger.ARRIVE), settings)
        assertEquals(ReminderOutcome.Cancelled(null, 1), handle(ReminderCommand.Cancel(null), settings))
        handle(ReminderCommand.Remind("office", "c", ReminderTrigger.ARRIVE), settings)
        assertEquals(
            ReminderOutcome.PlaceForgotten("Office", 1),
            handle(ReminderCommand.ForgetPlace("office"), settings),
        )
        assertTrue(store.book.value.places.isEmpty())
    }

    @Test
    fun `disabled, unclear and storage failures`() = runTest {
        assertEquals(ReminderOutcome.Disabled, handle(ReminderCommand.SavePlace("x"), settings.copy(enabled = false)))
        assertEquals(ReminderOutcome.NotUnderstood, handle(ReminderCommand.Unclear, settings))
        store.failUpdates = true
        assertEquals(
            ReminderOutcome.NotSaved,
            handle(ReminderCommand.Remind("office", "x", ReminderTrigger.ARRIVE), settings),
        )
    }

    @Test
    fun `a here place widens with a poor fix`() = runTest {
        location.current = fixAt(3.0, 4.0, accuracy = 150f)
        val set = handle(ReminderCommand.Remind(null, "x", ReminderTrigger.LEAVE), settings)
        assertEquals(300, assertIs<ReminderOutcome.ReminderSet>(set).place.radiusMeters)
    }
}
