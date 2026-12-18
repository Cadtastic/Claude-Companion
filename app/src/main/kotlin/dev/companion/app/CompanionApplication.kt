package dev.companion.app

import android.app.Application
import android.os.SystemClock
import android.widget.Toast
import dagger.hilt.android.HiltAndroidApp
import dev.companion.app.di.ApplicationScope
import dev.companion.app.panic.PanicService
import dev.companion.domain.network.OutboxDrainer
import dev.companion.domain.panic.PanicButton
import dev.companion.domain.panic.TriggerResult
import dev.companion.domain.port.HardwareInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class CompanionApplication : Application() {
    @Inject lateinit var outboxDrainer: OutboxDrainer

    @Inject lateinit var panic: PanicButton

    @Inject lateinit var hardware: HardwareInput

    @Inject
    @ApplicationScope
    lateinit var applicationScope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        // The launcher is the HOME app and rarely stops, so the offline queue drains for as long as it
        // runs (F7, ADR-0018). Nothing is sent while the process is dead; the queue waits on disk.
        applicationScope.launch { outboxDrainer.run() }
        // Panic button (F17, ADR-0023): the trigger works on every screen, an alert interrupted by a restart
        // carries on, and a foreground service keeps it going with the screen off.
        applicationScope.launch { panic.resume() }
        applicationScope.launch {
            panic.watch(hardware.events, SystemClock::uptimeMillis) { result ->
                if (result == TriggerResult.NOT_SET_UP) {
                    launch(Dispatchers.Main) {
                        Toast.makeText(this@CompanionApplication, "Panic button not set up", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        applicationScope.launch { panic.running.collect { if (it) PanicService.start(this@CompanionApplication) } }
    }
}
