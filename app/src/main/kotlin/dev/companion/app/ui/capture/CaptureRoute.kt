package dev.companion.app.ui.capture

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.companion.feature.capture.CaptureScreen
import dev.companion.feature.capture.CaptureSetupScreen
import dev.companion.feature.capture.CaptureSetupViewModel
import dev.companion.feature.capture.CaptureViewModel

/** Lets Compose reach the capture ViewModels from the Hilt graph without @HiltViewModel in the feature module. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface CaptureEntryPoint {
    fun captureViewModel(): CaptureViewModel

    fun captureSetupViewModel(): CaptureSetupViewModel
}

/** Hosts voice capture (F9) and its setup page. Back leaves setup first, then the feature. */
@Composable
fun CaptureRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    val entryPoint =
        remember(context) {
            EntryPointAccessors.fromApplication(context.applicationContext, CaptureEntryPoint::class.java)
        }
    var setup by rememberSaveable { mutableStateOf(false) }

    MicrophonePermissionRequest()
    BackHandler { if (setup) setup = false else onBack() }

    if (setup) {
        val viewModel: CaptureSetupViewModel = viewModel { entryPoint.captureSetupViewModel() }
        CaptureSetupScreen(viewModel = viewModel, onBack = { setup = false })
    } else {
        val viewModel: CaptureViewModel = viewModel { entryPoint.captureViewModel() }
        CaptureScreen(viewModel = viewModel, onOpenSetup = { setup = true }, onBack = onBack)
    }
}

/** Asks for the microphone once, if the walkie-talkie screen has not already. */
@Composable
private fun MicrophonePermissionRequest() {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        val granted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!granted) launcher.launch(Manifest.permission.RECORD_AUDIO)
    }
}
