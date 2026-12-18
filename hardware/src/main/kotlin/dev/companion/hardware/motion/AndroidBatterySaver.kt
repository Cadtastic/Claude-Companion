package dev.companion.hardware.motion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import dev.companion.domain.port.BatterySaver
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Follows the system battery saver through its change broadcast. */
class AndroidBatterySaver(private val context: Context) : BatterySaver {
    override val active: Flow<Boolean> =
        callbackFlow {
            val power = context.getSystemService(PowerManager::class.java)
            val receiver =
                object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        trySend(power?.isPowerSaveMode == true)
                    }
                }
            trySend(power?.isPowerSaveMode == true)
            // A system broadcast: it still arrives with RECEIVER_NOT_EXPORTED, and other apps cannot fake it.
            context.registerReceiver(
                receiver,
                IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                Context.RECEIVER_NOT_EXPORTED,
            )
            awaitClose { context.unregisterReceiver(receiver) }
        }.distinctUntilChanged()
}
