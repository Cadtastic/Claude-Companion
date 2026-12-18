package dev.companion.app.ui.guard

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
import dev.companion.feature.guard.GuardScreen
import dev.companion.feature.guard.GuardViewModel

/** Lets Compose reach the guard ViewModel from the Hilt graph without @HiltViewModel in the feature module. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface GuardEntryPoint {
    fun guardViewModel(): GuardViewModel
}

/**
 * Hosts the security guard screen (F12). Asks for location while in use
 * (home place, Wi-Fi name; never background location), Bluetooth connect
 * (home Bluetooth devices) and notifications (the guard's ongoing notice).
 * MainActivity starts the guard service once the switch is on.
 */
@Composable
fun GuardRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    val entryPoint =
        remember(context) {
            EntryPointAccessors.fromApplication(context.applicationContext, GuardEntryPoint::class.java)
        }
    val viewModel: GuardViewModel = viewModel { entryPoint.guardViewModel() }
    val permissions =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            viewModel.refreshLocationStatus()
        }
    GuardScreen(
        viewModel = viewModel,
        onRequestPermissions = {
            permissions.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.POST_NOTIFICATIONS,
                ),
            )
        },
        onBack = onBack,
    )
}
