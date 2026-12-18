package dev.companion.domain.privacy

import dev.companion.domain.model.GuardFailure
import dev.companion.domain.model.GuardModelState
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.PrivacyGuardException
import dev.companion.domain.port.ImageCodec
import dev.companion.domain.port.SensitiveRegionDetector
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * Hides faces and plates in a photo before it leaves the device (F16,
 * ADR-0022). Fails closed: if the photo cannot be checked, it is not returned.
 */
public class PhotoRedactor(
    private val settings: SettingsRepository,
    private val detector: SensitiveRegionDetector,
    private val codec: ImageCodec,
) {
    /** Installs and loads the models ahead of the first photo. Never throws for a failed download. */
    public suspend fun prepare(): GuardModelState = detector.prepare()

    /**
     * [photo] with every detected region hidden, or [photo] itself when the
     * guard is off or nothing was found.
     *
     * @throws PrivacyGuardException when the models are not ready or the photo
     *   cannot be read.
     */
    public suspend fun redact(photo: ImageBytes): ImageBytes {
        val current = settings.settings.first()
        val guard = current.privacy
        if (!guard.redactPhotos || guard.redact.isEmpty()) return photo
        if (detector.prepare() != GuardModelState.Ready) {
            throw PrivacyGuardException(GuardFailure.NOT_READY, "Privacy guard models are not ready")
        }
        val pixels =
            try {
                codec.decode(photo)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw PrivacyGuardException(GuardFailure.REDACTION_FAILED, "Photo could not be read", e)
            }
        val regions = detector.detect(pixels, guard.redact).filter { it.kind in guard.redact }
        if (regions.isEmpty()) return photo
        val hidden = Redaction.apply(pixels, regions, guard.style, guard.marginPercent)
        return try {
            codec.encode(hidden, current.camera.jpegQuality)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw PrivacyGuardException(GuardFailure.REDACTION_FAILED, "Photo could not be encoded", e)
        }
    }
}
