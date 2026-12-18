package dev.companion.app.di

import android.content.Context
import android.util.Log
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dev.companion.data.android.trackers.TrackerStorage
import dev.companion.domain.port.GuardedFeature
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.TrackerIgnoreStore
import dev.companion.domain.power.PowerPolicy
import dev.companion.domain.trackers.UnknownTrackerWatch
import dev.companion.feature.trackers.TrackersViewModel
import dev.companion.hardware.trackers.AndroidTrackerScanner
import dev.companion.hardware.trackers.DultSoundPlayer
import dev.companion.hardware.trackers.NotificationTrackerAlerts
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Singleton

/**
 * Unknown tracker detection (F14, ADR-0026). The watch joins the security
 * guard's set of guarded features (ADR-0020), so the master switch and the
 * `guard.json` `features.trackers` entry turn it on and off.
 */
@Module
@InstallIn(SingletonComponent::class)
object TrackersModule {
    private const val TAG = "UnknownTrackers"

    @Provides
    @Singleton
    fun trackerIgnoreStore(@ApplicationContext context: Context): TrackerIgnoreStore =
        // Never log addresses; the exception type is enough to diagnose key problems.
        TrackerStorage.create(context) { Log.w(TAG, "Ignored trackers unreadable: ${it.javaClass.simpleName}") }

    @Provides
    @Singleton
    fun unknownTrackerWatch(
        @ApplicationContext context: Context,
        location: LocationSource,
        ignores: TrackerIgnoreStore,
        powerPolicy: PowerPolicy,
        settings: SettingsRepository,
    ): UnknownTrackerWatch = UnknownTrackerWatch(
        scanner = AndroidTrackerScanner(context),
        location = location,
        alerts = NotificationTrackerAlerts(context),
        ignoreStore = ignores,
        sound = DultSoundPlayer(context),
        powerTier = powerPolicy.tier,
        settings = settings.settings.map { it.trackers }.distinctUntilChanged(),
        onError = { Log.w(TAG, "Tracker watch: ${it.javaClass.simpleName}") },
    )

    @Provides
    @IntoSet
    fun trackersGuardedFeature(watch: UnknownTrackerWatch): GuardedFeature = watch

    // Built here rather than with @HiltViewModel so :feature-trackers needs no DI framework.
    @Provides
    fun trackersViewModel(watch: UnknownTrackerWatch): TrackersViewModel = TrackersViewModel(watch)
}
