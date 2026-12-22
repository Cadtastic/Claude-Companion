package dev.companion.app.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * The optional Anthropic API key (ADR-0030): asked once on the first run,
 * where it can be skipped, and later added, replaced or removed from settings.
 * It is typed (or pasted with `adb shell input text`) on the device, stored
 * encrypted by the Keystore, and never written to source, build files or logs
 * (docs/configuration.md#secrets).
 *
 * [onBack] is null on the first run, when there is nowhere to go back to.
 */
@Composable
fun ApiKeyScreen(
    hasApiKey: Boolean,
    onDone: () -> Unit,
    onBack: (() -> Unit)?,
    viewModel: ApiKeyViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Plain remember: the key must not be copied into the saved-state bundle.
    var key by remember { mutableStateOf("") }
    var confirmingRemoval by remember { mutableStateOf(false) }
    val done by rememberUpdatedState(onDone)
    val idle = state !is ApiKeyViewModel.State.Saving

    LaunchedEffect(viewModel) { viewModel.done.collect { done() } }
    DisposableEffect(viewModel) { onDispose { viewModel.dismissError() } }

    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(12.dp)
            // Large text sizes must not push the buttons off the small screen.
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            onBack?.let { TextButton(onClick = it) { Text("‹ Back") } }
            Text("Claude API key (optional)", style = MaterialTheme.typography.titleMedium)
        }
        Text(
            "Talk, Look and other features that ask Claude need a key, and API use is billed separately. " +
                "Duet works without one.",
            style = MaterialTheme.typography.bodySmall,
        )
        if (onBack == null) {
            TextButton(onClick = viewModel::useWithoutKey, enabled = idle, modifier = Modifier.fillMaxWidth()) {
                Text("Continue without a key")
            }
        }
        OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(if (hasApiKey) "New API key" else "API key") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        )
        (state as? ApiKeyViewModel.State.Error)?.let {
            Text(it.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Button(
            onClick = { viewModel.save(key) },
            enabled = key.isNotBlank() && idle,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (hasApiKey) "Replace key" else "Save")
        }
        Text(
            "Create a key in the Anthropic Console, ideally in its own workspace with a spend limit.",
            style = MaterialTheme.typography.bodySmall,
        )
        if (hasApiKey) {
            TextButton(
                onClick = { confirmingRemoval = true },
                enabled = idle,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Remove key") }
        }
    }

    if (confirmingRemoval) {
        AlertDialog(
            onDismissRequest = { confirmingRemoval = false },
            title = { Text("Remove the key?") },
            text = { Text("Talk, Look and other Claude features are hidden until you add a key again.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmingRemoval = false
                    viewModel.useWithoutKey()
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmingRemoval = false }) { Text("Cancel") } },
        )
    }
}
