package dev.companion.domain.port

import dev.companion.domain.model.BleAdvert
import dev.companion.domain.model.ScanPower
import dev.companion.domain.model.ScannerStatus
import dev.companion.domain.model.SoundResult
import dev.companion.domain.model.SuspectTracker
import kotlinx.coroutines.flow.Flow

/**
 * Passive Bluetooth LE scanning for tracker advertisements (F14, ADR-0026).
 * Implementations filter in the radio for the tracker formats, so the
 * scan keeps working with the screen off and wakes the CPU only for tags.
 */
public interface TrackerScanner {
    public fun status(): ScannerStatus

    /**
     * Advertisements while collected, at [power]. Results may arrive in
     * batches up to [reportDelayMs] late, each with its own receive time.
     * Completes normally when scanning becomes impossible (Bluetooth off,
     * permission revoked); never throws for that.
     */
    public fun scan(power: ScanPower, reportDelayMs: Long): Flow<BleAdvert>
}

/** Asks a DULT tag to play its sound, so a person can find it (non-owner sound, ADR-0026). */
public fun interface TrackerSoundPlayer {
    /** Never throws for radio failures; returns a [SoundResult] instead. */
    public suspend fun playSound(address: String): SoundResult
}

/** Tells the user a tracker seems to be following them, for example with a notification. */
public fun interface TrackerAlerts {
    public suspend fun alert(suspect: SuspectTracker)
}

/**
 * Tags the user has said are theirs or harmless, kept sealed on the device.
 * Keys are `KIND:ADDRESS`; tags that change address are ignored only until
 * they do.
 */
public interface TrackerIgnoreStore {
    /** The current set on collection, then every change. */
    public val ignored: Flow<Set<String>>

    /** Applies [change] atomically and persists it. [change] must be pure: it may be retried. */
    public suspend fun update(change: (Set<String>) -> Set<String>): Set<String>

    /** Forgets every ignored tag and destroys the encryption key. */
    public suspend fun clearAll()
}
