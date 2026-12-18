package dev.companion.domain.port

import dev.companion.domain.model.CameraPosition

/**
 * Turns a motorised camera, such as the R1's rotating camera, between a
 * looking position and a stowed (privacy) position. Optional: devices and
 * setups without motor control use [None].
 */
public fun interface CameraMotor {
    /** Moves the camera. Returns false when the motor cannot be driven; callers carry on without it. */
    public suspend fun move(position: CameraPosition): Boolean

    public companion object {
        /** No motor control: the camera stays where it is. */
        public val None: CameraMotor = CameraMotor { false }
    }
}
