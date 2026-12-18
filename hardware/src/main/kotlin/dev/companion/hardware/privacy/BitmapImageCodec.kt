package dev.companion.hardware.privacy

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.PixelImage
import dev.companion.domain.port.ImageCodec
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Decodes and re-encodes photos with the platform's Bitmap codecs. A
 * re-encoded JPEG carries no EXIF or other metadata (ADR-0022).
 */
class BitmapImageCodec(private val dispatcher: CoroutineDispatcher = Dispatchers.Default) : ImageCodec {
    override suspend fun decode(image: ImageBytes): PixelImage = withContext(dispatcher) {
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bitmap =
            BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size, options)
                ?: throw IOException("Photo could not be decoded")
        try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            PixelImage(bitmap.width, bitmap.height, pixels)
        } finally {
            bitmap.recycle()
        }
    }

    override suspend fun encode(image: PixelImage, jpegQuality: Int): ImageBytes = withContext(dispatcher) {
        val bitmap = Bitmap.createBitmap(image.pixels, image.width, image.height, Bitmap.Config.ARGB_8888)
        try {
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(
                    Bitmap.CompressFormat.JPEG,
                    jpegQuality,
                    out,
                )
            ) {
                throw IOException("JPEG encoding failed")
            }
            ImageBytes(out.toByteArray(), JPEG)
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        const val JPEG = "image/jpeg"
    }
}
