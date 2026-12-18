package dev.companion.domain.panic

import dev.companion.domain.model.ContactDelivery
import dev.companion.domain.model.DeliveryOutcome
import dev.companion.domain.model.PanicContact
import dev.companion.domain.model.PanicEvent
import dev.companion.domain.model.PanicMessage
import dev.companion.domain.port.PanicSender
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One delivery lane per contact (F17, ADR-0023), so a contact whose server is
 * down never holds up the others. Each lane sends its messages in order and
 * retries with exponential backoff while the network is away. Only the
 * newest location update matters, so a waiting update is replaced by a newer
 * one; every other message (the alert, duress, safe, expired) is kept until
 * it is delivered, rejected, or the lanes are closed.
 */
internal class PanicDelivery(
    contacts: List<PanicContact>,
    private val sender: PanicSender,
    private val scope: CoroutineScope,
    private val retryDelayMs: Long,
    private val maxRetryDelayMs: Long,
    private val onDelivered: (PanicMessage) -> Unit,
    private val onError: (Exception) -> Unit,
) {
    private val lanes = contacts.map { Lane(it) }
    private val statuses =
        MutableStateFlow(contacts.map { ContactDelivery(it.id, it.label, ContactDelivery.Status.SENDING) })

    /** Progress of each contact's latest message. */
    val deliveries: StateFlow<List<ContactDelivery>> = statuses

    private val jobs: List<Job> = lanes.map { lane -> scope.launch { lane.run() } }

    suspend fun offer(message: PanicMessage) {
        lanes.forEach { it.offer(message) }
    }

    /** True once every lane has nothing left to send. */
    suspend fun isIdle(): Boolean = lanes.all { it.isIdle() }

    /** Waits up to [timeoutMs] for every lane to finish, then stops them. */
    suspend fun drainAndClose(timeoutMs: Long) {
        withTimeoutOrNull(timeoutMs) {
            while (!isIdle()) delay(DRAIN_POLL_MS)
        }
        close()
    }

    fun close() {
        jobs.forEach { it.cancel() }
    }

    private fun setStatus(contactId: String, status: ContactDelivery.Status) {
        statuses.update { list -> list.map { if (it.contactId == contactId) it.copy(status = status) else it } }
    }

    private inner class Lane(private val contact: PanicContact) {
        private val lock = Mutex()
        private val queue = ArrayDeque<PanicMessage>()
        private val wake = Channel<Unit>(Channel.CONFLATED)

        private var busy = false

        suspend fun offer(message: PanicMessage) {
            lock.withLock {
                if (message.event == PanicEvent.UPDATE) queue.removeAll { it.event == PanicEvent.UPDATE }
                queue.addLast(message)
            }
            wake.trySend(Unit)
        }

        suspend fun isIdle(): Boolean = lock.withLock { !busy && queue.isEmpty() }

        suspend fun run() {
            while (true) {
                val next = lock.withLock { queue.firstOrNull().also { busy = it != null } }
                if (next == null) {
                    wake.receive()
                    continue
                }
                setStatus(contact.id, ContactDelivery.Status.SENDING)
                deliver(next)
                lock.withLock {
                    if (queue.firstOrNull() === next) queue.removeFirst()
                    busy = false
                }
            }
        }

        /** Returns when [message] is delivered, rejected, or replaced by a newer update. */
        private suspend fun deliver(message: PanicMessage) {
            var backoff = retryDelayMs
            while (true) {
                val outcome =
                    try {
                        sender.send(contact, message)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // A sender should never throw; treat it as a network failure rather than lose the alert.
                        onError(e)
                        DeliveryOutcome.Retry(e.javaClass.simpleName)
                    }
                when (outcome) {
                    DeliveryOutcome.Delivered -> {
                        setStatus(contact.id, ContactDelivery.Status.DELIVERED)
                        onDelivered(message)
                        return
                    }
                    is DeliveryOutcome.Rejected -> {
                        setStatus(contact.id, ContactDelivery.Status.REJECTED)
                        return
                    }
                    is DeliveryOutcome.Retry -> {
                        setStatus(contact.id, ContactDelivery.Status.RETRYING)
                        delay(backoff)
                        backoff = (backoff * 2).coerceAtMost(maxRetryDelayMs)
                        if (message.event == PanicEvent.UPDATE && supersededBy(message)) return
                    }
                }
            }
        }

        private suspend fun supersededBy(message: PanicMessage): Boolean = lock.withLock {
            queue.any { it !== message && it.event == PanicEvent.UPDATE && it.sequence > message.sequence }
        }
    }

    private companion object {
        const val DRAIN_POLL_MS = 250L
    }
}
