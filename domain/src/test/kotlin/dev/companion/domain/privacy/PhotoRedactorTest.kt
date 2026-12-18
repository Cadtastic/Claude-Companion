package dev.companion.domain.privacy

import dev.companion.domain.fake.FakeImageCodec
import dev.companion.domain.fake.FakeRegionDetector
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.Box
import dev.companion.domain.model.CameraSettings
import dev.companion.domain.model.GuardFailure
import dev.companion.domain.model.GuardModelState
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.PrivacyGuardException
import dev.companion.domain.model.PrivacyGuardSettings
import dev.companion.domain.model.RegionKind
import dev.companion.domain.model.SensitiveRegion
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PhotoRedactorTest {
    private val photo = ImageBytes(byteArrayOf(1, 2, 3), "image/jpeg")
    private val face = SensitiveRegion(RegionKind.FACE, Box(1f, 1f, 3f, 3f), 0.9f)
    private val codec = FakeImageCodec()
    private val detector = FakeRegionDetector()

    private fun redactor(privacy: PrivacyGuardSettings = PrivacyGuardSettings()) = PhotoRedactor(
        FakeSettingsRepository(testSettings(camera = CameraSettings(jpegQuality = 70)).copy(privacy = privacy)),
        detector,
        codec,
    )

    @Test
    fun `found regions are hidden and the photo is re-encoded`() = runTest {
        detector.regions = listOf(face)

        val out = redactor().redact(photo)

        assertEquals(ImageBytes(byteArrayOf(9, 9), "image/jpeg"), out)
        assertEquals(listOf(70), codec.qualities)
        val hidden = codec.encodedImages.single()
        assertEquals(dev.companion.domain.privacy.Redaction.FILL_COLOUR, hidden.pixel(2, 2))
        assertEquals(FakeImageCodec.GREY, hidden.pixel(7, 7))
    }

    @Test
    fun `a photo with nothing to hide is returned as it was`() = runTest {
        assertSame(photo, redactor().redact(photo))
        assertTrue(codec.encodedImages.isEmpty())
    }

    @Test
    fun `only the configured kinds are asked for`() = runTest {
        redactor(PrivacyGuardSettings(redact = setOf(RegionKind.PLATE))).redact(photo)
        assertEquals(listOf(setOf(RegionKind.PLATE)), detector.requests)
    }

    @Test
    fun `switched off, photos pass without touching the models`() = runTest {
        assertSame(photo, redactor(PrivacyGuardSettings(redactPhotos = false)).redact(photo))
        assertEquals(0, detector.prepares)
    }

    @Test
    fun `models not ready fails closed`() = runTest {
        detector.prepareResult = GuardModelState.Downloading(40)

        val e = assertFailsWith<PrivacyGuardException> { redactor().redact(photo) }
        assertEquals(GuardFailure.NOT_READY, e.failure)
    }

    @Test
    fun `an unreadable photo fails closed`() = runTest {
        codec.failDecode = true

        val e = assertFailsWith<PrivacyGuardException> { redactor().redact(photo) }
        assertEquals(GuardFailure.REDACTION_FAILED, e.failure)
    }
}
