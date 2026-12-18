package dev.companion.hardware.power

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import dev.companion.domain.model.PowerStatus
import dev.companion.domain.port.PowerMonitor
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Charger and battery state from the sticky `ACTION_BATTERY_CHANGED` broadcast
 * (F6). Registering returns the current state at once, and the system sends a
 * new one whenever the plug or the level changes, so nothing is polled. The
 * receiver lives only while the flow is collected.
 */
class AndroidPowerMonitor(private val context: Context) : PowerMonitor {
    override val status: Flow<PowerStatus> =
        callbackFlow {
            val receiver =
                object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        trySend(intent.toPowerStatus())
                    }
                }
            // System broadcasts still reach a not-exported receiver.
            val sticky =
                context.registerReceiver(
                    receiver,
                    IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                    Context.RECEIVER_NOT_EXPORTED,
                )
            sticky?.let { trySend(it.toPowerStatus()) }
            awaitClose { context.unregisterReceiver(receiver) }
        }.conflate().distinctUntilChanged()

    private fun Intent.toPowerStatus(): PowerStatus {
        val plugged = getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val level = getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percent = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else null
        return PowerStatus(charging = plugged, batteryPercent = percent)
    }
}
