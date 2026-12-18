package dev.companion.domain.port

import dev.companion.domain.model.HardwareEvent
import kotlinx.coroutines.flow.Flow

/** Normalised hardware button events (PTT, wheel). */
public interface HardwareInput {
    public val events: Flow<HardwareEvent>
}
