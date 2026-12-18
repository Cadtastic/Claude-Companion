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
import dev.companion.app.ui.look.LookRoute
import dev.companion.app.ui.setup.ApiKeyScreen
import dev.companion.app.ui.theme.CompanionTheme

/** Root of the launcher UI: first-run API key setup, then the debug screen and feature cards. */
@Composable
fun CompanionApp(viewModel: AppViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    CompanionTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            when (state) {
                AppViewModel.State.Loading ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                AppViewModel.State.NeedsApiKey -> ApiKeyScreen(onSaved = viewModel::refresh)
                AppViewModel.State.Ready -> ReadyContent(onReplaceKey = viewModel::forgetKey)
            }
        }
    }
}

private enum class Screen { DEBUG, LOOK }

/** Minimal screen switch until the home card pager lands; Back returns to the debug screen. */
@Composable
private fun ReadyContent(onReplaceKey: () -> Unit) {
    var screen by rememberSaveable { mutableStateOf(Screen.DEBUG) }
    when (screen) {
        Screen.DEBUG -> DebugScreen(onReplaceKey = onReplaceKey, onOpenLook = { screen = Screen.LOOK })
        Screen.LOOK -> {
            BackHandler { screen = Screen.DEBUG }
            LookRoute(onBack = { screen = Screen.DEBUG })
        }
    }
}
