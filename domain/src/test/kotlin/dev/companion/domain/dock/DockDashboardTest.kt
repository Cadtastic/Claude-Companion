package dev.companion.domain.dock

import dev.companion.domain.fake.FakeCalendarSource
import dev.companion.domain.fake.FakeDuetNotificationCenter
import dev.companion.domain.fake.FakeLlmGateway
import dev.companion.domain.fake.FakePowerMonitor
import dev.companion.domain.fake.FakeSecretStore
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.BriefSettings
import dev.companion.domain.model.CalendarError
import dev.companion.domain.model.CalendarEvent
import dev.companion.domain.model.CalendarResult
import dev.companion.domain.model.CalendarSettings
import dev.companion.domain.model.CalendarSourceType
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.DimmingSettings
import dev.companion.domain.model.DockSettings
import dev.companion.domain.model.DuetInbox
import dev.companion.domain.model.DuetNotification
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.NotificationAccess
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DockDashboardTest {
    // 2026-12-18 08:00 UTC.
    private val base = Instant.parse("2026-12-18T08:00:00Z")
    private val calendar = FakeCalendarSource()
    private val power = FakePowerMonitor()
    private val duet = FakeDuetNotificationCenter()
    private val secrets = FakeSecretStore("test-key")
    private val llm = FakeLlmGateway(FakeLlmGateway.answer("Standup at nine."))
    private val events = MutableSharedFlow<HardwareEvent>()
    private val commands = mutableListOf<DockCommand>()

    private fun settings(
        source: CalendarSourceType = CalendarSourceType.ICS,
        maxEvents: Int = 3,
        dimming: DimmingSettings = DimmingSettings(nightStart = null, nightEnd = null),
        brief: BriefSettings = BriefSettings(),
    ) = FakeSettingsRepository(
        testSettings(
            dock =
            DockSettings(
                calendar = CalendarSettings(source = source, maxEvents = maxEvents),
                dimming = dimming,
                brief = brief,
            ),
        ),
    )

    private fun event(title: String, startMinutes: Long, lengthMinutes: Long = 30) = CalendarEvent(
        title = title,
        start = base.plus(Duration.ofMinutes(startMinutes)),
        end = base.plus(Duration.ofMinutes(startMinutes + lengthMinutes)),
    )

    private fun TestScope.start(settings: FakeSettingsRepository = settings()): DockDashboard {
        val dashboard =
            DockDashboard(
                settings = settings,
                power = power,
                calendar = calendar,
                duet = duet,
                generateBrief = GenerateBrief(llm, settings),
                apiKey = secrets,
                clock = { base.plusMillis(testScheduler.currentTime) },
                zone = { ZoneOffset.UTC },
            )
        backgroundScope.launch { dashboard.run(events) }
        backgroundScope.launch { dashboard.commands.collect { commands += it } }
        runCurrent()
        return dashboard
    }

    private suspend fun TestScope.press(vararg sequence: HardwareEvent) {
        sequence.forEach { events.emit(it) }
        runCurrent()
    }

    private suspend fun TestScope.click() {
        press(HardwareEvent.PttDown, HardwareEvent.PttUp)
        advanceTimeBy(1_000)
        runCurrent()
    }

    @Test
    fun `shows the soonest events up to the limit and drops them once they end`() = runTest {
        calendar.result =
            CalendarResult.Events(listOf(event("Lunch", 240), event("Standup", 60), event("Review", 120)))
        val dock = start(settings(maxEvents = 2))

        assertEquals(CalendarStatus.Ready, dock.state.value.calendar)
        assertEquals(listOf("Standup", "Review"), dock.state.value.events.map { it.title })
        assertEquals(base, calendar.requests.single().first)
        assertEquals(base.plus(Duration.ofHours(24)), calendar.requests.single().second)

        advanceTimeBy(Duration.ofMinutes(91).toMillis())
        runCurrent()
        assertEquals(listOf("Review", "Lunch"), dock.state.value.events.map { it.title })
    }

    @Test
    fun `keeps the last events when a refresh fails`() = runTest {
        calendar.result = CalendarResult.Events(listOf(event("Standup", 60)))
        val dock = start()
        calendar.result = CalendarResult.Failed(CalendarError.NETWORK)

        advanceTimeBy(Duration.ofMinutes(CalendarSettings.DEFAULT_REFRESH_MINUTES.toLong()).toMillis() + 1)
        runCurrent()

        assertEquals(2, calendar.requests.size)
        assertEquals(CalendarStatus.Failed(CalendarError.NETWORK), dock.state.value.calendar)
        assertEquals(listOf("Standup"), dock.state.value.events.map { it.title })
    }

    @Test
    fun `does not read a calendar when none is configured`() = runTest {
        val dock = start(settings(source = CalendarSourceType.NONE))
        assertEquals(CalendarStatus.Off, dock.state.value.calendar)
        assertTrue(calendar.requests.isEmpty())
    }

    @Test
    fun `writes the brief from the calendar and pending duet cards`() = runTest {
        calendar.result = CalendarResult.Events(listOf(event("Standup", 60)))
        duet.inbox.value =
            DuetInbox(NotificationAccess.GRANTED, listOf(DuetNotification("k", "Approve the refund", "", 0)))
        val dock = start()

        val ready = assertIs<BriefStatus.Ready>(dock.state.value.brief)
        assertEquals("Standup at nine.", ready.text)
        val prompt = (llm.requests.single().messages.single().content.single() as ContentPart.Text).text
        assertTrue("Standup" in prompt, prompt)
        assertTrue("Approve the refund" in prompt, prompt)
        assertEquals(BriefSettings.DEFAULT_PROMPT, llm.requests.single().systemPrompt)
        assertEquals(BriefSettings.DEFAULT_MAX_TOKENS, llm.requests.single().maxTokens)
    }

    @Test
    fun `ptt rewrites the brief and a failure keeps the previous text`() = runTest {
        val dock = start()
        llm.script = listOf(ChatDelta.Failed(LlmError.Network))

        click()

        assertEquals(2, llm.requests.size)
        assertEquals(BriefStatus.Failed(LlmError.Network, "Standup at nine."), dock.state.value.brief)
    }

    @Test
    fun `rewrites the brief on its schedule`() = runTest {
        start()
        advanceTimeBy(Duration.ofMinutes(BriefSettings.DEFAULT_REFRESH_MINUTES.toLong()).toMillis() + 1)
        runCurrent()
        assertEquals(2, llm.requests.size)
    }

    @Test
    fun `a disabled brief never calls Claude`() = runTest {
        val dock = start(settings(brief = BriefSettings(enabled = false)))
        click()
        assertEquals(BriefStatus.Off, dock.state.value.brief)
        assertTrue(llm.requests.isEmpty())
    }

    @Test
    fun `dims after the quiet period and uses night brightness at night`() = runTest {
        val dimming =
            DimmingSettings(
                dimAfterSeconds = 30,
                dimBrightness = 0.2f,
                nightStart = LocalTime.of(8, 1),
                nightEnd = LocalTime.of(9, 0),
                nightBrightness = 0.01f,
            )
        val dock = start(settings(dimming = dimming))
        assertNull(dock.state.value.brightness)

        advanceTimeBy(31_000)
        runCurrent()
        assertTrue(dock.state.value.dimmed)
        assertEquals(0.2f, dock.state.value.brightness)

        advanceTimeBy(Duration.ofMinutes(1).toMillis())
        runCurrent()
        assertEquals(0.01f, dock.state.value.brightness)
    }

    @Test
    fun `the first input after dimming only wakes the screen`() = runTest {
        val dock = start(settings(dimming = DimmingSettings(dimAfterSeconds = 10, nightStart = null, nightEnd = null)))
        advanceTimeBy(11_000)
        runCurrent()

        press(HardwareEvent.WheelPress)
        assertTrue(commands.isEmpty())
        assertEquals(false, dock.state.value.dimmed)

        press(HardwareEvent.WheelPress)
        assertEquals(listOf(DockCommand.EXIT), commands)
    }

    @Test
    fun `a ptt press that wakes the screen does not rewrite the brief`() = runTest {
        start(settings(dimming = DimmingSettings(dimAfterSeconds = 10, nightStart = null, nightEnd = null)))
        advanceTimeBy(11_000)
        runCurrent()

        click()

        assertEquals(1, llm.requests.size)
    }

    @Test
    fun `wheel moves through duet cards and double ptt opens the pager`() = runTest {
        duet.inbox.value =
            DuetInbox(
                NotificationAccess.GRANTED,
                listOf(DuetNotification("a", "A", "", 0), DuetNotification("b", "B", "", 0)),
            )
        val dock = start()

        press(HardwareEvent.WheelDown, HardwareEvent.WheelDown)
        assertEquals("b", dock.state.value.focusedDuetItem?.key)
        press(HardwareEvent.WheelUp)
        assertEquals("a", dock.state.value.focusedDuetItem?.key)

        press(HardwareEvent.PttDown, HardwareEvent.PttUp, HardwareEvent.PttDown, HardwareEvent.DoublePtt)
        press(HardwareEvent.PttUp)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf(DockCommand.OPEN_DUET_PAGER), commands)
        assertEquals(1, llm.requests.size)
    }

    @Test
    fun `tracks the charger and refreshes duet access on start`() = runTest {
        val dock = start()
        assertEquals(80, dock.state.value.power.batteryPercent)
        assertEquals(1, duet.refreshes)
        power.status.value = power.status.value.copy(batteryPercent = 81)
        runCurrent()
        assertEquals(81, dock.state.value.power.batteryPercent)
    }

    @Test
    fun `without an api key there is no brief, until a key is added`() = runTest {
        secrets.skipApiKey()
        val dock = start()
        advanceTimeBy(DockDashboard.CALENDAR_WAIT_MS + 1)
        click()

        assertEquals(BriefStatus.Off, dock.state.value.brief)
        assertTrue(llm.requests.isEmpty())

        press(HardwareEvent.PttDown, HardwareEvent.PttUp, HardwareEvent.PttDown, HardwareEvent.DoublePtt)
        press(HardwareEvent.PttUp)
        advanceTimeBy(1_000)
        assertEquals(listOf(DockCommand.OPEN_DUET_PAGER), commands)

        secrets.setApiKey("test-key")
        runCurrent()
        assertIs<BriefStatus.Ready>(dock.state.value.brief)
    }

    @Test
    fun `a ptt press during a brief does not cancel it but queues one more`() = runTest {
        val slow = SlowLlm()
        val settings = settings()
        val dashboard =
            DockDashboard(settings, power, calendar, duet, GenerateBrief(slow, settings), secrets, {
                base.plusMillis(testScheduler.currentTime)
            }, { ZoneOffset.UTC })
        backgroundScope.launch { dashboard.run(events) }
        runCurrent()
        click()
        click()
        advanceTimeBy(10_000)
        runCurrent()

        assertEquals(2, slow.started)
        assertEquals(2, slow.finished)
    }

    @Test
    fun `a ptt release after the dock dimmed mid-press still counts`() = runTest {
        start(settings(dimming = DimmingSettings(dimAfterSeconds = 10, nightStart = null, nightEnd = null)))
        press(HardwareEvent.PttDown)
        advanceTimeBy(11_000)
        runCurrent()
        press(HardwareEvent.PttUp)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(2, llm.requests.size)
    }

    @Test
    fun `skips timer briefs while dimmed at night and catches up on wake`() = runTest {
        val night =
            DimmingSettings(dimAfterSeconds = 10, nightStart = LocalTime.of(0, 0), nightEnd = LocalTime.of(23, 59))
        val dock = start(settings(dimming = night))
        assertEquals(1, llm.requests.size)
        advanceTimeBy(Duration.ofMinutes(BriefSettings.DEFAULT_REFRESH_MINUTES.toLong()).toMillis() + 1)
        runCurrent()
        assertEquals(1, llm.requests.size)

        dock.wake()
        runCurrent()
        assertEquals(2, llm.requests.size)
    }

    /** Takes five seconds per answer and counts starts and completions. */
    private class SlowLlm : dev.companion.domain.port.LlmGateway {
        var started = 0
        var finished = 0

        override fun stream(request: dev.companion.domain.model.ChatRequest) = kotlinx.coroutines.flow.flow {
            started++
            kotlinx.coroutines.delay(5_000)
            FakeLlmGateway.answer("Done.").forEach { emit(it) }
            finished++
        }
    }
}
