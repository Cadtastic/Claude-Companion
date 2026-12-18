package dev.companion.feature.guard

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.companion.domain.model.GuardMode
import dev.companion.domain.model.LocationStatus

/**
 * The security guard (F12) on the R1's 2.88" screen: status, the master
 * switch, then the home rules auto mode uses. The wheel scrolls.
 *
 * [onRequestPermissions] asks for location (needed for the home place and
 * to read the Wi-Fi name, which needs precise location) and Bluetooth;
 * [preciseLocation] says whether precise location is allowed; the app module owns the
 * permission flow so this module stays free of Activity APIs.
 */
@Composable
fun GuardScreen(
    viewModel: GuardViewModel,
    preciseLocation: Boolean,
    onRequestPermissions: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val ssid by viewModel.currentSsid.collectAsStateWithLifecycle()
    val devices by viewModel.connectedDevices.collectAsStateWithLifecycle()
    val locationStatus by viewModel.locationStatus.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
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
                status?.let { GuardMessages.status(it) } ?: "…",
                style = MaterialTheme.typography.labelMedium,
                color = if (status?.active ==
                    true
                ) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onBack) { Text("Back") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            GuardMode.entries.forEach { mode ->
                FilterChip(
                    selected = state.mode == mode,
                    onClick = { viewModel.setMode(mode) },
                    label = { Text(GuardMessages.mode(mode)) },
                )
            }
        }
        notice?.let { Text(GuardMessages.notice(it), style = MaterialTheme.typography.bodySmall) }

        LazyColumn(state = list, modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (locationStatus != LocationStatus.READY) {
                item {
                    Text(GuardMessages.location(locationStatus), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onRequestPermissions) { Text("Allow location and Bluetooth") }
                }
            } else if (!preciseLocation) {
                item {
                    Text(GuardMessages.APPROXIMATE_LOCATION, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onRequestPermissions) { Text("Allow precise location") }
                }
            }
            section("What it covers")
            item {
                Text(
                    GuardMessages.coverage(viewModel.featureIds),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            section("Home place")
            item {
                val place = state.home.place
                if (place == null) {
                    TextButton(onClick = viewModel::markHereAsHome, enabled = !busy) {
                        Text(if (busy) "Finding you…" else "Mark here as home")
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Within ${state.home.radiusMeters} m of the marked spot", modifier = Modifier.weight(1f))
                        TextButton(onClick = viewModel::forgetHomePlace) { Text("Forget") }
                    }
                }
            }
            section("Home Wi-Fi")
            items(state.home.wifiSsids.sorted()) { name ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, modifier = Modifier.weight(1f))
                    TextButton(onClick = { viewModel.removeWifi(name) }) { Text("Remove") }
                }
            }
            item {
                val current = ssid
                if (current != null && current !in state.home.wifiSsids) {
                    TextButton(onClick = viewModel::addCurrentWifi) { Text("Add \"$current\"") }
                } else if (current == null) {
                    Text("Connect to your home Wi-Fi to add it.", style = MaterialTheme.typography.bodySmall)
                }
            }
            section("Home Bluetooth")
            items(state.home.bluetoothDevices.sortedBy { it.name }) { device ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(device.name, modifier = Modifier.weight(1f))
                    TextButton(onClick = { viewModel.removeBluetooth(device) }) { Text("Remove") }
                }
            }
            val known = state.home.bluetoothDevices.map { it.address }.toSet()
            items(devices.filter { it.address !in known }.sortedBy { it.name }) { device ->
                TextButton(onClick = { viewModel.addBluetooth(device) }) { Text("Add ${device.name}") }
            }
            item {
                if (devices.isEmpty()) {
                    Text(
                        "Connect a home Bluetooth device (a speaker, for example) to add it.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            item {
                HorizontalDivider()
                if (confirmClear) {
                    Row {
                        TextButton(onClick = {
                            confirmClear = false
                            viewModel.clearAll()
                        }) { Text("Forget home and turn off") }
                        TextButton(onClick = { confirmClear = false }) { Text("Keep") }
                    }
                } else {
                    TextButton(onClick = { confirmClear = true }) { Text("Forget home…") }
                }
            }
        }
    }
}

private fun LazyListScope.section(title: String) {
    item {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

private val SCROLL_STEP = 48.dp
