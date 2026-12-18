package dev.companion.domain.camerareport

import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakeMapNotes
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.FakeSurveillanceIdentifier
import dev.companion.domain.fake.fixAt
import dev.companion.domain.fake.testPhoto
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.CameraReportSettings
import dev.companion.domain.model.Confidence
import dev.companion.domain.model.IdentifyFailure
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.MapNotesError
import dev.companion.domain.model.MapNotesResult
import dev.companion.domain.model.NearbyNote
import dev.companion.domain.model.SurveillanceAssessment
import dev.companion.domain.model.SurveillanceKind
import dev.companion.domain.port.IdentifyResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CameraReporterTest {
    private val identifier = FakeSurveillanceIdentifier()
    private val notes = FakeMapNotes()
    private val location = FakeLocationSource(current = fixAt(40.0, -75.0, accuracy = 8f))
    private val settings = FakeSettingsRepository(testSettings())
    private val reporter = CameraReporter(identifier, notes, location, settings)

    private suspend fun readyDraft(): ReportDraft {
        val result = reporter.check(testPhoto()) { reporter.locate() }
        return assertIs<CheckResult.Ready>(result).draft
    }

    @Test
    fun `a clear ALPR photo with a good fix can be posted at the fix`() = runTest {
        val draft = readyDraft()

        assertTrue(draft.canPost)
        val posted = assertIs<PostResult.Posted>(reporter.post(draft))
        assertEquals(1L, posted.note.id)
        assertEquals(draft.text, notes.created.single().text)
        assertEquals(40.0, notes.created.single().point.latitude)
    }

    @Test
    fun `the default mode looks at the photo unless cameraReport names one`() = runTest {
        readyDraft()
        assertEquals("quick", identifier.calls.single().first.id)

        settings.settings.value = testSettings(cameraReport = CameraReportSettings(modeId = "deep", maxTokens = 77))
        readyDraft()
        assertEquals("deep", identifier.calls.last().first.id)
        assertEquals(77L, identifier.calls.last().second)
    }

    @Test
    fun `no location access blocks posting and skips the nearby lookup`() = runTest {
        location.status = LocationStatus.NO_PERMISSION

        val draft = readyDraft()

        assertEquals(setOf(ReportBlocker.NO_LOCATION_ACCESS), draft.blockers)
        assertNull(draft.nearby)
        assertTrue(notes.lookups.isEmpty())
        assertEquals(0, location.currentFixCalls)
    }

    @Test
    fun `a missing or rough fix blocks posting until relocated`() = runTest {
        location.current = null
        assertEquals(setOf(ReportBlocker.NO_FIX), readyDraft().blockers)

        location.current = fixAt(40.0, -75.0, accuracy = 80f)
        val rough = readyDraft()
        assertEquals(setOf(ReportBlocker.ROUGH_FIX), rough.blockers)
        assertEquals(rough, reporter.prepareToPost(rough))
        assertTrue(notes.lookups.isEmpty())

        location.current = fixAt(40.0, -75.0, accuracy = 5f)
        val fixed = reporter.relocate(rough)
        assertTrue(fixed.canPost)
    }

    @Test
    fun `when Claude is unsure the person's own words are required`() = runTest {
        identifier.result = IdentifyResult.Identified(SurveillanceAssessment(SurveillanceKind.UNSURE, Confidence.LOW))

        val draft = readyDraft()
        assertEquals(setOf(ReportBlocker.NEEDS_YOUR_WORDS), draft.blockers)
        assertEquals(
            setOf(ReportBlocker.NEEDS_YOUR_WORDS),
            assertIs<PostResult.Blocked>(reporter.post(draft)).draft.blockers,
        )
        assertTrue(notes.created.isEmpty())

        val withWords = reporter.withComment(draft, "  license plate camera on the light pole  ")
        assertTrue(withWords.canPost)
        assertTrue(withWords.text.contains("In my words: license plate camera on the light pole"))
    }

    @Test
    fun `checking sends nothing to the notes service`() = runTest {
        val draft = readyDraft()

        assertNull(draft.nearby)
        assertTrue(notes.lookups.isEmpty())
        assertTrue(notes.created.isEmpty())
    }

    @Test
    fun `nearby camera notes are surfaced as likely duplicates once the person moves to post`() = runTest {
        val near = location.current!!.point
        notes.nearby =
            MapNotesResult.Ok(
                listOf(NearbyNote(7, near, "ALPR on this pole"), NearbyNote(8, near, "Footpath is closed")),
            )

        val draft = reporter.prepareToPost(readyDraft())

        assertEquals(listOf(7L), draft.nearbyCameraNotes.map { it.id })
        assertEquals(near to CameraReportSettings.DEFAULT_NEARBY_RADIUS_METERS, notes.lookups.single())
        assertTrue(draft.canPost) // a warning, not a block: the person decides
    }

    @Test
    fun `a failed nearby lookup does not stop the report`() = runTest {
        notes.nearby = MapNotesResult.Failed(MapNotesError.NETWORK)

        val draft = reporter.prepareToPost(readyDraft())

        assertNull(draft.nearby)
        assertTrue(draft.canPost)
    }

    @Test
    fun `an identify failure is passed on`() = runTest {
        identifier.result = IdentifyResult.Failed(IdentifyFailure.Llm(LlmError.Network))

        val result = reporter.check(testPhoto()) { reporter.locate() }

        assertEquals(CheckResult.Failed(IdentifyFailure.Llm(LlmError.Network)), result)
    }

    @Test
    fun `Claude is asked while the fix is still coming`() = runTest {
        val fixArrives = CompletableDeferred<Unit>()

        val result = reporter.check(testPhoto()) {
            assertEquals(1, identifier.calls.size)
            fixArrives.complete(Unit)
            reporter.locate()
        }

        assertIs<CheckResult.Ready>(result)
        assertTrue(fixArrives.isCompleted)
    }

    @Test
    fun `disabling reporting after review blocks the post`() = runTest {
        val draft = readyDraft()
        settings.settings.value = testSettings(cameraReport = CameraReportSettings(enabled = false))

        val result = reporter.post(draft)

        assertEquals(setOf(ReportBlocker.DISABLED), assertIs<PostResult.Blocked>(result).draft.blockers)
        assertTrue(notes.created.isEmpty())
    }

    @Test
    fun `a changed footer after review blocks the post, so only shown text is ever sent`() = runTest {
        val draft = readyDraft()
        settings.settings.value = testSettings(cameraReport = CameraReportSettings(hashtags = "#other"))

        assertIs<PostResult.Blocked>(reporter.post(draft))
        assertTrue(notes.created.isEmpty())
    }

    @Test
    fun `a service failure is passed on`() = runTest {
        notes.createResult = MapNotesResult.Failed(MapNotesError.BLOCKED)

        assertEquals(PostResult.Failed(MapNotesError.BLOCKED), reporter.post(readyDraft()))
    }
}
