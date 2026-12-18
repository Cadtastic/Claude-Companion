package dev.companion.app.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * First-run setup: the Anthropic API key is typed (or pasted with
 * `adb shell input text`) on the device and stored encrypted by the Keystore.
 * It is never written to source, build files or logs (docs/configuration.md#secrets).
 */
@Composable
fun ApiKeyScreen(onSaved: () -> Unit, viewModel: ApiKeyViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Plain remember: the key must not be copied into the saved-state bundle.
    var key by remember { mutableStateOf("") }

    LaunchedEffect(state) {
        if (state is ApiKeyViewModel.State.Saved) onSaved()
    }

    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Claude API key", style = MaterialTheme.typography.titleMedium)
        Text(
            "Create a key in the Anthropic Console, ideally in its own workspace with a spend limit.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("API key") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        )
        (state as? ApiKeyViewModel.State.Error)?.let {
            Text(it.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Button(
            onClick = { viewModel.save(key) },
            enabled = key.isNotBlank() && state !is ApiKeyViewModel.State.Saving,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Save")
        }
    }
}
