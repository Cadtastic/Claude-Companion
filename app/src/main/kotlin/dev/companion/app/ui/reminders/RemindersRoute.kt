package dev.companion.app.ui.reminders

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
import dev.companion.app.reminders.LocationReminderService
import dev.companion.domain.model.LocationStatus
import dev.companion.feature.reminders.RemindersScreen
import dev.companion.feature.reminders.RemindersViewModel

/** Lets Compose reach the reminders ViewModel from the Hilt graph without @HiltViewModel in the feature module. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface RemindersEntryPoint {
    fun remindersViewModel(): RemindersViewModel
}

/**
 * Hosts location reminders (F11). Asks for location while in use only (never
 * background location: the watcher is a foreground service, ADR-0017) and
 * for notifications, so a firing reminder can be shown.
 */
@Composable
fun RemindersRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    val entryPoint =
        remember(context) {
            EntryPointAccessors.fromApplication(context.applicationContext, RemindersEntryPoint::class.java)
        }
    val viewModel: RemindersViewModel = viewModel { entryPoint.remindersViewModel() }
    val permissions =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            viewModel.refreshLocationStatus()
            // Reminders may already be waiting for this permission. Starting without it would crash the service.
            if (viewModel.locationStatus.value == LocationStatus.READY && viewModel.book.value.isWatching) {
                LocationReminderService.start(context)
            }
        }
    RemindersScreen(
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
