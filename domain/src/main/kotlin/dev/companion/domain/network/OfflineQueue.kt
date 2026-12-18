package dev.companion.domain.network

import dev.companion.domain.model.Capture
import dev.companion.domain.model.Message
import dev.companion.domain.model.OutboxEntry
import dev.companion.domain.model.OutboxPayload
import dev.companion.domain.model.QuestionOrigin
import dev.companion.domain.model.SinkType
import dev.companion.domain.port.ConnectivityMonitor
import dev.companion.domain.port.Outbox
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The front door of the offline queue (F7, ADR-0018): screens ask whether
 * they are online and hand over work that could not be sent. Limits from
 * `network.outbox` are enforced here, so a full queue refuses new work
 * instead of silently dropping older work.
 *
 * Every `offer` returns true only once the entry is stored; false means the
 * caller still owns the work and must tell the user it was not kept.
 */
public class OfflineQueue(
    private val outbox: Outbox,
    private val monitor: ConnectivityMonitor,
    private val settings: SettingsRepository,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { java.util.UUID.randomUUID().toString() },
) {
    private val lock = Mutex()

    /** True when a request has a reasonable chance of reaching the internet now. */
    public suspend fun isOnline(): Boolean =
        NetworkPolicy.isOnline(monitor.connectivity.value, settings.settings.first().network)

    /** Queues a question to be asked once online. */
    public suspend fun offerQuestion(
        conversationId: String,
        message: Message,
        modeId: String?,
        origin: QuestionOrigin,
    ): Boolean {
        val config = settings.settings.first().network.outbox
        val allowed =
            when (origin) {
                QuestionOrigin.TALK -> config.queueQuestions
                QuestionOrigin.LOOK -> config.queueLook
            }
        if (!allowed) return false
        return add(OutboxPayload.Question(conversationId, message, modeId, origin))
    }

    /**
     * Queues a voice capture for retry: delivery to the [sinks] that could
     * not be reached (only webhooks are retried; the local list is written
     * at once and email needs the user), and organising again if
     * [reorganize] is set.
     */
    public suspend fun offerCapture(
        capture: Capture,
        sinks: List<SinkType>,
        reorganize: Boolean,
        keptLocally: Boolean,
    ): Boolean {
        if (!settings.settings.first().network.outbox.retryCaptures) return false
        val retried = sinks.filter { it in RETRIED_SINKS }.distinct()
        if (retried.isEmpty() && !reorganize) return false
        return add(OutboxPayload.CaptureRetry(capture, retried, reorganize, keptLocally))
    }

    private suspend fun add(payload: OutboxPayload): Boolean = lock.withLock {
        val config = settings.settings.first().network.outbox
        val entry = OutboxEntry(newId(), clock(), payload)
        try {
            val queued = outbox.entries.first()
            if (queued.size >= config.maxItems) return false
            if (entry.hasPhoto && queued.count { it.hasPhoto } >= config.maxPhotos) return false
            outbox.add(entry)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Storage failed (for example the Keystore is busy): the caller keeps the work and says so.
            false
        }
    }

    private companion object {
        val RETRIED_SINKS = setOf(SinkType.WEBHOOK)
    }
}
