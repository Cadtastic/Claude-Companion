package dev.companion.hardware.camera

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure maths for turning a sensor frame into the upright, size-limited image
 * sent to Claude. Kept free of Android types so it is unit-tested on the JVM.
 */
internal object CaptureGeometry {
    /** Total clockwise rotation, in 0..270, from the sensor's rotation plus the configured correction. */
    fun totalRotation(sensorRotationDegrees: Int, extraRotationDegrees: Int): Int {
        require(sensorRotationDegrees % QUARTER == 0) { "sensor rotation must be a quarter turn" }
        require(extraRotationDegrees % QUARTER == 0) { "extra rotation must be a quarter turn" }
        return Math.floorMod(sensorRotationDegrees + extraRotationDegrees, FULL_TURN)
    }

    /** Scale factor (never above 1) so the long edge fits [maxLongEdgePx]. */
    fun scaleFor(width: Int, height: Int, maxLongEdgePx: Int): Float {
        require(width > 0 && height > 0) { "image must not be empty" }
        require(maxLongEdgePx > 0) { "maxLongEdgePx must be positive" }
        val longEdge = max(width, height)
        return if (longEdge <= maxLongEdgePx) 1f else maxLongEdgePx.toFloat() / longEdge
    }

    /** Width and height after rotating by [rotationDegrees] and scaling by [scale]. */
    fun outputSize(width: Int, height: Int, rotationDegrees: Int, scale: Float): Pair<Int, Int> {
        val w = max(1, (width * scale).roundToInt())
        val h = max(1, (height * scale).roundToInt())
        return if (rotationDegrees % HALF_TURN == 0) w to h else h to w
    }

    private const val QUARTER = 90
    private const val HALF_TURN = 180
    private const val FULL_TURN = 360
}
