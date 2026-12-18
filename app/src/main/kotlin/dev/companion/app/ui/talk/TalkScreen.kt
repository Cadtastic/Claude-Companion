package dev.companion.app.ui.talk

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.companion.app.ui.debug.toMessage
import dev.companion.domain.model.SpeechError
import dev.companion.domain.model.SpeechModelState
import dev.companion.domain.model.TalkError
import dev.companion.domain.model.TalkPhase

/**
 * Walkie-talkie (F1): hold PTT, speak, release; the answer streams in and is read aloud.
 * Double-press PTT (or tap Duet) for the Duet pager.
 */
@Composable
fun TalkScreen(
    onOpenDebug: () -> Unit,
    onOpenDuetPager: () -> Unit,
    onOpenLook: () -> Unit,
    onOpenCapture: () -> Unit,
    viewModel: TalkViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val model by viewModel.model.collectAsStateWithLifecycle()

    MicrophonePermissionRequest()
    LaunchedEffect(viewModel) { viewModel.openDuetPager.collect { onOpenDuetPager() } }
    DisposableEffect(viewModel) {
        viewModel.setVisible(true)
        onDispose { viewModel.setVisible(false) }
    }

    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                statusText(state.phase, model),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onOpenLook) { Text("Look") }
            TextButton(onClick = onOpenCapture) { Text("Note") }
            TextButton(onClick = onOpenDuetPager) { Text("Duet") }
            TextButton(onClick = onOpenDebug) { Text("Debug") }
        }

        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (state.transcript.isNotEmpty()) {
                Text(
                    state.transcript,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            if (state.answer.isNotEmpty()) Text(state.answer, style = MaterialTheme.typography.bodyLarge)
            state.error?.let { Text(it.toMessage(), color = MaterialTheme.colorScheme.error) }
            if (model is SpeechModelState.Failed) {
                TextButton(onClick = viewModel::prepareSpeech) { Text("Retry speech model download") }
            }
        }

        HoldToTalk(onDown = viewModel::pressPtt, onUp = viewModel::releasePtt)
    }
}

/** Asks for the microphone once, when the screen first appears without it. */
@Composable
private fun MicrophonePermissionRequest() {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        val granted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!granted) launcher.launch(Manifest.permission.RECORD_AUDIO)
    }
}

/** Hold-to-talk pad for touch or an emulator: DOWN on touch, UP on release, like the physical PTT button. */
@Composable
private fun HoldToTalk(onDown: () -> Unit, onUp: () -> Unit) {
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(56.dp)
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
        Text("Hold to talk", color = MaterialTheme.colorScheme.onPrimary)
    }
}

private fun statusText(phase: TalkPhase, model: SpeechModelState): String = when (phase) {
    TalkPhase.LISTENING -> "Listening…"
    TalkPhase.THINKING -> "Thinking…"
    TalkPhase.ANSWERING, TalkPhase.SPEAKING -> "Claude"
    TalkPhase.IDLE -> idleText(model)
}

private fun idleText(model: SpeechModelState): String = when (model) {
    is SpeechModelState.Downloading -> "Downloading speech model" + (model.percent?.let { " $it%" } ?: "…")
    SpeechModelState.Installing -> "Installing speech model…"
    is SpeechModelState.Failed -> "Speech model unavailable"
    SpeechModelState.Missing, SpeechModelState.NotRequired, is SpeechModelState.Ready -> "Hold PTT and speak"
}

/** Short, glanceable error text for the small screen (ARD §7). */
private fun TalkError.toMessage(): String = when (this) {
    TalkError.NothingHeard -> "Didn't catch that. Hold PTT and try again."
    is TalkError.Speech -> error.toMessage()
    is TalkError.Llm -> error.toMessage()
    is TalkError.Refused -> "Claude declined to answer" + (category?.let { " ($it)" } ?: "")
}

private fun SpeechError.toMessage(): String = when (this) {
    SpeechError.MicrophonePermission -> "Allow microphone access in Settings › Apps › Companion"
    SpeechError.MicrophoneUnavailable -> "Microphone busy, try again"
    SpeechError.Disabled -> "Speech input is off (config/speech.json)"
    is SpeechError.ModelNotReady ->
        when (val model = state) {
            is SpeechModelState.Failed -> "Speech model failed: ${model.reason}"
            else -> "Speech model still downloading"
        }
    is SpeechError.Engine -> "Speech error: $detail"
}
