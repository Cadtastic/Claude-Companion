package dev.companion.feature.capture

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.companion.domain.model.Capture
import dev.companion.domain.model.CaptureItem
import dev.companion.domain.model.CaptureKind
import dev.companion.domain.model.CapturePhase

/**
 * Voice capture (F9), laid out for the R1's 2.88" screen: status, the live
 * transcript or the last result, then earlier captures. Everything works
 * from PTT and the wheel; touch is a convenience.
 */
@Composable
fun CaptureScreen(viewModel: CaptureViewModel, onOpenSetup: () -> Unit, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val scrollStepPx = with(LocalDensity.current) { SCROLL_STEP.toPx() }
    var confirmClear by remember { mutableStateOf(false) }

    DisposableEffect(viewModel) {
        viewModel.setVisible(true)
        onDispose { viewModel.setVisible(false) }
    }
    LaunchedEffect(viewModel) { viewModel.scrollRequests.collect { list.animateScrollBy(it * scrollStepPx) } }

    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                state.phase.status(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onOpenSetup) { Text("Setup") }
            TextButton(onClick = onBack) { Text("Back") }
        }

        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val current = state.capture
            if (state.phase != CapturePhase.DONE && state.transcript.isNotEmpty()) {
                item(key = "transcript") {
                    Text(
                        state.transcript,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
            if (current != null) {
                item(key = "result") { CaptureCard(current) }
                items(state.reports, key = { "report-${it.sink}" }) {
                    Text(it.message(), style = MaterialTheme.typography.labelSmall)
                }
            }
            state.error?.let { error ->
                item(key = "error") { Text(error.message(), color = MaterialTheme.colorScheme.error) }
            }
            if (state.phase == CapturePhase.DONE) {
                item(key = "dismiss") { TextButton(onClick = viewModel::dismiss) { Text("Clear") } }
            }

            if (recent.isNotEmpty()) {
                item(key = "recent-header") {
                    Column {
                        HorizontalDivider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "On this device",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                            )
                            if (confirmClear) {
                                TextButton(onClick = {
                                    confirmClear = false
                                    viewModel.clearAll()
                                }) { Text("Delete all") }
                                TextButton(onClick = { confirmClear = false }) { Text("Keep") }
                            } else {
                                TextButton(onClick = { confirmClear = true }) { Text("Clear all") }
                            }
                        }
                    }
                }
                items(recent, key = { "saved-${it.id}" }) { saved ->
                    Column {
                        CaptureCard(saved)
                        TextButton(onClick = { viewModel.delete(saved.id) }) { Text("Delete") }
                    }
                }
            }
        }

        HoldToCapture(onDown = viewModel::pressPtt, onUp = viewModel::releasePtt)
    }
}

@Composable
private fun CaptureCard(capture: Capture) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        capture.items.forEach { ItemRow(it) }
    }
}

@Composable
private fun ItemRow(item: CaptureItem) {
    val marker = if (item.kind == CaptureKind.TASK) "☐" else "•"
    Column {
        Text("$marker ${item.title}" + (item.due?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodyLarge)
        if (item.details.isNotBlank() && item.details != item.title) {
            Text(
                item.details,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = DETAIL_LINES,
            )
        }
    }
}

/** Hold-to-talk pad for touch or an emulator: DOWN on touch, UP on release, like the physical PTT button. */
@Composable
private fun HoldToCapture(onDown: () -> Unit, onUp: () -> Unit) {
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            // Grows with the text size setting, so a large size never clips the label.
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.primary)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        onDown()
                        tryAwaitRelease()
                        onUp()
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text("Hold to capture", color = MaterialTheme.colorScheme.onPrimary)
    }
}

private val SCROLL_STEP = 48.dp
private const val DETAIL_LINES = 3
