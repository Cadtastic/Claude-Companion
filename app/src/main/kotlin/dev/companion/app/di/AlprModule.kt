package dev.companion.app.di

import android.content.Context
import android.util.Log
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dev.companion.data.alpr.OverpassAlprMap
import dev.companion.data.android.alpr.AlprStorage
import dev.companion.domain.alpr.AlprWatcher
import dev.companion.domain.port.AlprAlerts
import dev.companion.domain.port.AlprCache
import dev.companion.domain.port.AlprMap
import dev.companion.domain.port.ConnectivityMonitor
import dev.companion.domain.port.GuardedFeature
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.TextToSpeech
import dev.companion.domain.power.PowerPolicy
import dev.companion.hardware.alpr.NotificationAlprAlerts
import javax.inject.Singleton

/**
 * Plate-reader camera alerts (F13, ADR-0027): a guarded feature, joined to
 * the security guard's set (ADR-0020) here rather than in GuardModule so
 * each guarded feature keeps its own wiring.
 */
@Module
@InstallIn(SingletonComponent::class)
object AlprModule {
    private const val TAG = "AlprAlerts"

    @Provides
    @Singleton
    fun alprMap(settings: SettingsRepository): AlprMap = OverpassAlprMap(settings)

    @Provides
    @Singleton
    fun alprCache(@ApplicationContext context: Context): AlprCache =
        // Never log the area; the exception type is enough to diagnose key problems.
        AlprStorage.create(context) { Log.w(TAG, "Camera cache unreadable: ${it.javaClass.simpleName}") }

    @Provides
    fun alprAlerts(@ApplicationContext context: Context): AlprAlerts = NotificationAlprAlerts(context)

    @Provides
    @IntoSet
    fun alprWatcher(
        location: LocationSource,
        map: AlprMap,
        cache: AlprCache,
        alerts: AlprAlerts,
        speech: TextToSpeech,
        connectivity: ConnectivityMonitor,
        settings: SettingsRepository,
        powerPolicy: PowerPolicy,
    ): GuardedFeature = AlprWatcher(
        location = location,
        map = map,
        cache = cache,
        alerts = alerts,
        speech = speech,
        connectivity = connectivity,
        settings = settings,
        powerTier = powerPolicy.tier,
    ) { Log.w(TAG, "Plate-reader alerts problem: ${it.javaClass.simpleName}") }
}
