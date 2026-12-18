package dev.companion.app.ui.guard

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.companion.app.guard.GuardService
import dev.companion.domain.guard.GuardRuntime
import dev.companion.domain.model.LocationStatus
import dev.companion.feature.guard.GuardScreen
import dev.companion.feature.guard.GuardViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Lets Compose reach the guard ViewModel from the Hilt graph without @HiltViewModel in the feature module. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface GuardEntryPoint {
    fun guardViewModel(): GuardViewModel

    fun guardRuntime(): GuardRuntime
}

/**
 * Hosts the security guard screen (F12). Asks for location while in use
 * (home place, and precise location to read the Wi-Fi name; never
 * background location), Bluetooth connect (home Bluetooth devices) and
 * notifications (the guard's ongoing notice). MainActivity starts the guard
 * service when the launcher is shown; a permission granted here starts it
 * straight away, as reminders do.
 */
@Composable
fun GuardRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    val entryPoint =
        remember(context) {
            EntryPointAccessors.fromApplication(context.applicationContext, GuardEntryPoint::class.java)
        }
    val viewModel: GuardViewModel = viewModel { entryPoint.guardViewModel() }
    val scope = rememberCoroutineScope()
    var precise by remember { mutableStateOf(context.hasPreciseLocation()) }
    val permissions =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            viewModel.onPermissionsAnswered()
            precise = context.hasPreciseLocation()
            // The switch may already be on and waiting for this permission. Starting without it would fail.
            if (viewModel.locationStatus.value == LocationStatus.READY) {
                scope.launch { if (entryPoint.guardRuntime().needed.first()) GuardService.start(context) }
            }
        }
    GuardScreen(
        viewModel = viewModel,
        preciseLocation = precise,
        onRequestPermissions = {
            permissions.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    // The tracker watch (F14) listens for tracker adverts while the guard runs.
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.POST_NOTIFICATIONS,
                ),
            )
        },
        onBack = onBack,
    )
}

private fun Context.hasPreciseLocation(): Boolean =
    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
