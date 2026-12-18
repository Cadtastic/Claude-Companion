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
import androidx.camera.core.resolutionselector.AspectRatioStrategy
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
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [CameraPort] backed by CameraX (ADR-0010).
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
        open()
    }

    override fun release() {
        mainScope.launch { bindLock.withLock { close() } }
    }

    override suspend fun capture(): ImageBytes {
        val current = open()
        return suspendCancellableCoroutine { continuation ->
            guarded(CameraFailure.CAPTURE_FAILED) {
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
    }

    /**
     * Opens the camera if needed. Settings are read before taking the lock, with a
     * fallback, so a settings source that never emits cannot wedge the camera.
     */
    private suspend fun open(): Session {
        val wanted = withTimeoutOrNull(SETTINGS_TIMEOUT_MS) { settings.first() } ?: CameraSettings()
        return withContext(Dispatchers.Main.immediate) { bindLock.withLock { ensureOpen(wanted) } }
    }

    private fun encode(image: ImageProxy, settings: CameraSettings): ImageBytes {
        val frame = image.toBitmap()
        try {
            return FrameEncoder.encode(frame, image.imageInfo.rotationDegrees, settings)
        } finally {
            frame.recycle()
        }
    }

    /** Main thread, under [bindLock]. Every failure surfaces as a [CameraException]. */
    private suspend fun ensureOpen(wanted: CameraSettings): Session {
        session?.let { if (it.settings == wanted) return it else close() }

        val provider =
            try {
                cameraProvider()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw CameraException(CameraFailure.NO_CAMERA, "Camera unavailable: ${e.message}", e)
            }
        val selector =
            selectorFor(provider, wanted.lens)
                ?: throw CameraException(CameraFailure.NO_CAMERA, "No ${wanted.lens.name.lowercase()} camera found")
        // Same aspect ratio for preview and photo, so Claude sees what the viewfinder showed.
        val previewResolution =
            ResolutionSelector
                .Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()
        val resolution =
            ResolutionSelector
                .Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(wanted.maxLongEdgePx, wanted.maxLongEdgePx * 3 / 4),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                    ),
                ).build()
        val preview =
            Preview.Builder().setResolutionSelector(previewResolution).build().also { preview ->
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
        } catch (e: Exception) {
            lifecycleRegistry.currentState = Lifecycle.State.CREATED
            throw when (e) {
                is SecurityException -> CameraException(CameraFailure.NO_PERMISSION, "Camera permission not granted", e)
                is IllegalArgumentException -> CameraException(CameraFailure.NO_CAMERA, e.message, e)
                else -> CameraException(CameraFailure.CAPTURE_FAILED, e.message, e)
            }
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

    /** Awaits CameraX's process-wide provider, resolving its future on the main thread. */
    private suspend fun cameraProvider(): ProcessCameraProvider = suspendCancellableCoroutine { continuation ->
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                try {
                    continuation.resume(future.get())
                } catch (e: ExecutionException) {
                    continuation.resumeWithException(e.cause ?: e)
                }
            },
            context.mainExecutor,
        )
    }

    private inline fun guarded(failure: CameraFailure, block: () -> Unit) {
        try {
            block()
        } catch (e: CameraException) {
            throw e
        } catch (e: RuntimeException) {
            throw CameraException(failure, e.message, e)
        }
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
        const val SETTINGS_TIMEOUT_MS = 2_000L
    }
}
