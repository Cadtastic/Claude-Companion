package dev.companion.feature.panic

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.companion.domain.model.ContactDelivery
import dev.companion.domain.model.PanicState

/** Said on every panic screen: the R1 is data-only (ADR-0023). */
const val DATA_ONLY_NOTICE: String =
    "This does not call 911 or any emergency service. It only sends a data message to your own contacts. " +
        "If you can, call emergency services from a phone."

/**
 * Full-screen panic UI (F17): the countdown, then the alert in progress.
 * Shown over every other screen by the app while [PanicState.CountingDown],
 * or [PanicState.Active] when not discreet.
 */
@Composable
fun PanicAlertScreen(viewModel: PanicViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    when (val current = state) {
        is PanicState.CountingDown -> Countdown(current, onCancel = viewModel::cancelCountdown)
        is PanicState.Active ->
            Active(current, busy = busy, message = message, onEnd = viewModel::end)
        PanicState.Idle, PanicState.NotSetUp -> Unit
    }
}

@Composable
private fun Countdown(state: PanicState.CountingDown, onCancel: () -> Unit) {
    val background = if (state.discreet) Color.Black else AlertRed
    Column(
        modifier = Modifier.fillMaxSize().background(background).safeDrawingPadding().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            if (state.discreet) "Sending in ${state.secondsLeft}" else "Sending panic alert in",
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        if (!state.discreet) {
            Text(
                "${state.secondsLeft}",
                color = Color.White,
                style = MaterialTheme.typography.displayLarge,
                fontWeight = FontWeight.Bold,
            )
        }
        Button(
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
        ) { Text("Cancel (or press the wheel)") }
        Text(
            DATA_ONLY_NOTICE,
            color = Color.White,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Active(state: PanicState.Active, busy: Boolean, message: String?, onEnd: (String?) -> Unit) {
    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .background(AlertRed)
            .safeDrawingPadding()
            .padding(10.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Panic alert active", color = Color.White, style = MaterialTheme.typography.titleMedium)
        Text(DATA_ONLY_NOTICE, color = Color.White, style = MaterialTheme.typography.bodySmall)
        state.deliveries.forEach { delivery ->
            Text(
                "${delivery.label}: ${delivery.status.describe()}",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(
            if (state.located) "Location shared." else "Location not available yet.",
            color = Color.White,
            style = MaterialTheme.typography.bodySmall,
        )
        message?.let { Text(it, color = Color.White, style = MaterialTheme.typography.bodySmall) }
        EndAlert(hasSafePin = state.hasSafePin, busy = busy, onEnd = onEnd, onDark = true)
    }
}

internal fun ContactDelivery.Status.describe(): String = when (this) {
    ContactDelivery.Status.SENDING -> "sending…"
    ContactDelivery.Status.DELIVERED -> "delivered"
    ContactDelivery.Status.RETRYING -> "no connection, retrying"
    ContactDelivery.Status.REJECTED -> "refused (check the address or token)"
}

internal val AlertRed = Color(0xFFB00020)
