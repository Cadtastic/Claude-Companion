package dev.companion.feature.reminders

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.Place
import dev.companion.domain.model.ReminderPhase
import dev.companion.domain.reminders.ReminderBook

/**
 * Location reminders (F11), laid out for the R1's 2.88" screen: status, the
 * live transcript or the last result, then saved places and their reminders.
 * Everything works from PTT and the wheel; touch is a convenience.
 *
 * [onRequestLocation] asks for location access; the app module owns the
 * permission flow so this module stays free of Activity APIs.
 */
@Composable
fun RemindersScreen(viewModel: RemindersViewModel, onRequestLocation: () -> Unit, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val book by viewModel.book.collectAsStateWithLifecycle()
    val status by viewModel.locationStatus.collectAsStateWithLifecycle()
    val canTalk by viewModel.canTalk.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val scrollStepPx = with(LocalDensity.current) { SCROLL_STEP.toPx() }
    var confirmClear by remember { mutableStateOf(false) }

    DisposableEffect(viewModel) {
        viewModel.setVisible(true)
        onDispose { viewModel.setVisible(false) }
    }
    LaunchedEffect(viewModel) { viewModel.scrollRequests.collect { list.animateScrollBy(it * scrollStepPx) } }

    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (canTalk) state.phase.status() else "New reminders need a Claude API key",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onBack) { Text("Back") }
        }

        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            status.message()?.let { warning ->
                item(key = "location") {
                    Column {
                        Text(warning, color = MaterialTheme.colorScheme.error)
                        if (status == LocationStatus.NO_PERMISSION) {
                            TextButton(onClick = onRequestLocation) { Text("Allow location") }
                        }
                    }
                }
            }
            if (state.transcript.isNotEmpty()) {
                item(key = "transcript") {
                    Text(
                        state.transcript,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
            state.outcome?.let { outcome ->
                item(key = "outcome") {
                    val colors = MaterialTheme.colorScheme
                    Text(
                        outcome.message(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (outcome.isSuccess()) colors.onSurface else colors.error,
                    )
                }
            }
            if (state.phase == ReminderPhase.DONE) {
                item(key = "dismiss") { TextButton(onClick = viewModel::dismiss) { Text("Clear") } }
            }

            if (book.places.isNotEmpty()) {
                item(key = "places-header") {
                    Column {
                        HorizontalDivider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Places", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            if (confirmClear) {
                                TextButton(onClick = {
                                    confirmClear = false
                                    viewModel.clearAll()
                                }) { Text("Delete all") }
                                TextButton(onClick = { confirmClear = false }) { Text("Keep") }
                            } else {
                                TextButton(onClick = { confirmClear = true }) { Text("Clear all") }
                            }
                        }
                    }
                }
                items(book.places, key = { "place-${it.id}" }) { place ->
                    PlaceCard(
                        place = place,
                        book = book,
                        onDeleteReminder = viewModel::deleteReminder,
                        onForget = { viewModel.forgetPlace(place.id) },
                    )
                }
            } else {
                item(key = "empty") {
                    Text(
                        if (canTalk) {
                            "No places yet. Go somewhere and say \"remember this place as home\"."
                        } else {
                            "No places yet. Add a key under Settings › Claude API key to create them by voice."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }

        if (canTalk) HoldToTalk(onDown = viewModel::pressPtt, onUp = viewModel::releasePtt)
    }
}

@Composable
private fun PlaceCard(place: Place, book: ReminderBook, onDeleteReminder: (String) -> Unit, onForget: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (place.transient) "Where you were" else place.name,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            if (!place.transient) TextButton(onClick = onForget) { Text("Forget") }
        }
        val reminders = book.remindersAt(place.id)
        if (reminders.isEmpty()) {
            Text(
                "No reminders",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        reminders.forEach { reminder ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${reminder.trigger.label()}: ${reminder.text}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onDeleteReminder(reminder.id) }) { Text("Delete") }
            }
        }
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
        Text("Hold to talk", color = MaterialTheme.colorScheme.onPrimary)
    }
}

private val SCROLL_STEP = 48.dp
