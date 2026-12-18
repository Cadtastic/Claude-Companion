package dev.companion.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.companion.app.ui.capture.CaptureRoute
import dev.companion.app.ui.debug.DebugScreen
import dev.companion.app.ui.look.LookRoute
import dev.companion.app.ui.settings.SettingsScreen
import dev.companion.app.ui.setup.ApiKeyScreen
import dev.companion.app.ui.talk.TalkScreen
import dev.companion.app.ui.theme.CompanionTheme
import dev.companion.feature.duet.DuetPagerScreen
import kotlinx.coroutines.flow.Flow

/** Root of the launcher UI: first-run API key setup, then the walkie-talkie screen and feature cards. */
@Composable
fun CompanionApp(viewModel: AppViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    CompanionTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            when (state) {
                AppViewModel.State.Loading ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                AppViewModel.State.NeedsApiKey -> ApiKeyScreen(onSaved = viewModel::refresh)
                AppViewModel.State.Ready ->
                    ReadyScreens(pickUps = viewModel.pickUps, onReplaceKey = viewModel::forgetKey)
            }
        }
    }
}

private enum class Screen { Talk, Settings, Debug, DuetPager, Look, Capture }

/** Screens a pick-up never leaves: Look is aimed by hand, Capture may be mid-ramble, Debug tests gestures. */
private val STAY_ON_PICK_UP = setOf(Screen.Look, Screen.Capture, Screen.Debug)

// Minimal navigation until a home screen lands: walkie-talkie by default, Back returns to it.
@Composable
private fun ReadyScreens(pickUps: Flow<Unit>, onReplaceKey: () -> Unit) {
    var screen by rememberSaveable { mutableStateOf(Screen.Talk) }
    // Picking the device up shows the home card (F4), except on the screens in STAY_ON_PICK_UP.
    LaunchedEffect(pickUps) {
        pickUps.collect { if (screen !in STAY_ON_PICK_UP) screen = Screen.Talk }
    }
    when (screen) {
        Screen.Talk ->
            TalkScreen(
                onOpenSettings = { screen = Screen.Settings },
                onOpenDuetPager = { screen = Screen.DuetPager },
                onOpenLook = { screen = Screen.Look },
                onOpenCapture = { screen = Screen.Capture },
            )
        Screen.Settings -> {
            BackHandler { screen = Screen.Talk }
            SettingsScreen(onBack = { screen = Screen.Talk }, onOpenDebug = { screen = Screen.Debug })
        }
        Screen.Debug -> {
            BackHandler { screen = Screen.Talk }
            DebugScreen(
                onReplaceKey = onReplaceKey,
                onOpenDuetPager = { screen = Screen.DuetPager },
                onOpenLook = { screen = Screen.Look },
            )
        }
        // The Duet pager has its own back handling.
        Screen.DuetPager -> DuetPagerScreen(onBack = { screen = Screen.Talk })
        Screen.Look -> {
            BackHandler { screen = Screen.Talk }
            LookRoute(onBack = { screen = Screen.Talk })
        }
        // Capture handles Back itself, to leave its setup page first.
        Screen.Capture -> CaptureRoute(onBack = { screen = Screen.Talk })
    }
}
