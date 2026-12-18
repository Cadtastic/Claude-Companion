package dev.companion.domain.motion

import dev.companion.domain.model.AccelerationSample
import dev.companion.domain.model.GestureSettings
import dev.companion.domain.model.MotionEvent
import dev.companion.domain.model.Posture
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PostureDetectorTest {
    private val settings = GestureSettings()
    private val detector = PostureDetector(settings)
    private var now = 0L
    private val events = mutableListOf<MotionEvent>()

    @Test
    fun `nothing is reported before the first rest`() {
        feed(FACE_UP, durationMs = 800)
        assertNull(detector.posture)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `lying still face up settles as resting`() {
        feed(FACE_UP, durationMs = 1_200)
        assertEvents(changed(Posture.RESTING))
    }

    @Test
    fun `lying still face down settles as face down`() {
        feed(FACE_DOWN, durationMs = 1_200)
        assertEvents(changed(Posture.FACE_DOWN))
    }

    @Test
    fun `slightly tilted face down still counts`() {
        feed(tiltedFromFaceDown(20.0), durationMs = 1_200)
        assertEquals(Posture.FACE_DOWN, detector.posture)
    }

    @Test
    fun `standing upright in a dock is resting, not face down`() {
        feed(UPRIGHT, durationMs = 1_200)
        assertEquals(Posture.RESTING, detector.posture)
    }

    @Test
    fun `lifting after a long rest is a pick-up once confirmed`() {
        feed(FACE_UP, durationMs = 6_000)
        events.clear()
        feed(UPRIGHT, durationMs = 400)
        assertEvents(changed(Posture.MOVING))
        feed(UPRIGHT, durationMs = 400)
        assertEvents(changed(Posture.MOVING), MotionEvent.PickedUp)
    }

    @Test
    fun `lifting from face down is a pick-up`() {
        feed(FACE_DOWN, durationMs = 6_000)
        events.clear()
        feed(UPRIGHT, durationMs = 1_000)
        assertTrue(MotionEvent.PickedUp in events)
    }

    @Test
    fun `lifting a face-down device the way hands do is a pick-up`() {
        feed(FACE_DOWN, durationMs = 6_000)
        events.clear()
        feed(floatArrayOf(0f, 0f, -13f), durationMs = 200)
        feed(floatArrayOf(0f, 4f, -8.9f), durationMs = 200)
        feed(UPRIGHT, durationMs = 800)
        assertTrue(MotionEvent.PickedUp in events)
    }

    @Test
    fun `a bump on the table is not a pick-up`() {
        feed(FACE_UP, durationMs = 6_000)
        events.clear()
        feed(floatArrayOf(0f, 0f, 13f), durationMs = 200)
        feed(FACE_UP, durationMs = 2_000)
        assertEvents(changed(Posture.MOVING), changed(Posture.RESTING))
    }

    @Test
    fun `picking up and holding still is a pick-up`() {
        feed(FACE_UP, durationMs = 6_000)
        events.clear()
        feed(UPRIGHT, durationMs = 800)
        assertTrue(MotionEvent.PickedUp in events)
    }

    @Test
    fun `nudges are measured from where the device last settled`() {
        feed(FACE_UP, durationMs = 1_200)
        // Two 10 degree nudges, each settling: neither is a lift on its own, and they do not add up.
        feed(tiltedFromFaceUp(10.0), durationMs = 1_200)
        feed(tiltedFromFaceUp(20.0), durationMs = 1_200)
        assertEquals(Posture.RESTING, detector.posture)
        events.clear()
        feed(tiltedFromFaceUp(30.0), durationMs = 1_200)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `a shake without tilt also counts as a lift`() {
        feed(FACE_UP, durationMs = 6_000)
        events.clear()
        feed(floatArrayOf(0f, 0f, 14f), durationMs = 200)
        assertEquals(Posture.MOVING, detector.posture)
    }

    @Test
    fun `lifting after a short rest is movement but not a pick-up`() {
        feed(FACE_UP, durationMs = 2_000)
        events.clear()
        feed(UPRIGHT, durationMs = 800)
        assertEvents(changed(Posture.MOVING))
    }

    @Test
    fun `turning the device face down is not a pick-up`() {
        feed(FACE_UP, durationMs = 6_000)
        events.clear()
        feed(UPRIGHT, durationMs = 200)
        feed(FACE_DOWN, durationMs = 2_000)
        assertEvents(changed(Posture.MOVING), changed(Posture.FACE_DOWN))
    }

    @Test
    fun `small wobbles while resting are ignored`() {
        feed(FACE_UP, durationMs = 1_200)
        events.clear()
        feed(floatArrayOf(0.3f, 0.2f, 9.9f), durationMs = 200)
        feed(FACE_UP, durationMs = 2_000)
        assertTrue(events.isEmpty())
        assertEquals(Posture.RESTING, detector.posture)
    }

    @Test
    fun `free fall counts as movement`() {
        feed(FACE_UP, durationMs = 1_200)
        events.clear()
        feed(floatArrayOf(0f, 0f, 0.1f), durationMs = 200)
        assertEquals(Posture.MOVING, detector.posture)
    }

    @Test
    fun `settling again after a pick-up reports resting`() {
        feed(FACE_UP, durationMs = 6_000)
        feed(UPRIGHT, durationMs = 800)
        events.clear()
        feed(FACE_UP, durationMs = 1_400)
        assertEvents(changed(Posture.RESTING))
    }

    private fun changed(posture: Posture): MotionEvent = MotionEvent.PostureChanged(posture)

    private fun assertEvents(vararg expected: MotionEvent) = assertEquals(expected.toList(), events.toList())

    /** Feeds [vector] every [GestureSettings.samplingPeriodMs] for [durationMs]. */
    private fun feed(vector: FloatArray, durationMs: Long) {
        val end = now + durationMs
        while (now < end) {
            now += settings.samplingPeriodMs
            events += detector.update(AccelerationSample(vector[0], vector[1], vector[2], now))
        }
    }

    private companion object {
        val FACE_UP = floatArrayOf(0f, 0f, 9.81f)
        val FACE_DOWN = floatArrayOf(0f, 0f, -9.81f)
        val UPRIGHT = floatArrayOf(0f, 9.81f, 0f)

        fun tiltedFromFaceUp(degrees: Double): FloatArray {
            val radians = Math.toRadians(degrees)
            return floatArrayOf(0f, (9.81 * sin(radians)).toFloat(), (9.81 * cos(radians)).toFloat())
        }

        fun tiltedFromFaceDown(degrees: Double): FloatArray {
            val radians = Math.toRadians(degrees)
            return floatArrayOf(0f, (9.81 * sin(radians)).toFloat(), (-9.81 * cos(radians)).toFloat())
        }
    }
}
