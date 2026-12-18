package dev.companion.domain.port

import dev.companion.domain.model.GuardModelState
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.PixelImage
import dev.companion.domain.model.RegionKind
import dev.companion.domain.model.SensitiveRegion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.io.Closeable
import java.io.File
import java.io.IOException

/** Turns encoded photos into pixels and back, on the device (F16). */
public interface ImageCodec {
    /** @throws java.io.IOException when [image] cannot be decoded. */
    public suspend fun decode(image: ImageBytes): PixelImage

    /** Encodes as a fresh JPEG with no metadata. */
    public suspend fun encode(image: PixelImage, jpegQuality: Int): ImageBytes
}

/**
 * Finds faces and plates with models that run on the device (ADR-0022).
 * Pixels never leave the device through this port.
 */
public interface SensitiveRegionDetector {
    public val state: StateFlow<GuardModelState>

    /** Installs and loads the models for the current settings, if needed; returns the resulting state. */
    public suspend fun prepare(): GuardModelState

    /**
     * Regions of [kinds] found in [image], in its pixel coordinates.
     *
     * @throws dev.companion.domain.model.PrivacyGuardException when the models
     *   are not ready or inference fails: an unchecked photo must not pass.
     */
    public suspend fun detect(image: PixelImage, kinds: Set<RegionKind>): List<SensitiveRegion>
}

/**
 * Which saved places (F11) are sensitive. Holds place IDs only; the places
 * themselves stay in the encrypted reminder store.
 */
public interface SensitivePlaceMarks {
    public val marked: Flow<Set<String>>

    public suspend fun mark(placeId: String, sensitive: Boolean)

    public suspend fun clearAll()
}

/**
 * One loaded detection model. The runtime (ONNX Runtime on Android) lives in
 * :hardware; everything around it, from resizing to decoding, is plain JVM
 * code in :data so it can be tested without a device (ADR-0022).
 */
public interface TensorSession : Closeable {
    /** Runs the model on one float tensor of [shape]; returns every output, flattened row-major, by name. */
    @Throws(IOException::class)
    public fun run(input: FloatArray, shape: LongArray): Map<String, FloatArray>
}

/** Loads a model file into a [TensorSession]. Blocking. */
public fun interface TensorSessionFactory {
    @Throws(IOException::class)
    public fun open(model: File): TensorSession
}
