package dev.companion.domain.duet

import dev.companion.domain.hardware.PttClick
import dev.companion.domain.hardware.toPttClicks
import dev.companion.domain.model.DuetResult
import dev.companion.domain.model.DuetTarget
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.KeyMap
import dev.companion.domain.model.NotificationAccess
import dev.companion.domain.port.DuetBridge
import dev.companion.domain.port.DuetNotificationCenter
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * The Duet approval pager (F5): keeps [state] in sync with the notification
 * inbox and turns hardware input into commands.
 *
 * | Input | Command |
 * |-------|---------|
 * | Wheel up / down | Focus the previous / next card |
 * | Wheel press | Cycle the focused card's choices |
 * | PTT | Trigger the focused choice ([activate]) |
 * | Double PTT | Open Duet in the browser, as a panel by default ([openDuet]) |
 * | Hold PTT | Dismiss the focused card ([dismiss]) |
 *
 * Every command degrades instead of failing: with no access PTT opens the
 * access settings, with no cards it opens Duet, and a card without an intent
 * opens Duet too. Results land in [DuetPagerState.notice].
 */
public class DuetPager(
    private val center: DuetNotificationCenter,
    private val bridge: DuetBridge,
    private val settings: SettingsRepository,
) {
    private val mutableState = MutableStateFlow(DuetPagerState())
    public val state: StateFlow<DuetPagerState> = mutableState.asStateFlow()

    // One command at a time: input that arrives while a command runs is dropped,
    // so a fast repeat cannot fire the same intent twice.
    private val commandLock = Mutex()

    /**
     * Runs until cancelled. Bind it to the lifetime of the visible pager screen,
     * so hardware input only drives the pager while it is on screen. [events]
     * must be hot (like `HardwareInput.events`), because it is collected twice.
     */
    public suspend fun run(events: Flow<HardwareEvent>): Unit = coroutineScope {
        val doublePressWindowMs = MutableStateFlow(KeyMap.DEFAULT_DOUBLE_PRESS_WINDOW_MS)
        launch { settings.settings.collect { doublePressWindowMs.value = it.keyMap.doublePressWindowMs } }
        launch { center.inbox.collect { inbox -> mutableState.update { it.withInbox(inbox) } } }
        // What the user was looking at when they released PTT; a single press fires only if it still holds.
        val pressedOn = MutableStateFlow<DuetSelection?>(null)
        launch {
            events.collect { event ->
                when (event) {
                    HardwareEvent.PttUp -> pressedOn.value = mutableState.value.selection
                    HardwareEvent.WheelUp -> previous()
                    HardwareEvent.WheelDown -> next()
                    HardwareEvent.WheelPress -> cycleChoice()
                    else -> Unit
                }
            }
        }
        launch {
            events.toPttClicks { doublePressWindowMs.value }.collect { click ->
                when (click) {
                    PttClick.SINGLE -> activate(expected = pressedOn.value)
                    PttClick.DOUBLE -> openDuet()
                    PttClick.LONG -> dismiss()
                }
            }
        }
        center.refresh()
    }

    public fun next() {
        mutableState.update { it.next().withNotice(null) }
    }

    public fun previous() {
        mutableState.update { it.previous().withNotice(null) }
    }

    public fun cycleChoice() {
        mutableState.update { it.cycleChoice().withNotice(null) }
    }

    /** Focuses a card and a choice, for touch input. */
    public fun select(key: String, choice: Int = 0) {
        mutableState.update { it.select(key, choice).withNotice(null) }
    }

    /**
     * Triggers the focused choice, falling back as described on [DuetPager].
     *
     * Nothing fires, and [DuetResult.GONE] is reported, when the focus changed
     * without user input since the user last navigated ([DuetPagerState.stale])
     * or when it no longer matches [expected], the selection the user saw when
     * they pressed.
     */
    public suspend fun activate(expected: DuetSelection? = null): DuetResult = command {
        val current = mutableState.value
        val card = current.selected
        val target = current.selectedTarget
        when {
            current.access == NotificationAccess.NOT_GRANTED -> center.requestAccess()
            current.stale || (expected != null && expected != current.selection) -> {
                mutableState.update { it.acknowledged() }
                DuetResult.GONE
            }
            card == null || target == null -> bridge.open()
            target == DuetTarget.Open && !card.canOpen -> bridge.open()
            else -> center.perform(card.key, target)
        }
    }

    public suspend fun openDuet(): DuetResult = command { bridge.open() }

    public suspend fun dismiss(): DuetResult = command {
        val card = mutableState.value.selected ?: return@command DuetResult.NOT_ACTIONABLE
        center.dismiss(card.key)
    }

    /** Hides the last result, for example after it has been on screen for a while. */
    public fun clearNotice() {
        mutableState.update { it.withNotice(null) }
    }

    /** Call when the screen resumes: access may have been granted in system settings meanwhile. */
    public fun refresh() {
        center.refresh()
    }

    private suspend fun command(block: suspend () -> DuetResult): DuetResult {
        if (!commandLock.tryLock()) return DuetResult.NOT_ACTIONABLE
        return try {
            val result = block()
            mutableState.update { it.withNotice(result.takeUnless { r -> r == DuetResult.DONE }) }
            result
        } finally {
            commandLock.unlock()
        }
    }
}
