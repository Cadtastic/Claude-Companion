package dev.companion.feature.camerareport

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.companion.domain.camerareport.CameraReporter
import dev.companion.domain.camerareport.CheckResult
import dev.companion.domain.camerareport.PostResult
import dev.companion.domain.camerareport.ReportBlocker
import dev.companion.domain.camerareport.ReportDraft
import dev.companion.domain.camerareport.ReportLocation
import dev.companion.domain.model.CameraException
import dev.companion.domain.model.CameraFailure
import dev.companion.domain.model.CameraPosition
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.port.CameraMotor
import dev.companion.domain.port.CameraPort
import dev.companion.domain.port.HardwareInput
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.speech.Dictation
import dev.companion.domain.speech.DictationResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Report a camera (F15, ADR-0021): photograph a camera, let Claude say what
 * it is, review the exact note, and post it to OpenStreetMap only on a
 * deliberate confirmation.
 *
 * Buttons:
 * - Aiming: hold PTT to take the photo (and a location fix); release to check.
 * - Review: the wheel scrolls; hold PTT to add your own words; press the
 *   wheel to post (or, when the location is missing or rough, to retry it).
 *   Pressing it to post first checks the map for open notes nearby.
 * - Confirming: PTT posts; any wheel movement, or [confirmTimeout], goes back.
 * - Posted or failed: press the wheel or PTT to carry on.
 *
 * Camera, motor and buttons are live only between [start] and [stop], which
 * the screen ties to its visibility. Plain constructor injection: the app's
 * composition root builds this, so the feature module has no DI dependency.
 */
class CameraReportViewModel(
    private val camera: CameraPort,
    private val motor: CameraMotor,
    private val hardware: HardwareInput,
    private val reporter: CameraReporter,
    private val dictation: Dictation,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(CameraReportUiState())
    val state: StateFlow<CameraReportUiState> = mutableState.asStateFlow()

    private val mutableScroll = MutableSharedFlow<Int>(extraBufferCapacity = SCROLL_BUFFER)

    /** +1 to scroll the draft down one step, -1 to scroll up. */
    val scrollRequests: SharedFlow<Int> = mutableScroll.asSharedFlow()

    private var sessionJob: Job? = null
    private var workJob: Job? = null
    private var pendingPhoto: Deferred<ImageBytes>? = null
    private var pendingLocation: Deferred<ReportLocation>? = null
    private var release: CompletableDeferred<Unit>? = null
    private var confirmTimer: Job? = null

    /** The screen became visible: raise the camera, open it and listen to the buttons. */
    fun start() {
        if (sessionJob?.isActive == true) return
        sessionJob =
            viewModelScope.launch(crashGuard) {
                launch { hardware.events.collect(::onHardwareEvent) }
                motor.move(CameraPosition.RAISED)
                try {
                    camera.prepare()
                } catch (e: CameraException) {
                    fail(ReportError.Camera(e.failure))
                }
            }
    }

    /**
     * The screen is no longer visible: stop listening, close the camera and
     * stow it. Nothing is ever posted here. A post already sent is left to
     * finish, so its result is shown on return instead of being lost (the note
     * may already exist).
     */
    fun stop() {
        sessionJob?.cancel()
        sessionJob = null
        val posting = mutableState.value.phase == ReportPhase.Posting
        cancelWork(keepPost = posting)
        camera.release()
        // Leaving drops any unposted draft: a report is always made on the spot.
        if (!posting) mutableState.value = CameraReportUiState()
        viewModelScope.launch { motor.move(CameraPosition.STOWED) }
    }

    // Touch equivalents of the buttons.

    fun shutterDown() = onHardwareEvent(HardwareEvent.PttDown)

    fun shutterUp() = onHardwareEvent(HardwareEvent.PttUp)

    /** Review: show the "post this?" question, or retry the location when that is what blocks. */
    fun next() = onHardwareEvent(HardwareEvent.WheelPress)

    /** Confirming: post now. */
    fun confirm() {
        if (mutableState.value.phase == ReportPhase.Confirming) post()
    }

    /** Back to the draft from the question, or to the draft after a failed post. */
    fun back() {
        when (mutableState.value.phase) {
            ReportPhase.Confirming, ReportPhase.Locating, ReportPhase.Preparing -> toReview()
            is ReportPhase.Failed -> carryOn()
            else -> Unit
        }
    }

    /** Drops the draft and returns to the viewfinder. */
    fun retake() {
        cancelWork()
        mutableState.value = CameraReportUiState()
    }

    private fun onHardwareEvent(event: HardwareEvent) {
        val phase = mutableState.value.phase
        when (event) {
            HardwareEvent.PttDown ->
                when (phase) {
                    ReportPhase.Aiming -> capture()
                    ReportPhase.Review -> listen()
                    ReportPhase.Confirming -> post()
                    is ReportPhase.Posted, is ReportPhase.Failed -> carryOn()
                    else -> Unit
                }
            HardwareEvent.PttUp ->
                when (phase) {
                    ReportPhase.Capturing -> check()
                    ReportPhase.Listening -> release?.complete(Unit)
                    else -> Unit
                }
            HardwareEvent.WheelUp, HardwareEvent.WheelDown ->
                when (phase) {
                    ReportPhase.Review -> mutableScroll.tryEmit(if (event == HardwareEvent.WheelUp) -1 else +1)
                    ReportPhase.Confirming, ReportPhase.Locating, ReportPhase.Preparing -> toReview()
                    else -> Unit
                }
            HardwareEvent.WheelPress ->
                when (phase) {
                    ReportPhase.Review -> reviewNext()
                    ReportPhase.Confirming, ReportPhase.Locating, ReportPhase.Preparing -> toReview()
                    ReportPhase.Checking -> retake()
                    is ReportPhase.Posted, is ReportPhase.Failed -> carryOn()
                    else -> Unit
                }
            // Long and double presses belong to other features.
            HardwareEvent.PttLongPress, HardwareEvent.DoublePtt -> Unit
        }
    }

    /** PTT down: photo and fix together, so the note is placed where the photo was taken. */
    private fun capture() {
        cancelWork()
        mutableState.value = CameraReportUiState(phase = ReportPhase.Capturing)
        pendingPhoto = viewModelScope.async { camera.capture() }
        pendingLocation = viewModelScope.async { reporter.locate() }
    }

    /** PTT up: ask Claude and look up nearby notes. */
    private fun check() {
        val photo = pendingPhoto ?: return
        val location = pendingLocation ?: return
        pendingPhoto = null
        pendingLocation = null
        mutableState.update { it.copy(phase = ReportPhase.Checking) }
        workJob =
            viewModelScope.launch(crashGuard) {
                val image =
                    try {
                        photo.await()
                    } catch (e: CameraException) {
                        location.cancel()
                        fail(ReportError.Camera(e.failure))
                        return@launch
                    }
                // Claude is asked straight away; the fix may still be coming.
                when (val result = reporter.check(image) { location.await() }) {
                    is CheckResult.Failed -> fail(ReportError.Identify(result.reason))
                    is CheckResult.Ready -> mutableState.update {
                        it.copy(phase = ReportPhase.Review, draft = result.draft)
                    }
                }
            }
    }

    private fun reviewNext() {
        val draft = mutableState.value.draft ?: return
        when {
            draft.canPost -> prepare(draft)
            draft.blockers.any { it in LOCATION_BLOCKERS } -> relocate(draft)
            else -> Unit
        }
    }

    /** Looks for open notes nearby, then asks "post this?". */
    private fun prepare(draft: ReportDraft) {
        mutableState.update { it.copy(phase = ReportPhase.Preparing) }
        workJob =
            viewModelScope.launch(crashGuard) {
                val prepared = reporter.prepareToPost(draft)
                if (mutableState.value.phase != ReportPhase.Preparing) return@launch
                mutableState.update { it.copy(phase = ReportPhase.Confirming, draft = prepared) }
                confirmTimer =
                    viewModelScope.launch {
                        delay(settings.settings.first().cameraReport.confirmTimeoutMs)
                        if (mutableState.value.phase == ReportPhase.Confirming) toReview()
                    }
            }
    }

    private fun relocate(draft: ReportDraft) {
        mutableState.update { it.copy(phase = ReportPhase.Locating) }
        workJob =
            viewModelScope.launch(crashGuard) {
                val updated = reporter.relocate(draft)
                if (mutableState.value.phase != ReportPhase.Locating) return@launch
                mutableState.update { it.copy(phase = ReportPhase.Review, draft = updated) }
            }
    }

    /** Hold PTT in review: the person's own words replace any earlier ones. */
    private fun listen() {
        val draft = mutableState.value.draft ?: return
        val released = CompletableDeferred<Unit>()
        release = released
        mutableState.update { it.copy(phase = ReportPhase.Listening, hearing = "") }
        workJob =
            viewModelScope.launch(crashGuard) {
                val maxListenMs = settings.settings.first().cameraReport.maxListenMs
                val result =
                    dictation.record(maxListenMs, awaitRelease = { released.await() }) { heard ->
                        mutableState.update { it.copy(hearing = heard) }
                    }
                release = null
                when (result) {
                    is DictationResult.Failed -> fail(ReportError.Speech(result.error))
                    is DictationResult.Heard -> {
                        val updated =
                            if (result.transcript.isBlank()) draft else reporter.withComment(draft, result.transcript)
                        mutableState.update { it.copy(phase = ReportPhase.Review, draft = updated, hearing = "") }
                    }
                }
            }
    }

    private fun post() {
        val draft = mutableState.value.draft ?: return
        confirmTimer?.cancel()
        mutableState.update { it.copy(phase = ReportPhase.Posting) }
        workJob =
            viewModelScope.launch(crashGuard) {
                when (val result = reporter.post(draft)) {
                    is PostResult.Posted -> mutableState.update { it.copy(phase = ReportPhase.Posted(result.note)) }
                    is PostResult.Failed -> fail(ReportError.Post(result.error))
                    // Settings changed under the draft: show the current draft with the reason.
                    is PostResult.Blocked ->
                        mutableState.update { it.copy(phase = ReportPhase.Review, draft = result.draft) }
                }
            }
    }

    private fun toReview() {
        confirmTimer?.cancel()
        if (mutableState.value.phase != ReportPhase.Confirming) workJob?.cancel()
        mutableState.update { if (it.draft != null) it.copy(phase = ReportPhase.Review) else it }
    }

    /** After a result: back to the draft if one is still waiting (a failed post), else a fresh viewfinder. */
    private fun carryOn() {
        val current = mutableState.value
        val keepDraft = current.draft != null && current.phase is ReportPhase.Failed
        mutableState.value =
            if (keepDraft) current.copy(phase = ReportPhase.Review, hearing = "") else CameraReportUiState()
    }

    /** An unexpected driver or adapter error shows as a failure instead of crashing the launcher. */
    private val crashGuard =
        CoroutineExceptionHandler { _, _ -> fail(ReportError.Camera(CameraFailure.CAPTURE_FAILED)) }

    private fun fail(error: ReportError) {
        mutableState.update { it.copy(phase = ReportPhase.Failed(error), hearing = "") }
    }

    private fun cancelWork(keepPost: Boolean = false) {
        pendingPhoto?.cancel()
        pendingPhoto = null
        pendingLocation?.cancel()
        pendingLocation = null
        release?.complete(Unit)
        release = null
        confirmTimer?.cancel()
        confirmTimer = null
        if (!keepPost) {
            workJob?.cancel()
            workJob = null
        }
    }

    override fun onCleared() {
        camera.release()
    }

    private companion object {
        const val SCROLL_BUFFER = 8
        val LOCATION_BLOCKERS = setOf(ReportBlocker.NO_FIX, ReportBlocker.ROUGH_FIX)
    }
}
