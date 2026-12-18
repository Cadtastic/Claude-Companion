package dev.companion.domain.network

import dev.companion.domain.model.Capture
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.DropReason
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.OrganizeFailure
import dev.companion.domain.model.OutboxEntry
import dev.companion.domain.model.OutboxEvent
import dev.companion.domain.model.OutboxPayload
import dev.companion.domain.model.SinkOutcome
import dev.companion.domain.model.SinkType
import dev.companion.domain.port.CaptureInbox
import dev.companion.domain.port.CaptureOrganizer
import dev.companion.domain.port.CaptureSink
import dev.companion.domain.port.ConnectivityMonitor
import dev.companion.domain.port.OrganizeResult
import dev.companion.domain.port.Outbox
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.usecase.AskClaude
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sends the offline queue once the device is back online (F7, ADR-0018).
 *
 * Entries go oldest first, one at a time, so answers arrive in the order the
 * questions were asked. After a failure the drainer waits (doubling from
 * `outbox.retryDelayMs`) or until the network changes, whichever comes first.
 *
 * - Questions go through [AskClaude], so the exchange lands in history like
 *   any other and the answer is offered to the screens in [answers].
 * - Capture retries organise again if asked, update the local list in place,
 *   then deliver to the sinks still owed the capture.
 * - Entries past `outbox.maxAgeHours` are dropped unsent; entries that keep
 *   failing are dropped after `outbox.maxAttempts`. Lost connections and key
 *   problems never count as attempts.
 *
 * [run] never returns; start it once in a long-lived scope.
 */
public class OutboxDrainer(
    private val outbox: Outbox,
    private val monitor: ConnectivityMonitor,
    private val settings: SettingsRepository,
    private val askClaude: AskClaude,
    private val organizer: CaptureOrganizer,
    private val sinks: List<CaptureSink>,
    private val inbox: CaptureInbox,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutableEvents = MutableSharedFlow<OutboxEvent>(extraBufferCapacity = EVENT_BUFFER)

    /** Everything the queue did, as it happens. Not replayed. */
    public val events: SharedFlow<OutboxEvent> = mutableEvents.asSharedFlow()

    private val mutableAnswers = MutableStateFlow<List<OutboxEvent.Answered>>(emptyList())

    /**
     * Answers to queued questions that no screen has shown yet, oldest first.
     * Kept in memory only; the exchange itself is in history.
     */
    public val answers: StateFlow<List<OutboxEvent.Answered>> = mutableAnswers.asStateFlow()

    /** A screen showed the answer to entry [id]. */
    public fun acknowledge(id: String) {
        mutableAnswers.update { list -> list.filterNot { it.entry.id == id } }
    }

    public suspend fun run(): Nothing {
        var failures = 0
        while (true) {
            awaitOnline()
            when (drainOnce()) {
                Pass.EMPTY -> {
                    failures = 0
                    outbox.entries.first { it.isNotEmpty() }
                }
                Pass.OFFLINE -> Unit
                Pass.STALLED -> {
                    failures++
                    val retry = settings.settings.first().network.outbox
                    val wait = backoff(retry.retryDelayMs, retry.maxRetryDelayMs, failures)
                    // A network change (for example Wi-Fi coming back) is worth trying straight away.
                    withTimeoutOrNull(wait) { monitor.connectivity.drop(1).first() }
                }
            }
        }
    }

    /** Sends what can be sent now. Internal so tests can drive one pass at a time. */
    internal suspend fun drainOnce(): Pass {
        for (entry in outbox.entries.first()) {
            val current = settings.settings.first()
            if (!NetworkPolicy.isOnline(monitor.connectivity.value, current.network)) return Pass.OFFLINE
            if (clock() - entry.createdAtMillis > current.network.outbox.maxAgeMillis) {
                drop(entry, DropReason.Expired)
                continue
            }
            val result =
                try {
                    when (val payload = entry.payload) {
                        is OutboxPayload.Question -> ask(entry, payload)
                        is OutboxPayload.CaptureRetry -> retryCapture(entry, payload, current)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // An adapter bug must not wedge the queue; count it so the entry is dropped eventually.
                    Result.Retry(counts = true, error = LlmError.Unknown(e.javaClass.simpleName))
                }
            when (result) {
                Result.Done -> Unit
                is Result.Retry -> {
                    val attempts = if (result.counts) entry.attempts + 1 else entry.attempts
                    val latest = latest(entry.id) ?: entry
                    if (attempts >= current.network.outbox.maxAttempts) {
                        drop(latest, DropReason.TooManyAttempts(result.error))
                    } else {
                        outbox.update(latest.copy(attempts = attempts))
                    }
                    return Pass.STALLED
                }
            }
        }
        return Pass.EMPTY
    }

    private suspend fun ask(entry: OutboxEntry, question: OutboxPayload.Question): Result {
        val answer = StringBuilder()
        var outcome: ChatDelta? = null
        askClaude(question.conversationId, question.message, question.modeId).collect { delta ->
            when (delta) {
                is ChatDelta.Text -> answer.append(delta.text)
                else -> outcome = delta
            }
        }
        return when (val end = outcome) {
            is ChatDelta.Completed -> {
                if (answer.isEmpty()) {
                    drop(entry, DropReason.Rejected("empty answer"))
                } else {
                    outbox.remove(entry.id)
                    val answered = OutboxEvent.Answered(entry, question.message.text(), answer.toString())
                    mutableAnswers.update { (it + answered).takeLast(MAX_UNSEEN_ANSWERS) }
                    mutableEvents.emit(answered)
                }
                Result.Done
            }
            is ChatDelta.Refused -> {
                drop(entry, DropReason.Rejected("declined" + (end.category?.let { " ($it)" } ?: "")))
                Result.Done
            }
            is ChatDelta.Failed -> onLlmFailure(entry, end.error)
            // A stream that ended without a terminal item: treat like a lost connection.
            is ChatDelta.Text, null -> Result.Retry(counts = false, error = LlmError.Network)
        }
    }

    private suspend fun onLlmFailure(entry: OutboxEntry, error: LlmError): Result = when (error) {
        LlmError.Network, LlmError.MissingApiKey, LlmError.Unauthorized -> Result.Retry(counts = false, error = error)
        LlmError.RateLimited, LlmError.Overloaded, is LlmError.Unknown -> Result.Retry(counts = true, error = error)
        is LlmError.InvalidRequest -> {
            drop(entry, DropReason.Rejected(error.detail))
            Result.Done
        }
    }

    private suspend fun retryCapture(
        entry: OutboxEntry,
        retry: OutboxPayload.CaptureRetry,
        current: CompanionSettings,
    ): Result {
        var pending = retry
        if (pending.reorganize) {
            when (val organized = reorganize(pending.capture, current)) {
                is Reorganized.Retry -> return organized.result
                is Reorganized.Finished -> {
                    pending = pending.copy(capture = organized.capture, reorganize = false)
                    if (pending.keptLocally && organized.capture !== retry.capture) {
                        // Replaces the fallback note in the local list; the id is the same.
                        inbox.add(organized.capture, current.capture.localMaxCaptures)
                    }
                    if (pending.sinks.isNotEmpty()) outbox.update(entry.copy(payload = pending))
                }
            }
        }

        val remaining = mutableListOf<SinkType>()
        var lastFailure: String? = null
        var delivered = false
        for (type in pending.sinks) {
            when (val outcome = sinks.firstOrNull { it.type == type }?.deliver(pending.capture)) {
                SinkOutcome.Delivered -> delivered = true
                // Nowhere to send it any more; the capture is still in the local list if it was kept.
                SinkOutcome.NotConfigured, null -> Unit
                is SinkOutcome.Failed -> {
                    remaining += type
                    lastFailure = outcome.detail
                }
            }
        }
        if (remaining.isNotEmpty()) {
            outbox.update(entry.copy(payload = pending.copy(sinks = remaining)))
            return Result.Retry(counts = true, error = LlmError.Unknown(lastFailure.orEmpty()))
        }
        // Same rule as the first try (ADR-0013): without a local sink, the local copy was only a safety net.
        if (delivered && pending.keptLocally && SinkType.LOCAL !in current.capture.sinks) {
            inbox.remove(pending.capture.id)
        }
        outbox.remove(entry.id)
        mutableEvents.emit(OutboxEvent.CaptureSent(entry, pending.capture))
        return Result.Done
    }

    private suspend fun reorganize(capture: Capture, current: CompanionSettings): Reorganized {
        val config = current.capture
        val mode = config.modeId?.let(current::mode) ?: current.defaultMode
        return when (val result = organizer.organize(capture.transcript, mode, config.instructions, config.maxTokens)) {
            is OrganizeResult.Organized ->
                if (result.items.isEmpty()) {
                    Reorganized.Finished(capture)
                } else {
                    Reorganized.Finished(capture.copy(items = result.items, structured = true))
                }
            is OrganizeResult.Failed ->
                when (val reason = result.reason) {
                    is OrganizeFailure.Llm ->
                        when (reason.error) {
                            LlmError.Network, LlmError.MissingApiKey, LlmError.Unauthorized ->
                                Reorganized.Retry(Result.Retry(counts = false, error = reason.error))
                            LlmError.RateLimited, LlmError.Overloaded, is LlmError.Unknown ->
                                Reorganized.Retry(Result.Retry(counts = true, error = reason.error))
                            // Claude can't take this transcript: keep the note as it is and deliver it.
                            is LlmError.InvalidRequest -> Reorganized.Finished(capture)
                        }
                    // Claude answered but couldn't organise it: the note stays a note.
                    is OrganizeFailure.Refused, OrganizeFailure.Unreadable -> Reorganized.Finished(capture)
                }
        }
    }

    private suspend fun drop(entry: OutboxEntry, reason: DropReason) {
        outbox.remove(entry.id)
        mutableEvents.emit(OutboxEvent.Dropped(entry, reason))
    }

    private suspend fun latest(id: String): OutboxEntry? = outbox.entries.first().firstOrNull { it.id == id }

    private suspend fun awaitOnline() {
        combine(settings.settings, monitor.connectivity) { current, connectivity ->
            NetworkPolicy.isOnline(connectivity, current.network)
        }.first { it }
    }

    internal enum class Pass {
        /** Everything that was queued has been sent or dropped. */
        EMPTY,

        /** The network went away mid-pass. */
        OFFLINE,

        /** An entry failed and the rest wait behind it. */
        STALLED,
    }

    private sealed interface Result {
        data object Done : Result

        /** Try again later; [counts] says whether this counts towards `maxAttempts`. */
        data class Retry(val counts: Boolean, val error: LlmError?) : Result
    }

    private sealed interface Reorganized {
        data class Finished(val capture: Capture) : Reorganized

        data class Retry(val result: Result) : Reorganized
    }

    public companion object {
        internal const val MAX_UNSEEN_ANSWERS: Int = 10
        private const val EVENT_BUFFER: Int = 16

        /** [base] doubled for each failure after the first, capped at [max]. */
        internal fun backoff(base: Long, max: Long, failures: Int): Long {
            val shift = (failures - 1).coerceIn(0, MAX_SHIFT)
            return (base shl shift).coerceAtMost(max)
        }

        private const val MAX_SHIFT = 20
    }
}

/** The text of a message, joined; a photo-only question shows as "[photo]". */
internal fun dev.companion.domain.model.Message.text(): String =
    content.filterIsInstance<ContentPart.Text>().joinToString(" ") { it.text }.ifBlank { "[photo]" }
