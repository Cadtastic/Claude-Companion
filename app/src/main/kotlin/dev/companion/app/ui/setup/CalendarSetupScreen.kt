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
import androidx.compose.material3.FilterChip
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
import dev.companion.domain.model.CalendarSourceType

/**
 * Calendar account for the dock (F6). Private calendar URLs and app passwords
 * are credentials, so they are entered here (or with `adb shell input text`)
 * and stored encrypted, never in config files (docs/dock.md).
 */
@Composable
fun CalendarSetupScreen(onBack: () -> Unit, viewModel: CalendarSetupViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Plain remember: credentials must not be copied into the saved-state bundle.
    var source by remember { mutableStateOf<CalendarSourceType?>(null) }
    var url by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val chosen = source ?: state.source
    LaunchedEffect(state.message, state.error) {
        // Forget typed secrets once they are stored.
        if (state.message != null && !state.error) {
            url = ""
            password = ""
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row {
            Text("Dock calendar", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Back") }
        }
        Text(
            if (state.hasAccount) "An account is saved on this device." else "No account saved.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CalendarSourceType.entries.forEach { type ->
                FilterChip(
                    selected = chosen == type,
                    onClick = { source = type },
                    label = { Text(type.label()) },
                )
            }
        }
        if (chosen != CalendarSourceType.NONE) {
            Text(
                if (chosen == CalendarSourceType.ICS) {
                    "Paste the calendar's private iCal (.ics or webcal://) link."
                } else {
                    "URL of the calendar collection itself, with an app password if your server offers one."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Calendar URL") },
                visualTransformation = PasswordVisualTransformation(),
                // Password type: private links carry tokens, so keyboards must not learn them.
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            )
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Username (optional)") },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Password (optional)") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            )
        }
        state.message?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        }
        Button(
            onClick = { viewModel.save(chosen, url, username, password) },
            enabled = !state.busy && (chosen == CalendarSourceType.NONE || url.isNotBlank()),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Save")
        }
        if (state.hasAccount) {
            TextButton(onClick = viewModel::clear, enabled = !state.busy) { Text("Remove calendar from this device") }
        }
    }
}

private fun CalendarSourceType.label(): String = when (this) {
    CalendarSourceType.NONE -> "None"
    CalendarSourceType.ICS -> "iCal link"
    CalendarSourceType.CALDAV -> "CalDAV"
}
