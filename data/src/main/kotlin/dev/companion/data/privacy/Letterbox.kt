package dev.companion.data.privacy

import dev.companion.domain.model.Box
import dev.companion.domain.model.PixelImage
import dev.companion.domain.privacy.PixelRect
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A model input made from part of a photo: the [source] rectangle scaled by
 * [scale] to fit the model's fixed input, pasted at the top left, the rest
 * left black. [tensor] is 1×3×H×W, BGR, 0..255, which is what the YuNet
 * family expects.
 */
public class Letterbox(
    public val tensor: FloatArray,
    public val width: Int,
    public val height: Int,
    public val source: PixelRect,
    public val scale: Float,
) {
    public val shape: LongArray get() = longArrayOf(1, CHANNELS.toLong(), height.toLong(), width.toLong())

    /** Maps a box in model input coordinates back to the photo. */
    public fun toImage(box: Box): Box = Box(
        left = source.left + box.left / scale,
        top = source.top + box.top / scale,
        right = source.left + box.right / scale,
        bottom = source.top + box.bottom / scale,
    )

    public companion object {
        private const val CHANNELS = 3

        /** Bilinear resize of [source] (default: the whole image) into a [width] × [height] input. */
        public fun of(
            image: PixelImage,
            width: Int,
            height: Int,
            source: PixelRect = PixelRect(0, 0, image.width, image.height),
        ): Letterbox {
            require(width > 0 && height > 0) { "model input must not be empty" }
            require(source.width > 0 && source.height > 0) { "source must not be empty" }
            val scale = min(width.toFloat() / source.width, height.toFloat() / source.height)
            val scaledW = (source.width * scale).roundToInt().coerceIn(1, width)
            val scaledH = (source.height * scale).roundToInt().coerceIn(1, height)
            val plane = width * height
            val tensor = FloatArray(CHANNELS * plane)
            for (y in 0 until scaledH) {
                // Sample at pixel centres so the mapping is symmetric.
                val sy = ((y + HALF) / scale - HALF).coerceIn(0f, (source.height - 1).toFloat())
                val y0 = floor(sy).toInt()
                val y1 = min(y0 + 1, source.height - 1)
                val fy = sy - y0
                for (x in 0 until scaledW) {
                    val sx = ((x + HALF) / scale - HALF).coerceIn(0f, (source.width - 1).toFloat())
                    val x0 = floor(sx).toInt()
                    val x1 = min(x0 + 1, source.width - 1)
                    val fx = sx - x0
                    val p00 = image.pixel(source.left + x0, source.top + y0)
                    val p10 = image.pixel(source.left + x1, source.top + y0)
                    val p01 = image.pixel(source.left + x0, source.top + y1)
                    val p11 = image.pixel(source.left + x1, source.top + y1)
                    val at = y * width + x
                    // BGR order: blue plane first.
                    tensor[at] = blend(p00, p10, p01, p11, fx, fy, BLUE_SHIFT)
                    tensor[plane + at] = blend(p00, p10, p01, p11, fx, fy, GREEN_SHIFT)
                    tensor[2 * plane + at] = blend(p00, p10, p01, p11, fx, fy, RED_SHIFT)
                }
            }
            return Letterbox(tensor, width, height, source, scale)
        }

        private fun blend(p00: Int, p10: Int, p01: Int, p11: Int, fx: Float, fy: Float, shift: Int): Float {
            val top = channel(p00, shift) * (1 - fx) + channel(p10, shift) * fx
            val bottom = channel(p01, shift) * (1 - fx) + channel(p11, shift) * fx
            return top * (1 - fy) + bottom * fy
        }

        private fun channel(argb: Int, shift: Int): Float = ((argb shr shift) and CHANNEL_MASK).toFloat()

        private const val HALF = 0.5f
        private const val CHANNEL_MASK = 0xFF
        private const val RED_SHIFT = 16
        private const val GREEN_SHIFT = 8
        private const val BLUE_SHIFT = 0
    }
}
