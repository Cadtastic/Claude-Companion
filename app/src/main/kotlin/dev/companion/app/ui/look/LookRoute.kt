package dev.companion.app.ui.look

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
import dev.companion.feature.look.LookScreen
import dev.companion.feature.look.LookViewModel
import dev.companion.hardware.camera.CameraXCameraPort

/** Lets Compose reach the Look dependencies from the Hilt graph without a @HiltViewModel in the feature module. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface LookEntryPoint {
    fun lookViewModel(): LookViewModel

    fun camera(): CameraXCameraPort
}

/**
 * Hosts the Look feature: asks for the camera permission, then shows
 * [LookScreen] with a CameraX viewfinder.
 */
@Composable
fun LookRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(context.hasCameraPermission()) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }

    LaunchedEffect(granted) {
        if (!granted && !asked) {
            asked = true
            request.launch(Manifest.permission.CAMERA)
        }
    }

    if (granted) {
        val entryPoint = remember(context) {
            EntryPointAccessors.fromApplication(context.applicationContext, LookEntryPoint::class.java)
        }
        val viewModel: LookViewModel = viewModel { entryPoint.lookViewModel() }
        val camera = remember(entryPoint) { entryPoint.camera() }
        LookScreen(viewModel = viewModel, viewfinder = { modifier -> Viewfinder(camera, modifier) }, onBack = onBack)
    } else {
        PermissionNeeded(onAllow = { request.launch(Manifest.permission.CAMERA) }, onBack = onBack)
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
        Text("Look needs the camera", style = MaterialTheme.typography.titleMedium)
        Text(
            "Photos go only to Claude, and only when you press PTT.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(onClick = onAllow) { Text("Allow camera") }
        TextButton(onClick = onBack) { Text("Back") }
    }
}

private fun Context.hasCameraPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
