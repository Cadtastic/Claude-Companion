package dev.companion.app.ui.setup

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.companion.domain.model.ToolPermission
import dev.companion.domain.model.ToolRoute

/**
 * Your own tools (F10, ADR-0016): add MCP servers, load their tools and choose
 * per tool whether Claude asks first, runs it without asking, or never sees
 * it. Tokens are entered here and stored encrypted, never in config files
 * (docs/tools.md).
 */
@Composable
fun ToolsSetupScreen(onBack: () -> Unit, viewModel: ToolsSetupViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Plain remember: a token must not be copied into the saved-state bundle.
    var token by remember { mutableStateOf("") }
    val editing = state.editing

    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Your tools", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                token = ""
                if (editing != null) viewModel.cancelEdit() else onBack()
            }) { Text("Back") }
        }

        if (editing == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Let Claude use these tools",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = state.enabled, onCheckedChange = viewModel::setEnabled, enabled = !state.busy)
            }
            if (state.servers.isEmpty()) {
                Text(
                    "No servers yet. Add the address of an MCP server you run.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            state.servers.forEach { server ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { viewModel.edit(server.id) }) {
                        Text(server.id, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            server.route.label() + (if (server.hasToken) " · token saved" else ""),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    Switch(checked = server.enabled, onCheckedChange = {
                        viewModel.toggleServer(server.id)
                    }, enabled = !state.busy)
                }
            }
            OutlinedButton(onClick = viewModel::add, enabled = !state.busy) { Text("Add server") }
        } else {
            ServerForm(editing, token, onToken = { token = it }, viewModel = viewModel, busy = state.busy)
        }

        state.message?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        }

        if (editing != null) {
            Button(
                onClick = {
                    viewModel.save(token)
                    token = ""
                },
                enabled = !state.busy && editing.id.isNotBlank() && editing.url.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save") }
            editing.originalId?.let { id ->
                TextButton(onClick = { viewModel.delete(id) }, enabled = !state.busy) { Text("Remove this server") }
            }
        }
    }
}

@Composable
private fun ServerForm(
    editing: ToolsSetupViewModel.Editing,
    token: String,
    onToken: (String) -> Unit,
    viewModel: ToolsSetupViewModel,
    busy: Boolean,
) {
    OutlinedTextField(
        value = editing.id,
        onValueChange = { value -> viewModel.update { it.copy(id = value.lowercase()) } },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text("Short name, e.g. home") },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
    )
    OutlinedTextField(
        value = editing.url,
        onValueChange = { value -> viewModel.update { it.copy(url = value) } },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text("MCP address (https://…)") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
    )
    OutlinedTextField(
        value = token,
        onValueChange = onToken,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(if (editing.hasSavedToken) "Token (empty keeps the saved one)" else "Token (optional)") },
        visualTransformation = PasswordVisualTransformation(),
        // Password type, so keyboards do not learn the token.
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
    )
    if (editing.hasSavedToken) {
        TextButton(onClick = { viewModel.update { it.copy(hasSavedToken = false) } }) { Text("Forget the saved token") }
    }

    Text("Runs on", style = MaterialTheme.typography.labelMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ToolRoute.entries.forEach { route ->
            FilterChip(
                selected = editing.route == route,
                onClick = { viewModel.update { it.copy(route = route).withoutAskOn(route) } },
                label = { Text(route.label()) },
            )
        }
    }
    Text(
        if (editing.route == ToolRoute.DEVICE) {
            "The R1 talks to the server itself and asks you before actions. Works on your home network."
        } else {
            "Anthropic's API calls the server, so it must be reachable from the internet. Nothing can be confirmed " +
                "first, so only tools set to Auto are turned on. Use it for read-only tools."
        },
        style = MaterialTheme.typography.bodySmall,
    )

    OutlinedButton(onClick = { viewModel.loadTools(token) }, enabled = !busy) { Text("Load tools") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("New and unlisted tools", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        TextButton(onClick = viewModel::cycleDefault) { Text(editing.defaultPermission.label()) }
    }
    editing.tools?.forEach { tool ->
        val permission = editing.permissions[tool.name] ?: editing.defaultPermission
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tool.displayName, style = MaterialTheme.typography.bodySmall)
                if (tool.readOnlyHint && !tool.destructiveHint) {
                    Text("server says: read-only", style = MaterialTheme.typography.labelSmall)
                }
            }
            TextButton(onClick = { viewModel.cyclePermission(tool.name) }) { Text(permission.label()) }
        }
    }
}

/** Ask does not exist on the connector route; turning to it keeps those tools off rather than silently on. */
private fun ToolsSetupViewModel.Editing.withoutAskOn(route: ToolRoute): ToolsSetupViewModel.Editing {
    if (route != ToolRoute.CONNECTOR) return this
    fun ToolPermission.safe() = if (this == ToolPermission.ASK) ToolPermission.OFF else this
    return copy(defaultPermission = defaultPermission.safe(), permissions = permissions.mapValues { it.value.safe() })
}

private fun ToolRoute.label(): String = when (this) {
    ToolRoute.DEVICE -> "This device"
    ToolRoute.CONNECTOR -> "Claude API"
}

private fun ToolPermission.label(): String = when (this) {
    ToolPermission.ASK -> "Ask"
    ToolPermission.AUTO -> "Auto"
    ToolPermission.OFF -> "Off"
}
