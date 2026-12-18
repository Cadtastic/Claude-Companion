package dev.companion.domain.duet

import dev.companion.domain.fake.FakeDuetBridge
import dev.companion.domain.fake.FakeDuetNotificationCenter
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.model.DuetAction
import dev.companion.domain.model.DuetInbox
import dev.companion.domain.model.DuetNotification
import dev.companion.domain.model.DuetResult
import dev.companion.domain.model.DuetTarget
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.NotificationAccess
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DuetPagerTest {
    private val center = FakeDuetNotificationCenter()
    private val bridge = FakeDuetBridge()
    private val settings = FakeSettingsRepository()
    private val pager = DuetPager(center, bridge, settings)
    private val events = MutableSharedFlow<HardwareEvent>()
    private val window = settings.settings.value.keyMap.doublePressWindowMs

    private fun card(key: String, actions: Int = 0, canOpen: Boolean = true) =
        DuetNotification(key, key, "", 0, actions = List(actions) { DuetAction(it, "A$it") }, canOpen = canOpen)

    private fun TestScope.start(
        vararg cards: DuetNotification,
        access: NotificationAccess = NotificationAccess.GRANTED,
    ) {
        center.inbox.value = DuetInbox(access, cards.toList())
        backgroundScope.launch { pager.run(events) }
        runCurrent()
    }

    private suspend fun TestScope.click() {
        events.emit(HardwareEvent.PttDown)
        events.emit(HardwareEvent.PttUp)
        advanceTimeBy(window + 1)
        runCurrent()
    }

    @Test
    fun `tracks the inbox and refreshes access on start`() = runTest {
        start(card("a"), card("b"))
        assertEquals(listOf("a", "b"), pager.state.value.cards.map { it.key })
        assertEquals(1, center.refreshes)
    }

    @Test
    fun `wheel moves focus and ptt opens the focused card`() = runTest {
        start(card("a"), card("b"))
        events.emit(HardwareEvent.WheelDown)
        runCurrent()
        click()
        assertEquals(listOf<Pair<String, DuetTarget>>("b" to DuetTarget.Open), center.performed)
    }

    @Test
    fun `wheel press then ptt fires the chosen action`() = runTest {
        start(card("a", actions = 2))
        events.emit(HardwareEvent.WheelPress)
        events.emit(HardwareEvent.WheelPress)
        runCurrent()
        click()
        assertEquals(listOf<Pair<String, DuetTarget>>("a" to DuetTarget.Action(1)), center.performed)
    }

    @Test
    fun `double ptt opens duet and does not act on the card`() = runTest {
        start(card("a"))
        events.emit(HardwareEvent.PttDown)
        events.emit(HardwareEvent.PttUp)
        events.emit(HardwareEvent.PttDown)
        events.emit(HardwareEvent.DoublePtt)
        events.emit(HardwareEvent.PttUp)
        advanceTimeBy(window * 2)
        runCurrent()
        assertEquals(1, bridge.opened)
        assertTrue(center.performed.isEmpty())
    }

    @Test
    fun `hold ptt dismisses the focused card`() = runTest {
        start(card("a"), card("b"))
        events.emit(HardwareEvent.PttDown)
        events.emit(HardwareEvent.PttLongPress)
        events.emit(HardwareEvent.PttUp)
        runCurrent()
        assertEquals(listOf("a"), center.dismissed)
        assertEquals("b", pager.state.value.selectedKey)
    }

    @Test
    fun `ptt with no cards opens duet`() = runTest {
        start()
        click()
        assertEquals(1, bridge.opened)
    }

    @Test
    fun `ptt without notification access opens the access settings`() = runTest {
        start(access = NotificationAccess.NOT_GRANTED)
        click()
        assertEquals(1, center.accessRequests)
        assertEquals(0, bridge.opened)
    }

    @Test
    fun `a card without a content intent opens duet instead`() = runTest {
        start(card("a", canOpen = false))
        click()
        assertEquals(1, bridge.opened)
        assertTrue(center.performed.isEmpty())
    }

    @Test
    fun `ptt after the focused card vanished reports it and fires nothing`() = runTest {
        start(card("a", actions = 1), card("b", actions = 1))
        center.inbox.value = DuetInbox(NotificationAccess.GRANTED, listOf(card("b", actions = 1)))
        runCurrent()
        click()
        assertTrue(center.performed.isEmpty())
        assertEquals(DuetResult.GONE, pager.state.value.notice)
        // The user has now seen the change: the next press acts.
        click()
        assertEquals(listOf<Pair<String, DuetTarget>>("b" to DuetTarget.Open), center.performed)
    }

    @Test
    fun `a card replaced between release and firing is not triggered`() = runTest {
        start(card("a", actions = 1), card("b"))
        events.emit(HardwareEvent.WheelPress)
        runCurrent()
        events.emit(HardwareEvent.PttDown)
        events.emit(HardwareEvent.PttUp)
        runCurrent()
        // Duet re-posts the request under a new key inside the double-press window.
        center.inbox.value = DuetInbox(NotificationAccess.GRANTED, listOf(card("a2", actions = 1), card("b")))
        advanceTimeBy(window + 1)
        runCurrent()
        assertTrue(center.performed.isEmpty())
        assertEquals(DuetResult.GONE, pager.state.value.notice)
    }

    @Test
    fun `failures become a notice that the next input clears`() = runTest {
        start(card("a"), card("b"))
        center.performResult = DuetResult.GONE
        assertEquals(DuetResult.GONE, pager.activate())
        assertEquals(DuetResult.GONE, pager.state.value.notice)
        pager.next()
        assertNull(pager.state.value.notice)
    }

    @Test
    fun `a missing browser is reported`() = runTest {
        start()
        bridge.result = DuetResult.BROWSER_MISSING
        pager.openDuet()
        assertEquals(DuetResult.BROWSER_MISSING, pager.state.value.notice)
    }

    @Test
    fun `input stops driving the pager once run is cancelled`() = runTest {
        center.inbox.value = DuetInbox(NotificationAccess.GRANTED, listOf(card("a")))
        val job = backgroundScope.launch { pager.run(events) }
        runCurrent()
        job.cancel()
        runCurrent()
        click()
        assertTrue(center.performed.isEmpty())
    }
}
