package dev.companion.hardware.motion

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import dev.companion.domain.model.AccelerationSample
import dev.companion.domain.port.Accelerometer
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import java.util.concurrent.TimeUnit

/**
 * The device accelerometer (F4, ADR-0012). The listener is registered only
 * while [samples] is collected, at the requested rate, with the sensor hub
 * allowed to batch readings for `maxReportLatencyMs` to save power.
 */
class AndroidAccelerometer(context: Context) : Accelerometer {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    override val available: Boolean get() = sensor != null

    override fun samples(samplingPeriodMs: Long, maxReportLatencyMs: Long): Flow<AccelerationSample> {
        val manager = sensors ?: return emptyFlow()
        val accelerometer = sensor ?: return emptyFlow()
        return callbackFlow {
            val listener =
                object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        val values = event.values
                        trySend(
                            AccelerationSample(
                                x = values[0],
                                y = values[1],
                                z = values[2],
                                timestampMs = TimeUnit.NANOSECONDS.toMillis(event.timestamp),
                            ),
                        )
                    }

                    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
                }
            val registered =
                manager.registerListener(
                    listener,
                    accelerometer,
                    TimeUnit.MILLISECONDS.toMicros(samplingPeriodMs).toInt(),
                    TimeUnit.MILLISECONDS.toMicros(maxReportLatencyMs).toInt(),
                )
            if (!registered) close()
            awaitClose { manager.unregisterListener(listener) }
        }.buffer(SAMPLE_BUFFER)
    }

    private companion object {
        // A batch from the sensor hub arrives at once; keep it rather than dropping the middle.
        const val SAMPLE_BUFFER = 64
    }
}
