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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
 * Token and repositories for the dev pager (F8). The token is a credential,
 * so it is entered here (or with `adb shell input text`) and stored
 * encrypted, never in config files (docs/dev-pager.md).
 */
@Composable
fun DevPagerSetupScreen(onBack: () -> Unit, viewModel: DevPagerSetupViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Plain remember: the token must not be copied into the saved-state bundle.
    var token by remember { mutableStateOf("") }
    var repos by remember { mutableStateOf<String?>(null) }
    val reposText = repos ?: state.repos.joinToString("\n")
    LaunchedEffect(viewModel) { viewModel.refresh() }
    LaunchedEffect(state.message, state.error) {
        // Forget the typed token once it is stored.
        if (state.message != null && !state.error) token = ""
    }

    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row {
            Text("Dev pager", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Back") }
        }
        Text(
            if (state.hasToken) "A token is saved on this device." else "No token saved.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Create a fine-grained token limited to the repositories below, with read-only " +
                "Pull requests, Checks and Actions (Commit statuses is optional).",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(if (state.hasToken) "New token (blank keeps the saved one)" else "Token") },
            visualTransformation = PasswordVisualTransformation(),
            // Password type, so keyboards do not learn the token.
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        )
        OutlinedTextField(
            value = reposText,
            onValueChange = { repos = it },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            label = { Text("Repositories, one owner/name per line") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
        )
        state.message?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        }
        Button(
            onClick = { viewModel.save(reposText, token) },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Save")
        }
        if (state.hasToken) {
            TextButton(onClick = viewModel::clearToken, enabled = !state.busy) { Text("Remove token from this device") }
        }
    }
}
