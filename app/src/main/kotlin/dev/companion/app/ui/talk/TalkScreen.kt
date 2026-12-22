package dev.companion.app.ui.talk

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.companion.app.ui.debug.toMessage
import dev.companion.domain.display.HomeLayout
import dev.companion.domain.display.HomeView
import dev.companion.domain.mode.DialPosition
import dev.companion.domain.model.HomeButton
import dev.companion.domain.model.NetworkStatus
import dev.companion.domain.model.SpeechError
import dev.companion.domain.model.SpeechModelState
import dev.companion.domain.model.TalkError
import dev.companion.domain.model.TalkPhase
import dev.companion.domain.model.TalkState
import dev.companion.domain.model.ToolApproval
import dev.companion.domain.model.ToolProgress
import dev.companion.domain.model.ToolStage
import dev.companion.domain.model.Transport
import kotlinx.coroutines.delay

/**
 * Walkie-talkie (F1) and the home screen: hold PTT, speak, release; the answer
 * streams in and is read aloud. With nothing to read, the screen is a grid of
 * buttons (config/display.json); while an exchange, an answer or a notice is
 * up, the buttons fold into the ☰ menu, and Back or "Clear screen" brings them
 * back. Double-press PTT for the Duet pager. The wheel (or a tap on the mode
 * name) turns the mode dial (F3).
 *
 * Without an API key (ADR-0030) there is no one to talk to: the mode, the
 * hold-to-talk pad and the buttons that need Claude are hidden, and double PTT
 * still opens the Duet pager.
 */
@Composable
fun TalkScreen(hasApiKey: Boolean, onOpen: (HomeButton) -> Unit, viewModel: TalkViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val model by viewModel.model.collectAsStateWithLifecycle()
    val dial by viewModel.dial.collectAsStateWithLifecycle()
    val network by viewModel.network.collectAsStateWithLifecycle()
    val waitingAnswers by viewModel.waitingAnswers.collectAsStateWithLifecycle()
    val display by viewModel.display.collectAsStateWithLifecycle()
    val buttons = HomeLayout.buttons(display.homeButtons, hasApiKey)
    val view = HomeLayout.view(state, waitingAnswers)
    // Only a finished exchange can be cleared; one in progress or a tool question stays.
    val canClear = state.phase == TalkPhase.IDLE && state.approval == null && state != TalkState()

    MicrophonePermissionRequest()
    LaunchedEffect(viewModel) { viewModel.openDuetPager.collect { onOpen(HomeButton.DUET) } }
    DisposableEffect(viewModel) {
        viewModel.setVisible(true)
        onDispose { viewModel.setVisible(false) }
    }
    // With the navigation bar hidden, Back from the home screen means "clear the answer".
    BackHandler(enabled = canClear) { viewModel.dismiss() }

    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (hasApiKey) {
                    ModeChip(dial, onNext = { viewModel.turnDial(+1) }, modifier = Modifier.weight(1f))
                } else {
                    Text("Companion", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                }
                if (view == HomeView.MESSAGES) {
                    HomeMenu(buttons, onOpen, canClear = canClear, onClear = viewModel::dismiss)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    statusText(state.phase, model, hasApiKey),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                network?.let { NetworkChip(it) }
            }
            when (view) {
                HomeView.BUTTONS -> {
                    HomeGrid(
                        buttons = buttons,
                        columns = display.homeColumns,
                        onOpen = onOpen,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                    SpeechRetry(model, viewModel::prepareSpeech)
                }
                HomeView.MESSAGES ->
                    Messages(
                        state = state,
                        model = model,
                        waitingAnswers = waitingAnswers,
                        onShowQueued = { viewModel.showQueuedAnswers() },
                        onAnswerTool = viewModel::answerTool,
                        onRetrySpeech = viewModel::prepareSpeech,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
            }

            if (hasApiKey) HoldToTalk(onDown = viewModel::pressPtt, onUp = viewModel::releasePtt)
        }
        if (hasApiKey) ModeFlash(dial)
    }
}

/** The exchange, tool status, confirmation and notices, in place of the button grid. */
@Composable
private fun Messages(
    state: TalkState,
    model: SpeechModelState,
    waitingAnswers: Int,
    onShowQueued: () -> Unit,
    onAnswerTool: (Boolean) -> Unit,
    onRetrySpeech: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (waitingAnswers > 0) {
            TextButton(onClick = onShowQueued) {
                Text(if (waitingAnswers == 1) "Show 1 new answer" else "Show $waitingAnswers new answers")
            }
        }
        state.tool?.let { tool ->
            Text(
                tool.describe(),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        state.approval?.let { approval ->
            ToolConfirmCard(approval, onAnswer = onAnswerTool)
        }

        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (state.fromQueue) {
                Text(
                    "Asked while you were offline",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            if (state.transcript.isNotEmpty()) {
                Text(
                    state.transcript,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            if (state.answer.isNotEmpty()) Text(state.answer, style = MaterialTheme.typography.bodyLarge)
            state.error?.let { Text(it.toMessage(), color = MaterialTheme.colorScheme.error) }
            SpeechRetry(model, onRetrySpeech)
        }
    }
}

@Composable
private fun SpeechRetry(model: SpeechModelState, onRetry: () -> Unit) {
    if (model is SpeechModelState.Failed) {
        TextButton(onClick = onRetry) { Text("Retry speech model download") }
    }
}

/**
 * Claude wants to run a tool that needs a yes (F10, ADR-0016). PTT or Allow
 * runs it; the wheel or Skip declines; no answer declines after a timeout.
 */
@Composable
private fun ToolConfirmCard(approval: ToolApproval, onAnswer: (Boolean) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            "Allow ${approval.title}?",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
        )
        Text(
            "${approval.serverId} · ${approval.toolName}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
        )
        // Every value is listed and the list scrolls, so nothing the tool will act on is hidden.
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 96.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            approval.details.forEach { argument ->
                Text(
                    "${argument.name}: ${argument.value}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = { onAnswer(true) }) { Text("Allow (PTT)") }
            TextButton(onClick = { onAnswer(false) }) { Text("Skip (wheel)") }
        }
    }
}

private fun ToolProgress.describe(): String = when (stage) {
    ToolStage.WAITING_FOR_APPROVAL -> "Waiting for your OK: $title"
    ToolStage.RUNNING -> "Using $title…"
    ToolStage.DONE -> "Used $title"
    ToolStage.FAILED -> "$title failed"
    ToolStage.DECLINED -> "Skipped $title"
}

/**
 * The connection at a glance (F7): nothing on plain Wi-Fi with an empty
 * queue, otherwise how the device is connected, whether data is being saved
 * and how much is waiting to be sent.
 */
@Composable
private fun NetworkChip(status: NetworkStatus) {
    val text = networkText(status) ?: return
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = if (status.online) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
        maxLines = 1,
    )
}

internal fun networkText(status: NetworkStatus): String? {
    val connection =
        when {
            !status.online -> "Offline"
            status.connectivity.roaming -> "Roaming"
            status.connectivity.transport == Transport.CELLULAR -> "Mobile data"
            status.dataSaver -> "Saving data"
            else -> null
        }
    val queued = if (status.queued > 0) "${status.queued} waiting" else null
    return listOfNotNull(connection, queued).joinToString(" · ").ifEmpty { null }
}

/** The current mode and its place on the dial. Tap for the next mode, like a wheel step. */
@Composable
private fun ModeChip(dial: DialPosition?, onNext: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onNext, enabled = dial != null, modifier = modifier) {
        Text(
            dial?.let { "${it.mode.name} · ${it.label}" } ?: "…",
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Shows the new mode's name large for a moment after each wheel step, so a
 * switch can be confirmed at a glance on the small screen. Silent on first show.
 */
@Composable
private fun BoxScope.ModeFlash(dial: DialPosition?) {
    var shown by remember { mutableStateOf<String?>(null) }
    var flash by remember { mutableStateOf<DialPosition?>(null) }
    LaunchedEffect(dial?.mode?.id) {
        val id = dial?.mode?.id ?: return@LaunchedEffect
        val previous = shown
        shown = id
        if (previous == null || previous == id) return@LaunchedEffect
        flash = dial
        delay(MODE_FLASH_MS)
        flash = null
    }
    flash?.let { current ->
        Column(
            Modifier
                .align(Alignment.Center)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                current.mode.name,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                current.mode.model,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

private const val MODE_FLASH_MS = 1_200L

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
            // Grows with the text size setting, so a large size never clips the label.
            .heightIn(min = 56.dp)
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

private fun statusText(phase: TalkPhase, model: SpeechModelState, hasApiKey: Boolean): String = when (phase) {
    TalkPhase.LISTENING -> "Listening…"
    TalkPhase.THINKING -> "Thinking…"
    TalkPhase.ANSWERING, TalkPhase.SPEAKING -> "Claude"
    TalkPhase.CONFIRMING -> "Needs your OK"
    TalkPhase.IDLE -> idleText(model, hasApiKey)
}

private fun idleText(model: SpeechModelState, hasApiKey: Boolean): String = when (model) {
    is SpeechModelState.Downloading -> "Downloading speech model" + (model.percent?.let { " $it%" } ?: "…")
    SpeechModelState.Installing -> "Installing speech model…"
    is SpeechModelState.Failed -> "Speech model unavailable"
    SpeechModelState.WaitingForWifi -> "Speech model downloads on Wi-Fi"
    SpeechModelState.Missing, SpeechModelState.NotRequired, is SpeechModelState.Ready ->
        if (hasApiKey) "Hold PTT and speak" else "Double-press PTT for Duet"
}

/** Short, glanceable error text for the small screen (ARD §7). */
private fun TalkError.toMessage(): String = when (this) {
    TalkError.NothingHeard -> "Didn't catch that. Hold PTT and try again."
    is TalkError.Speech -> error.toMessage()
    is TalkError.Llm -> error.toMessage()
    is TalkError.Refused -> "Claude declined to answer" + (category?.let { " ($it)" } ?: "")
    TalkError.Queued -> "No connection. Saved; I'll ask when you're back online."
}

private fun SpeechError.toMessage(): String = when (this) {
    SpeechError.MicrophonePermission -> "Allow microphone access in Settings › Apps › Companion"
    SpeechError.MicrophoneUnavailable -> "Microphone busy, try again"
    SpeechError.Disabled -> "Speech input is off (config/speech.json)"
    is SpeechError.ModelNotReady ->
        when (val model = state) {
            is SpeechModelState.Failed -> "Speech model failed: ${model.reason}"
            SpeechModelState.WaitingForWifi -> "Speech model downloads on Wi-Fi first"
            else -> "Speech model still downloading"
        }
    is SpeechError.Engine -> "Speech error: $detail"
    is SpeechError.BlockedHere -> "Microphone is off in ${placeName ?: "a sensitive place"}"
}
