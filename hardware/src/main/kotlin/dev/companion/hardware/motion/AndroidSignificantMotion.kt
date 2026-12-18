package dev.companion.hardware.motion

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import dev.companion.domain.port.MotionTrigger
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Android's significant-motion sensor (ADR-0019): a one-shot wake-up trigger
 * that fires when the user starts walking or riding. It runs in the sensor
 * hub, so arming it costs almost nothing; the system disarms it after it fires.
 */
class AndroidSignificantMotion(context: Context) : MotionTrigger {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)

    override val available: Boolean get() = sensor != null

    override suspend fun awaitMotion() {
        val manager = sensors ?: return
        val trigger = sensor ?: return
        suspendCancellableCoroutine { continuation ->
            val listener =
                object : TriggerEventListener() {
                    override fun onTrigger(event: TriggerEvent) {
                        if (continuation.isActive) continuation.resume(Unit)
                    }
                }
            if (!manager.requestTriggerSensor(listener, trigger)) {
                // Could not arm: carry on as if the device moved, so the watcher never stalls.
                continuation.resume(Unit)
                return@suspendCancellableCoroutine
            }
            continuation.invokeOnCancellation { manager.cancelTriggerSensor(listener, trigger) }
        }
    }
}
