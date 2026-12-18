package dev.companion.domain.privacy

import dev.companion.domain.model.Box
import dev.companion.domain.model.PixelImage
import dev.companion.domain.model.RedactionStyle
import dev.companion.domain.model.RegionKind
import dev.companion.domain.model.SensitiveRegion
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * Hides regions of a photo in place of the pixels that were there (F16,
 * ADR-0022). Works on a copy: the input image is never changed.
 */
public object Redaction {
    /** Opaque black. */
    public const val FILL_COLOUR: Int = 0xFF000000.toInt()

    /** A pixelated region is at most this many blocks across its longer side. */
    public const val PIXELATE_BLOCKS: Int = 6

    /**
     * [box] grown by [marginPercent] of its width and height on every side,
     * snapped outwards to whole pixels and clipped to the image. Returns null
     * when nothing of it lies inside the image.
     */
    public fun expand(box: Box, marginPercent: Int, width: Int, height: Int): PixelRect? {
        val dx = box.width * marginPercent / PERCENT
        val dy = box.height * marginPercent / PERCENT
        val left = floor(box.left - dx).toInt().coerceIn(0, width)
        val top = floor(box.top - dy).toInt().coerceIn(0, height)
        val right = ceil(box.right + dx).toInt().coerceIn(0, width)
        val bottom = ceil(box.bottom + dy).toInt().coerceIn(0, height)
        return if (right > left && bottom > top) PixelRect(left, top, right, bottom) else null
    }

    /**
     * A copy of [image] with every region hidden. Plates are always filled,
     * whatever [style] says: a mosaic of a few characters is the kind that
     * can be guessed back.
     */
    public fun apply(
        image: PixelImage,
        regions: List<SensitiveRegion>,
        style: RedactionStyle,
        marginPercent: Int,
    ): PixelImage {
        val pixels = image.pixels.copyOf()
        for (region in regions) {
            val rect = expand(region.box, marginPercent, image.width, image.height) ?: continue
            val regionStyle = if (region.kind == RegionKind.PLATE) RedactionStyle.FILL else style
            when (regionStyle) {
                RedactionStyle.FILL -> fill(pixels, image.width, rect)
                RedactionStyle.PIXELATE -> pixelate(pixels, image.width, rect)
            }
        }
        return PixelImage(image.width, image.height, pixels)
    }

    private fun fill(pixels: IntArray, stride: Int, rect: PixelRect) {
        for (y in rect.top until rect.bottom) {
            pixels.fill(FILL_COLOUR, y * stride + rect.left, y * stride + rect.right)
        }
    }

    private fun pixelate(pixels: IntArray, stride: Int, rect: PixelRect) {
        val block = max(MIN_BLOCK_PX, ceil(max(rect.width, rect.height).toDouble() / PIXELATE_BLOCKS).toInt())
        var y0 = rect.top
        while (y0 < rect.bottom) {
            val y1 = minOf(y0 + block, rect.bottom)
            var x0 = rect.left
            while (x0 < rect.right) {
                val x1 = minOf(x0 + block, rect.right)
                val colour = average(pixels, stride, x0, y0, x1, y1)
                for (y in y0 until y1) pixels.fill(colour, y * stride + x0, y * stride + x1)
                x0 = x1
            }
            y0 = y1
        }
    }

    private fun average(pixels: IntArray, stride: Int, x0: Int, y0: Int, x1: Int, y1: Int): Int {
        var r = 0L
        var g = 0L
        var b = 0L
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                val p = pixels[y * stride + x]
                r += (p shr RED_SHIFT) and CHANNEL
                g += (p shr GREEN_SHIFT) and CHANNEL
                b += p and CHANNEL
            }
        }
        val n = ((x1 - x0) * (y1 - y0)).toLong()
        return OPAQUE or ((r / n).toInt() shl RED_SHIFT) or ((g / n).toInt() shl GREEN_SHIFT) or (b / n).toInt()
    }

    private const val PERCENT = 100f
    private const val MIN_BLOCK_PX = 4
    private const val RED_SHIFT = 16
    private const val GREEN_SHIFT = 8
    private const val CHANNEL = 0xFF
    private const val OPAQUE = 0xFF000000.toInt()
}

/** Whole-pixel rectangle; [right] and [bottom] are exclusive. */
public data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}
