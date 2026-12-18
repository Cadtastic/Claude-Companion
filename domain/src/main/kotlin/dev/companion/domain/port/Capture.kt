package dev.companion.domain.port

import dev.companion.domain.model.Capture
import dev.companion.domain.model.CaptureDestinations
import dev.companion.domain.model.CaptureItem
import dev.companion.domain.model.Mode
import dev.companion.domain.model.OrganizeFailure
import dev.companion.domain.model.SinkOutcome
import dev.companion.domain.model.SinkType
import kotlinx.coroutines.flow.Flow

/** Turns a spoken ramble into tasks and notes (F9, ADR-0013). */
public fun interface CaptureOrganizer {
    /**
     * Asks Claude, using [mode]'s model and effort, to split [transcript] into
     * items. [instructions] is extra, user-configured guidance. Never throws
     * for API failures; returns [OrganizeResult.Failed] instead.
     */
    public suspend fun organize(transcript: String, mode: Mode, instructions: String, maxTokens: Long): OrganizeResult
}

public sealed interface OrganizeResult {
    public data class Organized(val items: List<CaptureItem>) : OrganizeResult

    public data class Failed(val reason: OrganizeFailure) : OrganizeResult
}

/**
 * Somewhere a finished capture goes. Implementations report problems as
 * [SinkOutcome.Failed] or [SinkOutcome.NotConfigured] rather than throwing.
 */
public interface CaptureSink {
    public val type: SinkType

    public suspend fun deliver(capture: Capture): SinkOutcome
}

/** The on-device list of captures, newest first. Stored encrypted. */
public interface CaptureInbox {
    public val captures: Flow<List<Capture>>

    /** Adds [capture] at the top and keeps at most [maxCaptures]. */
    public suspend fun add(capture: Capture, maxCaptures: Int)

    public suspend fun remove(id: String)

    /** Deletes every capture and destroys the encryption key. */
    public suspend fun clearAll()
}

/** Personal capture destinations, kept encrypted on the device. */
public interface CaptureDestinationStore {
    public val destinations: Flow<CaptureDestinations>

    public suspend fun save(destinations: CaptureDestinations)

    public suspend fun clear()
}
