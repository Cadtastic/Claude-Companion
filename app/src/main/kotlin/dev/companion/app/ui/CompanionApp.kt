package dev.companion.app.ui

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
import dev.companion.app.ui.theme.CompanionTheme
import dev.companion.feature.duet.DuetPagerScreen

/** Root of the launcher UI: first-run API key setup, then the M2 debug screen and the Duet pager. */
@Composable
fun CompanionApp(viewModel: AppViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    CompanionTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            when (state) {
                AppViewModel.State.Loading ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                AppViewModel.State.NeedsApiKey -> ApiKeyScreen(onSaved = viewModel::refresh)
                AppViewModel.State.Ready -> ReadyScreens(onReplaceKey = viewModel::forgetKey)
            }
        }
    }
}

private enum class Screen { Debug, DuetPager }

// Minimal navigation until a home screen lands; the Duet pager has its own back handling.
@Composable
private fun ReadyScreens(onReplaceKey: () -> Unit) {
    var screen by rememberSaveable { mutableStateOf(Screen.Debug) }
    when (screen) {
        Screen.Debug -> DebugScreen(onReplaceKey = onReplaceKey, onOpenDuetPager = { screen = Screen.DuetPager })
        Screen.DuetPager -> DuetPagerScreen(onBack = { screen = Screen.Debug })
    }
}
