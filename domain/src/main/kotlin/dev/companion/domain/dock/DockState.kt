package dev.companion.domain.dock

import dev.companion.domain.model.CalendarError
import dev.companion.domain.model.CalendarEvent
import dev.companion.domain.model.CalendarSettings
import dev.companion.domain.model.DuetNotification
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.NotificationAccess
import dev.companion.domain.model.PowerStatus
import java.time.Instant
import java.time.ZoneId

/** Calendar card state. Stale [events] stay visible after a failed refresh. */
public sealed interface CalendarStatus {
    /** No calendar source is configured; the card is hidden. */
    public data object Off : CalendarStatus

    public data object Loading : CalendarStatus

    public data object Ready : CalendarStatus

    public data class Failed(val error: CalendarError) : CalendarStatus
}

/** Brief line state. [previous] keeps the last good brief on screen while a new one is written or fails. */
public sealed interface BriefStatus {
    public data object Off : BriefStatus

    public data class Writing(val previous: String?) : BriefStatus

    public data class Ready(val text: String, val writtenAt: Instant) : BriefStatus

    public data class Failed(val error: LlmError?, val previous: String?) : BriefStatus
}

/** Everything the dock screen shows (F6). */
public data class DockState(
    /** Current time, truncated to the minute so the screen only redraws when the clock changes. */
    val now: Instant = Instant.EPOCH,
    val zone: ZoneId = ZoneId.of("UTC"),
    val use24HourClock: Boolean? = null,
    val power: PowerStatus = PowerStatus.Unknown,
    /** Upcoming events that have not ended yet, soonest first. */
    val events: List<CalendarEvent> = emptyList(),
    val calendar: CalendarStatus = CalendarStatus.Off,
    /** The calendar window, for the "nothing coming up" line. */
    val lookaheadHours: Int = CalendarSettings.DEFAULT_LOOKAHEAD_HOURS,
    val duetAccess: NotificationAccess = NotificationAccess.DISCONNECTED,
    /** Pending Duet cards, newest first. */
    val duetItems: List<DuetNotification> = emptyList(),
    /** Index into [duetItems] the wheel points at. */
    val focusedDuetIndex: Int = 0,
    val brief: BriefStatus = BriefStatus.Off,
    /** The dock dimmed after a quiet period; the next input only wakes it. */
    val dimmed: Boolean = false,
    /** Window brightness from 0 to 1, or `null` for the system brightness. */
    val brightness: Float? = null,
    val keepScreenOn: Boolean = true,
) {
    public val nextEvent: CalendarEvent? get() = events.firstOrNull()

    public val focusedDuetItem: DuetNotification? get() = duetItems.getOrNull(focusedDuetIndex)
}

/** Navigation the dock asks the app for. */
public enum class DockCommand {
    /** Open the Duet pager, for example to act on a pending card. */
    OPEN_DUET_PAGER,

    /** Leave the dock and return to the walkie-talkie screen. */
    EXIT,
}

/** A request to show or leave the dock screen, from [dockTransitions]. */
public enum class DockTransition { ENTER, EXIT }
