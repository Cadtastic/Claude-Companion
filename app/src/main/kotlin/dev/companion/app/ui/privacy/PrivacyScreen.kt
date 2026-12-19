package dev.companion.app.ui.privacy

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.companion.domain.model.GuardModelState
import dev.companion.domain.model.GuardedSense
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.PrivacyGuardSettings
import dev.companion.domain.model.RegionKind

/**
 * Privacy guard (F16, ADR-0022): whether photos are redacted, the detection
 * models' status, and which saved places are sensitive. Places are saved by
 * voice on the reminders screen ("remember this place as the clinic").
 */
@Composable
fun PrivacyScreen(onBack: () -> Unit, viewModel: PrivacyViewModel = viewModel()) {
    val guard by viewModel.guard.collectAsStateWithLifecycle()
    val models by viewModel.models.collectAsStateWithLifecycle()
    val places by viewModel.places.collectAsStateWithLifecycle()
    val locationStatus by viewModel.locationStatus.collectAsStateWithLifecycle()
    val permissions =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            viewModel.refreshLocationStatus()
        }

    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Back") }
            Text("Privacy guard", style = MaterialTheme.typography.titleSmall)
        }

        Section("Photos") {
            guard?.let { Text(it.describePhotos(), style = MaterialTheme.typography.bodySmall) }
            if (guard?.redactPhotos == true) {
                Text(models.describe(), style = MaterialTheme.typography.bodySmall)
                if (models !is GuardModelState.Ready && models !is GuardModelState.Downloading) {
                    TextButton(onClick = viewModel::downloadModels) { Text("Download models now") }
                }
            }
        }

        Section("Sensitive places") {
            guard?.let { Text(it.describePlaces(), style = MaterialTheme.typography.bodySmall) }
            if (locationStatus != LocationStatus.READY) {
                Text(
                    "Location access is needed to know when you are in one.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (locationStatus == LocationStatus.NO_PERMISSION) {
                    TextButton(onClick = {
                        permissions.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            ),
                        )
                    }) { Text("Allow location") }
                }
            }
            if (places.isEmpty()) {
                Text(
                    "No saved places yet. Save one by voice in Places and reminders, then mark it here.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            places.forEach { place ->
                Row(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = place.sensitive,
                            role = Role.Switch,
                            onValueChange = { viewModel.setSensitive(place.id, it) },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(place.name, style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = place.sensitive, onCheckedChange = null)
                }
            }
        }
    }
}

private fun PrivacyGuardSettings.describePhotos(): String {
    if (!redactPhotos || redact.isEmpty()) return "Off: photos are sent as taken (config/privacy.json)."
    val what = redact.sorted().joinToString(" and ") { if (it == RegionKind.FACE) "faces" else "number plates" }
    return "Hides $what on the device before a photo is sent, queued or saved."
}

private fun PrivacyGuardSettings.describePlaces(): String {
    if (!sensitivePlaces || blockInSensitivePlaces.isEmpty()) return "Off (config/privacy.json)."
    val what = blockInSensitivePlaces.sorted().joinToString(" and ") {
        if (it ==
            GuardedSense.CAMERA
        ) {
            "camera"
        } else {
            "microphone"
        }
    }
    return "Inside a marked place the $what stays off."
}

private fun GuardModelState.describe(): String = when (this) {
    GuardModelState.Ready -> "Detection models ready."
    GuardModelState.NotRequired -> "No models needed."
    GuardModelState.Missing -> "Models load, or download (about 4 MB), when Look opens."
    is GuardModelState.Downloading -> "Downloading models${percent?.let { " $it%" } ?: ""}…"
    is GuardModelState.Failed -> "Models not ready ($detail). Photos are not sent until they are."
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        content()
    }
}
