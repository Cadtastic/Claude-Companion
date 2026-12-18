package dev.companion.domain.privacy

import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.InMemoryLocationReminderStore
import dev.companion.domain.fake.InMemorySensitivePlaceMarks
import dev.companion.domain.fake.northOf
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.GuardedSense
import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.Place
import dev.companion.domain.model.PlaceVerdict
import dev.companion.domain.model.PrivacyGuardSettings
import dev.companion.domain.model.UnknownLocationPolicy
import dev.companion.domain.reminders.ReminderBook
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SensitivePlaceCheckTest {
    private val clinic = GeoPoint(10.0, 20.0)
    private val places =
        InMemoryLocationReminderStore(
            ReminderBook(
                places =
                listOf(
                    Place("p1", "clinic", clinic, radiusMeters = 100),
                    Place("p2", "gym", GeoPoint(11.0, 20.0), radiusMeters = 100),
                ),
            ),
        )
    private val marks = InMemorySensitivePlaceMarks(setOf("p1"))
    private var now = 1_000_000L
    private val location = FakeLocationSource(current = fixNorth(0.0))

    private fun fixNorth(meters: Double, accuracy: Float = 10f, at: Long = now): LocationFix =
        northOf(clinic, meters, accuracy).copy(timeMillis = at)

    private fun check(privacy: PrivacyGuardSettings = PrivacyGuardSettings()) = SensitivePlaceCheck(
        FakeSettingsRepository(testSettings().copy(privacy = privacy)),
        location,
        places,
        marks,
    ) { now }

    @Test
    fun `inside a marked place the camera is blocked`() = runTest {
        assertEquals(PlaceVerdict.Blocked("clinic"), check().check(GuardedSense.CAMERA))
    }

    @Test
    fun `outside every marked place it is allowed`() = runTest {
        location.current = fixNorth(500.0)
        assertEquals(PlaceVerdict.Allowed, check().check(GuardedSense.CAMERA))
    }

    @Test
    fun `a fix whose accuracy circle reaches the place counts as inside`() = runTest {
        location.current = fixNorth(150.0, accuracy = 60f)
        assertEquals(PlaceVerdict.Blocked("clinic"), check().check(GuardedSense.CAMERA))
    }

    @Test
    fun `unmarked places never block`() = runTest {
        marks.clearAll()
        assertEquals(PlaceVerdict.Allowed, check().check(GuardedSense.CAMERA))
        assertEquals(0, location.currentFixCalls)
    }

    @Test
    fun `senses not in the block list are allowed without asking for a fix`() = runTest {
        assertEquals(PlaceVerdict.Allowed, check().check(GuardedSense.MICROPHONE))
        assertEquals(0, location.currentFixCalls)
    }

    @Test
    fun `the microphone is blocked when configured`() = runTest {
        val privacy = PrivacyGuardSettings(blockInSensitivePlaces = setOf(GuardedSense.MICROPHONE))
        assertEquals(PlaceVerdict.Blocked("clinic"), check(privacy).check(GuardedSense.MICROPHONE))
    }

    @Test
    fun `switched off, nothing is blocked`() = runTest {
        assertEquals(
            PlaceVerdict.Allowed,
            check(PrivacyGuardSettings(sensitivePlaces = false)).check(GuardedSense.CAMERA),
        )
    }

    @Test
    fun `a recent fix is reused and a stale one is refreshed`() = runTest {
        val check = check()
        check.check(GuardedSense.CAMERA)
        check.check(GuardedSense.CAMERA)
        assertEquals(1, location.currentFixCalls)

        now += PrivacyGuardSettings.DEFAULT_MAX_FIX_AGE_MS + 1
        location.current = fixNorth(500.0)
        assertEquals(PlaceVerdict.Allowed, check.check(GuardedSense.CAMERA))
        assertEquals(2, location.currentFixCalls)
    }

    @Test
    fun `a reused fix counts as less certain the older it is`() = runTest {
        location.current = fixNorth(150.0)
        val check = check()
        assertEquals(PlaceVerdict.Allowed, check.check(GuardedSense.CAMERA))

        // 25 s later at 2 m/s the user may have walked 50 m closer: inside the 100 m circle.
        now += 25_000
        assertEquals(PlaceVerdict.Blocked("clinic"), check.check(GuardedSense.CAMERA))
        assertEquals(1, location.currentFixCalls)
    }

    @Test
    fun `unknown location follows the policy`() = runTest {
        location.current = null
        assertEquals(PlaceVerdict.Allowed, check().check(GuardedSense.CAMERA))
        val strict = PrivacyGuardSettings(whenLocationUnknown = UnknownLocationPolicy.BLOCK)
        assertEquals(PlaceVerdict.Blocked(null), check(strict).check(GuardedSense.CAMERA))
    }

    @Test
    fun `an inaccurate fix counts as unknown`() = runTest {
        location.current = fixNorth(0.0, accuracy = 1_000f)
        assertEquals(PlaceVerdict.Allowed, check().check(GuardedSense.CAMERA))
        val strict = PrivacyGuardSettings(whenLocationUnknown = UnknownLocationPolicy.BLOCK)
        assertEquals(PlaceVerdict.Blocked(null), check(strict).check(GuardedSense.CAMERA))
    }

    @Test
    fun `no location permission counts as unknown without asking for a fix`() = runTest {
        location.status = LocationStatus.NO_PERMISSION
        val strict = PrivacyGuardSettings(whenLocationUnknown = UnknownLocationPolicy.BLOCK)
        assertEquals(PlaceVerdict.Blocked(null), check(strict).check(GuardedSense.CAMERA))
        assertEquals(0, location.currentFixCalls)
    }
}
