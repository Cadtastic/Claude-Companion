package dev.companion.feature.camerareport

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.companion.domain.camerareport.ReportBlocker
import dev.companion.domain.camerareport.ReportDraft

/**
 * Report a camera (F15), laid out for the R1's 2.88" screen: the viewfinder,
 * and over it the draft note exactly as it would be posted. Every step works
 * from the hardware buttons; the touch targets are a convenience.
 *
 * @param viewfinder live camera preview, supplied by the app so this module
 *   stays free of camera libraries.
 */
@Composable
fun CameraReportScreen(
    viewModel: CameraReportViewModel,
    viewfinder: @Composable (Modifier) -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scroll = rememberScrollState()
    val stepPx = with(LocalDensity.current) { SCROLL_STEP.toPx() }

    LifecycleStartEffect(viewModel) {
        viewModel.start()
        onStopOrDispose { viewModel.stop() }
    }
    LaunchedEffect(viewModel) {
        viewModel.scrollRequests.collect { step -> scroll.animateScrollBy(step * stepPx) }
    }
    LaunchedEffect(state.draft) { scroll.scrollTo(0) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        viewfinder(Modifier.fillMaxSize())

        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("‹ Back", color = Color.White) }
                Text(
                    statusText(state),
                    modifier = Modifier.weight(1f),
                    color = Color.White,
                    textAlign = TextAlign.End,
                    style = MaterialTheme.typography.labelMedium,
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                Panel(state, viewModel, Modifier.verticalScroll(scroll))
            }

            if (state.phase == ReportPhase.Aiming || state.phase == ReportPhase.Capturing) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Photograph the camera from where you stand",
                        Modifier.weight(1f),
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    HoldButton(
                        description = "Hold to photograph, release to check",
                        onDown = viewModel::shutterDown,
                        onUp = viewModel::shutterUp,
                    )
                }
            }
        }
    }
}

@Composable
private fun Panel(state: CameraReportUiState, viewModel: CameraReportViewModel, scrollModifier: Modifier) {
    val phase = state.phase
    val draft = state.draft
    if (phase == ReportPhase.Aiming || phase == ReportPhase.Capturing || phase == ReportPhase.Checking) return
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = PANEL_MAX_HEIGHT)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.85f))
            .then(scrollModifier)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when (phase) {
            is ReportPhase.Posted -> {
                Text("Posted to OpenStreetMap.", color = Color.White, style = MaterialTheme.typography.titleSmall)
                Text(
                    phase.note.url ?: "OpenStreetMap took the note but didn't say its number.",
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "Thank you. Mappers will review it.",
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = viewModel::retake) { Text("Done") }
            }
            is ReportPhase.Failed -> {
                Text(phase.error.message(), color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = viewModel::back) { Text(if (draft != null) "Back to the note" else "OK") }
            }
            ReportPhase.Confirming -> {
                draft?.let { Confirm(it) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = viewModel::confirm) { Text("Post") }
                    TextButton(onClick = viewModel::back) { Text("Back", color = Color.White) }
                }
            }
            ReportPhase.Posting -> Text("Posting…", color = Color.White)
            ReportPhase.Locating -> Text("Finding your location… wheel goes back", color = Color.White)
            ReportPhase.Preparing -> Text("Checking the map for notes nearby… wheel goes back", color = Color.White)
            ReportPhase.Listening ->
                Text(
                    state.hearing.ifBlank { "Listening… say what you see" },
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                )
            else -> draft?.let { Review(it, viewModel) }
        }
    }
}

@Composable
private fun Review(draft: ReportDraft, viewModel: CameraReportViewModel) {
    val a = draft.assessment
    Text(
        "${a.kind.label()} · ${a.confidence.name.lowercase()} confidence",
        color = Color.White,
        style = MaterialTheme.typography.titleSmall,
    )
    draft.blockers.forEach { Text(it.message(), color = MaterialTheme.colorScheme.error) }
    Text("This note would be posted publicly:", color = Color.White, style = MaterialTheme.typography.labelSmall)
    Text(draft.text, color = Color.White, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        HoldButton(
            description = "Hold and say what you see",
            onDown = viewModel::shutterDown,
            onUp = viewModel::shutterUp,
        )
        val retryLocation = draft.blockers.any { it == ReportBlocker.NO_FIX || it == ReportBlocker.ROUGH_FIX }
        if (draft.canPost) {
            OutlinedButton(onClick = viewModel::next) { Text("Post…") }
        } else if (retryLocation) {
            OutlinedButton(onClick = viewModel::next) { Text("Retry location") }
        }
        TextButton(onClick = viewModel::retake) { Text("Retake", color = Color.White) }
    }
}

@Composable
private fun Confirm(draft: ReportDraft) {
    Text(
        "Post this note on OpenStreetMap where you stand?",
        color = Color.White,
        style = MaterialTheme.typography.titleSmall,
    )
    Text(
        "Anyone can read it, and it shows someone was here now. It's posted without an account; " +
            "OpenStreetMap sees this device's internet address. The photo is not uploaded.",
        color = Color.White,
        style = MaterialTheme.typography.bodySmall,
    )
    NearbyWarning(draft)
    Text("PTT posts · wheel goes back", color = Color.White, style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun NearbyWarning(draft: ReportDraft) {
    val same = draft.nearbyCameraNotes.size
    val text =
        when {
            same == 1 -> "A camera note is already open nearby. Is it this camera?"
            same > 1 -> "$same camera notes are already open nearby. Is one of them this camera?"
            draft.nearby == null && draft.location.fix != null -> "Couldn't check for notes nearby."
            else -> return
        }
    Text(text, color = Color(0xFFFFD54F), style = MaterialTheme.typography.bodySmall)
}

/** Press and hold: the same as holding PTT. */
@Composable
private fun HoldButton(description: String, onDown: () -> Unit, onUp: () -> Unit) {
    Box(
        Modifier
            .size(HOLD_SIZE)
            .clip(CircleShape)
            .background(Color.White)
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        onDown()
                        tryAwaitRelease()
                        onUp()
                    },
                )
            },
    )
}

private fun statusText(state: CameraReportUiState): String = when (state.phase) {
    ReportPhase.Aiming -> "Report a camera · hold PTT"
    ReportPhase.Capturing -> "Taking photo and location…"
    ReportPhase.Checking -> "Checking… press wheel to cancel"
    ReportPhase.Review -> {
        val blockers = state.draft?.blockers.orEmpty()
        when {
            blockers.isEmpty() -> "Wheel scrolls · press to post"
            ReportBlocker.NO_FIX in blockers || ReportBlocker.ROUGH_FIX in blockers -> "Press wheel to retry location"
            else -> "Hold PTT to add your words"
        }
    }
    ReportPhase.Listening -> "Listening…"
    ReportPhase.Confirming -> "PTT posts · wheel goes back"
    ReportPhase.Posting -> "Posting…"
    ReportPhase.Locating -> "Finding location…"
    ReportPhase.Preparing -> "Checking the map…"
    is ReportPhase.Posted -> "Posted · press to finish"
    is ReportPhase.Failed -> "Press to continue"
}

private val SCROLL_STEP = 48.dp
private val PANEL_MAX_HEIGHT = 300.dp
private val HOLD_SIZE = 48.dp
