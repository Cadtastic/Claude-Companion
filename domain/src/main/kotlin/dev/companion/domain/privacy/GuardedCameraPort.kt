package dev.companion.domain.privacy

import dev.companion.domain.model.CameraException
import dev.companion.domain.model.CameraFailure
import dev.companion.domain.model.GuardedSense
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.PlaceVerdict
import dev.companion.domain.model.PrivacyGuardException
import dev.companion.domain.port.CameraPort

/**
 * The camera, behind the privacy guard (F16, ADR-0022). Every consumer of
 * [CameraPort] gets this one, so no feature can forget it:
 *
 * - inside a sensitive place the camera is not even opened;
 * - every photo has its faces and plates hidden before it is returned, so
 *   what Claude sees, what the offline queue keeps and what history saves are
 *   all the redacted photo;
 * - a photo that cannot be checked is never returned.
 */
public class GuardedCameraPort(
    private val camera: CameraPort,
    private val places: SensitivePlaceCheck,
    private val redactor: PhotoRedactor,
) : CameraPort {
    override suspend fun prepare() {
        refuseIfBlocked()
        camera.prepare()
        // Fetches the models while the user aims; a failure here shows up on capture instead.
        redactor.prepare()
    }

    override suspend fun capture(): ImageBytes {
        refuseIfBlocked()
        val photo = camera.capture()
        return try {
            redactor.redact(photo)
        } catch (e: PrivacyGuardException) {
            throw CameraException(CameraFailure.PRIVACY_GUARD_NOT_READY, e.message, e)
        }
    }

    override fun release(): Unit = camera.release()

    private suspend fun refuseIfBlocked() {
        val verdict = places.check(GuardedSense.CAMERA)
        if (verdict is PlaceVerdict.Blocked) {
            camera.release()
            throw CameraException(CameraFailure.BLOCKED_HERE, "Camera is off in a sensitive place")
        }
    }
}
