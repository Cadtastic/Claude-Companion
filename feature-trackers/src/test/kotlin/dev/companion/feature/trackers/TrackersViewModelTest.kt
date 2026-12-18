package dev.companion.feature.trackers

import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakeTrackerScanner
import dev.companion.domain.fake.FakeTrackerSoundPlayer
import dev.companion.domain.fake.InMemoryTrackerIgnoreStore
import dev.companion.domain.fake.RecordingTrackerAlerts
import dev.companion.domain.model.PowerTier
import dev.companion.domain.model.ScannerStatus
import dev.companion.domain.model.SoundResult
import dev.companion.domain.model.SuspectTracker
import dev.companion.domain.model.TrackerKind
import dev.companion.domain.model.TrackerSettings
import dev.companion.domain.port.TrackerIgnoreStore
import dev.companion.domain.trackers.UnknownTrackerWatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class TrackersViewModelTest {
    private val ignores = InMemoryTrackerIgnoreStore()
    private val sound = FakeTrackerSoundPlayer()

    private fun watch(store: TrackerIgnoreStore = ignores) = UnknownTrackerWatch(
        FakeTrackerScanner(),
        FakeLocationSource(),
        RecordingTrackerAlerts(),
        store,
        sound,
        MutableStateFlow(PowerTier.NORMAL),
        MutableStateFlow(TrackerSettings()),
    )

    private val suspect =
        SuspectTracker("t0", TrackerKind.FIND_HUB, "DD:01", 0, 1_800_000, 3, 800, 12, -58, canPlaySound = true)

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `nothing is watching until the guard runs the watch`() {
        val viewModel = TrackersViewModel(watch())
        assertNull(viewModel.scannerStatus.value)
        assertEquals(emptyList(), viewModel.suspects.value)
        assertEquals(
            "Not watching. Turn on the security guard to watch for trackers.",
            TrackersMessages.status(null, 0),
        )
        assertEquals("Watching. No tracker is following you.", TrackersMessages.status(ScannerStatus.READY, 0))
    }

    @Test
    fun `play sound reports the result`() = runTest {
        val viewModel = TrackersViewModel(watch())
        viewModel.playSound(suspect)
        assertEquals(TrackersNotice.Sound(SoundResult.STARTED), viewModel.notice.value)
        assertEquals(listOf("DD:01"), sound.played)
        assertEquals(false, viewModel.busy.value)
    }

    @Test
    fun `ignore saves the tag and clear forgets every one`() = runTest {
        val viewModel = TrackersViewModel(watch())
        viewModel.ignore(suspect)
        assertEquals(setOf("FIND_HUB:DD:01"), ignores.ignored.value)
        assertEquals(TrackersNotice.Ignored, viewModel.notice.value)
        viewModel.clearIgnored()
        assertEquals(emptySet(), ignores.ignored.value)
        assertEquals(TrackersNotice.IgnoresCleared, viewModel.notice.value)
    }

    @Test
    fun `a failed save says so`() = runTest {
        val failing =
            object : TrackerIgnoreStore {
                override val ignored: Flow<Set<String>> = MutableStateFlow(emptySet())

                override suspend fun update(change: (Set<String>) -> Set<String>): Set<String> = error("disk")

                override suspend fun clearAll() = error("disk")
            }
        val viewModel = TrackersViewModel(watch(failing))
        viewModel.ignore(suspect)
        assertEquals(TrackersNotice.SaveFailed, viewModel.notice.value)
    }

    @Test
    fun `details read naturally`() {
        assertEquals(
            "With you for 30 min across 3 places (800 m). Very close, last heard 2 min ago.",
            TrackersMessages.details(suspect, 1_800_000 + 120_000),
        )
        assertEquals("Some way off", TrackersMessages.signal(-90))
    }
}
