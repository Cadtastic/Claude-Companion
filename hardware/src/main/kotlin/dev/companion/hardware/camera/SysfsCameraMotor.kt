package dev.companion.hardware.camera

import android.util.Log
import dev.companion.domain.model.CameraMotorSettings
import dev.companion.domain.model.CameraPosition
import dev.companion.domain.port.CameraMotor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Turns the R1's rotating camera by writing to its motor's sysfs node
 * (docs/features.md#f2-look-p0).
 *
 * A normal app cannot write sysfs on a stock or hardened GSI, so on most
 * setups this reports `false` and the camera stays where it is. It never
 * runs `su`: rooting conflicts with the hardening baseline (ADR-0006), so a
 * forker who wants motor control grants write access to the node themselves.
 */
class SysfsCameraMotor(
    private val settings: Flow<CameraMotorSettings?>,
    private val fileFor: (String) -> File = ::File,
    private val onUnavailable: (path: String, cause: Exception) -> Unit = { path, cause ->
        Log.w(TAG, "Camera motor not writable at $path; leaving the camera where it is", cause)
    },
) : CameraMotor {
    @Volatile
    private var warned = false

    // Moves run one at a time, in call order, so a quick open-then-close always ends stowed.
    private val order = Mutex()

    override suspend fun move(position: CameraPosition): Boolean = order.withLock {
        val motor = settings.first() ?: return@withLock false
        withContext(Dispatchers.IO + NonCancellable) {
            try {
                fileFor(motor.sysfsPath).writeText(motor.valueFor(position))
                true
            } catch (e: IOException) {
                warnOnce(motor.sysfsPath, e)
                false
            } catch (e: SecurityException) {
                warnOnce(motor.sysfsPath, e)
                false
            }
        }
    }

    /** Reported once per process: the node's permissions do not change while the launcher runs. */
    private fun warnOnce(path: String, e: Exception) {
        if (warned) return
        warned = true
        onUnavailable(path, e)
    }

    private companion object {
        const val TAG = "CameraMotor"
    }
}
