package dev.companion.domain.port

import kotlinx.coroutines.flow.Flow

/**
 * Remembers the text size picked on the device, so it survives a restart.
 * Stores only the number; which sizes are allowed comes from configuration.
 */
public interface TextScaleStore {
    /** The picked scale, or `null` when the person has not picked one (the configured default applies). */
    public val textScale: Flow<Float?>

    public suspend fun set(scale: Float)

    /** Forgets the pick, so the configured default applies again. */
    public suspend fun clear()
}
