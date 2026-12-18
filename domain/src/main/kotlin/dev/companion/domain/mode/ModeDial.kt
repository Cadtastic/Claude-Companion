package dev.companion.domain.mode

import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.model.Mode
import dev.companion.domain.port.ModeSelectionStore
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The mode dial (F3): the scroll wheel steps through the configured modes,
 * and the next PTT press uses the one shown.
 *
 * Modes come from configuration in the order they are listed, and the dial
 * wraps around at both ends. The selection is persisted through
 * [ModeSelectionStore]; if the selected mode is later removed from the
 * configuration, the dial falls back to the default mode.
 */
public class ModeDial(private val settings: SettingsRepository, private val selection: ModeSelectionStore) {
    // Serialises read-modify-write so quick wheel ticks never overwrite each other.
    private val turning = Mutex()

    /** The mode the next exchange uses, with its place on the dial. */
    public val position: Flow<DialPosition> =
        combine(settings.settings, selection.selectedModeId, ::resolve).distinctUntilChanged()

    /** The mode the next exchange uses. */
    public suspend fun active(): Mode = position.first().mode

    /**
     * Moves the dial by [steps]: positive moves towards the end of the list
     * (wheel down), negative towards the start (wheel up). Returns the new mode.
     */
    public suspend fun turn(steps: Int): Mode = turning.withLock {
        val current = position.first()
        val modes = current.modes
        val next = modes[Math.floorMod(current.index + steps, modes.size)]
        if (next.id != current.mode.id) selection.select(next.id)
        next
    }

    /** Selects the mode with [modeId]. Returns false, and changes nothing, if no such mode is configured. */
    public suspend fun select(modeId: String): Boolean = turning.withLock {
        val known = settings.settings.first().mode(modeId) != null
        if (known) selection.select(modeId)
        known
    }

    private fun resolve(current: CompanionSettings, selectedId: String?): DialPosition {
        val mode = selectedId?.let(current::mode) ?: current.defaultMode
        return DialPosition(mode = mode, index = current.modes.indexOf(mode), modes = current.modes)
    }
}

/** The selected [mode], its zero-based [index] and every mode on the dial. */
public data class DialPosition(val mode: Mode, val index: Int, val modes: List<Mode>) {
    init {
        require(index in modes.indices) { "index $index is outside the dial" }
    }

    /** One-based position for display, for example "2/4". */
    public val label: String get() = "${index + 1}/${modes.size}"
}
