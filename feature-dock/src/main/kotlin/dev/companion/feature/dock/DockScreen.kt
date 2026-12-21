package dev.companion.feature.dock

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.companion.domain.dock.BriefStatus
import dev.companion.domain.dock.CalendarStatus
import dev.companion.domain.dock.DockCommand
import dev.companion.domain.dock.DockState
import dev.companion.domain.model.CalendarError
import dev.companion.domain.model.NotificationAccess

private const val DIMMED_ALPHA = 0.6f

/**
 * The desk dock (F6): a glanceable screen for when the R1 sits on its charger.
 * The wheel and PTT drive it; touch wakes it and works as a fallback.
 */
@Composable
fun DockScreen(onExit: () -> Unit, onOpenDuetPager: () -> Unit, viewModel: DockViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val exit by rememberUpdatedState(onExit)
    val openPager by rememberUpdatedState(onOpenDuetPager)

    // The dashboard (calendar, brief, input) runs only while this screen is visible: the launcher
    // stays composed when the screen turns off, so bind to the lifecycle, not the composition.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.bind() }
    }
    val dimmed by rememberUpdatedState(state.dimmed)
    LaunchedEffect(viewModel) {
        viewModel.commands.collect { command ->
            when (command) {
                DockCommand.EXIT -> exit()
                DockCommand.OPEN_DUET_PAGER -> openPager()
            }
        }
    }
    BackHandler(onBack = onExit)
    // Keep the screen on only while charging, so a dock left open off the charger cannot drain the battery.
    ScreenControl(brightness = state.brightness, keepScreenOn = state.keepScreenOn && state.power.charging)

    Column(
        modifier =
        Modifier
            .fillMaxSize()
            // Any touch wakes the dock. While dimmed the touch only wakes it (like hardware input),
            // so it is consumed before buttons see it; otherwise taps reach their targets.
            .pointerInput(viewModel) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (dimmed) {
                        down.consume()
                        viewModel.wake()
                        // Swallow the rest of this gesture too, so its release does not click.
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    } else {
                        viewModel.wake()
                    }
                }
            }.safeDrawingPadding()
            .padding(10.dp)
            .alpha(if (state.dimmed) DIMMED_ALPHA else 1f),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TopRow(state, onExit)
        Clock(state)
        Events(state)
        Duet(state, onOpen = onOpenDuetPager)
        Brief(state, Modifier.weight(1f).clickable(onClick = viewModel::refreshBrief))
        if (!state.dimmed) {
            Text(
                stringResource(R.string.dock_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Applies the dock's window brightness and keep-screen-on flag, and restores both when the dock closes. */
@Composable
private fun ScreenControl(brightness: Float?, keepScreenOn: Boolean) {
    val window = LocalActivity.current?.window
    DisposableEffect(window, brightness) {
        window?.attributes =
            window?.attributes?.apply {
                screenBrightness = brightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        onDispose {
            window?.attributes =
                window?.attributes?.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
    val view = LocalView.current
    DisposableEffect(view, keepScreenOn) {
        view.keepScreenOn = keepScreenOn
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun TopRow(state: DockState, onExit: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val percent = state.power.batteryPercent
        Text(
            text =
            when {
                percent == null -> ""
                state.power.charging -> stringResource(R.string.dock_charging, percent)
                else -> stringResource(R.string.dock_battery, percent)
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onExit) { Text(stringResource(R.string.dock_exit)) }
    }
}

@Composable
private fun Clock(state: DockState) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val use24Hour = state.use24HourClock ?: android.text.format.DateFormat.is24HourFormat(context)
    // Sized in dp: the clock is already as wide as the screen allows, so the text size setting must not grow it.
    val clockSize = with(LocalDensity.current) { CLOCK_SIZE.toSp() }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                DockFormat.clock(state.now, state.zone, use24Hour, locale),
                fontSize = clockSize,
                fontWeight = FontWeight.Light,
                lineHeight = clockSize,
            )
            DockFormat.meridiem(state.now, state.zone, use24Hour, locale)?.let {
                Text(it, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp))
            }
        }
        Text(DockFormat.date(state.now, state.zone, locale), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun Events(state: DockState) {
    if (state.calendar == CalendarStatus.Off) return
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val use24Hour = state.use24HourClock ?: android.text.format.DateFormat.is24HourFormat(context)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        state.events.forEachIndexed { index, event ->
            val emphasis = index == 0
            Text(
                DockFormat.eventTime(event, state.now, state.zone, use24Hour, locale),
                style = if (emphasis) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                event.title.ifBlank { "—" } + (event.location?.let { " · $it" } ?: ""),
                style = if (emphasis) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val status = calendarStatusText(state)
        if (status != null) {
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun calendarStatusText(state: DockState): String? = when (val calendar = state.calendar) {
    CalendarStatus.Off -> null
    CalendarStatus.Loading -> stringResource(R.string.dock_calendar_loading)
    CalendarStatus.Ready ->
        if (state.events.isEmpty()) stringResource(R.string.dock_no_events, state.lookaheadHours) else null
    is CalendarStatus.Failed ->
        stringResource(
            when (calendar.error) {
                CalendarError.NOT_CONFIGURED -> R.string.dock_calendar_not_configured
                CalendarError.INSECURE_URL -> R.string.dock_calendar_insecure
                CalendarError.UNAUTHORIZED -> R.string.dock_calendar_unauthorized
                CalendarError.NOT_FOUND -> R.string.dock_calendar_not_found
                CalendarError.NETWORK -> R.string.dock_calendar_network
                CalendarError.REDIRECTED -> R.string.dock_calendar_redirected
                CalendarError.INVALID_DATA -> R.string.dock_calendar_invalid
            },
        )
}

@Composable
private fun Duet(state: DockState, onOpen: () -> Unit) {
    val count = state.duetItems.size
    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            when {
                state.duetAccess == NotificationAccess.NOT_GRANTED -> stringResource(R.string.dock_duet_no_access)
                count == 0 -> stringResource(R.string.dock_duet_none)
                else -> stringResource(R.string.dock_duet_title, count)
            },
            style = MaterialTheme.typography.labelLarge,
            color = if (count > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        state.focusedDuetItem?.let { item ->
            Text(
                item.title.ifBlank { item.text },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Brief(state: DockState, modifier: Modifier) {
    val text =
        when (val brief = state.brief) {
            BriefStatus.Off -> return
            is BriefStatus.Ready -> brief.text
            is BriefStatus.Writing -> brief.previous ?: stringResource(R.string.dock_brief_writing)
            is BriefStatus.Failed -> brief.previous ?: stringResource(R.string.dock_brief_failed)
        }
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        modifier = modifier.fillMaxWidth(),
        overflow = TextOverflow.Ellipsis,
    )
}

private val CLOCK_SIZE = 72.dp
