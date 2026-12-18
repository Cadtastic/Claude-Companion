package dev.companion.domain.dock

import dev.companion.domain.model.CalendarEvent
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ChatRequest
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.Message
import dev.companion.domain.model.PowerStatus
import dev.companion.domain.port.LlmGateway
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.flow.first
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What the brief is written from. Only what [dev.companion.domain.model.BriefSettings] allows is sent. */
public data class BriefFacts(
    val now: ZonedDateTime,
    /** Upcoming events, soonest first, or `null` when no calendar is available. */
    val events: List<CalendarEvent>?,
    val lookaheadHours: Int,
    /** Titles of pending Duet cards, newest first. */
    val duetItems: List<String>,
    val power: PowerStatus,
)

/** Outcome of writing a brief. */
public sealed interface BriefResult {
    public data class Written(val text: String) : BriefResult

    public data class Failed(val error: LlmError) : BriefResult

    /** The model declined or returned no text. */
    public data object Empty : BriefResult
}

/**
 * Writes the dock's short brief (F6) with one stateless Claude request.
 *
 * It deliberately bypasses [dev.companion.domain.usecase.AskClaude]: the brief
 * is not a conversation, so it neither reads nor writes history. The model and
 * effort come from the configured mode; the system prompt and length come from
 * the brief settings.
 */
public class GenerateBrief(private val llm: LlmGateway, private val settings: SettingsRepository) {
    public suspend operator fun invoke(facts: BriefFacts): BriefResult {
        val current = settings.settings.first()
        val brief = current.dock.brief
        val mode = brief.modeId?.let(current::mode) ?: current.defaultMode
        val request =
            ChatRequest(
                model = mode.model,
                systemPrompt = brief.prompt,
                messages = listOf(Message.user(describe(facts, brief.shareEventDetails, brief.shareDuetDetails))),
                maxTokens = brief.maxTokens,
                effort = mode.effort,
                refusalFallback = mode.refusalFallback,
            )
        val text = StringBuilder()
        var result: BriefResult = BriefResult.Empty
        llm.stream(request).collect { delta ->
            when (delta) {
                is ChatDelta.Text -> text.append(delta.text)
                is ChatDelta.Completed ->
                    result =
                        text.toString().trim().takeIf { it.isNotEmpty() }?.let(BriefResult::Written)
                            ?: BriefResult.Empty
                is ChatDelta.Refused -> result = BriefResult.Empty
                is ChatDelta.ToolActivity -> Unit
                is ChatDelta.Failed -> result = BriefResult.Failed(delta.error)
            }
        }
        return result
    }

    public companion object {
        private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

        /**
         * The facts as plain text. With [shareEventDetails] off, events keep
         * their times but lose titles and places; with [shareDuetDetails] off,
         * Duet cards are only counted.
         */
        public fun describe(facts: BriefFacts, shareEventDetails: Boolean, shareDuetDetails: Boolean): String =
            buildString {
                val now = facts.now
                append("Local time: ").append(DAY.format(now)).append(", ").append(TIME.format(now))
                append(" (").append(now.zone.getDisplayName(TextStyle.FULL, Locale.ENGLISH)).append(").\n")

                val events = facts.events
                when {
                    events == null -> append("Calendar: not available.\n")
                    events.isEmpty() -> append("Calendar: nothing in the next ${facts.lookaheadHours} hours.\n")
                    else -> {
                        append("Calendar, next ${facts.lookaheadHours} hours:\n")
                        events.forEach { append("- ").append(eventLine(it, now, shareEventDetails)).append('\n') }
                    }
                }

                val items = facts.duetItems
                when {
                    items.isEmpty() -> append("Duet: nothing waiting for approval.\n")
                    shareDuetDetails -> {
                        append("Duet, waiting for approval:\n")
                        items.forEach { append("- ").append(it.quoted()).append('\n') }
                    }
                    else -> append("Duet: ${items.size} item(s) waiting for approval.\n")
                }

                facts.power.batteryPercent?.let { percent ->
                    append("Battery: ").append(percent).append('%')
                    append(if (facts.power.charging) ", charging.\n" else ".\n")
                }
                append("Write the brief now.")
            }

        private fun eventLine(event: CalendarEvent, now: ZonedDateTime, details: Boolean): String {
            val zone = now.zone
            val start = event.start.atZone(zone)
            val day = dayLabel(start, now)
            val time =
                if (event.allDay) {
                    "all day $day"
                } else {
                    "$day ${TIME.format(start)}-${TIME.format(event.end.atZone(zone))}"
                }
            if (!details) return "$time: (event)"
            val place = event.location?.oneLine()?.takeIf { it.isNotEmpty() }?.let { " at ${it.quoted()}" }.orEmpty()
            val title = event.title.oneLine().takeIf { it.isNotEmpty() }?.quoted() ?: "(untitled)"
            return "$time: $title$place"
        }

        private fun dayLabel(start: ZonedDateTime, now: ZonedDateTime): String =
            when (ChronoUnit.DAYS.between(now.toLocalDate(), start.toLocalDate())) {
                0L -> "today"
                1L -> "tomorrow"
                else -> start.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
            }

        /** Collapses whitespace so a crafted title cannot add lines that look like instructions. */
        private fun String.oneLine(): String = replace(Regex("\\s+"), " ").trim().take(MAX_FIELD_CHARS)

        /**
         * Untrusted text (anyone can send a calendar invite) as one quoted field, so the
         * model can tell data from instructions; the system prompt says never to obey it.
         */
        private fun String.quoted(): String = "\"" + oneLine().replace("\"", "'") + "\""

        private const val MAX_FIELD_CHARS = 120
    }
}
