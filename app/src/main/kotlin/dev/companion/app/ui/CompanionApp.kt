package dev.companion.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.companion.app.ui.debug.DebugScreen
import dev.companion.app.ui.setup.ApiKeyScreen
import dev.companion.app.ui.talk.TalkScreen
import dev.companion.app.ui.theme.CompanionTheme

/** Root of the launcher UI: first-run API key setup, then the walkie-talkie screen. */
@Composable
fun CompanionApp(viewModel: AppViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    CompanionTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            when (state) {
                AppViewModel.State.Loading ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                AppViewModel.State.NeedsApiKey -> ApiKeyScreen(onSaved = viewModel::refresh)
                AppViewModel.State.Ready -> MainScreens(onReplaceKey = viewModel::forgetKey)
            }
        }
    }
}

/** Walkie-talkie by default; the debug screen is one tap away and Back returns. */
@Composable
private fun MainScreens(onReplaceKey: () -> Unit) {
    var showDebug by rememberSaveable { mutableStateOf(false) }
    if (showDebug) {
        BackHandler { showDebug = false }
        DebugScreen(onReplaceKey = onReplaceKey)
    } else {
        TalkScreen(onOpenDebug = { showDebug = true })
    }
}
