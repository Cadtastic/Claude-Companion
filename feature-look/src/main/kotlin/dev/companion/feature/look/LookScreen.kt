package dev.companion.feature.look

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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * The Look card (F2), laid out for the R1's 2.88" screen: a full-screen
 * viewfinder, the selected question along the bottom, and the answer over the
 * lower part of the picture. Every action works from the hardware buttons;
 * the touch targets are a convenience.
 *
 * @param viewfinder live camera preview, supplied by the app so this module
 *   stays free of camera libraries.
 */
@Composable
fun LookScreen(viewModel: LookViewModel, viewfinder: @Composable (Modifier) -> Unit, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val answerScroll = rememberScrollState()
    val scrollStepPx = with(LocalDensity.current) { SCROLL_STEP.toPx() }

    // Camera, motor and buttons are live only while this screen is visible.
    LifecycleStartEffect(viewModel) {
        viewModel.start()
        onStopOrDispose { viewModel.stop() }
    }
    LaunchedEffect(viewModel) {
        viewModel.scrollRequests.collect { step -> answerScroll.animateScrollBy(step * scrollStepPx) }
    }
    LaunchedEffect(state.phase) {
        if (state.phase == LookPhase.Capturing) answerScroll.scrollTo(0)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        viewfinder(Modifier.fillMaxSize())

        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("‹ Back", color = Color.White) }
                Text(
                    // The answering mode is shown on every screen (F3).
                    listOf(state.modeName, statusText(state.phase)).filter { it.isNotBlank() }.joinToString(" · "),
                    modifier = Modifier.weight(1f),
                    color = Color.White,
                    textAlign = TextAlign.End,
                    style = MaterialTheme.typography.labelMedium,
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                val failed = state.phase as? LookPhase.Failed
                val queued = state.phase == LookPhase.Queued
                if (state.answer.isNotEmpty() || failed != null || queued) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = ANSWER_MAX_HEIGHT)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.75f))
                            .verticalScroll(answerScroll)
                            .padding(8.dp),
                    ) {
                        if (state.answer.isNotEmpty()) {
                            Text(state.answer, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                        }
                        failed?.let {
                            Text(it.error.message(), color = MaterialTheme.colorScheme.error)
                        }
                        if (queued) {
                            Text(QUEUED_MESSAGE, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PromptChip(state, Modifier.weight(1f), onNext = {
                    viewModel.selectPrompt((state.selectedIndex + 1) % state.prompts.size.coerceAtLeast(1))
                })
                Shutter(onDown = viewModel::shutterDown, onUp = viewModel::shutterUp)
            }
        }
    }
}

@Composable
private fun PromptChip(state: LookUiState, modifier: Modifier, onNext: () -> Unit) {
    val label = state.selectedPrompt?.label.orEmpty()
    val position = if (state.prompts.size > 1) " (${state.selectedIndex + 1}/${state.prompts.size})" else ""
    TextButton(
        onClick = onNext,
        enabled = state.phase == LookPhase.Aiming,
        modifier =
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.6f)),
    ) {
        Text("$label$position", color = Color.White, style = MaterialTheme.typography.titleSmall)
    }
}

/** Hold to capture, release to ask: the same as holding PTT. */
@Composable
private fun Shutter(onDown: () -> Unit, onUp: () -> Unit) {
    Box(
        Modifier
            .size(SHUTTER_SIZE)
            .clip(CircleShape)
            .background(Color.White)
            .semantics { contentDescription = "Hold to look, release to ask" }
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

private fun statusText(phase: LookPhase): String = when (phase) {
    LookPhase.Aiming -> "Hold PTT to ask · wheel picks"
    LookPhase.Capturing -> "Looking…"
    LookPhase.Thinking -> "Thinking…"
    LookPhase.Answered -> "Wheel scrolls · press to aim"
    is LookPhase.Failed -> "Press PTT to retry"
    LookPhase.Queued -> "Saved · press to aim"
}

/** F7: the answer to a queued photo shows on the walkie-talkie screen once it arrives. */
private const val QUEUED_MESSAGE =
    "No connection. Saved; I'll ask when you're back online and show the answer on the talk screen."

private val SCROLL_STEP = 48.dp
private val ANSWER_MAX_HEIGHT = 260.dp
private val SHUTTER_SIZE = 56.dp
