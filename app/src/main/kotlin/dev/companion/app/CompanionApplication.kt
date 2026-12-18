package dev.companion.app

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import dev.companion.app.di.ApplicationScope
import dev.companion.domain.network.OutboxDrainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class CompanionApplication : Application() {
    @Inject lateinit var outboxDrainer: OutboxDrainer

    @Inject
    @ApplicationScope
    lateinit var applicationScope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        // The launcher is the HOME app and rarely stops, so the offline queue drains for as long as it
        // runs (F7, ADR-0018). Nothing is sent while the process is dead; the queue waits on disk.
        applicationScope.launch { outboxDrainer.run() }
    }
}
