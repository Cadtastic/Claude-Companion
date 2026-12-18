package dev.companion.feature.panic

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.companion.domain.model.ContactKind
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.PanicSetup

/**
 * Panic button setup (F17): contacts, the message, safe and duress PINs,
 * wipe on duress, a test message, and "I'm safe" for an alert that runs
 * without its own screen (discreet mode or after the duress PIN).
 *
 * [onRequestLocation] asks for location access; the app module owns the
 * permission flow so this module stays free of Activity APIs.
 */
@Composable
fun PanicSetupScreen(viewModel: PanicViewModel, onRequestLocation: () -> Unit, onBack: () -> Unit) {
    val setup by viewModel.setup.collectAsStateWithLifecycle()
    // Only a visible alert locks the page; a hidden duress alert must look like none.
    val running by viewModel.visible.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val tests by viewModel.testResults.collectAsStateWithLifecycle()
    val location by viewModel.locationStatus.collectAsStateWithLifecycle()
    val settings = viewModel.settings

    DisposableEffect(viewModel) {
        viewModel.refreshLocationStatus()
        onDispose { viewModel.dismissMessage() }
    }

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
            Text("Panic button", style = MaterialTheme.typography.titleSmall)
        }

        Text(
            DATA_ONLY_NOTICE,
            color = Color.White,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth().background(AlertRed).padding(6.dp),
        )

        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }

        // With a safe PIN this is always shown, so a hidden duress alert can be ended without the page
        // ever showing that one runs.
        if (running || setup.safePin != null) {
            Section("End an alert") {
                EndAlert(hasSafePin = setup.safePin != null, busy = busy, onEnd = viewModel::end, onDark = false)
            }
        }

        Section("How to trigger") {
            val how =
                if (settings.enabled) {
                    "Press the push-to-talk button ${settings.triggerPresses} times within " +
                        "${settings.triggerWindowMs / 1_000.0} seconds. You then have ${settings.countdownSeconds} " +
                        "seconds to cancel with the wheel before anything is sent."
                } else {
                    "The button trigger is off in config/panic.json. You can still start an alert here."
                }
            Text(how, style = MaterialTheme.typography.bodySmall)
            if (location != LocationStatus.READY) {
                Text("Location is off, so alerts go without it.", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onRequestLocation) { Text("Allow location") }
            }
        }

        Section("Contacts (${setup.contacts.size}/${settings.maxContacts})") {
            if (setup.contacts.isEmpty()) {
                Text(
                    "No contacts yet. The panic button does nothing until you add one.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            setup.contacts.forEach { contact ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(contact.label, style = MaterialTheme.typography.bodyMedium)
                        Text(contact.kind.describe(), style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = { viewModel.removeContact(contact.id) }, enabled = !running) { Text("Remove") }
                }
            }
            if (!running && setup.contacts.size < settings.maxContacts) AddContact(onAdd = viewModel::addContact)
        }

        Section("Message") {
            var text by rememberSaveable(setup.message) { mutableStateOf(setup.message) }
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(PanicSetup.MAX_MESSAGE_CHARS) },
                label = { Text("Your words, such as your name and what to do") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
            )
            TextButton(onClick = { viewModel.saveMessage(text) }, enabled = !running) { Text("Save message") }
        }

        Section("PINs") {
            Text(
                "With a safe PIN, ending an alert needs it. A duress PIN looks the same on screen, but tells your " +
                    "contacts you were forced to cancel, and keeps sending your location in secret.",
                style = MaterialTheme.typography.bodySmall,
            )
            PinForm(
                title = if (setup.safePin == null) "Set safe PIN" else "Change safe PIN",
                enabled = !running,
                onSave = viewModel::setSafePin,
            )
            if (setup.safePin != null) {
                PinForm(
                    title = if (setup.duressPin == null) "Set duress PIN" else "Change duress PIN",
                    enabled = !running,
                    onSave = viewModel::setDuressPin,
                )
                Row {
                    TextButton(onClick = viewModel::clearPins, enabled = !running) { Text("Remove PINs") }
                    if (setup.duressPin != null) {
                        TextButton(onClick = viewModel::clearDuressPin, enabled = !running) {
                            Text("Remove duress PIN")
                        }
                    }
                }
            }
            if (setup.duressPin != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Wipe on duress: also erase history, captures, places, tokens and the API key. " +
                            "Not a factory reset.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = setup.wipeOnDuress,
                        onCheckedChange = viewModel::setWipeOnDuress,
                        enabled = !running,
                    )
                }
            }
        }

        Section("Check it works") {
            OutlinedButton(onClick = viewModel::sendTest, enabled = !busy && setup.isReady) {
                Text("Send a test message")
            }
            tests?.forEach { Text("${it.label}: ${it.status.describe()}", style = MaterialTheme.typography.bodySmall) }
            OutlinedButton(
                onClick = viewModel::startAlert,
                enabled = !running && setup.isReady,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AlertRed),
            ) { Text("Start a real alert") }
        }
    }
}

/** "I'm safe": a PIN field when a safe PIN is set, otherwise a confirmation. */
@Composable
internal fun EndAlert(hasSafePin: Boolean, busy: Boolean, onEnd: (String?) -> Unit, onDark: Boolean) {
    var pin by rememberSaveable { mutableStateOf("") }
    var confirming by rememberSaveable { mutableStateOf(false) }
    val colors =
        if (onDark) {
            ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
        } else {
            ButtonDefaults.buttonColors()
        }
    if (hasSafePin) {
        OutlinedTextField(
            value = pin,
            onValueChange = { value -> pin = value.filter(Char::isDigit).take(PanicSetup.MAX_PIN_DIGITS) },
            label = { Text("PIN") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            modifier = Modifier.fillMaxWidth().background(Color.White),
        )
        Button(
            onClick = {
                onEnd(pin)
                pin = ""
            },
            enabled = !busy && pin.isNotEmpty(),
            colors = colors,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("I'm safe") }
    } else {
        Button(onClick = { confirming = true }, enabled = !busy, colors = colors, modifier = Modifier.fillMaxWidth()) {
            Text("I'm safe")
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("End the alert?") },
            text = { Text("Your contacts will be told you are safe.") },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onEnd(null)
                }) { Text("I'm safe") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Keep alerting") } },
        )
    }
}

@Composable
private fun AddContact(onAdd: (String, ContactKind, String, String) -> Unit) {
    var label by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf(ContactKind.NTFY) }
    var url by rememberSaveable { mutableStateOf("") }
    var token by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Add a contact", style = MaterialTheme.typography.labelMedium)
        OutlinedTextField(label, {
            label = it
        }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        ContactKind.entries.forEach { option ->
            Row(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .selectable(selected = kind == option, role = Role.RadioButton, onClick = { kind = option }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = kind == option, onClick = null)
                Text(
                    option.describe(),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
        OutlinedTextField(
            url,
            { url = it },
            label = {
                Text(
                    if (kind ==
                        ContactKind.NTFY
                    ) {
                        "Topic URL, https://ntfy.sh/…"
                    } else {
                        "Webhook URL, https://…"
                    },
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            token,
            { token = it },
            label = { Text("Access token (optional)") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(onClick = {
            onAdd(label, kind, url, token)
            if (PanicViewModel.validateContact(label, url, token) == null) {
                label = ""
                url = ""
                token = ""
            }
        }) { Text("Add contact") }
    }
}

@Composable
private fun PinForm(title: String, enabled: Boolean, onSave: (String, String) -> Unit) {
    var pin by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium)
        listOf<Pair<String, (String) -> Unit>>(
            pin to { pin = it },
            confirm to { confirm = it },
        ).forEachIndexed { index, (value, set) ->
            OutlinedTextField(
                value = value,
                onValueChange = { set(it.filter(Char::isDigit).take(PanicSetup.MAX_PIN_DIGITS)) },
                label = { Text(if (index == 0) "New PIN" else "Repeat PIN") },
                singleLine = true,
                enabled = enabled,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        TextButton(onClick = {
            onSave(pin, confirm)
            pin = ""
            confirm = ""
        }, enabled = enabled && pin.isNotEmpty()) { Text("Save") }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

private fun ContactKind.describe(): String = when (this) {
    ContactKind.NTFY -> "ntfy push (free app for any phone)"
    ContactKind.JSON_WEBHOOK -> "Webhook (Home Assistant, n8n, your server)"
}
