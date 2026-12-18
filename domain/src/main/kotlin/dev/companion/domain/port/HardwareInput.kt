package dev.companion.domain.port

import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.Posture
import kotlinx.coroutines.flow.Flow

/** Normalised hardware button events (PTT, wheel). */
public interface HardwareInput {
    public val events: Flow<HardwareEvent>
}

/** Device posture from the accelerometer (F4). */
public interface MotionSensor {
    public val posture: Flow<Posture>
}
