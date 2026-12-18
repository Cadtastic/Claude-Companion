package dev.companion.domain.port

import dev.companion.domain.model.FixRequest
import dev.companion.domain.model.InterpretFailure
import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.LocationReminder
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.Mode
import dev.companion.domain.model.Place
import dev.companion.domain.model.ReminderCommand
import dev.companion.domain.reminders.ReminderBook
import kotlinx.coroutines.flow.Flow

/**
 * The platform location providers, without Google Play services (F11,
 * ADR-0017). Coordinates never leave the device through this port.
 */
public interface LocationSource {
    public fun status(): LocationStatus

    /**
     * The current status on collection, then each change to location
     * settings or providers. Permission changes are seen on the next settings
     * change or collection; callers re-collect when the app returns to the
     * foreground.
     */
    public fun statusChanges(): Flow<LocationStatus>

    /**
     * Fixes as the providers deliver them, at roughly [request]'s pace, while
     * collected. Completes normally when location becomes unavailable (access
     * revoked, location switched off); never throws for that.
     */
    public fun fixes(request: FixRequest): Flow<LocationFix>

    /** One fresh fix, or null when none arrives within [timeoutMs] or location is unavailable. */
    public suspend fun currentFix(timeoutMs: Long): LocationFix?
}

/** Saved places and reminders, kept encrypted on the device. */
public interface LocationReminderStore {
    /** The current book on collection, then every change. */
    public val book: Flow<ReminderBook>

    /**
     * Applies [change] to the current book atomically and persists the result.
     * Returns the saved book. [change] must be pure: it may be retried.
     */
    public suspend fun update(change: (ReminderBook) -> ReminderBook): ReminderBook

    /** Deletes every place and reminder and destroys the encryption key. */
    public suspend fun clearAll()
}

/** Reads a spoken request with Claude. Only the transcript and saved place names are sent, never coordinates. */
public fun interface ReminderInterpreter {
    /** Never throws for API failures; returns [InterpretResult.Failed] instead. */
    public suspend fun interpret(
        transcript: String,
        placeNames: List<String>,
        mode: Mode,
        maxTokens: Long,
    ): InterpretResult
}

public sealed interface InterpretResult {
    public data class Understood(val command: ReminderCommand) : InterpretResult

    public data class Failed(val reason: InterpretFailure) : InterpretResult
}

/** Tells the user a reminder fired, for example with a notification. */
public fun interface ReminderAlerts {
    public suspend fun alert(reminder: LocationReminder, place: Place)
}
