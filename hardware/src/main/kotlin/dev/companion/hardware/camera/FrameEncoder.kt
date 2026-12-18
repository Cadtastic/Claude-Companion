package dev.companion.hardware.camera

import android.graphics.Bitmap
import android.graphics.Matrix
import dev.companion.domain.model.CameraSettings
import dev.companion.domain.model.ImageBytes
import java.io.ByteArrayOutputStream

/**
 * Turns a captured frame into an upright, downscaled JPEG. Pixels are rotated
 * rather than tagged with EXIF, so every consumer (Claude included) sees the
 * image the right way up.
 */
internal object FrameEncoder {
    fun encode(frame: Bitmap, sensorRotationDegrees: Int, settings: CameraSettings): ImageBytes {
        val rotation = CaptureGeometry.totalRotation(sensorRotationDegrees, settings.extraRotationDegrees)
        val scale = CaptureGeometry.scaleFor(frame.width, frame.height, settings.maxLongEdgePx)
        val matrix =
            Matrix().apply {
                postScale(scale, scale)
                postRotate(rotation.toFloat())
            }
        val upright =
            if (rotation == 0 && scale == 1f) {
                frame
            } else {
                Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, matrix, true)
            }
        try {
            val out = ByteArrayOutputStream()
            check(upright.compress(Bitmap.CompressFormat.JPEG, settings.jpegQuality, out)) { "JPEG encoding failed" }
            return ImageBytes(out.toByteArray(), JPEG)
        } finally {
            if (upright !== frame) upright.recycle()
        }
    }

    private const val JPEG = "image/jpeg"
}
