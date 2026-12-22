package dev.companion.app.ui.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.companion.domain.model.Button
import dev.companion.domain.model.ButtonInput

/**
 * M2 debug screen (roadmap exit criterion: PTT and wheel events visible on the
 * device). Physical buttons and the on-screen simulator feed the same pipeline.
 */
@Composable
fun DebugScreen(
    hasApiKey: Boolean,
    onOpenApiKey: () -> Unit,
    onOpenDuetPager: () -> Unit,
    onOpenLook: () -> Unit,
    onOpenDock: () -> Unit,
    onOpenCalendarSetup: () -> Unit,
    onOpenDevPagerSetup: () -> Unit,
    viewModel: DebugViewModel = viewModel(),
) {
    val events by viewModel.events.collectAsStateWithLifecycle()
    val lastRawKey by viewModel.lastRawKey.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val claude by viewModel.claude.collectAsStateWithLifecycle()
    val motion by viewModel.motion.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Returning from the Do Not Disturb settings screen resumes this one: pick up the new access.
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { viewModel.refreshDndAccess() } }

    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Companion · debug", style = MaterialTheme.typography.titleSmall)

        Section("Features") {
            OutlinedButton(onClick = onOpenDuetPager) { Text("Duet pager") }
            if (hasApiKey) OutlinedButton(onClick = onOpenLook) { Text("Look (camera)") }
            OutlinedButton(onClick = onOpenDock) { Text("Desk dock") }
            OutlinedButton(onClick = onOpenCalendarSetup) { Text("Calendar") }
            OutlinedButton(onClick = onOpenDevPagerSetup) { Text("Dev pager setup") }
        }

        Section("Last key") {
            Mono(lastRawKey ?: "Press any button")
        }

        Section("Events") {
            if (events.isEmpty()) Mono("none yet") else events.forEach { Mono(it) }
        }

        Section("Gestures") {
            Mono(
                if (motion.sensing) "sensor: on · ${motion.posture ?: "settling"}" else "sensor: off",
            )
            Mono("quiet: ${if (motion.quiet) "yes (face down)" else "no"}")
            if (motion.dndAccess) {
                Mono("do not disturb: allowed")
            } else {
                OutlinedButton(onClick = viewModel::requestDndAccess) { Text("Allow Do Not Disturb") }
            }
        }

        Section("Simulate") {
            PttPad(
                onDown = { viewModel.press(Button.PTT, ButtonInput.Action.DOWN) },
                onUp = { viewModel.press(Button.PTT, ButtonInput.Action.UP) },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = { viewModel.click(Button.WHEEL_UP) }) { Text("▲") }
                OutlinedButton(onClick = { viewModel.click(Button.WHEEL_PRESS) }) { Text("●") }
                OutlinedButton(onClick = { viewModel.click(Button.WHEEL_DOWN) }) { Text("▼") }
            }
        }

        Section("Claude") {
            OutlinedButton(onClick = viewModel::pingClaude, enabled = !claude.running) { Text("Ping") }
            if (claude.text.isNotEmpty()) Text(claude.text, style = MaterialTheme.typography.bodySmall)
            claude.status?.let { Mono(it) }
            TextButton(onClick = onOpenApiKey) { Text("API key") }
        }

        settings?.let { current ->
            Section("Settings") {
                Mono("mode: ${current.defaultMode.name} · ${current.defaultMode.model}")
                Button.entries.forEach { button ->
                    Mono("${button.name.lowercase()}: ${current.keyMap.keyCodeFor(button) ?: "unmapped"}")
                }
                Mono("proxy: ${current.integrations.proxyBaseUrl ?: "direct"}")
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
private fun Mono(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
}

/** Hold-to-talk pad: DOWN on touch, UP on release, like the physical PTT button. */
@Composable
private fun PttPad(onDown: () -> Unit, onUp: () -> Unit) {
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            // Grows with the text size setting, so a large size never clips the label.
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.primary)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        onDown()
                        tryAwaitRelease()
                        onUp()
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text("Hold to talk (PTT)", color = MaterialTheme.colorScheme.onPrimary)
    }
}
