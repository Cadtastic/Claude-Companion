package dev.companion.domain.trackers

import dev.companion.domain.fake.METERS_PER_DEGREE_LAT
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.TrackerKind
import dev.companion.domain.model.TrackerSettings
import dev.companion.domain.model.TrackerSighting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FollowingDetectorTest {
    private val settings =
        TrackerSettings(
            minPlaces = 3,
            placeSeparationMeters = 250,
            minSpreadMeters = 500,
            minFollowMs = 20 * MINUTE,
            maxFixAgeMs = 5 * MINUTE,
            realertAfterMs = 60 * MINUTE,
            forgetAfterMs = 60 * MINUTE,
            linkGapMs = MINUTE,
        )
    private val home = GeoPoint(40.0, -105.0)

    private fun fix(metersNorth: Double, time: Long, accuracy: Float = 10f) =
        LocationFix(GeoPoint(home.latitude + metersNorth / METERS_PER_DEGREE_LAT, home.longitude), accuracy, time)

    private fun seen(
        time: Long,
        address: String = "AA",
        kind: TrackerKind = TrackerKind.FIND_MY,
        rotatesOften: Boolean = false,
        dult: Boolean = false,
    ) = TrackerSighting(
        address,
        kind,
        separated = true,
        dult = dult,
        rotatesOften = rotatesOften,
        rssi = -70,
        timeMillis = time,
    )

    /** Hears [address] at each stop, [stepMinutes] apart, walking [stepMeters] north each time. */
    private fun FollowingDetector.follow(
        address: String = "AA",
        stops: Int = 3,
        stepMeters: Double = 400.0,
        stepMinutes: Long = 15,
        kind: TrackerKind = TrackerKind.FIND_MY,
    ) = (0 until stops).flatMap { i ->
        val time = i * stepMinutes * MINUTE
        onFix(fix(i * stepMeters, time)) + observe(seen(time, address, kind))
    }

    @Test
    fun `a tag heard at three places over half an hour alerts once`() {
        val detector = FollowingDetector(settings)
        val alerts = detector.follow()
        assertEquals(1, alerts.size)
        val suspect = alerts.single()
        assertEquals(TrackerKind.FIND_MY, suspect.kind)
        assertEquals(3, suspect.places)
        assertEquals(800, suspect.spreadMeters)
        assertEquals(listOf(suspect.id), detector.suspects().map { it.id })
        // Still with you a minute later: no second alert yet.
        assertTrue(detector.observe(seen(31 * MINUTE)).isEmpty())
    }

    @Test
    fun `it alerts again after the re-alert time`() {
        val detector = FollowingDetector(settings)
        detector.follow()
        detector.onFix(fix(1_200.0, 90 * MINUTE))
        assertEquals(1, detector.observe(seen(91 * MINUTE)).size)
    }

    @Test
    fun `a tag that stays put never alerts`() {
        val detector = FollowingDetector(settings)
        // You walk around; the neighbour's tag is only heard at the start.
        detector.onFix(fix(0.0, 0))
        detector.observe(seen(0))
        val alerts = (1..6).flatMap { i -> detector.onFix(fix(i * 400.0, i * 15 * MINUTE)) }
        assertTrue(alerts.isEmpty())
        assertTrue(detector.suspects().isEmpty())
    }

    @Test
    fun `driving away from a tag that stays put never alerts`() {
        val detector = FollowingDetector(settings)
        // Forty minutes in a cafe next to a stranger's Tile, then a drive: fixes keep coming for a while.
        val tile = { time: Long -> seen(time, "T1", TrackerKind.TILE).copy(separated = null) }
        detector.onFix(fix(0.0, 0))
        (0..40L step 5).forEach { detector.observe(tile(it * MINUTE)) }
        detector.onFix(fix(30.0, 40 * MINUTE))
        val alerts =
            detector.onFix(fix(1_000.0, 41 * MINUTE + 30_000)) +
                detector.onFix(fix(3_000.0, 43 * MINUTE)) +
                detector.onFix(fix(5_000.0, 44 * MINUTE))
        assertTrue(alerts.isEmpty())
        assertTrue(detector.suspects().isEmpty())
    }

    @Test
    fun `arriving with an old fix does not place a tag there`() {
        val detector = FollowingDetector(settings)
        detector.onFix(fix(0.0, 0))
        detector.observe(seen(0))
        detector.onFix(fix(400.0, 15 * MINUTE))
        // Heard three minutes after the last fix, which was taken far back down the road.
        detector.observe(seen(18 * MINUTE))
        detector.onFix(fix(5_000.0, 30 * MINUTE))
        assertTrue(detector.observe(seen(33 * MINUTE)).isEmpty())
    }

    @Test
    fun `during a scan pause the link gap grows`() {
        val detector = FollowingDetector(settings)
        detector.scanPauseMs = 150_000
        fun smartTag(time: Long, address: String) = seen(time, address, TrackerKind.SMARTTAG, rotatesOften = true)
        detector.observe(smartTag(0, "A1"))
        detector.observe(smartTag(30_000, "A1"))
        // Changed address during the pause, first heard 2.5 minutes later.
        detector.observe(smartTag(180_000, "A2"))
        detector.observe(smartTag(180_000 + 210_000, "A2"))
        assertEquals(setOf("SMARTTAG:A1", "SMARTTAG:A2"), detector.ignoreKeys("t0"))
    }

    @Test
    fun `places closer than the separation count once`() {
        val detector = FollowingDetector(settings)
        val alerts = detector.follow(stops = 6, stepMeters = 100.0, stepMinutes = 10)
        assertTrue(alerts.isEmpty())
    }

    @Test
    fun `a short trip is not enough time`() {
        val detector = FollowingDetector(settings)
        assertTrue(detector.follow(stepMinutes = 5).isEmpty())
    }

    @Test
    fun `places must spread far enough`() {
        val detector = FollowingDetector(settings.copy(minSpreadMeters = 2_000))
        assertTrue(detector.follow().isEmpty())
    }

    @Test
    fun `inaccurate and stale fixes add no places`() {
        val detector = FollowingDetector(settings)
        detector.onFix(fix(0.0, 0))
        detector.observe(seen(0))
        detector.onFix(fix(400.0, 15 * MINUTE, accuracy = 500f))
        detector.observe(seen(15 * MINUTE))
        // A fix ten minutes old when the tag is heard again is too old to place it.
        detector.onFix(fix(800.0, 20 * MINUTE))
        assertTrue(detector.observe(seen(31 * MINUTE)).isEmpty())
        assertEquals(0, detector.suspects().size)
    }

    @Test
    fun `an ignored tag never alerts`() {
        val detector = FollowingDetector(settings)
        detector.ignored = setOf(FollowingDetector.ignoreKey(TrackerKind.FIND_MY, "aa"))
        assertTrue(detector.follow().isEmpty())
        assertTrue(detector.suspects().isEmpty())
        detector.ignored = emptySet()
        assertEquals(1, detector.suspects().size)
    }

    @Test
    fun `a tag that changes address keeps its history`() {
        val detector = FollowingDetector(settings)
        fun smartTag(time: Long, address: String) = seen(time, address, TrackerKind.SMARTTAG, rotatesOften = true)
        detector.onFix(fix(0.0, 0))
        detector.observe(smartTag(0, "A1"))
        detector.onFix(fix(400.0, 15 * MINUTE))
        detector.observe(smartTag(15 * MINUTE, "A1"))
        detector.observe(smartTag(16 * MINUTE, "A1"))
        // The address changes; A1 is never heard again.
        detector.observe(smartTag(16 * MINUTE + 20_000, "A2"))
        detector.observe(smartTag(17 * MINUTE + 20_000, "A2"))
        detector.observe(smartTag(29 * MINUTE, "A2"))
        val alerts = detector.onFix(fix(800.0, 30 * MINUTE))
        assertEquals(1, alerts.size)
        val suspect = alerts.single()
        assertEquals("A2", suspect.address)
        assertEquals(0L, suspect.firstSeenMillis)
        assertEquals(3, suspect.places)
        assertEquals(setOf("SMARTTAG:A1", "SMARTTAG:A2"), detector.ignoreKeys(suspect.id))
        // The older track keeps its id, so its notification is updated rather than duplicated.
        assertEquals("t0", suspect.id)
    }

    @Test
    fun `two tags of the same kind heard together are never merged`() {
        val detector = FollowingDetector(settings)
        fun smartTag(time: Long, address: String) = seen(time, address, TrackerKind.SMARTTAG, rotatesOften = true)
        detector.observe(smartTag(0, "A1"))
        detector.observe(smartTag(10_000, "B1"))
        detector.observe(smartTag(30_000, "A1"))
        detector.observe(smartTag(30_000, "B1"))
        detector.observe(smartTag(2 * MINUTE, "B1"))
        detector.observe(smartTag(2 * MINUTE, "A1"))
        assertEquals(setOf("SMARTTAG:A1"), detector.ignoreKeys("t0"))
        assertEquals(setOf("SMARTTAG:B1"), detector.ignoreKeys("t1"))
    }

    @Test
    fun `a new address is not linked when two tags went quiet`() {
        val detector = FollowingDetector(settings)
        fun smartTag(time: Long, address: String) = seen(time, address, TrackerKind.SMARTTAG, rotatesOften = true)
        detector.observe(smartTag(0, "A1"))
        detector.observe(smartTag(0, "B1"))
        detector.observe(smartTag(20_000, "C1"))
        detector.observe(smartTag(2 * MINUTE, "C1"))
        assertEquals(setOf("SMARTTAG:C1"), detector.ignoreKeys("t2"))
    }

    @Test
    fun `fixed-address tags are never linked`() {
        val detector = FollowingDetector(settings)
        detector.onFix(fix(0.0, 0))
        detector.observe(seen(0, "A1"))
        detector.observe(seen(10_000, "A2"))
        assertEquals(1, detector.ignoreKeys("t0").size)
        assertEquals(1, detector.ignoreKeys("t1").size)
    }

    @Test
    fun `wanting fixes follows recent sightings and pruning forgets old tags`() {
        val detector = FollowingDetector(settings)
        assertFalse(detector.wantsFixes(0))
        detector.observe(seen(0))
        assertTrue(detector.wantsFixes(MINUTE))
        assertFalse(detector.wantsFixes(6 * MINUTE))
        detector.follow()
        detector.prune(2 * 60 * MINUTE)
        assertTrue(detector.suspects().isEmpty())
        assertTrue(detector.ignoreKeys("t0").isEmpty())
    }

    @Test
    fun `the stalest tag is dropped at the tracking limit`() {
        val detector = FollowingDetector(settings.copy(maxTracked = 2))
        detector.observe(seen(0, "A"))
        detector.observe(seen(1, "B"))
        detector.observe(seen(2, "C"))
        assertTrue(detector.ignoreKeys("t0").isEmpty())
        assertEquals(setOf("FIND_MY:B"), detector.ignoreKeys("t1"))
    }

    @Test
    fun `DULT tags can be asked to play a sound`() {
        val detector = FollowingDetector(settings)
        detector.onFix(fix(0.0, 0))
        detector.observe(seen(0, dult = true))
        detector.onFix(fix(400.0, 15 * MINUTE))
        detector.observe(seen(15 * MINUTE, dult = true))
        detector.onFix(fix(800.0, 30 * MINUTE))
        assertTrue(detector.observe(seen(30 * MINUTE, dult = true)).single().canPlaySound)
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
