package dev.companion.data.privacy

import dev.companion.domain.model.Box
import java.io.IOException
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A detector hit in model input coordinates. */
public data class Scored(val box: Box, val score: Float)

/** Greedy non-maximum suppression: keeps the best box of each overlapping group. */
public object Nms {
    public fun apply(hits: List<Scored>, iouThreshold: Float, topK: Int = DEFAULT_TOP_K): List<Scored> {
        val kept = mutableListOf<Scored>()
        for (hit in hits.sortedByDescending { it.score }) {
            if (kept.size >= topK) break
            if (kept.none { it.box.iou(hit.box) > iouThreshold }) kept += hit
        }
        return kept
    }

    public const val DEFAULT_TOP_K: Int = 200
}

/**
 * Decodes the YuNet face detector's outputs (OpenCV model zoo, 2023mar):
 * anchor-free heads at strides 8, 16 and 32, each with `cls_S`, `obj_S` and
 * `bbox_S` outputs. Mirrors OpenCV's `FaceDetectorYN` post-processing.
 */
public object YuNetFaceDecoder {
    public const val INPUT_WIDTH: Int = 640
    public const val INPUT_HEIGHT: Int = 640
    private val STRIDES = intArrayOf(8, 16, 32)
    private const val BOX_VALUES = 4

    public fun decode(
        outputs: Map<String, FloatArray>,
        minScore: Float,
        inputWidth: Int = INPUT_WIDTH,
        inputHeight: Int = INPUT_HEIGHT,
    ): List<Scored> {
        val hits = mutableListOf<Scored>()
        for (stride in STRIDES) {
            val cols = inputWidth / stride
            val rows = inputHeight / stride
            val cells = cols * rows
            val cls = outputs.require("cls_$stride", cells)
            val obj = outputs.require("obj_$stride", cells)
            val bbox = outputs.require("bbox_$stride", cells * BOX_VALUES)
            for (i in 0 until cells) {
                val score = sqrt(cls[i].coerceIn(0f, 1f) * obj[i].coerceIn(0f, 1f))
                if (score < minScore) continue
                val row = i / cols
                val col = i % cols
                val cx = (col + bbox[i * BOX_VALUES]) * stride
                val cy = (row + bbox[i * BOX_VALUES + 1]) * stride
                val w = exp(bbox[i * BOX_VALUES + 2]) * stride
                val h = exp(bbox[i * BOX_VALUES + 3]) * stride
                hits += Scored(Box(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), score)
            }
        }
        return hits
    }
}

/**
 * Decodes the LPD-YuNet plate detector's outputs (OpenCV model zoo,
 * 2023mar): prior boxes on four feature maps, `loc` holding offsets for the
 * plate's four corners. Mirrors the zoo's `lpd_yunet.py`; each plate becomes
 * the upright box around its corners.
 */
public object LpdYuNetPlateDecoder {
    public const val INPUT_WIDTH: Int = 320
    public const val INPUT_HEIGHT: Int = 240
    private val MIN_SIZES =
        arrayOf(intArrayOf(10, 16, 24), intArrayOf(32, 48), intArrayOf(64, 96), intArrayOf(128, 192, 256))
    private val STEPS = intArrayOf(8, 16, 32, 64)
    private const val VARIANCE = 0.1f
    private const val LOC_VALUES = 14
    private const val CONF_VALUES = 2

    /** Corner (x, y) offsets in a `loc` row, in order. */
    private val CORNERS = intArrayOf(4, 6, 10, 12)

    /** Prior boxes as (cx, cy, w, h) in 0..1, in the order the model emits them. */
    public fun priors(inputWidth: Int = INPUT_WIDTH, inputHeight: Int = INPUT_HEIGHT): FloatArray {
        var fh = ((inputHeight + 1) / 2) / 2
        var fw = ((inputWidth + 1) / 2) / 2
        val out = ArrayList<Float>()
        for (k in STEPS.indices) {
            fh /= 2
            fw /= 2
            for (i in 0 until fh) {
                for (j in 0 until fw) {
                    for (minSize in MIN_SIZES[k]) {
                        out += (j + 0.5f) * STEPS[k] / inputWidth
                        out += (i + 0.5f) * STEPS[k] / inputHeight
                        out += minSize.toFloat() / inputWidth
                        out += minSize.toFloat() / inputHeight
                    }
                }
            }
        }
        return out.toFloatArray()
    }

    public fun decode(
        outputs: Map<String, FloatArray>,
        minScore: Float,
        priors: FloatArray = DEFAULT_PRIORS,
        inputWidth: Int = INPUT_WIDTH,
        inputHeight: Int = INPUT_HEIGHT,
    ): List<Scored> {
        val count = priors.size / 4
        val loc = outputs.require("loc", count * LOC_VALUES)
        val conf = outputs.require("conf", count * CONF_VALUES)
        val iou = outputs.require("iou", count)
        val hits = mutableListOf<Scored>()
        for (i in 0 until count) {
            val score = sqrt(max(0f, conf[i * CONF_VALUES + 1]) * iou[i].coerceIn(0f, 1f))
            if (score < minScore) continue
            val pcx = priors[i * 4]
            val pcy = priors[i * 4 + 1]
            val pw = priors[i * 4 + 2]
            val ph = priors[i * 4 + 3]
            var left = Float.MAX_VALUE
            var top = Float.MAX_VALUE
            var right = -Float.MAX_VALUE
            var bottom = -Float.MAX_VALUE
            for (c in CORNERS) {
                val x = (pcx + loc[i * LOC_VALUES + c] * VARIANCE * pw) * inputWidth
                val y = (pcy + loc[i * LOC_VALUES + c + 1] * VARIANCE * ph) * inputHeight
                left = min(left, x)
                top = min(top, y)
                right = max(right, x)
                bottom = max(bottom, y)
            }
            hits += Scored(Box(left, top, right, bottom), score)
        }
        return hits
    }

    private val DEFAULT_PRIORS: FloatArray by lazy { priors() }
}

private fun Map<String, FloatArray>.require(name: String, size: Int): FloatArray {
    val values = this[name] ?: throw IOException("Model output '$name' is missing")
    if (values.size != size) throw IOException("Model output '$name' has ${values.size} values, expected $size")
    return values
}
