package dev.companion.domain.alpr

import dev.companion.domain.model.AlprSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AlprApproachTest {
    private val settings = AlprSettings(alertDistanceMeters = 400)

    /** Two fixes heading north, ending at [north] metres. */
    private fun headingNorth(north: Double, time: Long = 10_000L): AlprWatchState {
        val first = AlprApproach.step(AlprWatchState(), fix(north - 100, time = time - 5_000), emptyList(), settings)!!
        return AlprApproach.step(first.state, fix(north, time = time), emptyList(), settings)!!.state
    }

    @Test
    fun `a camera ahead facing you is announced once`() {
        // Camera 300 m north, looking south (180) at oncoming traffic.
        val cameras = listOf(camera(300.0, facing = listOf(180.0)))
        val state = headingNorth(0.0)

        val step = AlprApproach.step(state, fix(0.0, time = 11_000), cameras, settings)!!
        val alert = assertNotNull(step.alert)
        assertTrue(alert.facingYou)
        assertEquals(300.0, alert.distanceMeters, 2.0)

        val again = AlprApproach.step(step.state, fix(50.0, time = 12_000), cameras, settings)!!
        assertNull(again.alert)
    }

    @Test
    fun `a camera looking away is not announced`() {
        val cameras = listOf(camera(300.0, facing = listOf(0.0)))
        val step = AlprApproach.step(headingNorth(0.0), fix(0.0, time = 11_000), cameras, settings)!!
        assertNull(step.alert)
        assertTrue(step.state.warned.isEmpty())
    }

    @Test
    fun `facing tolerance is applied either side`() {
        val within = listOf(camera(300.0, facing = listOf(130.0)))
        val outside = listOf(camera(300.0, facing = listOf(110.0)))
        assertNotNull(AlprApproach.step(headingNorth(0.0), fix(0.0, time = 11_000), within, settings)!!.alert)
        assertNull(AlprApproach.step(headingNorth(0.0), fix(0.0, time = 11_000), outside, settings)!!.alert)
    }

    @Test
    fun `a camera behind you is not announced`() {
        val cameras = listOf(camera(-300.0, facing = listOf(0.0)))
        val step = AlprApproach.step(headingNorth(0.0), fix(0.0, time = 11_000), cameras, settings)!!
        assertNull(step.alert)
    }

    @Test
    fun `without a heading every nearby camera counts as ahead`() {
        val cameras = listOf(camera(-300.0, facing = listOf(0.0)))
        val step = AlprApproach.step(AlprWatchState(), fix(0.0), cameras, settings)!!
        assertNotNull(step.alert)
    }

    @Test
    fun `unknown direction is announced only when allowed`() {
        val cameras = listOf(camera(300.0))
        val allowed = AlprApproach.step(headingNorth(0.0), fix(0.0, time = 11_000), cameras, settings)!!
        assertFalse(assertNotNull(allowed.alert).facingYou)

        val strict = settings.copy(alertWhenDirectionUnknown = false)
        assertNull(AlprApproach.step(headingNorth(0.0), fix(0.0, time = 11_000), cameras, strict)!!.alert)
    }

    @Test
    fun `cameras beyond the alert distance are only measured`() {
        val step = AlprApproach.step(AlprWatchState(), fix(0.0), listOf(camera(1_000.0)), settings)!!
        assertNull(step.alert)
        assertEquals(1_000.0, assertNotNull(step.nearestMeters), 5.0)
    }

    @Test
    fun `several cameras at once make one warning for the nearest`() {
        val cameras =
            listOf(
                camera(350.0, id = "node/1"),
                camera(200.0, id = "node/2"),
                camera(390.0, east = 10.0, id = "node/3"),
            )
        val step = AlprApproach.step(AlprWatchState(), fix(0.0), cameras, settings)!!
        val alert = assertNotNull(step.alert)
        assertEquals("node/2", alert.camera.id)
        assertEquals(3, alert.count)
        assertEquals(setOf("node/1", "node/2", "node/3"), step.state.warned)
    }

    @Test
    fun `a camera is announced again after you have gone well past it`() {
        val cameras = listOf(camera(0.0, id = "node/9"))
        val first = AlprApproach.step(AlprWatchState(), fix(300.0), cameras, settings)!!
        assertNotNull(first.alert)
        // 550 m away is inside 1.5 x 400 = 600: still remembered.
        val near = AlprApproach.step(first.state.copy(anchor = null), fix(550.0), cameras, settings)!!
        assertEquals(setOf("node/9"), near.state.warned)
        val far = AlprApproach.step(near.state.copy(anchor = null), fix(700.0), cameras, settings)!!
        assertTrue(far.state.warned.isEmpty())
        val back = AlprApproach.step(far.state.copy(anchor = null), fix(300.0), cameras, settings)!!
        assertNotNull(back.alert)
    }

    @Test
    fun `manufacturer filter keeps only matching cameras`() {
        val filtered = settings.copy(manufacturers = listOf("flock"))
        val cameras =
            listOf(
                camera(200.0, id = "node/1", manufacturer = "Motorola"),
                camera(300.0, id = "node/2", manufacturer = "Flock Safety"),
            )
        val alert = assertNotNull(AlprApproach.step(AlprWatchState(), fix(0.0), cameras, filtered)!!.alert)
        assertEquals("node/2", alert.camera.id)
        assertEquals(1, alert.count)
    }

    @Test
    fun `inaccurate fixes are ignored`() {
        val step = AlprApproach.step(AlprWatchState(), fix(0.0, accuracy = 80f), listOf(camera(100.0)), settings)
        assertNull(step)
    }

    @Test
    fun `heading needs a real move and expires when you stop`() {
        val start = AlprApproach.track(AlprWatchState(), fix(0.0, time = 0), settings)
        assertNull(start.heading)
        // 10 m is under minHeadingMoveMeters (20): no heading yet.
        val small = AlprApproach.track(start, fix(10.0, time = 1_000), settings)
        assertNull(small.heading)
        val moved = AlprApproach.track(small, fix(0.0, east = 50.0, time = 2_000), settings)
        assertEquals(90.0, assertNotNull(moved.heading).degrees, 1.0)
        val still = AlprApproach.track(moved, fix(0.0, east = 52.0, time = 30_000), settings)
        assertNotNull(still.heading)
        val stale = AlprApproach.track(
            still,
            fix(0.0, east = 52.0, time = 2_000 + settings.headingStaleMs + 1),
            settings,
        )
        assertNull(stale.heading)
    }

    @Test
    fun `gps drift larger than the fix error does not make a heading`() {
        val start = AlprApproach.track(AlprWatchState(), fix(0.0, accuracy = 30f), settings)
        // 40 m moved, but the two fixes' errors add up to 60 m.
        val drift = AlprApproach.track(start, fix(40.0, accuracy = 30f, time = 1_000), settings)
        assertNull(drift.heading)
    }
}
