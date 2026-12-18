package dev.companion.app.ui.trackers

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.companion.feature.trackers.TrackersScreen
import dev.companion.feature.trackers.TrackersViewModel

/** Lets Compose reach the trackers ViewModel from the Hilt graph without @HiltViewModel in the feature module. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface TrackersEntryPoint {
    fun trackersViewModel(): TrackersViewModel
}

/**
 * Hosts the unknown trackers screen (F14, ADR-0026). Asks for nearby devices
 * (scan, and connect to play a tag's sound), precise location (Android needs
 * it for scans that are not declared location-free) and notifications. The
 * watch itself runs in the guard service, which retries within a minute of a
 * permission being granted.
 */
@Composable
fun TrackersRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    val entryPoint =
        remember(context) {
            EntryPointAccessors.fromApplication(context.applicationContext, TrackersEntryPoint::class.java)
        }
    val viewModel: TrackersViewModel = viewModel { entryPoint.trackersViewModel() }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    TrackersScreen(
        viewModel = viewModel,
        nowMillis = System::currentTimeMillis,
        onRequestPermissions = {
            permissions.launch(
                arrayOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.POST_NOTIFICATIONS,
                ),
            )
        },
        onBack = onBack,
    )
}
