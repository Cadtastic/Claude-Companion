package dev.companion.hardware

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.port.CameraPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Stand-in camera until the CameraX adapter lands with F2 (M4). Returns a small,
 * real JPEG test card so the vision pipeline can be exercised end to end on an
 * emulator or before the R1's camera is brought up.
 */
class PlaceholderCameraPort : CameraPort {
    override suspend fun capture(): ImageBytes =
        withContext(Dispatchers.Default) {
            val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.rgb(217, 119, 87))
            val paint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = SIZE / 6f
                    textAlign = Paint.Align.CENTER
                }
            canvas.drawText("TEST", SIZE / 2f, SIZE / 2f, paint)
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            bitmap.recycle()
            ImageBytes(out.toByteArray(), "image/jpeg")
        }

    private companion object {
        const val SIZE = 256
        const val JPEG_QUALITY = 85
    }
}
