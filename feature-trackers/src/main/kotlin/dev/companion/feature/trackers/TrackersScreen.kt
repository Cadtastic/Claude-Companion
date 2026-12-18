package dev.companion.feature.trackers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.companion.domain.model.ScannerStatus

/**
 * Unknown trackers (F14), laid out for the R1's 2.88" screen: a status line,
 * then each tag that seems to be following you with "Play sound" and
 * "Ignore", then what to do. Touch only; the list is short.
 *
 * [onRequestPermissions] asks for nearby devices and precise location; the
 * app module owns the permission flow.
 */
@Composable
fun TrackersScreen(
    viewModel: TrackersViewModel,
    nowMillis: () -> Long,
    onRequestPermissions: () -> Unit,
    onBack: () -> Unit,
) {
    val suspects by viewModel.suspects.collectAsStateWithLifecycle()
    val scanner by viewModel.scannerStatus.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                TrackersMessages.status(scanner, suspects.size),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onBack) { Text("Back") }
        }
        notice?.let { Text(TrackersMessages.notice(it), style = MaterialTheme.typography.bodySmall) }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (scanner == ScannerStatus.NO_PERMISSION) {
                item(key = "permission") {
                    Button(onClick = onRequestPermissions) { Text("Allow nearby devices") }
                }
            }
            items(suspects, key = { it.id }) { suspect ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(TrackersMessages.title(suspect), style = MaterialTheme.typography.titleSmall)
                    Text(TrackersMessages.details(suspect, nowMillis()), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = { viewModel.playSound(suspect) }, enabled = suspect.canPlaySound && !busy) {
                            Text(if (busy) "Connecting…" else "Play sound")
                        }
                        OutlinedButton(onClick = { viewModel.ignore(suspect) }) { Text("Ignore") }
                    }
                    HorizontalDivider()
                }
            }
            if (suspects.isNotEmpty()) {
                item(key = "advice") { Text(TrackersMessages.ADVICE, style = MaterialTheme.typography.bodySmall) }
            }
            item(key = "clear") {
                TextButton(onClick = viewModel::clearIgnored) { Text("Forget ignored tags") }
            }
        }
    }
}
