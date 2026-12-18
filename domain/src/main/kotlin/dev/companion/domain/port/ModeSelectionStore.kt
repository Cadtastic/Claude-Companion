package dev.companion.domain.port

import kotlinx.coroutines.flow.Flow

/**
 * Remembers which mode the mode dial (F3) last selected, so the choice
 * survives a restart. Stores only the mode ID; the mode itself comes from
 * configuration, so an ID that no longer exists simply falls back to the
 * default mode.
 */
public interface ModeSelectionStore {
    /** The selected mode ID, or `null` when nothing has been picked yet. */
    public val selectedModeId: Flow<String?>

    public suspend fun select(modeId: String)
}
