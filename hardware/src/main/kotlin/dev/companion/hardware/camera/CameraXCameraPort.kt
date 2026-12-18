package dev.companion.hardware.camera

import android.content.Context
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraInfoUnavailableException
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import dev.companion.domain.model.CameraException
import dev.companion.domain.model.CameraFailure
import dev.companion.domain.model.CameraLens
import dev.companion.domain.model.CameraSettings
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.port.CameraPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [CameraPort] backed by CameraX (ADR-0009).
 *
 * The adapter owns its own [LifecycleOwner] instead of borrowing an
 * activity's, so the domain decides when the camera is open: [prepare] binds
 * a preview and a still-capture use case, [release] unbinds them and closes
 * the camera. While bound, [surfaceRequests] feeds the on-screen viewfinder.
 *
 * Captures are rotated upright (sensor rotation plus the configured
 * correction for the R1's rotating module) and downscaled for Claude vision
 * before they leave this class.
 */
class CameraXCameraPort(private val context: Context, private val settings: Flow<CameraSettings>) :
    CameraPort,
    LifecycleOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    // Binding must happen on the main thread; the mutex orders prepare/release calls.
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val bindLock = Mutex()
    private val encoder: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "camera-encode") }

    private var session: Session? = null

    private val mutableSurfaceRequests = MutableStateFlow<SurfaceRequest?>(null)

    /** Latest viewfinder surface request while the camera is open; `null` when closed. */
    val surfaceRequests: StateFlow<SurfaceRequest?> = mutableSurfaceRequests.asStateFlow()

    override suspend fun prepare() {
        withContext(Dispatchers.Main.immediate) { bindLock.withLock { ensureOpen() } }
    }

    override fun release() {
        mainScope.launch { bindLock.withLock { close() } }
    }

    override suspend fun capture(): ImageBytes {
        val current = withContext(Dispatchers.Main.immediate) { bindLock.withLock { ensureOpen() } }
        return suspendCancellableCoroutine { continuation ->
            current.imageCapture.takePicture(
                encoder,
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        // Encode here, on the encoder thread, so the frame is always closed even if
                        // the caller was cancelled meanwhile; a late resume is then simply ignored.
                        val result = runCatching { image.use { encode(it, current.settings) } }
                        result.fold(
                            onSuccess = { continuation.resume(it) },
                            onFailure = {
                                continuation.resumeWithException(
                                    CameraException(CameraFailure.CAPTURE_FAILED, "Could not encode the photo", it),
                                )
                            },
                        )
                    }

                    override fun onError(exception: ImageCaptureException) {
                        continuation.resumeWithException(
                            CameraException(CameraFailure.CAPTURE_FAILED, exception.message, exception),
                        )
                    }
                },
            )
        }
    }

    private fun encode(image: ImageProxy, settings: CameraSettings): ImageBytes {
        val frame = image.toBitmap()
        try {
            return FrameEncoder.encode(frame, image.imageInfo.rotationDegrees, settings)
        } finally {
            frame.recycle()
        }
    }

    /** Main thread, under [bindLock]. */
    private suspend fun ensureOpen(): Session {
        val wanted = settings.first()
        session?.let { if (it.settings == wanted) return it else close() }

        val provider = ProcessCameraProvider.awaitInstance(context)
        val selector =
            selectorFor(provider, wanted.lens)
                ?: throw CameraException(CameraFailure.NO_CAMERA, "No ${wanted.lens.name.lowercase()} camera found")
        val resolution =
            ResolutionSelector
                .Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(wanted.maxLongEdgePx, wanted.maxLongEdgePx * 3 / 4),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                    ),
                ).build()
        val preview =
            Preview.Builder().build().also { preview ->
                preview.setSurfaceProvider { request -> mutableSurfaceRequests.value = request }
            }
        val imageCapture =
            ImageCapture
                .Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setResolutionSelector(resolution)
                .build()

        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        try {
            provider.bindToLifecycle(this, selector, preview, imageCapture)
        } catch (e: SecurityException) {
            throw CameraException(CameraFailure.NO_PERMISSION, "Camera permission not granted", e)
        } catch (e: IllegalArgumentException) {
            throw CameraException(CameraFailure.NO_CAMERA, e.message, e)
        } catch (e: IllegalStateException) {
            throw CameraException(CameraFailure.CAPTURE_FAILED, e.message, e)
        }
        return Session(provider, preview, imageCapture, wanted).also { session = it }
    }

    /** Main thread, under [bindLock]. */
    private fun close() {
        val current = session ?: return
        session = null
        current.provider.unbind(current.preview, current.imageCapture)
        mutableSurfaceRequests.value = null
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    private fun selectorFor(provider: ProcessCameraProvider, lens: CameraLens): CameraSelector? {
        fun has(selector: CameraSelector): Boolean = try {
            provider.hasCamera(selector)
        } catch (e: CameraInfoUnavailableException) {
            Log.w(TAG, "Could not query cameras", e)
            false
        }
        val back = CameraSelector.DEFAULT_BACK_CAMERA
        val front = CameraSelector.DEFAULT_FRONT_CAMERA
        return when (lens) {
            CameraLens.BACK -> back.takeIf(::has)
            CameraLens.FRONT -> front.takeIf(::has)
            // The R1 has one camera on a rotating mount; take whatever the HAL exposes.
            CameraLens.AUTO ->
                listOf(back, front).firstOrNull(::has)
                    ?: provider.availableCameraInfos.firstOrNull()?.cameraSelector
        }
    }

    private class Session(
        val provider: ProcessCameraProvider,
        val preview: Preview,
        val imageCapture: ImageCapture,
        val settings: CameraSettings,
    )

    private companion object {
        const val TAG = "CameraX"
    }
}
