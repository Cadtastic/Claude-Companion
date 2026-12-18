package dev.companion.app.ui.panic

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
import dev.companion.feature.panic.PanicAlertScreen
import dev.companion.feature.panic.PanicSetupScreen
import dev.companion.feature.panic.PanicViewModel

/** Lets Compose reach the panic ViewModel from the Hilt graph without @HiltViewModel in the feature module. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface PanicEntryPoint {
    fun panicViewModel(): PanicViewModel
}

/** One activity-scoped ViewModel for the alert overlay and the setup page. */
@Composable
fun panicViewModel(): PanicViewModel {
    val context = LocalContext.current
    val entryPoint =
        remember(context) {
            EntryPointAccessors.fromApplication(context.applicationContext, PanicEntryPoint::class.java)
        }
    return viewModel { entryPoint.panicViewModel() }
}

/** The countdown and alert screen, shown by [dev.companion.app.ui.CompanionApp] over every other screen. */
@Composable
fun PanicAlertRoute() {
    PanicAlertScreen(panicViewModel())
}

/**
 * Panic button setup (F17). Asks for location while in use only (the alert
 * runs in a foreground service, ADR-0023) and for notifications, which that
 * service needs.
 */
@Composable
fun PanicSetupRoute(onBack: () -> Unit) {
    val viewModel = panicViewModel()
    val permissions =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            viewModel.refreshLocationStatus()
        }
    PanicSetupScreen(
        viewModel = viewModel,
        onRequestLocation = {
            permissions.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.POST_NOTIFICATIONS,
                ),
            )
        },
        onBack = onBack,
    )
}
