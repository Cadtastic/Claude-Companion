package dev.companion.data.privacy

import dev.companion.domain.model.DetectorModel
import dev.companion.domain.model.GuardFailure
import dev.companion.domain.model.GuardModelState
import dev.companion.domain.model.PixelImage
import dev.companion.domain.model.PrivacyGuardException
import dev.companion.domain.model.PrivacyGuardSettings
import dev.companion.domain.model.RegionKind
import dev.companion.domain.model.SensitiveRegion
import dev.companion.domain.port.SensitiveRegionDetector
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.TensorSession
import dev.companion.domain.port.TensorSessionFactory
import dev.companion.domain.privacy.PixelRect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Finds faces and plates with the OpenCV model zoo's YuNet detectors
 * (ADR-0022), run through a [TensorSessionFactory]. No Google services and no
 * network once the models are installed.
 *
 * - Faces: the whole photo, letterboxed into YuNet's 640×640 input, and on
 *   photos over [FACE_TILE_MIN_EDGE_PX] each overlapping quarter too, so
 *   faces in the background are not shrunk below what YuNet can see.
 * - Plates: the whole photo into LPD-YuNet's 320×240 input and, when
 *   `plateTiles` is on, each overlapping quarter too, so smaller plates are
 *   still large enough to find.
 */
public class OnnxSensitiveRegionDetector(
    private val settings: SettingsRepository,
    private val files: DetectorModelFiles,
    private val sessions: TensorSessionFactory,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SensitiveRegionDetector {
    private val mutableState = MutableStateFlow<GuardModelState>(GuardModelState.Missing)
    override val state: StateFlow<GuardModelState> = mutableState.asStateFlow()

    private val mutex = Mutex()
    private val loaded = mutableMapOf<String, TensorSession>()

    override suspend fun prepare(): GuardModelState = mutex.withLock { prepareLocked(guard()) }

    override suspend fun detect(image: PixelImage, kinds: Set<RegionKind>): List<SensitiveRegion> = mutex.withLock {
        val guard = guard()
        if (prepareLocked(guard) != GuardModelState.Ready) {
            throw PrivacyGuardException(GuardFailure.NOT_READY, "Privacy guard models are not ready")
        }
        try {
            withContext(computeDispatcher) {
                buildList {
                    if (RegionKind.FACE in kinds) addAll(faces(image, guard))
                    if (RegionKind.PLATE in kinds) addAll(plates(image, guard))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Any runtime or decoding error means the photo was not checked: fail closed.
            throw PrivacyGuardException(GuardFailure.REDACTION_FAILED, "Detection failed: ${e.javaClass.simpleName}", e)
        }
    }

    private suspend fun guard(): PrivacyGuardSettings = settings.settings.first().privacy

    private suspend fun prepareLocked(guard: PrivacyGuardSettings): GuardModelState {
        val wanted = modelsFor(guard)
        if (wanted.isEmpty()) {
            closeAllExcept(emptySet())
            return GuardModelState.NotRequired.also { mutableState.value = it }
        }
        if (wanted.all { it.sha256 in loaded }) return GuardModelState.Ready.also { mutableState.value = it }
        val next =
            try {
                withContext(ioDispatcher) {
                    for (model in wanted) {
                        if (model.sha256 in loaded) continue
                        val file =
                            runInterruptible {
                                files.ensure(model) { mutableState.value = GuardModelState.Downloading(it) }
                            }
                        loaded[model.sha256] = sessions.open(file)
                    }
                    closeAllExcept(wanted.map { it.sha256 }.toSet())
                    // Keep both configured models on disk, so switching a kind off and on again needs no download.
                    files.prune(listOf(guard.faceModel, guard.plateModel))
                }
                GuardModelState.Ready
            } catch (e: CancellationException) {
                mutableState.value = GuardModelState.Missing
                throw e
            } catch (e: IOException) {
                // An interrupted download surfaces as an IOException; a cancelled caller gets cancellation, not Failed.
                if (!currentCoroutineContext().isActive) {
                    mutableState.value = GuardModelState.Missing
                    throw CancellationException("Model download cancelled").apply { initCause(e) }
                }
                GuardModelState.Failed(e.message ?: e.javaClass.simpleName)
            } catch (e: RuntimeException) {
                // A runtime that cannot load the model reports it this way on some devices.
                GuardModelState.Failed(e.message ?: e.javaClass.simpleName)
            }
        mutableState.value = next
        return next
    }

    private fun modelsFor(guard: PrivacyGuardSettings): List<DetectorModel> {
        if (!guard.redactPhotos) return emptyList()
        return buildList {
            if (RegionKind.FACE in guard.redact) add(guard.faceModel)
            if (RegionKind.PLATE in guard.redact) add(guard.plateModel)
        }.distinct()
    }

    private fun closeAllExcept(keep: Set<String>) {
        val stale = loaded.keys - keep
        for (key in stale) loaded.remove(key)?.close()
    }

    private fun faces(image: PixelImage, guard: PrivacyGuardSettings): List<SensitiveRegion> {
        val session = loaded.getValue(guard.faceModel.sha256)
        val whole = PixelRect(0, 0, image.width, image.height)
        val sources =
            listOf(whole) + if (maxOf(image.width, image.height) > FACE_TILE_MIN_EDGE_PX) tiles(image) else emptyList()
        val hits =
            sources.flatMap { source ->
                val input = Letterbox.of(image, YuNetFaceDecoder.INPUT_WIDTH, YuNetFaceDecoder.INPUT_HEIGHT, source)
                YuNetFaceDecoder.decode(session.run(input.tensor, input.shape), guard.faceMinScore)
                    .map { it.copy(box = input.toImage(it.box)) }
            }
        return Nms.apply(hits, NMS_IOU).map { SensitiveRegion(RegionKind.FACE, it.box, it.score) }
    }

    private fun plates(image: PixelImage, guard: PrivacyGuardSettings): List<SensitiveRegion> {
        val session = loaded.getValue(guard.plateModel.sha256)
        val sources =
            listOf(PixelRect(0, 0, image.width, image.height)) + if (guard.plateTiles) tiles(image) else emptyList()
        val hits =
            sources.flatMap { source ->
                val input = Letterbox.of(
                    image,
                    LpdYuNetPlateDecoder.INPUT_WIDTH,
                    LpdYuNetPlateDecoder.INPUT_HEIGHT,
                    source,
                )
                LpdYuNetPlateDecoder.decode(session.run(input.tensor, input.shape), guard.plateMinScore)
                    .map { it.copy(box = input.toImage(it.box)) }
            }
        return Nms.apply(hits, NMS_IOU).map { SensitiveRegion(RegionKind.PLATE, it.box, it.score) }
    }

    public companion object {
        private const val NMS_IOU = 0.3f

        /** Above this long edge a single 640 px pass shrinks small faces too far, so quarters are searched too. */
        public const val FACE_TILE_MIN_EDGE_PX: Int = 1_000

        /** Share of a tile's size by which neighbouring tiles overlap, so a plate on a seam is whole in one. */
        private const val TILE_OVERLAP = 0.15f

        /** The four quarters of [image], each grown to overlap its neighbours. */
        internal fun tiles(image: PixelImage): List<PixelRect> {
            val halfW = image.width / 2
            val halfH = image.height / 2
            val padW = (halfW * TILE_OVERLAP).toInt()
            val padH = (halfH * TILE_OVERLAP).toInt()
            if (halfW < 2 || halfH < 2) return emptyList()
            return listOf(
                PixelRect(0, 0, halfW + padW, halfH + padH),
                PixelRect(halfW - padW, 0, image.width, halfH + padH),
                PixelRect(0, halfH - padH, halfW + padW, image.height),
                PixelRect(halfW - padW, halfH - padH, image.width, image.height),
            )
        }
    }
}
