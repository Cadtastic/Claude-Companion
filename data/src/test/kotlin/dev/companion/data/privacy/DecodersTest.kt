package dev.companion.data.privacy

import dev.companion.domain.model.Box
import dev.companion.domain.model.PixelImage
import dev.companion.domain.privacy.PixelRect
import java.io.IOException
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DecodersTest {
    private fun faceOutputs(): MutableMap<String, FloatArray> = buildMap {
        for (stride in intArrayOf(8, 16, 32)) {
            val cells = (640 / stride) * (640 / stride)
            put("cls_$stride", FloatArray(cells))
            put("obj_$stride", FloatArray(cells))
            put("bbox_$stride", FloatArray(cells * 4))
        }
    }.toMutableMap()

    @Test
    fun `yunet face boxes come from the cell, offsets and log sizes`() {
        val outputs = faceOutputs()
        // Stride 16 has 40 columns; cell 85 is row 2, column 5.
        outputs.getValue("cls_16")[85] = 0.81f
        outputs.getValue("obj_16")[85] = 1.0f
        outputs.getValue("bbox_16").apply {
            this[85 * 4] = 0.5f
            this[85 * 4 + 1] = 0.25f
            this[85 * 4 + 2] = ln(2f)
            this[85 * 4 + 3] = ln(3f)
        }

        val hit = YuNetFaceDecoder.decode(outputs, minScore = 0.5f).single()

        assertEquals(0.9f, hit.score, 1e-5f)
        // cx = (5 + 0.5) * 16 = 88, cy = (2 + 0.25) * 16 = 36, w = 32, h = 48.
        assertBox(Box(72f, 12f, 104f, 60f), hit.box)
    }

    @Test
    fun `yunet scores below the threshold and out-of-range scores are dropped or clamped`() {
        val outputs = faceOutputs()
        outputs.getValue("cls_8")[0] = 0.3f
        outputs.getValue("obj_8")[0] = 0.3f
        outputs.getValue("cls_32")[0] = 7f
        outputs.getValue("obj_32")[0] = -1f
        assertTrue(YuNetFaceDecoder.decode(outputs, minScore = 0.5f).isEmpty())
    }

    @Test
    fun `a model with unexpected outputs is an error, not an empty result`() {
        val outputs = faceOutputs().apply { remove("obj_8") }
        assertFailsWith<IOException> { YuNetFaceDecoder.decode(outputs, minScore = 0.5f) }
        assertFailsWith<IOException> { LpdYuNetPlateDecoder.decode(mapOf("loc" to FloatArray(3)), 0.5f) }
    }

    @Test
    fun `lpd priors match the model's 4385 anchors`() {
        assertEquals(4385 * 4, LpdYuNetPlateDecoder.priors().size)
    }

    @Test
    fun `lpd plates become the upright box around their four corners`() {
        val priors = floatArrayOf(0.5f, 0.5f, 0.1f, 0.2f)
        val loc = FloatArray(14)
        // Corners at offsets (dx, dy) in units of variance * prior size.
        floatArrayOf(-10f, -5f, 10f, -5f, 10f, 5f, -10f, 5f).let { corners ->
            intArrayOf(4, 6, 10, 12).forEachIndexed { i, at ->
                loc[at] = corners[i * 2]
                loc[at + 1] = corners[i * 2 + 1]
            }
        }
        val outputs = mapOf("loc" to loc, "conf" to floatArrayOf(0.1f, 0.64f), "iou" to floatArrayOf(1f))

        val hit = LpdYuNetPlateDecoder.decode(outputs, minScore = 0.5f, priors = priors).single()

        assertEquals(0.8f, hit.score, 1e-5f)
        // x: (0.5 ± 10 * 0.1 * 0.1) * 320 = 160 ± 32; y: (0.5 ± 5 * 0.1 * 0.2) * 240 = 120 ± 24.
        assertBox(Box(128f, 96f, 192f, 144f), hit.box)
    }

    @Test
    fun `nms keeps the best of overlapping boxes and separate boxes survive`() {
        val kept =
            Nms.apply(
                listOf(
                    Scored(Box(0f, 0f, 10f, 10f), 0.7f),
                    Scored(Box(1f, 1f, 11f, 11f), 0.9f),
                    Scored(Box(50f, 50f, 60f, 60f), 0.6f),
                ),
                iouThreshold = 0.3f,
            )
        assertEquals(listOf(0.9f, 0.6f), kept.map { it.score })
    }

    @Test
    fun `letterbox keeps the aspect ratio, pads with black and maps boxes back`() {
        // 4x2 image: left half red, right half blue.
        val red = 0xFFFF0000.toInt()
        val blue = 0xFF0000FF.toInt()
        val image = PixelImage(4, 2, intArrayOf(red, red, blue, blue, red, red, blue, blue))

        val box = Letterbox.of(image, 8, 8)

        assertEquals(2f, box.scale)
        val plane = 64
        // Top-left is red: B=0, G=0, R=255.
        assertEquals(0f, box.tensor[0])
        assertEquals(255f, box.tensor[2 * plane])
        // Top-right of the content is blue.
        assertEquals(255f, box.tensor[7])
        // Below the content (row 4 onwards) is padding.
        assertTrue((4 * 8 until plane).all { box.tensor[it] == 0f && box.tensor[2 * plane + it] == 0f })
        assertBox(Box(1f, 0.5f, 2f, 1f), box.toImage(Box(2f, 1f, 4f, 2f)))
    }

    @Test
    fun `letterbox of a tile maps back into the whole photo`() {
        val image = PixelImage(100, 100, IntArray(100 * 100))
        val box = Letterbox.of(image, 10, 10, PixelRect(50, 20, 100, 70))
        assertBox(Box(60f, 30f, 70f, 40f), box.toImage(Box(2f, 2f, 4f, 4f)))
    }

    @Test
    fun `tiles overlap and cover the whole photo`() {
        val tiles = OnnxSensitiveRegionDetector.tiles(PixelImage(1568, 1176, IntArray(1568 * 1176)))
        assertEquals(4, tiles.size)
        assertTrue(tiles[0].right > tiles[1].left && tiles[0].bottom > tiles[2].top)
        assertEquals(1568, tiles.maxOf { it.right })
        assertEquals(1176, tiles.maxOf { it.bottom })
    }

    private fun assertBox(expected: Box, actual: Box) {
        val tolerance = 1e-3f
        assertEquals(expected.left, actual.left, tolerance)
        assertEquals(expected.top, actual.top, tolerance)
        assertEquals(expected.right, actual.right, tolerance)
        assertEquals(expected.bottom, actual.bottom, tolerance)
    }
}
