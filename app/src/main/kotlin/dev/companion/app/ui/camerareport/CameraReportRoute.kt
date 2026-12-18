package dev.companion.app.ui.camerareport

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.companion.feature.camerareport.CameraReportScreen
import dev.companion.feature.camerareport.CameraReportViewModel
import dev.companion.hardware.camera.CameraXCameraPort

/** Lets Compose reach the report dependencies from the Hilt graph without a @HiltViewModel in the feature module. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface CameraReportEntryPoint {
    fun cameraReportViewModel(): CameraReportViewModel

    fun camera(): CameraXCameraPort
}

/**
 * Hosts Report a camera (F15): asks for the camera and for location while in
 * use (never background location), then shows [CameraReportScreen]. The
 * microphone is asked for by the walkie-talkie screen already.
 */
@Composable
fun CameraReportRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(context.hasPermissions()) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val request =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            granted = context.hasPermissions()
        }
    val ask = { request.launch(PERMISSIONS) }

    LaunchedEffect(granted) {
        if (!granted && !asked) {
            asked = true
            ask()
        }
    }

    if (granted) {
        val entryPoint = remember(context) {
            EntryPointAccessors.fromApplication(context.applicationContext, CameraReportEntryPoint::class.java)
        }
        val viewModel: CameraReportViewModel = viewModel { entryPoint.cameraReportViewModel() }
        val camera = remember(entryPoint) { entryPoint.camera() }
        CameraReportScreen(
            viewModel = viewModel,
            viewfinder = { modifier -> Viewfinder(camera, modifier) },
            onBack = onBack,
        )
    } else {
        PermissionNeeded(onAllow = ask, onBack = onBack)
    }
}

@Composable
private fun Viewfinder(camera: CameraXCameraPort, modifier: Modifier) {
    val surfaceRequest by camera.surfaceRequests.collectAsStateWithLifecycle()
    surfaceRequest?.let { CameraXViewfinder(surfaceRequest = it, modifier = modifier) }
}

@Composable
private fun PermissionNeeded(onAllow: () -> Unit, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Reporting needs the camera and location", style = MaterialTheme.typography.titleMedium)
        Text(
            "The photo goes only to Claude. Your location goes only to OpenStreetMap, and only once you choose to post.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(onClick = onAllow) { Text("Allow") }
        TextButton(onClick = onBack) { Text("Back") }
    }
}

private val PERMISSIONS =
    arrayOf(
        Manifest.permission.CAMERA,
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )

/** Camera plus precise location: a coarse fix would put the note in the wrong place. */
private fun Context.hasPermissions(): Boolean =
    listOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION)
        .all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
