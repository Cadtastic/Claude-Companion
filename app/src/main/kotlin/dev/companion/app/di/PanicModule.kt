package dev.companion.app.di

import android.content.Context
import android.util.Log
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.companion.data.android.panic.PanicStorage
import dev.companion.data.panic.HttpPanicSender
import dev.companion.data.panic.Pbkdf2PinHasher
import dev.companion.domain.panic.DuressWipe
import dev.companion.domain.panic.PanicButton
import dev.companion.domain.port.CalendarAccountStore
import dev.companion.domain.port.CaptureDestinationStore
import dev.companion.domain.port.CaptureInbox
import dev.companion.domain.port.CodeHostTokenStore
import dev.companion.domain.port.LocationReminderStore
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.PanicFeedback
import dev.companion.domain.port.PanicSender
import dev.companion.domain.port.PanicStore
import dev.companion.domain.port.PinHasher
import dev.companion.domain.port.PowerMonitor
import dev.companion.domain.port.SecretStore
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.ToolServerStore
import dev.companion.domain.usecase.ClearHistory
import dev.companion.feature.panic.PanicViewModel
import dev.companion.hardware.panic.VibratorPanicFeedback
import kotlinx.coroutines.CoroutineScope
import javax.inject.Singleton

/** Panic and duress button (F17, ADR-0023). Kept apart from AppModule so features stay easy to find. */
@Module
@InstallIn(SingletonComponent::class)
object PanicModule {
    private const val TAG = "Panic"

    @Provides
    @Singleton
    fun panicStore(@ApplicationContext context: Context): PanicStore =
        // Never log contacts, URLs or PINs; the exception type is enough to diagnose key problems.
        PanicStorage.create(context) { Log.w(TAG, "Panic setup unreadable: ${it.javaClass.simpleName}") }

    @Provides
    fun panicSender(): PanicSender = HttpPanicSender()

    @Provides
    fun pinHasher(): PinHasher = Pbkdf2PinHasher()

    @Provides
    fun panicFeedback(@ApplicationContext context: Context): PanicFeedback = VibratorPanicFeedback(context)

    /**
     * What a duress PIN erases when the user turned that on: every store's own clear, most of which
     * destroy their Keystore key. The panic store is left alone so the alert keeps going.
     */
    @Provides
    fun duressWipe(
        clearHistory: ClearHistory,
        captures: CaptureInbox,
        captureDestinations: CaptureDestinationStore,
        reminders: LocationReminderStore,
        tools: ToolServerStore,
        codeHostTokens: CodeHostTokenStore,
        calendar: CalendarAccountStore,
        secrets: SecretStore,
    ): DuressWipe = DuressWipe(
        steps =
        listOf(
            { clearHistory() },
            { captures.clearAll() },
            { captureDestinations.clear() },
            { reminders.clearAll() },
            { tools.save(emptyList()) },
            { codeHostTokens.clear() },
            { calendar.clear() },
            // Last: without the key the launcher returns to its first-run screen.
            { secrets.clearApiKey() },
        ),
        onError = { Log.w(TAG, "Wipe step failed: ${it.javaClass.simpleName}") },
    )

    @Provides
    @Singleton
    fun panicButton(
        store: PanicStore,
        sender: PanicSender,
        hasher: PinHasher,
        location: LocationSource,
        power: PowerMonitor,
        settings: SettingsRepository,
        feedback: PanicFeedback,
        wipe: DuressWipe,
        @ApplicationScope scope: CoroutineScope,
    ): PanicButton = PanicButton(
        store = store,
        sender = sender,
        hasher = hasher,
        location = location,
        power = power,
        settings = settings,
        feedback = feedback,
        wipe = wipe,
        scope = scope,
        now = System::currentTimeMillis,
        onError = { Log.w(TAG, "Panic problem: ${it.javaClass.simpleName}") },
    )

    // Built here rather than with @HiltViewModel so :feature-panic needs no DI framework.
    @Provides
    fun panicViewModel(button: PanicButton, location: LocationSource): PanicViewModel = PanicViewModel(button, location)
}
