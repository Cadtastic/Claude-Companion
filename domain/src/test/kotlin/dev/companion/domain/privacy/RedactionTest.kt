package dev.companion.domain.privacy

import dev.companion.domain.model.Box
import dev.companion.domain.model.PixelImage
import dev.companion.domain.model.RedactionStyle
import dev.companion.domain.model.RegionKind
import dev.companion.domain.model.SensitiveRegion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RedactionTest {
    /** Each pixel's colour encodes its position, so any surviving original pixel is detectable. */
    private fun gradient(width: Int = 40, height: Int = 30): PixelImage =
        PixelImage(width, height, IntArray(width * height) { i -> 0xFF000000.toInt() or (i * 7919 and 0xFFFFFF) })

    private fun region(kind: RegionKind, left: Float, top: Float, right: Float, bottom: Float) =
        SensitiveRegion(kind, Box(left, top, right, bottom), 0.9f)

    @Test
    fun `fill blacks out the box and nothing else`() {
        val image = gradient()
        val out = Redaction.apply(image, listOf(region(RegionKind.FACE, 10f, 5f, 20f, 15f)), RedactionStyle.FILL, 0)

        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                val inside = x in 10 until 20 && y in 5 until 15
                val expected = if (inside) Redaction.FILL_COLOUR else image.pixel(x, y)
                assertEquals(expected, out.pixel(x, y), "pixel ($x, $y)")
            }
        }
    }

    @Test
    fun `the input image is never changed`() {
        val image = gradient()
        val before = image.pixels.copyOf()
        Redaction.apply(image, listOf(region(RegionKind.FACE, 0f, 0f, 40f, 30f)), RedactionStyle.FILL, 0)
        assertTrue(before.contentEquals(image.pixels))
    }

    @Test
    fun `margin grows the box on every side and fractional edges round outwards`() {
        val rect = Redaction.expand(Box(10.4f, 10.6f, 20.2f, 30.5f), 10, 100, 100)
        // width 9.8 -> 0.98 margin, height 19.9 -> 1.99 margin.
        assertEquals(PixelRect(9, 8, 22, 33), rect)
    }

    @Test
    fun `boxes are clipped to the image and boxes outside it are skipped`() {
        assertEquals(PixelRect(0, 0, 5, 5), Redaction.expand(Box(-10f, -10f, 5f, 5f), 0, 40, 30))
        assertNull(Redaction.expand(Box(50f, 50f, 60f, 60f), 0, 40, 30))
    }

    @Test
    fun `pixelate leaves no original pixel inside the box`() {
        val image = gradient()
        val out =
            Redaction.apply(image, listOf(region(RegionKind.FACE, 4f, 4f, 28f, 28f)), RedactionStyle.PIXELATE, 0)

        val blocks = mutableSetOf<Int>()
        var survivors = 0
        for (y in 4 until 28) {
            for (x in 4 until 28) {
                blocks += out.pixel(x, y)
                if (out.pixel(x, y) == image.pixel(x, y)) survivors++
            }
        }
        // 24 px region, 6 blocks across: 4 px blocks, so at most 36 colours instead of 576.
        assertTrue(blocks.size <= Redaction.PIXELATE_BLOCKS * Redaction.PIXELATE_BLOCKS, "${blocks.size} colours")
        assertEquals(0, survivors)
        assertEquals(image.pixel(0, 0), out.pixel(0, 0))
    }

    @Test
    fun `plates are filled even when the style is pixelate`() {
        val out =
            Redaction.apply(gradient(), listOf(region(RegionKind.PLATE, 0f, 0f, 10f, 4f)), RedactionStyle.PIXELATE, 0)
        for (y in 0 until 4) for (x in 0 until 10) assertEquals(Redaction.FILL_COLOUR, out.pixel(x, y))
    }
}
