package dev.companion.domain.display

import dev.companion.domain.model.DisplaySettings
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.TextScaleStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

/** The launcher's text size right now and where it sits among the configured steps. */
public data class TextSizeState(
    val scale: Float,
    val index: Int,
    val steps: List<Float>,
    /** True when the size is the configured default, picked or not. */
    val isDefault: Boolean,
) {
    public val canGrow: Boolean get() = index < steps.lastIndex
    public val canShrink: Boolean get() = index > 0

    /** The size as a whole percentage of Material's own size, e.g. 130. */
    public val percent: Int get() = Math.round(scale * PERCENT)

    private companion object {
        const val PERCENT = 100f
    }
}

/**
 * The launcher's own text size, independent of Android's font size. A picked
 * size that is no longer a configured step snaps to the nearest one, so a
 * config change never leaves the launcher at an unreachable size.
 */
public class TextSize(private val settings: SettingsRepository, private val store: TextScaleStore) {
    // Serialises read-modify-write so quick taps never overwrite each other.
    private val stepping = Mutex()

    public val state: Flow<TextSizeState> =
        combine(settings.settings, store.textScale) { current, picked -> resolve(current.display, picked) }
            .distinctUntilChanged()

    /** One step larger; returns the new state. Does nothing at the largest step. */
    public suspend fun larger(): TextSizeState = step(+1)

    /** One step smaller; returns the new state. Does nothing at the smallest step. */
    public suspend fun smaller(): TextSizeState = step(-1)

    /** Back to the configured default. */
    public suspend fun reset() {
        stepping.withLock { store.clear() }
    }

    private suspend fun step(direction: Int): TextSizeState = stepping.withLock {
        val current = state.first()
        val next = (current.index + direction).coerceIn(0, current.steps.lastIndex)
        if (next == current.index) return@withLock current
        val scale = current.steps[next]
        store.set(scale)
        resolve(settings.settings.first().display, scale)
    }

    private fun resolve(display: DisplaySettings, picked: Float?): TextSizeState {
        val steps = display.textScaleSteps
        val index = nearestIndex(steps, picked ?: display.textScale)
        val defaultIndex = nearestIndex(steps, display.textScale)
        return TextSizeState(scale = steps[index], index = index, steps = steps, isDefault = index == defaultIndex)
    }

    private fun nearestIndex(steps: List<Float>, scale: Float): Int = steps.indices.minBy { abs(steps[it] - scale) }
}
