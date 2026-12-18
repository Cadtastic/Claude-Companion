package dev.companion.app.di

import android.content.Context
import android.util.Log
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import dev.companion.data.android.guard.GuardStorage
import dev.companion.domain.guard.GuardPolicy
import dev.companion.domain.guard.GuardRuntime
import dev.companion.domain.guard.HomeDetector
import dev.companion.domain.model.GuardSettings
import dev.companion.domain.port.BluetoothPresence
import dev.companion.domain.port.GuardStore
import dev.companion.domain.port.GuardedFeature
import dev.companion.domain.port.HardwareInput
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.WifiPresence
import dev.companion.domain.power.PowerPolicy
import dev.companion.feature.guard.GuardViewModel
import dev.companion.hardware.guard.AndroidBluetoothPresence
import dev.companion.hardware.guard.AndroidWifiPresence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Singleton

/**
 * The security guard (F12, ADR-0020): the master switch for battery-heavy
 * privacy and security features. A guarded feature joins by binding itself
 * into the set, for example:
 *
 * ```
 * @Binds @IntoSet abstract fun alpr(feature: AlprAlerts): GuardedFeature
 * ```
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class GuardFeaturesModule {
    /** Declares the set so the guard works, doing nothing, before any feature is bound. */
    @Multibinds
    abstract fun guardedFeatures(): Set<GuardedFeature>
}

@Module
@InstallIn(SingletonComponent::class)
object GuardModule {
    private const val TAG = "SecurityGuard"

    @Provides
    @Singleton
    fun guardStore(@ApplicationContext context: Context): GuardStore =
        // Never log the home; the exception type is enough to diagnose key problems.
        GuardStorage.create(context) { Log.w(TAG, "Guard state unreadable: ${it.javaClass.simpleName}") }

    @Provides
    @Singleton
    fun wifiPresence(@ApplicationContext context: Context): WifiPresence = AndroidWifiPresence(context)

    @Provides
    @Singleton
    fun bluetoothPresence(
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
    ): BluetoothPresence = AndroidBluetoothPresence(context, scope)

    private fun guardSettings(settings: SettingsRepository): Flow<GuardSettings> =
        settings.settings.map { it.guard }.distinctUntilChanged()

    @Provides
    @Singleton
    fun guardPolicy(
        store: GuardStore,
        wifi: WifiPresence,
        bluetooth: BluetoothPresence,
        location: LocationSource,
        powerPolicy: PowerPolicy,
        settings: SettingsRepository,
        @ApplicationScope scope: CoroutineScope,
    ): GuardPolicy {
        val config = guardSettings(settings)
        val detector = HomeDetector(store, wifi, bluetooth, location, config)
        // Shared, so the service, the runtime and the screen run one home detection between them.
        return GuardPolicy(store, detector, powerPolicy.tier, config, scope)
    }

    @Provides
    @Singleton
    fun guardRuntime(
        policy: GuardPolicy,
        features: Set<@JvmSuppressWildcards GuardedFeature>,
        settings: SettingsRepository,
    ): GuardRuntime = GuardRuntime(policy, features, guardSettings(settings)) { id, error ->
        Log.w(TAG, "Guarded feature $id stopped: ${error.javaClass.simpleName}")
    }

    // Built here rather than with @HiltViewModel so :feature-guard needs no DI framework.
    @Provides
    fun guardViewModel(
        hardware: HardwareInput,
        store: GuardStore,
        policy: GuardPolicy,
        wifi: WifiPresence,
        bluetooth: BluetoothPresence,
        location: LocationSource,
        settings: SettingsRepository,
        features: Set<@JvmSuppressWildcards GuardedFeature>,
    ): GuardViewModel = GuardViewModel(
        hardware,
        store,
        policy,
        wifi,
        bluetooth,
        location,
        guardSettings(settings),
        features.map { it.id }.sorted(),
    )
}
