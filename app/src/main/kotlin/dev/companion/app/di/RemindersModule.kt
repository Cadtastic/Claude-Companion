package dev.companion.app.di

import android.content.Context
import android.util.Log
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.companion.data.android.reminders.ReminderStorage
import dev.companion.data.reminders.ClaudeReminderInterpreter
import dev.companion.domain.hardware.SimulatedButtonSource
import dev.companion.domain.port.ApiKeyStatus
import dev.companion.domain.port.HardwareInput
import dev.companion.domain.port.LlmGateway
import dev.companion.domain.port.LocationReminderStore
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.MotionTrigger
import dev.companion.domain.port.PowerMonitor
import dev.companion.domain.port.ReminderAlerts
import dev.companion.domain.port.ReminderInterpreter
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.SpeechToText
import dev.companion.domain.port.TextToSpeech
import dev.companion.domain.power.PowerPolicy
import dev.companion.domain.reminders.GeofenceMonitor
import dev.companion.domain.reminders.HandleReminderCommand
import dev.companion.domain.reminders.ReminderVoice
import dev.companion.domain.speech.Dictation
import dev.companion.feature.reminders.RemindersViewModel
import dev.companion.hardware.location.AndroidLocationSource
import dev.companion.hardware.location.NotificationReminderAlerts
import dev.companion.hardware.motion.AndroidSignificantMotion
import javax.inject.Singleton

/** Location reminders (F11, ADR-0017). Kept apart from AppModule so features stay easy to find. */
@Module
@InstallIn(SingletonComponent::class)
object RemindersModule {
    private const val TAG = "LocationReminders"

    @Provides
    @Singleton
    fun locationReminderStore(@ApplicationContext context: Context): LocationReminderStore =
        // Never log places or reminder text; the exception type is enough to diagnose key problems.
        ReminderStorage.create(context) { Log.w(TAG, "Places unreadable: ${it.javaClass.simpleName}") }

    @Provides
    @Singleton
    fun locationSource(@ApplicationContext context: Context): LocationSource = AndroidLocationSource(context)

    // Significant motion resumes the watcher after a still pause (ADR-0019).
    @Provides
    @Singleton
    fun motionTrigger(@ApplicationContext context: Context): MotionTrigger = AndroidSignificantMotion(context)

    @Provides
    fun reminderInterpreter(llm: LlmGateway): ReminderInterpreter = ClaudeReminderInterpreter(llm)

    @Provides
    fun reminderAlerts(@ApplicationContext context: Context): ReminderAlerts = NotificationReminderAlerts(context)

    @Provides
    fun geofenceMonitor(
        store: LocationReminderStore,
        location: LocationSource,
        power: PowerMonitor,
        alerts: ReminderAlerts,
        settings: SettingsRepository,
        speech: TextToSpeech,
        powerPolicy: PowerPolicy,
        motion: MotionTrigger,
    ): GeofenceMonitor = GeofenceMonitor(store, location, power, alerts, settings, speech, powerPolicy.tier, motion) {
        Log.w(TAG, "Location watcher problem: ${it.javaClass.simpleName}")
    }

    @Provides
    fun handleReminderCommand(store: LocationReminderStore, location: LocationSource): HandleReminderCommand =
        HandleReminderCommand(store, location)

    // Built here rather than with @HiltViewModel so :feature-reminders needs no DI framework.
    @Provides
    fun remindersViewModel(
        hardware: HardwareInput,
        simulated: SimulatedButtonSource,
        speechToText: SpeechToText,
        interpreter: ReminderInterpreter,
        handle: HandleReminderCommand,
        store: LocationReminderStore,
        location: LocationSource,
        settings: SettingsRepository,
        apiKey: ApiKeyStatus,
    ): RemindersViewModel = RemindersViewModel(hardware, store, location, simulated, apiKey) { scope ->
        ReminderVoice(Dictation(speechToText), interpreter, handle, store, settings, scope)
    }
}
