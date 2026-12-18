package dev.companion.domain.port

import dev.companion.domain.model.ImageBytes

/** Still image capture (F2). */
public fun interface CameraPort {
    public suspend fun capture(): ImageBytes
}
