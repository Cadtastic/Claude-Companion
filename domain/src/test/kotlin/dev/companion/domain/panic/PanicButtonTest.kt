package dev.companion.domain.panic

import dev.companion.domain.fake.FakeHardwareInput
import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakePanicFeedback
import dev.companion.domain.fake.FakePanicSender
import dev.companion.domain.fake.FakePinHasher
import dev.companion.domain.fake.FakePowerMonitor
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.InMemoryPanicStore
import dev.companion.domain.fake.fixAt
import dev.companion.domain.fake.testContact
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.ActiveAlert
import dev.companion.domain.model.ContactDelivery
import dev.companion.domain.model.DeliveryOutcome
import dev.companion.domain.model.EndResult
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.PanicEvent
import dev.companion.domain.model.PanicSettings
import dev.companion.domain.model.PanicSetup
import dev.companion.domain.model.PanicState
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PanicButtonTest {
    private val hasher = FakePinHasher()
    private val twoContacts = PanicSetup(contacts = listOf(testContact("a"), testContact("b")))

    private class Harness(
        val button: PanicButton,
        val store: InMemoryPanicStore,
        val sender: FakePanicSender,
        val location: FakeLocationSource,
        val feedback: FakePanicFeedback,
        val wipes: () -> Int,
    )

    private fun TestScope.harness(
        setup: PanicSetup = twoContacts,
        panic: PanicSettings = PanicSettings(),
        store: InMemoryPanicStore = InMemoryPanicStore(setup),
        sender: FakePanicSender = FakePanicSender(),
    ): Harness {
        val location = FakeLocationSource(current = fixAt(51.5, -0.12))
        val feedback = FakePanicFeedback()
        var wiped = 0
        val button =
            PanicButton(
                store = store,
                sender = sender,
                hasher = hasher,
                location = location,
                power = FakePowerMonitor(),
                settings = FakeSettingsRepository(testSettings().copy(panic = panic)),
                feedback = feedback,
                wipe = DuressWipe(listOf({ wiped++ })),
                scope = backgroundScope,
                now = { BASE + testScheduler.currentTime },
                newId = { "alert-1" },
                hashContext = EmptyCoroutineContext,
            )
        runCurrent()
        return Harness(button, store, sender, location, feedback) { wiped }
    }

    /** Triggers and lets the default 5 s countdown run out. */
    private suspend fun TestScope.startAlert(h: Harness) {
        assertEquals(TriggerResult.STARTED, h.button.trigger())
        advanceTimeBy(5_000)
        runCurrent()
    }

    @Test
    fun `nothing happens without contacts`() = runTest {
        val h = harness(setup = PanicSetup())

        assertEquals(PanicState.NotSetUp, h.button.state.value)
        assertEquals(TriggerResult.NOT_SET_UP, h.button.trigger())
        advanceTimeBy(60_000)
        assertTrue(h.sender.attempts.isEmpty())
    }

    @Test
    fun `countdown ticks, then the alert goes to every contact with location`() = runTest {
        val h = harness()

        assertEquals(TriggerResult.STARTED, h.button.trigger())
        runCurrent()
        assertEquals(PanicState.CountingDown(5, discreet = false), h.button.state.value)
        assertTrue(h.sender.attempts.isEmpty())

        advanceTimeBy(5_000)
        runCurrent()

        assertEquals(5, h.feedback.ticks)
        for (id in listOf("a", "b")) {
            val alert = h.sender.delivered(id).single()
            assertEquals(PanicEvent.ALERT, alert.event)
            assertEquals(1, alert.sequence)
            assertNotNull(alert.location)
            assertTrue(PanicMessages.NO_EMERGENCY_SERVICES in alert.text)
        }
        val state = assertIs<PanicState.Active>(h.button.state.value)
        assertTrue(state.deliveries.all { it.status == ContactDelivery.Status.DELIVERED })
        assertEquals(1, h.feedback.sent)
        assertTrue(h.store.alert!!.alertDelivered)
    }

    @Test
    fun `cancelling the countdown sends nothing`() = runTest {
        val h = harness()
        h.button.trigger()
        advanceTimeBy(2_000)

        assertTrue(h.button.cancelCountdown())
        advanceTimeBy(60_000)

        assertTrue(h.sender.attempts.isEmpty())
        assertEquals(PanicState.Idle, h.button.state.value)
        assertNull(h.store.alert)
    }

    @Test
    fun `a second trigger while counting down is ignored`() = runTest {
        val h = harness()
        h.button.trigger()
        runCurrent()

        assertEquals(TriggerResult.ALREADY_RUNNING, h.button.trigger())
    }

    @Test
    fun `location updates follow until the maximum duration, then an expired message`() = runTest {
        val h = harness(panic = PanicSettings(updateIntervalSeconds = 60, maxDurationMinutes = 3))
        startAlert(h)

        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(listOf(PanicEvent.ALERT, PanicEvent.UPDATE), h.sender.delivered("a").map { it.event })

        advanceTimeBy(3 * 60_000L)
        runCurrent()

        val events = h.sender.delivered("a").map { it.event }
        assertEquals(PanicEvent.EXPIRED, events.last())
        assertEquals(1, events.count { it == PanicEvent.EXPIRED })
        assertEquals((1..events.size).toList(), h.sender.delivered("a").map { it.sequence })
        assertEquals(PanicState.Idle, h.button.state.value)
        assertNull(h.store.alert)
    }

    @Test
    fun `without a quick fix the alert goes at once and an update follows`() = runTest {
        val h = harness()
        h.location.current = null
        startAlert(h)

        val sent = h.sender.delivered("a")
        assertEquals(PanicEvent.ALERT, sent.first().event)
        assertNull(sent.first().location)
        assertTrue("Location not available." in sent.first().text)
        assertEquals(PanicEvent.UPDATE, sent[1].event)
    }

    @Test
    fun `the safe PIN ends the alert`() = runTest {
        val setup = twoContacts.copy(safePin = hasher.hash("1111"))
        val h = harness(setup = setup)
        startAlert(h)

        assertEquals(EndResult.WRONG_PIN, h.button.end("2222"))
        assertIs<PanicState.Active>(h.button.state.value)
        assertEquals(EndResult.ENDED, h.button.end("1111"))
        runCurrent()

        assertEquals(PanicEvent.SAFE, h.sender.delivered("a").last().event)
        assertNull(h.sender.delivered("a").last().location)
        assertEquals(PanicState.Idle, h.button.state.value)
        advanceTimeBy(600_000)
        assertEquals(PanicEvent.SAFE, h.sender.delivered("a").last().event)
    }

    @Test
    fun `without a safe PIN a confirmation ends the alert`() = runTest {
        val h = harness()
        startAlert(h)

        assertEquals(EndResult.ENDED, h.button.end(null))
        runCurrent()

        assertEquals(PanicEvent.SAFE, h.sender.delivered("b").last().event)
    }

    @Test
    fun `too many wrong PINs lock the check for a while`() = runTest {
        val h = harness(setup = twoContacts.copy(safePin = hasher.hash("1111")))
        startAlert(h)

        repeat(PanicButton.MAX_WRONG_PINS) { assertEquals(EndResult.WRONG_PIN, h.button.end("0000")) }
        assertEquals(EndResult.WRONG_PIN, h.button.end("1111"))

        advanceTimeBy(PanicButton.LOCKOUT_MS)
        assertEquals(EndResult.ENDED, h.button.end("1111"))
    }

    @Test
    fun `the duress PIN looks like safe but tells contacts, keeps updating and wipes`() = runTest {
        val setup =
            twoContacts.copy(
                safePin = hasher.hash("1111"),
                duressPin = hasher.hash("9999"),
                wipeOnDuress = true,
            )
        val h = harness(setup = setup)
        startAlert(h)

        assertEquals(EndResult.ENDED, h.button.end("9999"))
        runCurrent()

        assertEquals(PanicState.Idle, h.button.state.value)
        assertEquals(PanicEvent.DURESS, h.sender.delivered("a").last().event)
        assertEquals(1, h.wipes())
        assertTrue(h.store.alert!!.duress)

        advanceTimeBy(PanicSettings().updateIntervalSeconds * 1_000L)
        runCurrent()
        assertEquals(PanicEvent.UPDATE, h.sender.delivered("a").last().event)
        assertEquals(PanicState.Idle, h.button.state.value)

        // The duress PIN again changes nothing; the real safe PIN ends it.
        assertEquals(EndResult.ENDED, h.button.end("9999"))
        assertEquals(1, h.wipes())
        assertEquals(EndResult.ENDED, h.button.end("1111"))
        runCurrent()
        assertEquals(PanicEvent.SAFE, h.sender.delivered("a").last().event)
        assertEquals(1, h.sender.delivered("a").count { it.event == PanicEvent.DURESS })
    }

    @Test
    fun `an unreachable contact retries with backoff and never holds up the others`() = runTest {
        val sender = FakePanicSender()
        sender.script("a", DeliveryOutcome.Retry("offline"), DeliveryOutcome.Retry("offline"))
        val h = harness(sender = sender)
        startAlert(h)

        assertEquals(PanicEvent.ALERT, h.sender.delivered("b").single().event)
        assertTrue(h.sender.delivered("a").isEmpty())
        val state = assertIs<PanicState.Active>(h.button.state.value)
        assertEquals(ContactDelivery.Status.RETRYING, state.deliveries.first { it.contactId == "a" }.status)

        advanceTimeBy(5_000 + 10_000)
        runCurrent()

        assertEquals(PanicEvent.ALERT, h.sender.delivered("a").single().event)
    }

    @Test
    fun `a rejected contact is not retried`() = runTest {
        val sender = FakePanicSender()
        sender.script("a", DeliveryOutcome.Rejected("HTTP 403"))
        val h = harness(sender = sender)
        startAlert(h)
        advanceTimeBy(60_000)

        assertEquals(1, h.sender.attempts.count { it.contactId == "a" })
        val state = assertIs<PanicState.Active>(h.button.state.value)
        assertEquals(ContactDelivery.Status.REJECTED, state.deliveries.first { it.contactId == "a" }.status)
    }

    @Test
    fun `an alert that never reached anyone is sent again after a restart`() = runTest {
        val store = InMemoryPanicStore(twoContacts, ActiveAlert(id = "old", startedAtMillis = BASE, sequence = 1))
        val h = harness(store = store)

        h.button.resume()
        runCurrent()

        val first = h.sender.delivered("a").first()
        assertEquals("old", first.alertId)
        assertEquals(PanicEvent.ALERT, first.event)
        assertEquals(2, first.sequence)
    }

    @Test
    fun `an alert past its maximum duration only sends the expired message on restart`() = runTest {
        val old = ActiveAlert(id = "old", startedAtMillis = BASE - 2 * 60 * 60_000L, sequence = 4)
        val h = harness(store = InMemoryPanicStore(twoContacts, old))

        h.button.resume()
        advanceTimeBy(1_000)

        assertEquals(listOf(PanicEvent.EXPIRED), h.sender.delivered("a").map { it.event })
        assertEquals(5, h.sender.delivered("a").single().sequence)
        assertNull(h.store.alert)
        assertEquals(false, h.button.running.value)
        assertEquals(PanicState.Idle, h.button.state.value)
    }

    @Test
    fun `a closing message lost to a restart is sent again`() = runTest {
        val ended = ActiveAlert(id = "old", startedAtMillis = BASE, sequence = 3, pendingFinal = PanicEvent.SAFE)
        val h = harness(store = InMemoryPanicStore(twoContacts, ended))

        h.button.resume()
        advanceTimeBy(1_000)

        assertEquals(listOf(PanicEvent.SAFE), h.sender.delivered("b").map { it.event })
        assertNull(h.store.alert)
    }

    @Test
    fun `the service stays needed until the closing message is out, and it is persisted meanwhile`() = runTest {
        val sender = FakePanicSender()
        val h = harness(sender = sender)
        startAlert(h)
        sender.default = DeliveryOutcome.Retry("offline")

        h.button.end(null)
        runCurrent()

        assertTrue(h.button.running.value)
        assertEquals(false, h.button.visible.value)
        assertEquals(PanicEvent.SAFE, h.store.alert!!.pendingFinal)

        sender.default = DeliveryOutcome.Delivered
        advanceTimeBy(120_000)

        assertEquals(PanicEvent.SAFE, h.sender.delivered("a").last().event)
        assertEquals(false, h.button.running.value)
        assertNull(h.store.alert)
    }

    @Test
    fun `a duress message lost to a restart is sent again after the alert`() = runTest {
        val hidden =
            ActiveAlert(id = "old", startedAtMillis = BASE, sequence = 2, duress = true, alertDelivered = true)
        val setup = twoContacts.copy(safePin = hasher.hash("1111"), duressPin = hasher.hash("9999"))
        val h = harness(setup = setup, store = InMemoryPanicStore(setup, hidden))

        h.button.resume()
        runCurrent()

        assertEquals(listOf(PanicEvent.ALERT, PanicEvent.DURESS), h.sender.delivered("a").map { it.event }.take(2))
        assertEquals(PanicState.Idle, h.button.state.value)
        assertTrue(h.store.alert!!.duressDelivered)
    }

    @Test
    fun `setup cannot change during an alert`() = runTest {
        val h = harness()
        startAlert(h)

        assertEquals(false, h.button.saveSetup(PanicSetup()))
        assertEquals(twoContacts, h.store.setup.value)
    }

    @Test
    fun `a test message goes once to each contact and reports results`() = runTest {
        val sender = FakePanicSender()
        sender.script("b", DeliveryOutcome.Rejected("HTTP 401"))
        val h = harness(sender = sender)

        val results = h.button.sendTest()

        assertEquals(
            listOf(ContactDelivery.Status.DELIVERED, ContactDelivery.Status.REJECTED),
            results.map { it.status },
        )
        assertTrue(h.sender.attempts.all { it.message.event == PanicEvent.TEST })
        assertEquals(PanicState.Idle, h.button.state.value)
    }

    @Test
    fun `discreet mode stays silent`() = runTest {
        val h = harness(panic = PanicSettings(discreet = true))
        startAlert(h)

        assertEquals(0, h.feedback.ticks)
        assertEquals(0, h.feedback.sent)
        assertTrue(assertIs<PanicState.Active>(h.button.state.value).discreet)
    }

    @Test
    fun `running covers the countdown, the alert and a hidden duress alert`() = runTest {
        val h = harness(setup = twoContacts.copy(safePin = hasher.hash("1111"), duressPin = hasher.hash("9999")))
        assertEquals(false, h.button.running.value)

        h.button.trigger()
        assertTrue(h.button.running.value)
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(h.button.running.value)

        h.button.end("9999")
        assertEquals(PanicState.Idle, h.button.state.value)
        assertTrue(h.button.running.value)

        h.button.end("1111")
        advanceTimeBy(1_000)
        assertEquals(false, h.button.running.value)
    }

    @Test
    fun `a hidden duress alert looks like no alert to the trigger, the setup page and the PIN check`() = runTest {
        val setup = twoContacts.copy(safePin = hasher.hash("1111"), duressPin = hasher.hash("9999"))
        val h = harness(setup = setup)
        startAlert(h)
        h.button.end("9999")
        runCurrent()

        assertEquals(false, h.button.visible.value)
        // Saving works as it would after a safe end; the hidden alert keeps the contacts it started with.
        assertTrue(h.button.saveSetup(setup.copy(message = "changed")))
        // Both PINs cost two hash checks, whichever is entered.
        val before = hasher.checks
        assertEquals(EndResult.WRONG_PIN, h.button.end("0000"))
        assertEquals(2, hasher.checks - before)

        // A new trigger counts down normally and makes the alert visible again.
        assertEquals(TriggerResult.STARTED, h.button.trigger())
        advanceTimeBy(5_000)
        runCurrent()
        val state = assertIs<PanicState.Active>(h.button.state.value)
        assertEquals("alert-1", state.alert.id)
        assertEquals(PanicEvent.ALERT, h.sender.delivered("a").last().event)
    }

    @Test
    fun `with no alert a correct PIN answers like an ended alert and a wrong one like a wrong one`() = runTest {
        val h = harness(setup = twoContacts.copy(safePin = hasher.hash("1111")))

        assertEquals(EndResult.NOTHING_TO_END, h.button.end("1111"))
        assertEquals(EndResult.WRONG_PIN, h.button.end("2222"))
    }

    @Test
    fun `a late delivery of the first alert never buzzes after the alert ended`() = runTest {
        val sender = FakePanicSender()
        sender.script("a", DeliveryOutcome.Retry("offline"))
        sender.script("b", DeliveryOutcome.Retry("offline"))
        val h = harness(sender = sender)
        startAlert(h)

        h.button.end(null)
        advanceTimeBy(60_000)

        assertEquals(0, h.feedback.sent)
    }

    @Test
    fun `five presses start the countdown and a wheel press cancels it`() = runTest {
        val h = harness()
        val hardware = FakeHardwareInput()
        val results = mutableListOf<TriggerResult>()
        backgroundScope.launch { h.button.watch(hardware.events, { testScheduler.currentTime }) { results += it } }
        runCurrent()

        repeat(5) {
            hardware.emit(HardwareEvent.PttDown)
            hardware.emit(HardwareEvent.PttUp)
            advanceTimeBy(200)
        }
        runCurrent()
        assertEquals(listOf(TriggerResult.STARTED), results)
        assertIs<PanicState.CountingDown>(h.button.state.value)

        hardware.emit(HardwareEvent.WheelPress)
        runCurrent()
        advanceTimeBy(10_000)

        assertEquals(PanicState.Idle, h.button.state.value)
        assertTrue(h.sender.attempts.isEmpty())
    }

    @Test
    fun `the hardware trigger can be switched off`() = runTest {
        val h = harness(panic = PanicSettings(enabled = false))
        val hardware = FakeHardwareInput()
        val results = mutableListOf<TriggerResult>()
        backgroundScope.launch { h.button.watch(hardware.events, { testScheduler.currentTime }) { results += it } }
        runCurrent()

        repeat(5) { hardware.emit(HardwareEvent.PttDown) }
        runCurrent()

        assertEquals(listOf(TriggerResult.DISABLED), results)
        assertEquals(PanicState.Idle, h.button.state.value)
    }

    private companion object {
        const val BASE = 1_765_000_000_000L
    }
}
