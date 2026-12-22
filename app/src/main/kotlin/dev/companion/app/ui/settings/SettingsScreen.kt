package dev.companion.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.companion.app.ui.settings.SettingsViewModel.ClearState
import dev.companion.domain.display.TextSizeState
import dev.companion.domain.mode.DialPosition
import dev.companion.domain.model.HistorySettings

/**
 * Minimal on-device settings: pick a mode by touch (the wheel does the same on
 * the walkie-talkie screen), set the launcher's text size, clear conversation
 * history, manage the optional API key and reach the tools setup. Everything else is configuration (docs/configuration.md).
 */
@Composable
fun SettingsScreen(
    hasApiKey: Boolean,
    onBack: () -> Unit,
    onOpenDebug: () -> Unit,
    onOpenReminders: () -> Unit,
    onOpenGuard: () -> Unit,
    onOpenTrackers: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenCameraReport: () -> Unit,
    onOpenRoomCheck: () -> Unit,
    onOpenPanic: () -> Unit,
    onOpenApiKey: () -> Unit,
    viewModel: SettingsViewModel = viewModel(),
) {
    val dial by viewModel.dial.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val clearing by viewModel.clearing.collectAsStateWithLifecycle()
    val text by viewModel.text.collectAsStateWithLifecycle()
    val hasToolServers by viewModel.hasToolServers.collectAsStateWithLifecycle()
    var confirming by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(viewModel) { onDispose { viewModel.dismissClearResult() } }

    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Back") }
            Text("Settings", style = MaterialTheme.typography.titleSmall)
        }

        // Modes, tools and camera reports only do something with a key (ADR-0030).
        if (hasApiKey) {
            Section("Mode") {
                dial?.let { ModeList(it, onSelect = viewModel::selectMode) } ?: Text("Loading…")
            }
        }

        Section("Claude API key") {
            Text(
                if (hasApiKey) {
                    "Saved on this device."
                } else {
                    "Not set. Add one for Talk, Look and other features that ask Claude. Duet works without it."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onOpenApiKey) { Text(if (hasApiKey) "Replace or remove key" else "Add a key") }
        }

        Section("Text size") {
            text?.let {
                TextSizeControls(
                    state = it,
                    onSmaller = viewModel::smallerText,
                    onLarger = viewModel::largerText,
                    onDefault = viewModel::defaultText,
                )
            } ?: Text("Loading…")
        }

        Section("History") {
            history?.let { Text(it.describe(), style = MaterialTheme.typography.bodySmall) }
            OutlinedButton(onClick = { confirming = true }, enabled = clearing != ClearState.CLEARING) {
                Text("Clear history")
            }
            clearing.message()?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }

        Section("Location reminders") {
            TextButton(onClick = onOpenReminders) { Text("Places and reminders") }
        }

        Section("Privacy guard") {
            Text(
                "Hides faces and plates in photos, and keeps the camera off in places you mark.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onOpenPrivacy) { Text("Privacy guard") }
        }

        Section("Security guard") {
            Text(
                "One switch for the battery-heavy privacy and security features, with auto off at home.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onOpenGuard) { Text("Security guard") }
            TextButton(onClick = onOpenTrackers) { Text("Unknown trackers") }
        }

        Section("Room check") {
            Text(
                "Look for hidden cameras and fake Wi-Fi in a hotel room or rental.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onOpenRoomCheck) { Text("Check this room") }
        }

        Section("Panic button") {
            Text(
                "Alert your own contacts over data with your location. Does not call 911.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onOpenPanic) { Text("Set up panic button") }
        }

        if (hasApiKey || hasToolServers) {
            Section("Your tools") {
                Text(
                    if (hasApiKey) {
                        "Let Claude use your own MCP servers, such as home automation."
                    } else {
                        "Not used without an API key. Your saved servers can still be removed."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = onOpenTools) { Text("Set up tools") }
            }
        }

        if (hasApiKey) {
            Section("Report a camera") {
                Text(
                    "Photograph a surveillance camera or plate reader and add it to OpenStreetMap as a public note.",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = onOpenCameraReport) { Text("Report a camera") }
            }
        }

        Section("Developer") {
            TextButton(onClick = onOpenDebug) { Text("Debug screen") }
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Clear history?") },
            text = { Text("Deletes every saved conversation on this device. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    viewModel.clearHistory()
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ModeList(dial: DialPosition, onSelect: (String) -> Unit) {
    Column {
        dial.modes.forEach { mode ->
            val selected = mode.id == dial.mode.id
            Row(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(mode.id) }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected, onClick = null)
                Column(Modifier.padding(start = 4.dp)) {
                    Text(mode.name, style = MaterialTheme.typography.bodyMedium)
                    Text(mode.model, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun TextSizeControls(
    state: TextSizeState,
    onSmaller: () -> Unit,
    onLarger: () -> Unit,
    onDefault: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onSmaller,
                enabled = state.canShrink,
                modifier = Modifier.semantics { contentDescription = "Smaller text" },
            ) { Text("A−") }
            Text("${state.percent}%", style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(
                onClick = onLarger,
                enabled = state.canGrow,
                modifier = Modifier.semantics { contentDescription = "Larger text" },
            ) { Text("A+") }
        }
        Text(
            "Only Companion's text. Android's font size doesn't change it.",
            style = MaterialTheme.typography.bodySmall,
        )
        if (!state.isDefault) TextButton(onClick = onDefault) { Text("Use default size") }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

private fun HistorySettings.describe(): String = if (persist) {
    "Saved encrypted on this device for $retentionDays days."
} else {
    "Kept in memory only; nothing is saved."
}

private fun ClearState.message(): String? = when (this) {
    ClearState.IDLE -> null
    ClearState.CLEARING -> "Clearing…"
    ClearState.CLEARED -> "History cleared."
    ClearState.FAILED -> "Couldn't clear history. Try again."
}
