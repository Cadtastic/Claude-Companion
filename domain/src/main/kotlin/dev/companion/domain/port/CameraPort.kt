package dev.companion.domain.port

import dev.companion.domain.model.ImageBytes

/**
 * Still image capture (F2).
 *
 * A camera is slow to open, so callers that know a capture is coming (for
 * example the Look screen becoming visible) call [prepare] first and [release]
 * when they are done. [capture] works without [prepare]; it is just slower.
 */
public fun interface CameraPort {
    /**
     * Captures one still, upright and sized for Claude vision.
     *
     * @throws dev.companion.domain.model.CameraException when no camera can be
     *   used or the capture fails.
     */
    public suspend fun capture(): ImageBytes

    /** Opens the camera ahead of a capture. Idempotent. */
    public suspend fun prepare() {}

    /** Closes the camera so it uses no power and no other app is blocked. Idempotent and non-blocking. */
    public fun release() {}
}
