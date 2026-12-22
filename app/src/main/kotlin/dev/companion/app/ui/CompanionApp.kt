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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.companion.app.ui.camerareport.CameraReportRoute
import dev.companion.app.ui.capture.CaptureRoute
import dev.companion.app.ui.debug.DebugScreen
import dev.companion.app.ui.dock.DockActivationViewModel
import dev.companion.app.ui.guard.GuardRoute
import dev.companion.app.ui.look.LookRoute
import dev.companion.app.ui.panic.PanicAlertRoute
import dev.companion.app.ui.panic.PanicSetupRoute
import dev.companion.app.ui.panic.panicViewModel
import dev.companion.app.ui.privacy.PrivacyScreen
import dev.companion.app.ui.reminders.RemindersRoute
import dev.companion.app.ui.roomcheck.RoomCheckRoute
import dev.companion.app.ui.settings.SettingsScreen
import dev.companion.app.ui.setup.ApiKeyScreen
import dev.companion.app.ui.setup.CalendarSetupScreen
import dev.companion.app.ui.setup.DevPagerSetupScreen
import dev.companion.app.ui.setup.ToolsSetupScreen
import dev.companion.app.ui.talk.TalkScreen
import dev.companion.app.ui.talk.TalkViewModel
import dev.companion.app.ui.theme.CompanionTheme
import dev.companion.app.ui.trackers.TrackersRoute
import dev.companion.domain.dock.DockTransition
import dev.companion.domain.model.HomeButton
import dev.companion.domain.model.PanicState
import dev.companion.domain.model.TalkPhase
import dev.companion.feature.devpager.DevPagerScreen
import dev.companion.feature.dock.DockScreen
import dev.companion.feature.duet.DuetPagerScreen
import kotlinx.coroutines.flow.Flow

/** Root of the launcher UI: first-run setup of the optional API key, then the walkie-talkie screen and feature cards. */
@Composable
fun CompanionApp(viewModel: AppViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val textScale by viewModel.textScale.collectAsStateWithLifecycle()
    CompanionTheme(textScale = textScale) {
        Surface(modifier = Modifier.fillMaxSize()) {
            if (PanicOverlay()) return@Surface
            when (val current = state) {
                AppViewModel.State.Loading ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                // Nothing to do when done: the stored choice moves the state on.
                AppViewModel.State.Setup -> ApiKeyScreen(hasApiKey = false, onDone = {}, onBack = null)
                is AppViewModel.State.Ready ->
                    ReadyScreens(hasApiKey = current.hasApiKey, pickUps = viewModel.pickUps)
            }
        }
    }
}

private enum class Screen {
    Talk,
    Settings,
    Debug,
    DuetPager,
    Look,
    Capture,
    Dock,
    CalendarSetup,
    Reminders,
    Guard,
    Privacy,
    ToolsSetup,
    DevPager,
    DevPagerSetup,
    CameraReport,
    RoomCheck,
    Trackers,
    PanicSetup,
    ApiKey,
}

/**
 * Screens a pick-up never leaves: Look is aimed by hand, Capture and Reminders may be mid-request, Debug tests
 * gestures, the dock already is the glanceable brief, setup pages may be mid-entry and the dev pager may be
 * mid-question; a room check may be mid-scan; the trackers screen may be playing a tag's sound.
 */
private val STAY_ON_PICK_UP =
    setOf(
        Screen.Look,
        Screen.Capture,
        Screen.Debug,
        Screen.Dock,
        Screen.CalendarSetup,
        Screen.Reminders,
        Screen.Guard,
        Screen.Privacy,
        Screen.ToolsSetup,
        Screen.DevPager,
        Screen.DevPagerSetup,
        Screen.CameraReport,
        Screen.RoomCheck,
        Screen.Trackers,
        Screen.PanicSetup,
        Screen.ApiKey,
    )

// The walkie-talkie screen is home (a button grid when idle); Back returns to it.
@Composable
private fun ReadyScreens(hasApiKey: Boolean, pickUps: Flow<Unit>) {
    var screen by rememberSaveable { mutableStateOf(Screen.Talk) }
    // Where the Duet pager returns to: the dock opens it too.
    var pagerReturn by rememberSaveable { mutableStateOf(Screen.Talk) }
    // Where dev pager setup returns to: the pager or the debug screen.
    var devSetupReturn by rememberSaveable { mutableStateOf(Screen.DevPager) }
    // Where the API key page returns to: settings or the debug screen.
    var keyReturn by rememberSaveable { mutableStateOf(Screen.Settings) }
    // The dock was opened by plugging in, so unplugging may close it again.
    var dockedByCharger by rememberSaveable { mutableStateOf(false) }
    DockOnCharge(
        current = { screen },
        onEnter = {
            screen = Screen.Dock
            dockedByCharger = true
        },
        onExit = {
            if (dockedByCharger) {
                if (screen == Screen.Dock) screen = Screen.Talk
                // The pager was opened from the dock: return to the walkie-talkie screen, not the dock.
                if (pagerReturn == Screen.Dock) pagerReturn = Screen.Talk
            }
            dockedByCharger = false
        },
    )
    // Picking the device up shows the home card (F4), except on the screens in STAY_ON_PICK_UP.
    LaunchedEffect(pickUps) {
        pickUps.collect { if (screen !in STAY_ON_PICK_UP) screen = Screen.Talk }
    }
    // A tracker alert's notification opens the trackers screen (F14).
    LaunchedEffect(Unit) {
        ScreenRequests.requests.collect { request ->
            if (request == ScreenRequests.TRACKERS) screen = Screen.Trackers
            ScreenRequests.consume()
        }
    }
    when (screen) {
        Screen.Talk ->
            TalkScreen(
                hasApiKey = hasApiKey,
                onOpen = { button ->
                    when (button) {
                        HomeButton.LOOK -> screen = Screen.Look
                        HomeButton.NOTE -> screen = Screen.Capture
                        HomeButton.DUET -> {
                            pagerReturn = Screen.Talk
                            screen = Screen.DuetPager
                        }
                        HomeButton.DEV -> screen = Screen.DevPager
                        HomeButton.DOCK -> {
                            dockedByCharger = false
                            screen = Screen.Dock
                        }
                        HomeButton.SETTINGS -> screen = Screen.Settings
                    }
                },
            )
        Screen.Settings -> {
            BackHandler { screen = Screen.Talk }
            SettingsScreen(
                hasApiKey = hasApiKey,
                onBack = { screen = Screen.Talk },
                onOpenDebug = { screen = Screen.Debug },
                onOpenReminders = { screen = Screen.Reminders },
                onOpenGuard = { screen = Screen.Guard },
                onOpenTrackers = { screen = Screen.Trackers },
                onOpenPrivacy = { screen = Screen.Privacy },
                onOpenTools = { screen = Screen.ToolsSetup },
                onOpenCameraReport = { screen = Screen.CameraReport },
                onOpenRoomCheck = { screen = Screen.RoomCheck },
                onOpenPanic = { screen = Screen.PanicSetup },
                onOpenApiKey = {
                    keyReturn = Screen.Settings
                    screen = Screen.ApiKey
                },
            )
        }
        Screen.Debug -> {
            BackHandler { screen = Screen.Talk }
            DebugScreen(
                hasApiKey = hasApiKey,
                onOpenApiKey = {
                    keyReturn = Screen.Debug
                    screen = Screen.ApiKey
                },
                onOpenDuetPager = {
                    pagerReturn = Screen.Talk
                    screen = Screen.DuetPager
                },
                onOpenLook = { screen = Screen.Look },
                onOpenDock = {
                    dockedByCharger = false
                    screen = Screen.Dock
                },
                onOpenCalendarSetup = { screen = Screen.CalendarSetup },
                onOpenDevPagerSetup = {
                    devSetupReturn = Screen.Debug
                    screen = Screen.DevPagerSetup
                },
            )
        }
        Screen.ApiKey -> {
            BackHandler { screen = keyReturn }
            ApiKeyScreen(
                hasApiKey = hasApiKey,
                onDone = { screen = keyReturn },
                onBack = { screen = keyReturn },
            )
        }
        // The Duet pager has its own back handling.
        Screen.DuetPager -> DuetPagerScreen(onBack = { screen = pagerReturn })
        Screen.Look -> {
            BackHandler { screen = Screen.Talk }
            LookRoute(onBack = { screen = Screen.Talk })
        }
        // The dock has its own back handling.
        Screen.Dock ->
            DockScreen(
                onExit = {
                    dockedByCharger = false
                    screen = Screen.Talk
                },
                onOpenDuetPager = {
                    pagerReturn = Screen.Dock
                    screen = Screen.DuetPager
                },
            )
        Screen.CalendarSetup -> {
            BackHandler { screen = Screen.Debug }
            CalendarSetupScreen(onBack = { screen = Screen.Debug })
        }
        // The dev pager has its own back handling, to close an answer first.
        Screen.DevPager ->
            DevPagerScreen(
                onExit = { screen = Screen.Talk },
                onOpenSetup = {
                    devSetupReturn = Screen.DevPager
                    screen = Screen.DevPagerSetup
                },
            )
        Screen.DevPagerSetup -> {
            BackHandler { screen = devSetupReturn }
            DevPagerSetupScreen(onBack = { screen = devSetupReturn })
        }
        Screen.ToolsSetup -> {
            BackHandler { screen = Screen.Settings }
            ToolsSetupScreen(onBack = { screen = Screen.Settings })
        }
        // Capture handles Back itself, to leave its setup page first.
        Screen.Capture -> CaptureRoute(onBack = { screen = Screen.Talk })
        Screen.PanicSetup -> {
            BackHandler { screen = Screen.Settings }
            PanicSetupRoute(onBack = { screen = Screen.Settings })
        }
        Screen.Reminders -> {
            BackHandler { screen = Screen.Settings }
            RemindersRoute(onBack = { screen = Screen.Settings })
        }
        Screen.Guard -> {
            BackHandler { screen = Screen.Settings }
            GuardRoute(onBack = { screen = Screen.Settings })
        }
        Screen.CameraReport -> {
            BackHandler { screen = Screen.Settings }
            CameraReportRoute(onBack = { screen = Screen.Settings })
        }
        Screen.Privacy -> {
            BackHandler { screen = Screen.Settings }
            PrivacyScreen(onBack = { screen = Screen.Settings })
        }
        Screen.RoomCheck -> {
            BackHandler { screen = Screen.Settings }
            RoomCheckRoute(onBack = { screen = Screen.Settings })
        }
        Screen.Trackers -> {
            BackHandler { screen = Screen.Settings }
            TrackersRoute(onBack = { screen = Screen.Settings })
        }
    }
}

/**
 * The panic countdown and alert (F17) cover every screen, the first-run screen
 * included. A discreet alert has no screen once sent, and a duress alert never
 * shows (ADR-0023). The screens underneath leave composition meanwhile, so
 * they come back on the walkie-talkie screen, whichever way the alert ended.
 * Returns true while the overlay is showing.
 */
@Composable
private fun PanicOverlay(): Boolean {
    val panicModel = panicViewModel()
    val panic by panicModel.state.collectAsStateWithLifecycle()
    return when (val current = panic) {
        is PanicState.CountingDown -> {
            BackHandler { panicModel.cancelCountdown() }
            PanicAlertRoute()
            true
        }
        is PanicState.Active ->
            if (current.discreet) {
                false
            } else {
                // Back must not hide a live alert by accident; "I'm safe" ends it.
                BackHandler {}
                PanicAlertRoute()
                true
            }
        PanicState.Idle, PanicState.NotSetUp -> false
    }
}

/**
 * Follows charger transitions (F6): plugging in opens the dock, but only from an
 * idle walkie-talkie screen, so it never interrupts Look, a setting or an answer.
 */
@Composable
private fun DockOnCharge(current: () -> Screen, onEnter: () -> Unit, onExit: () -> Unit) {
    val activation: DockActivationViewModel = viewModel()
    // The same activity-scoped instance the talk screen uses.
    val talk: TalkViewModel = viewModel()
    val screen by rememberUpdatedState(current)
    val enter by rememberUpdatedState(onEnter)
    val exit by rememberUpdatedState(onExit)
    LaunchedEffect(activation, talk) {
        activation.transitions.collect { transition ->
            when (transition) {
                DockTransition.ENTER ->
                    if (screen() == Screen.Talk && talk.state.value.phase == TalkPhase.IDLE) enter()
                DockTransition.EXIT -> exit()
            }
        }
    }
}
