package dev.companion.domain.dock

import dev.companion.domain.hardware.PttClick
import dev.companion.domain.hardware.toPttClicks
import dev.companion.domain.model.CalendarError
import dev.companion.domain.model.CalendarEvent
import dev.companion.domain.model.CalendarResult
import dev.companion.domain.model.CalendarSourceType
import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.model.DockSettings
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.LlmError
import dev.companion.domain.port.ApiKeyStatus
import dev.companion.domain.port.CalendarSource
import dev.companion.domain.port.DuetNotificationCenter
import dev.companion.domain.port.PowerMonitor
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.hasKey
import dev.companion.domain.port.hasKeyNow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * The desk dock (F6): a glanceable screen with the time, the next calendar
 * events, pending Duet cards and a short Claude-written brief.
 *
 * | Input | Command |
 * |-------|---------|
 * | Any input while dimmed | Wake only (the input is not acted on) |
 * | Wheel up / down | Move through pending Duet cards |
 * | PTT | Rewrite the brief now |
 * | Double PTT | Open the Duet pager ([DockCommand.OPEN_DUET_PAGER]) |
 * | Wheel press | Leave the dock ([DockCommand.EXIT]) |
 *
 * Refresh loops run only inside [run], so nothing polls the calendar or
 * Claude while the dock is not on screen. Run it on a single-threaded
 * dispatcher (such as the main thread's `viewModelScope`).
 */
public class DockDashboard(
    private val settings: SettingsRepository,
    private val power: PowerMonitor,
    private val calendar: CalendarSource,
    private val duet: DuetNotificationCenter,
    private val generateBrief: GenerateBrief,
    private val apiKey: ApiKeyStatus,
    private val clock: () -> Instant,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val mutableState = MutableStateFlow(DockState())
    public val state: StateFlow<DockState> = mutableState.asStateFlow()

    private val mutableCommands = MutableSharedFlow<DockCommand>(extraBufferCapacity = 8)
    public val commands: SharedFlow<DockCommand> = mutableCommands.asSharedFlow()

    // Conflated: requests that arrive while a brief is being written collapse into one follow-up.
    private val briefRequests = Channel<Unit>(Channel.CONFLATED)

    // Everything fetched for the lookahead window; the visible list is derived from it as time passes.
    @Volatile private var fetchedEvents: List<CalendarEvent> = emptyList()
    private val calendarSettled = MutableStateFlow(false)

    @Volatile private var lastInput: Instant = Instant.EPOCH

    @Volatile private var dock: DockSettings = DockSettings()

    // A timer brief was skipped at night and is owed on the next wake.
    @Volatile private var briefDue = false

    // Only the input collector touches these two.
    // A PTT press that only woke the screen: its release must not count as a click.
    private var swallowPtt = false

    // A PTT press that was accepted: its release is forwarded even if the dock dimmed meanwhile.
    private var pttHeld = false

    /**
     * Runs until cancelled. Bind it to the lifetime of the visible dock screen.
     * [events] must be hot (like `HardwareInput.events`).
     */
    public suspend fun run(events: Flow<HardwareEvent>): Unit = coroutineScope {
        val initial = settings.settings.first()
        applySettings(initial)
        lastInput = clock()
        calendarSettled.value = false
        tick()

        launch { settings.settings.collect(::applySettings) }
        launch { power.status.collect { status -> mutableState.update { it.copy(power = status) } } }
        launch {
            duet.inbox.collect { inbox ->
                mutableState.update {
                    val focus = it.focusedDuetIndex.coerceIn(0, (inbox.notifications.size - 1).coerceAtLeast(0))
                    it.copy(duetAccess = inbox.access, duetItems = inbox.notifications, focusedDuetIndex = focus)
                }
            }
        }
        launch {
            while (true) {
                tick()
                delay(TICK_MS)
            }
        }
        launch {
            settings.settings
                .map { it.dock.calendar }
                .distinctUntilChanged()
                .collectLatest { calendarSettings ->
                    if (calendarSettings.source == CalendarSourceType.NONE) {
                        fetchedEvents = emptyList()
                        mutableState.update { it.copy(calendar = CalendarStatus.Off, events = emptyList()) }
                        calendarSettled.value = true
                        return@collectLatest
                    }
                    while (true) {
                        refreshCalendar(calendarSettings.lookaheadHours)
                        delay(calendarSettings.refreshMinutes * MINUTE_MS)
                    }
                }
        }
        launch {
            // Claude writes the brief, so without an API key (ADR-0030) there is none.
            combine(settings.settings, apiKey.hasKey) { current, hasKey ->
                current.dock.brief.let { brief -> (brief.enabled && hasKey) to brief.refreshMinutes }
            }
                .distinctUntilChanged()
                .collectLatest { (enabled, refreshMinutes) ->
                    if (!enabled) {
                        mutableState.update { it.copy(brief = BriefStatus.Off) }
                        return@collectLatest
                    }
                    // Give the calendar a moment, so the first brief can mention the next event.
                    withTimeoutOrNull(CALENDAR_WAIT_MS) { calendarSettled.first { it } }
                    while (true) {
                        // Nobody reads a brief on a dimmed screen at night; wake() catches up instead.
                        if (!sleepingAtNight()) briefRequests.trySend(Unit) else briefDue = true
                        delay(refreshMinutes * MINUTE_MS)
                    }
                }
        }
        // collect, not collectLatest: a press during a write queues one follow-up instead of cancelling a paid request.
        launch { briefRequests.receiveAsFlow().collect { writeBrief() } }

        val accepted = MutableSharedFlow<HardwareEvent>(extraBufferCapacity = 64)
        val doublePressWindowMs = MutableStateFlow(initial.keyMap.doublePressWindowMs)
        launch { settings.settings.collect { doublePressWindowMs.value = it.keyMap.doublePressWindowMs } }
        launch {
            accepted.toPttClicks { doublePressWindowMs.value }.collect { click ->
                when (click) {
                    PttClick.SINGLE -> refreshBrief()
                    PttClick.DOUBLE -> mutableCommands.tryEmit(DockCommand.OPEN_DUET_PAGER)
                    PttClick.LONG -> Unit
                }
            }
        }
        launch {
            events.collect { event ->
                if (onInput(event)) {
                    accepted.emit(event)
                    when (event) {
                        HardwareEvent.WheelUp -> moveFocus(-1)
                        HardwareEvent.WheelDown -> moveFocus(1)
                        HardwareEvent.WheelPress -> mutableCommands.tryEmit(DockCommand.EXIT)
                        else -> Unit
                    }
                }
            }
        }
        duet.refresh()
    }

    /** Wakes a dimmed dock, for touch input. */
    public fun wake() {
        lastInput = clock()
        tick()
        catchUpBrief()
    }

    private fun sleepingAtNight(): Boolean {
        val state = mutableState.value
        return state.dimmed && dock.dimming.isNight(clock().atZone(zone()).toLocalTime())
    }

    /** Writes the brief skipped during the night, once someone looks at the dock again. */
    private fun catchUpBrief() {
        if (briefDue) {
            briefDue = false
            briefRequests.trySend(Unit)
        }
    }

    /** Asks for a new brief now (PTT, or a tap on the brief). */
    public fun refreshBrief() {
        briefRequests.trySend(Unit)
    }

    /** Records input and decides whether to act on it. Returns false when the input only woke the screen. */
    private fun onInput(event: HardwareEvent): Boolean {
        val wasDimmed = mutableState.value.dimmed
        lastInput = clock()
        tick()
        if (wasDimmed) catchUpBrief()
        if (pttHeld && event != HardwareEvent.PttDown) {
            // The rest of an accepted press (hold, double, release) always belongs to it.
            if (event == HardwareEvent.PttUp) pttHeld = false
            return event.isPtt() || !wasDimmed
        }
        if (event == HardwareEvent.PttDown && wasDimmed) swallowPtt = true
        if (swallowPtt) {
            if (event == HardwareEvent.PttUp) swallowPtt = false
            return false
        }
        if (wasDimmed) return false
        if (event == HardwareEvent.PttDown) pttHeld = true
        return true
    }

    private fun HardwareEvent.isPtt(): Boolean = this == HardwareEvent.PttDown ||
        this == HardwareEvent.PttUp ||
        this == HardwareEvent.PttLongPress ||
        this == HardwareEvent.DoublePtt

    private fun moveFocus(step: Int) {
        mutableState.update {
            if (it.duetItems.isEmpty()) {
                it
            } else {
                it.copy(focusedDuetIndex = (it.focusedDuetIndex + step).coerceIn(0, it.duetItems.size - 1))
            }
        }
    }

    private fun applySettings(current: CompanionSettings) {
        dock = current.dock
        mutableState.update {
            it.copy(
                use24HourClock = current.dock.use24HourClock,
                keepScreenOn = current.dock.dimming.keepScreenOn,
                lookaheadHours = current.dock.calendar.lookaheadHours,
            )
        }
        tick()
    }

    /** Recomputes the time-dependent parts of the state. Cheap; equal states are not re-emitted. */
    private fun tick() {
        val now = clock()
        val zoneId = zone()
        val dimming = dock.dimming
        val idle = Duration.between(lastInput, now)
        val dimmed = idle >= Duration.ofSeconds(dimming.dimAfterSeconds.toLong())
        val brightness =
            when {
                !dimmed -> null
                dimming.isNight(now.atZone(zoneId).toLocalTime()) -> dimming.nightBrightness
                else -> dimming.dimBrightness
            }
        val visible = visibleEvents(now)
        mutableState.update {
            it.copy(
                now = now.truncatedTo(ChronoUnit.MINUTES),
                zone = zoneId,
                dimmed = dimmed,
                brightness = brightness,
                events = visible,
            )
        }
    }

    private fun visibleEvents(now: Instant): List<CalendarEvent> = fetchedEvents
        .filter { it.end.isAfter(now) || (it.end == it.start && !it.start.isBefore(now)) }
        .sortedWith(compareBy<CalendarEvent> { it.start }.thenBy { it.title })
        .take(dock.calendar.maxEvents)

    private suspend fun refreshCalendar(lookaheadHours: Int) {
        mutableState.update {
            if (it.calendar is CalendarStatus.Ready) it else it.copy(calendar = CalendarStatus.Loading)
        }
        val now = clock()
        val result =
            try {
                calendar.upcoming(now, now.plus(Duration.ofHours(lookaheadHours.toLong())))
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                // Adapters should return typed failures; anything else must not take the dock down.
                CalendarResult.Failed(CalendarError.INVALID_DATA)
            }
        when (result) {
            is CalendarResult.Events -> {
                fetchedEvents = result.events
                mutableState.update { it.copy(calendar = CalendarStatus.Ready) }
            }
            is CalendarResult.Failed -> mutableState.update { it.copy(calendar = CalendarStatus.Failed(result.error)) }
        }
        tick()
        calendarSettled.value = true
    }

    private suspend fun writeBrief() {
        if (!dock.brief.enabled || !apiKey.hasKeyNow()) return
        val previous = mutableState.value.brief.text()
        mutableState.update { it.copy(brief = BriefStatus.Writing(previous)) }
        val snapshot = mutableState.value
        val facts =
            BriefFacts(
                now = clock().atZone(zone()),
                events = snapshot.events.takeIf { snapshot.calendar == CalendarStatus.Ready },
                lookaheadHours = dock.calendar.lookaheadHours,
                duetItems = snapshot.duetItems.map { it.title.ifBlank { it.text } }.filter { it.isNotBlank() },
                power = snapshot.power,
            )
        val result =
            try {
                generateBrief(facts)
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                BriefResult.Failed(LlmError.Unknown(e.javaClass.simpleName))
            }
        val status =
            when (result) {
                is BriefResult.Written -> BriefStatus.Ready(result.text, clock())
                is BriefResult.Failed -> BriefStatus.Failed(result.error, previous)
                BriefResult.Empty -> BriefStatus.Failed(null, previous)
            }
        mutableState.update { it.copy(brief = status) }
    }

    private fun BriefStatus.text(): String? = when (this) {
        is BriefStatus.Ready -> text
        is BriefStatus.Writing -> previous
        is BriefStatus.Failed -> previous
        BriefStatus.Off -> null
    }

    public companion object {
        private const val TICK_MS = 1_000L
        private const val MINUTE_MS = 60_000L
        internal const val CALENDAR_WAIT_MS = 10_000L
    }
}
