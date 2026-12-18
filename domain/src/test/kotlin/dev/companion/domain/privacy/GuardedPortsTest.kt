package dev.companion.domain.privacy

import app.cash.turbine.test
import dev.companion.domain.fake.FakeCameraPort
import dev.companion.domain.fake.FakeImageCodec
import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakeRegionDetector
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.FakeSpeechToText
import dev.companion.domain.fake.InMemoryLocationReminderStore
import dev.companion.domain.fake.InMemorySensitivePlaceMarks
import dev.companion.domain.fake.fixAt
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.Box
import dev.companion.domain.model.CameraException
import dev.companion.domain.model.CameraFailure
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.GuardModelState
import dev.companion.domain.model.GuardedSense
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.Place
import dev.companion.domain.model.PrivacyGuardSettings
import dev.companion.domain.model.RegionKind
import dev.companion.domain.model.SensitiveRegion
import dev.companion.domain.model.SpeechError
import dev.companion.domain.model.SpeechResult
import dev.companion.domain.reminders.ReminderBook
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class GuardedPortsTest {
    private val home = Place("p1", "home office", GeoPoint(0.0, 0.0), radiusMeters = 100)
    private val location = FakeLocationSource(current = fixAt(0.0, 0.0, time = 0L))
    private val marks = InMemorySensitivePlaceMarks()
    private val settings =
        FakeSettingsRepository(
            testSettings().copy(
                privacy = PrivacyGuardSettings(blockInSensitivePlaces = GuardedSense.entries.toSet()),
            ),
        )
    private val check =
        SensitivePlaceCheck(settings, location, InMemoryLocationReminderStore(ReminderBook(listOf(home))), marks) { 0L }
    private val camera = FakeCameraPort()
    private val detector = FakeRegionDetector()
    private val guarded = GuardedCameraPort(camera, check, PhotoRedactor(settings, detector, FakeImageCodec()))

    @Test
    fun `photos come back redacted`() = runTest {
        detector.regions = listOf(SensitiveRegion(RegionKind.FACE, Box(0f, 0f, 4f, 4f), 0.9f))
        assertEquals(ImageBytes(byteArrayOf(9, 9), "image/jpeg"), guarded.capture())
    }

    @Test
    fun `in a sensitive place the camera is never opened`() = runTest {
        marks.mark("p1", true)

        val prepare = assertFailsWith<CameraException> { guarded.prepare() }
        val capture = assertFailsWith<CameraException> { guarded.capture() }

        assertEquals(CameraFailure.BLOCKED_HERE, prepare.failure)
        assertEquals(CameraFailure.BLOCKED_HERE, capture.failure)
        assertEquals(0, camera.prepares)
        assertEquals(0, camera.captures)
    }

    @Test
    fun `prepare warms the models after the camera`() = runTest {
        guarded.prepare()
        assertEquals(1, camera.prepares)
        assertEquals(1, detector.prepares)
    }

    @Test
    fun `a photo the guard cannot check is not returned`() = runTest {
        detector.prepareResult = GuardModelState.Failed("offline")

        val e = assertFailsWith<CameraException> { guarded.capture() }
        assertEquals(CameraFailure.PRIVACY_GUARD_NOT_READY, e.failure)
    }

    @Test
    fun `in a sensitive place the microphone reports why it is off`() = runTest {
        marks.mark("p1", true)
        val speech = FakeSpeechToText()

        GuardedSpeechToText(speech, check).listen {}.test {
            assertEquals(SpeechResult.Error(SpeechError.BlockedHere("home office")), awaitItem())
            awaitComplete()
        }
        assertEquals(0, speech.sessions)
    }

    @Test
    fun `elsewhere the microphone works as before`() = runTest {
        val speech = FakeSpeechToText()

        GuardedSpeechToText(speech, check).listen {}.test {
            assertEquals(SpeechResult.Partial("hel"), awaitItem())
            assertEquals(SpeechResult.Final("hello"), awaitItem())
            awaitComplete()
        }
    }
}
