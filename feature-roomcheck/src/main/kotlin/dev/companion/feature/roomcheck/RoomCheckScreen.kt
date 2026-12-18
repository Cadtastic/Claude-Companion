package dev.companion.feature.roomcheck

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.companion.domain.model.Finding
import dev.companion.domain.model.FindingConfidence

/**
 * Hotel room check (F18), laid out for the R1's 2.88" screen: a status line,
 * findings strongest first, then Claude's explanation. PTT starts a check;
 * the wheel scrolls; touch is a convenience.
 *
 * [onRequestLocation] asks for location, which Android requires for Wi-Fi
 * scans; the app module owns the permission flow.
 */
@Composable
fun RoomCheckScreen(
    viewModel: RoomCheckViewModel,
    nearSignalDbm: Int,
    needsLocation: Boolean,
    onRequestLocation: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val scrollStepPx = with(LocalDensity.current) { SCROLL_STEP.toPx() }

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
                state.status(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onBack) { Text("Back") }
        }
        if (state == RoomCheckState.Scanning) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (needsLocation) {
                item(key = "location") {
                    Column {
                        Text(
                            "Android only shows nearby Wi-Fi to apps allowed to use location.",
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = onRequestLocation) { Text("Allow location") }
                    }
                }
            }
            when (val current = state) {
                RoomCheckState.Idle ->
                    item(key = "intro") {
                        Text(
                            "Checks nearby Wi-Fi and devices on this network for likely cameras and fake " +
                                "networks. It only listens: nothing is probed or connected to. It can't see " +
                                "cameras that are wired, offline or on another network.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                RoomCheckState.Scanning -> Unit
                is RoomCheckState.Done -> {
                    val report = current.report
                    val problems = listOfNotNull(report.wifi.status.problem(), report.lan.status.problem())
                    problems.forEachIndexed { index, problem ->
                        item(key = "problem-$index") {
                            Text(
                                problem,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    if (report.findings.isEmpty()) {
                        item(key = "none") {
                            Text("Nothing camera-like found.", style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    itemsIndexed(report.findings, key = { index, _ -> "finding-$index" }) { _, finding ->
                        FindingCard(finding, nearSignalDbm)
                    }
                    item(key = "explanation") { ExplanationText(current.explanation) }
                }
            }
        }

        Button(
            onClick = viewModel::check,
            enabled = state != RoomCheckState.Scanning,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (state is RoomCheckState.Done) "Check again" else "Check this room")
        }
    }
}

@Composable
private fun FindingCard(finding: Finding, nearSignalDbm: Int) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        HorizontalDivider()
        Text(
            finding.confidence.label(),
            style = MaterialTheme.typography.labelSmall,
            color = if (finding.confidence == FindingConfidence.HIGH) colors.error else colors.secondary,
        )
        Text(finding.title(), style = MaterialTheme.typography.bodyLarge)
        finding.signalDbm?.let { Text(signalLabel(it, nearSignalDbm), style = MaterialTheme.typography.bodySmall) }
        finding.reasons.forEach { reason ->
            Text("• " + reason.message(), style = MaterialTheme.typography.bodySmall, color = colors.secondary)
        }
    }
}

@Composable
private fun ExplanationText(explanation: Explanation) {
    val colors = MaterialTheme.colorScheme
    Column {
        HorizontalDivider()
        when (explanation) {
            Explanation.Off -> Unit
            is Explanation.Streaming ->
                Text(explanation.text.ifEmpty { "Asking Claude…" }, style = MaterialTheme.typography.bodyMedium)
            is Explanation.Ready -> Text(explanation.text, style = MaterialTheme.typography.bodyMedium)
            is Explanation.Failed -> Text(explanation.reason.message(), color = colors.error)
        }
    }
}

private fun RoomCheckState.status(): String = when (this) {
    RoomCheckState.Idle -> "Room check · press PTT"
    RoomCheckState.Scanning -> "Listening to Wi-Fi and the network…"
    is RoomCheckState.Done ->
        "Saw ${report.networksSeen} Wi-Fi, ${report.devicesSeen} devices · " +
            when (val count = report.findings.size) {
                0 -> "no findings"
                1 -> "1 finding"
                else -> "$count findings"
            }
}

private val SCROLL_STEP = 48.dp
