package dev.companion.domain.motion

import dev.companion.domain.fake.FakeAccelerometer
import dev.companion.domain.fake.FakeBatterySaver
import dev.companion.domain.fake.FakeNotificationSilencer
import dev.companion.domain.model.AccelerationSample
import dev.companion.domain.model.GestureSettings
import dev.companion.domain.model.Posture
import dev.companion.domain.port.Accelerometer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MotionGesturesTest {
    private val accelerometer = FakeAccelerometer()
    private val silencer = FakeNotificationSilencer()
    private val batterySaver = FakeBatterySaver()
    private val settings = MutableStateFlow(GestureSettings())
    private val gestures = MotionGestures(accelerometer, silencer, batterySaver, settings)
    private var now = 0L

    @Test
    fun `face down mutes and silences notifications, face up restores`() = runTest(UnconfinedTestDispatcher()) {
        start(backgroundScope)
        feed(FACE_DOWN, 1_200)
        assertTrue(gestures.quiet.value)
        assertTrue(silencer.silenced)
        assertEquals(Posture.FACE_DOWN, gestures.posture.value)

        feed(UPRIGHT, 200)
        assertFalse(gestures.quiet.value)
        assertFalse(silencer.silenced)
    }

    @Test
    fun `without do not disturb access only speech is muted`() = runTest(UnconfinedTestDispatcher()) {
        silencer.access = false
        start(backgroundScope)
        feed(FACE_DOWN, 1_200)
        assertTrue(gestures.quiet.value)
        feed(FACE_UP, 1_200)
        assertFalse(gestures.quiet.value)
        assertFalse(silencer.silenced)
    }

    @Test
    fun `a do not disturb change left by an earlier run is undone on start`() = runTest(UnconfinedTestDispatcher()) {
        silencer.silence()
        start(backgroundScope)
        assertFalse(silencer.silenced)
    }

    @Test
    fun `sensing ends when the sensor flow ends`() = runTest(UnconfinedTestDispatcher()) {
        val failing =
            object : Accelerometer {
                override val available = true

                override fun samples(samplingPeriodMs: Long, maxReportLatencyMs: Long) = emptyFlow<AccelerationSample>()
            }
        val withFailingSensor = MotionGestures(failing, silencer, batterySaver, settings)
        backgroundScope.launch { withFailingSensor.run() }
        assertFalse(withFailingSensor.sensing.value)
    }

    @Test
    fun `notifications are left alone when silencing is off`() = runTest(UnconfinedTestDispatcher()) {
        settings.value = GestureSettings(silenceNotifications = false)
        start(backgroundScope)
        feed(FACE_DOWN, 1_200)
        assertTrue(gestures.quiet.value)
        assertEquals(0, silencer.silenceCalls)
    }

    @Test
    fun `face down does nothing when its gesture is off`() = runTest(UnconfinedTestDispatcher()) {
        settings.value = GestureSettings(faceDownQuiet = false)
        start(backgroundScope)
        feed(FACE_DOWN, 1_200)
        assertFalse(gestures.quiet.value)
        assertEquals(0, silencer.silenceCalls)
    }

    @Test
    fun `picking up after a rest emits a pick-up`() = runTest(UnconfinedTestDispatcher()) {
        val pickUps = mutableListOf<Unit>()
        backgroundScope.launch { gestures.pickUps.collect { pickUps += it } }
        start(backgroundScope)
        feed(FACE_UP, 6_000)
        feed(UPRIGHT, 800)
        assertEquals(1, pickUps.size)
    }

    @Test
    fun `pick-ups are not emitted when that gesture is off`() = runTest(UnconfinedTestDispatcher()) {
        settings.value = GestureSettings(pickUpShowsHome = false)
        val pickUps = mutableListOf<Unit>()
        backgroundScope.launch { gestures.pickUps.collect { pickUps += it } }
        start(backgroundScope)
        feed(FACE_UP, 6_000)
        feed(UPRIGHT, 800)
        assertTrue(pickUps.isEmpty())
    }

    @Test
    fun `the sensor is not registered when every gesture is off`() = runTest(UnconfinedTestDispatcher()) {
        settings.value = GestureSettings(faceDownQuiet = false, pickUpShowsHome = false)
        start(backgroundScope)
        assertEquals(0, accelerometer.listeners.value)
        assertFalse(gestures.sensing.value)

        settings.value = GestureSettings()
        assertEquals(1, accelerometer.listeners.value)
        assertEquals(GestureSettings.DEFAULT_SAMPLING_PERIOD_MS, accelerometer.lastSamplingPeriodMs)
    }

    @Test
    fun `turning gestures off while face down lifts the quiet`() = runTest(UnconfinedTestDispatcher()) {
        start(backgroundScope)
        feed(FACE_DOWN, 1_200)
        assertTrue(gestures.quiet.value)

        settings.value = GestureSettings(faceDownQuiet = false, pickUpShowsHome = false)
        assertFalse(gestures.quiet.value)
        assertFalse(silencer.silenced)
        assertEquals(0, accelerometer.listeners.value)
    }

    @Test
    fun `battery saver pauses the sensor and lifts the quiet`() = runTest(UnconfinedTestDispatcher()) {
        start(backgroundScope)
        feed(FACE_DOWN, 1_200)
        batterySaver.active.value = true
        assertEquals(0, accelerometer.listeners.value)
        assertFalse(gestures.quiet.value)

        batterySaver.active.value = false
        assertEquals(1, accelerometer.listeners.value)
    }

    @Test
    fun `battery saver is ignored when configured`() = runTest(UnconfinedTestDispatcher()) {
        settings.value = GestureSettings(pauseInBatterySaver = false)
        batterySaver.active.value = true
        start(backgroundScope)
        assertEquals(1, accelerometer.listeners.value)
    }

    @Test
    fun `quiet survives the launcher going to the background`() = runTest(UnconfinedTestDispatcher()) {
        val job = start(backgroundScope)
        feed(FACE_DOWN, 1_200)
        job.cancel()
        assertEquals(0, accelerometer.listeners.value)
        assertTrue(gestures.quiet.value)
        assertTrue(silencer.silenced)
        assertNull(gestures.posture.value)

        // Back in the foreground, the first reading the other way up ends it.
        start(backgroundScope)
        feed(FACE_UP, 1_200)
        assertFalse(gestures.quiet.value)
        assertFalse(silencer.silenced)
    }

    @Test
    fun `no accelerometer means no sensing`() = runTest(UnconfinedTestDispatcher()) {
        val missing = FakeAccelerometer(available = false)
        val withoutSensor = MotionGestures(missing, silencer, batterySaver, settings)
        backgroundScope.launch { withoutSensor.run() }
        assertEquals(0, missing.listeners.value)
        assertFalse(withoutSensor.sensing.value)
    }

    private fun start(scope: CoroutineScope): Job = scope.launch { gestures.run() }

    private fun feed(vector: FloatArray, durationMs: Long) {
        val end = now + durationMs
        while (now < end) {
            now += GestureSettings.DEFAULT_SAMPLING_PERIOD_MS
            accelerometer.emit(AccelerationSample(vector[0], vector[1], vector[2], now))
        }
    }

    private companion object {
        val FACE_UP = floatArrayOf(0f, 0f, 9.81f)
        val FACE_DOWN = floatArrayOf(0f, 0f, -9.81f)
        val UPRIGHT = floatArrayOf(0f, 9.81f, 0f)
    }
}
