package dev.companion.domain.fake

import dev.companion.domain.model.ActiveAlert
import dev.companion.domain.model.ContactKind
import dev.companion.domain.model.DeliveryOutcome
import dev.companion.domain.model.PanicContact
import dev.companion.domain.model.PanicMessage
import dev.companion.domain.model.PanicSetup
import dev.companion.domain.model.PinHash
import dev.companion.domain.port.PanicFeedback
import dev.companion.domain.port.PanicSender
import dev.companion.domain.port.PanicStore
import dev.companion.domain.port.PinHasher
import kotlinx.coroutines.flow.MutableStateFlow

class InMemoryPanicStore(initial: PanicSetup = PanicSetup(), var alert: ActiveAlert? = null) : PanicStore {
    override val setup: MutableStateFlow<PanicSetup> = MutableStateFlow(initial)
    var clears: Int = 0
        private set

    override suspend fun saveSetup(setup: PanicSetup) {
        this.setup.value = setup
    }

    override suspend fun activeAlert(): ActiveAlert? = alert

    override suspend fun saveActiveAlert(alert: ActiveAlert?) {
        this.alert = alert
    }

    override suspend fun clearAll() {
        clears++
        setup.value = PanicSetup()
        alert = null
    }
}

/**
 * Records every attempt. [outcomes] scripts results per contact id, one per
 * attempt; when a contact's script runs out it is [default].
 */
class FakePanicSender(var default: DeliveryOutcome = DeliveryOutcome.Delivered) : PanicSender {
    data class Attempt(val contactId: String, val message: PanicMessage, val outcome: DeliveryOutcome)

    val attempts: MutableList<Attempt> = mutableListOf()
    val outcomes: MutableMap<String, ArrayDeque<DeliveryOutcome>> = mutableMapOf()

    /** Delivered messages per contact, in order. */
    fun delivered(contactId: String): List<PanicMessage> =
        attempts.filter { it.contactId == contactId && it.outcome == DeliveryOutcome.Delivered }.map { it.message }

    fun script(contactId: String, vararg results: DeliveryOutcome) {
        outcomes.getOrPut(contactId) { ArrayDeque() }.addAll(results)
    }

    override suspend fun send(contact: PanicContact, message: PanicMessage): DeliveryOutcome {
        val outcome = outcomes[contact.id]?.removeFirstOrNull() ?: default
        attempts += Attempt(contact.id, message, outcome)
        return outcome
    }
}

/** Not a real hash: the "hash" is the PIN's bytes. Fast, for tests only. */
class FakePinHasher : PinHasher {
    override fun hash(pin: String): PinHash = PinHash(byteArrayOf(1), pin.toByteArray(), 1)

    /** How many hash checks ran; a real check costs the same each time. */
    var checks: Int = 0
        private set

    override fun matches(pin: String, hash: PinHash): Boolean {
        checks++
        return pin.toByteArray().contentEquals(hash.hash)
    }
}

class FakePanicFeedback : PanicFeedback {
    var ticks: Int = 0
    var sent: Int = 0
    var stopped: Int = 0

    override fun countdownTick() {
        ticks++
    }

    override fun sent() {
        sent++
    }

    override fun stopped() {
        stopped++
    }
}

fun testContact(id: String, kind: ContactKind = ContactKind.NTFY): PanicContact =
    PanicContact(id = id, label = "Contact $id", kind = kind, url = "https://ntfy.example/$id")
