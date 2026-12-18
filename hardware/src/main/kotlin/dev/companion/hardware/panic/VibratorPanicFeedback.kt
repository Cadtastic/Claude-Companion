package dev.companion.hardware.panic

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import dev.companion.domain.port.PanicFeedback

/**
 * Vibration cues for the panic button (F17): a tick per countdown second, a
 * long double buzz once the first alert reaches someone, and a short buzz
 * when it stops. Does nothing on hardware without a vibrator. Discreet mode
 * never calls it (ADR-0023).
 */
class VibratorPanicFeedback(context: Context) : PanicFeedback {
    private val vibrator: Vibrator? =
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator?.takeIf { it.hasVibrator() }

    override fun countdownTick() = vibrate(VibrationEffect.createOneShot(TICK_MS, VibrationEffect.DEFAULT_AMPLITUDE))

    override fun sent() = vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 150, 400), -1))

    override fun stopped() = vibrate(VibrationEffect.createOneShot(STOP_MS, VibrationEffect.DEFAULT_AMPLITUDE))

    private fun vibrate(effect: VibrationEffect) {
        try {
            vibrator?.vibrate(effect)
        } catch (e: SecurityException) {
            Log.w(TAG, "Vibration not allowed: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TAG = "Panic"
        const val TICK_MS = 60L
        const val STOP_MS = 150L
    }
}
