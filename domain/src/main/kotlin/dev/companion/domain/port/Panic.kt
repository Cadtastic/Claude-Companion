package dev.companion.domain.port

import dev.companion.domain.model.ActiveAlert
import dev.companion.domain.model.DeliveryOutcome
import dev.companion.domain.model.PanicContact
import dev.companion.domain.model.PanicMessage
import dev.companion.domain.model.PanicSetup
import dev.companion.domain.model.PinHash
import kotlinx.coroutines.flow.Flow

/**
 * The panic button's own sealed storage (F17, ADR-0023): setup and the alert
 * in progress. Separate from every other store, so a duress wipe of the
 * launcher's data never stops an alert that is still being sent.
 */
public interface PanicStore {
    /** The current setup on collection, then every change. */
    public val setup: Flow<PanicSetup>

    public suspend fun saveSetup(setup: PanicSetup)

    /** The alert in progress, or null. */
    public suspend fun activeAlert(): ActiveAlert?

    public suspend fun saveActiveAlert(alert: ActiveAlert?)

    /** Deletes setup and any alert, and destroys the key. */
    public suspend fun clearAll()
}

/** Sends one message to one contact. Never throws for network or server errors. */
public fun interface PanicSender {
    public suspend fun send(contact: PanicContact, message: PanicMessage): DeliveryOutcome
}

/** Slow, salted one-way hashing for the safe and duress PINs. */
public interface PinHasher {
    public fun hash(pin: String): PinHash

    /** Compares in constant time. */
    public fun matches(pin: String, hash: PinHash): Boolean
}

/** Vibration cues. Implementations do nothing when the hardware has no vibrator. */
public interface PanicFeedback {
    /** One short pulse per countdown second. */
    public fun countdownTick()

    /** The first alert reached at least one contact. */
    public fun sent()

    /** The countdown was cancelled or the alert ended. */
    public fun stopped()
}
