package dev.companion.app.ui.roomcheck

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.companion.domain.model.RoomCheckSettings
import dev.companion.domain.port.SettingsRepository
import dev.companion.feature.roomcheck.RoomCheckScreen
import dev.companion.feature.roomcheck.RoomCheckViewModel
import kotlinx.coroutines.flow.map

/** Lets Compose reach the room check ViewModel from the Hilt graph without @HiltViewModel in the feature module. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface RoomCheckEntryPoint {
    fun roomCheckViewModel(): RoomCheckViewModel

    fun settingsRepository(): SettingsRepository
}

/**
 * Hosts the hotel room check (F18, ADR-0024). Asks for precise location
 * while in use, which Android requires before it shares Wi-Fi scan results;
 * the check never reads or stores a position.
 */
@Composable
fun RoomCheckRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    val entryPoint =
        remember(context) {
            EntryPointAccessors.fromApplication(context.applicationContext, RoomCheckEntryPoint::class.java)
        }
    val viewModel: RoomCheckViewModel = viewModel { entryPoint.roomCheckViewModel() }
    val nearSignalDbm by remember(entryPoint) {
        entryPoint.settingsRepository().settings.map { it.roomCheck.nearSignalDbm }
    }
        .collectAsStateWithLifecycle(RoomCheckSettings.DEFAULT_NEAR_SIGNAL_DBM)

    fun hasLocation() =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    var needsLocation by remember { mutableStateOf(!hasLocation()) }
    // Location may be granted or revoked in system settings while the launcher is in the background.
    LifecycleResumeEffect(Unit) {
        needsLocation = !hasLocation()
        onPauseOrDispose { }
    }
    val permissions =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            needsLocation = !hasLocation()
        }

    RoomCheckScreen(
        viewModel = viewModel,
        nearSignalDbm = nearSignalDbm,
        needsLocation = needsLocation,
        onRequestLocation = {
            permissions.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        },
        onBack = onBack,
    )
}
