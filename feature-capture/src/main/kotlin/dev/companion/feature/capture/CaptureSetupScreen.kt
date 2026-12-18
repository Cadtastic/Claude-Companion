package dev.companion.feature.capture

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.companion.domain.model.SinkType

/**
 * Where captures go: webhook URL and token, and the email address. Stored
 * encrypted on this device only. Typing on the R1 is fiddly; values can be
 * sent from a computer with `adb shell input text` (docs/configuration.md#voice-capture).
 */
@Composable
fun CaptureSetupScreen(viewModel: CaptureSetupViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Capture setup", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Back") }
        }
        if (state.loaded) SetupForm(state, viewModel)
    }
}

@Composable
private fun SetupForm(state: CaptureSetupState, viewModel: CaptureSetupViewModel) {
    Text(
        "Sending to: " + state.enabledSinks.joinToString { it.label() } + " (config/capture.json)",
        style = MaterialTheme.typography.bodySmall,
    )

    OutlinedTextField(
        value = state.webhookUrl,
        onValueChange = viewModel::onWebhookUrl,
        label = { Text("Webhook URL (https)") },
        singleLine = true,
        isError = state.problem == SetupProblem.WEBHOOK_URL,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = state.token,
        onValueChange = viewModel::onToken,
        label = { Text(if (state.tokenSaved) "Token saved; type to replace" else "Webhook token (optional)") },
        singleLine = true,
        isError = state.problem == SetupProblem.TOKEN,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
    if (state.tokenSaved) TextButton(onClick = viewModel::forgetToken) { Text("Forget token") }
    OutlinedTextField(
        value = state.emailTo,
        onValueChange = viewModel::onEmail,
        label = { Text("Email to (optional)") },
        singleLine = true,
        isError = state.problem == SetupProblem.EMAIL,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        modifier = Modifier.fillMaxWidth(),
    )

    state.problem?.let { Text(it.message(), color = MaterialTheme.colorScheme.error) }
    if (state.saved) Text("Saved on this device.", color = MaterialTheme.colorScheme.primary)
    OutlinedButton(onClick = viewModel::save) { Text("Save") }
}

private fun SinkType.label(): String = when (this) {
    SinkType.LOCAL -> "this device"
    SinkType.WEBHOOK -> "webhook"
    SinkType.EMAIL -> "email"
}

private fun SetupProblem.message(): String = when (this) {
    SetupProblem.WEBHOOK_URL -> "The webhook URL must start with https:// and have no spaces or user:password."
    SetupProblem.TOKEN -> "The token must be one line."
    SetupProblem.EMAIL -> "Enter one email address."
    SetupProblem.STORAGE -> "Couldn't save on this device. Try again."
}
