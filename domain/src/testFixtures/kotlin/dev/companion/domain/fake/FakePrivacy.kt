package dev.companion.domain.fake

import dev.companion.domain.model.GuardFailure
import dev.companion.domain.model.GuardModelState
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.PixelImage
import dev.companion.domain.model.PrivacyGuardException
import dev.companion.domain.model.RegionKind
import dev.companion.domain.model.SensitiveRegion
import dev.companion.domain.port.ImageCodec
import dev.companion.domain.port.SensitivePlaceMarks
import dev.companion.domain.port.SensitiveRegionDetector
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException

/**
 * Decodes any photo to a [width] × [height] grey image and encodes by
 * recording the image and returning [encoded]. Set [failDecode] to simulate
 * an unreadable photo.
 */
class FakeImageCodec(
    private val width: Int = 8,
    private val height: Int = 8,
    private val encoded: ImageBytes = ImageBytes(byteArrayOf(9, 9), "image/jpeg"),
) : ImageCodec {
    var failDecode: Boolean = false
    val encodedImages = mutableListOf<PixelImage>()
    val qualities = mutableListOf<Int>()

    override suspend fun decode(image: ImageBytes): PixelImage {
        if (failDecode) throw IOException("unreadable")
        return PixelImage(width, height, IntArray(width * height) { GREY })
    }

    override suspend fun encode(image: PixelImage, jpegQuality: Int): ImageBytes {
        encodedImages += image
        qualities += jpegQuality
        return encoded
    }

    companion object {
        const val GREY: Int = 0xFF808080.toInt()
    }
}

/** Reports [prepareResult] and returns [regions]; records the kinds asked for. */
class FakeRegionDetector(
    var regions: List<SensitiveRegion> = emptyList(),
    var prepareResult: GuardModelState = GuardModelState.Ready,
) : SensitiveRegionDetector {
    override val state: MutableStateFlow<GuardModelState> = MutableStateFlow(GuardModelState.Missing)
    val requests = mutableListOf<Set<RegionKind>>()
    var prepares: Int = 0
        private set

    override suspend fun prepare(): GuardModelState {
        prepares++
        state.value = prepareResult
        return prepareResult
    }

    override suspend fun detect(image: PixelImage, kinds: Set<RegionKind>): List<SensitiveRegion> {
        if (prepareResult != GuardModelState.Ready) throw PrivacyGuardException(GuardFailure.NOT_READY)
        requests += kinds
        return regions
    }
}

class InMemorySensitivePlaceMarks(initial: Set<String> = emptySet()) : SensitivePlaceMarks {
    override val marked: MutableStateFlow<Set<String>> = MutableStateFlow(initial)

    override suspend fun mark(placeId: String, sensitive: Boolean) {
        marked.value = if (sensitive) marked.value + placeId else marked.value - placeId
    }

    override suspend fun clearAll() {
        marked.value = emptySet()
    }
}
