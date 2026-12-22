package dev.companion.app.di

import android.content.Context
import android.os.SystemClock
import android.util.Log
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.companion.data.android.AssetConfigSource
import dev.companion.data.android.DataStoreModeSelectionStore
import dev.companion.data.android.DataStoreSettingsOverrideStore
import dev.companion.data.android.DataStoreTextScaleStore
import dev.companion.data.android.KeystoreCalendarAccountStore
import dev.companion.data.android.KeystoreCodeHostTokenStore
import dev.companion.data.android.KeystoreSecretStore
import dev.companion.data.android.capture.CaptureStorage
import dev.companion.data.android.capture.KeystoreCaptureDestinationStore
import dev.companion.data.android.history.HistoryStorage
import dev.companion.data.android.network.OutboxStorage
import dev.companion.data.android.secretsDataStore
import dev.companion.data.android.settingsDataStore
import dev.companion.data.android.tools.KeystoreToolServerStore
import dev.companion.data.anthropic.AnthropicLlmGateway
import dev.companion.data.calendar.ConfiguredCalendarSource
import dev.companion.data.capture.ClaudeCaptureOrganizer
import dev.companion.data.capture.WebhookCaptureSink
import dev.companion.data.config.LayeredSettingsRepository
import dev.companion.data.config.SettingsOverrideStore
import dev.companion.data.conversation.InMemoryConversationRepository
import dev.companion.data.devpager.GitHubCodeHost
import dev.companion.data.history.SwitchableConversationRepository
import dev.companion.data.speech.DownloadingSpeechModelRepository
import dev.companion.data.tools.StreamableHttpToolServerClient
import dev.companion.domain.capture.LocalListSink
import dev.companion.domain.capture.VoiceCapture
import dev.companion.domain.devpager.AskAboutCheck
import dev.companion.domain.devpager.DevPager
import dev.companion.domain.display.TextSize
import dev.companion.domain.dock.DockDashboard
import dev.companion.domain.dock.GenerateBrief
import dev.companion.domain.duet.DuetPager
import dev.companion.domain.hardware.GestureHardwareInput
import dev.companion.domain.hardware.SimulatedButtonSource
import dev.companion.domain.mode.ModeDial
import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.model.PowerStatus
import dev.companion.domain.motion.MotionGestures
import dev.companion.domain.motion.QuietAwareTextToSpeech
import dev.companion.domain.network.DataSaverSettingsRepository
import dev.companion.domain.network.NetworkPolicy
import dev.companion.domain.network.OfflineQueue
import dev.companion.domain.network.OutboxDrainer
import dev.companion.domain.port.Accelerometer
import dev.companion.domain.port.ApiKeyStatus
import dev.companion.domain.port.BatterySaver
import dev.companion.domain.port.CalendarAccountStore
import dev.companion.domain.port.CalendarSource
import dev.companion.domain.port.CameraMotor
import dev.companion.domain.port.CameraPort
import dev.companion.domain.port.CaptureDestinationStore
import dev.companion.domain.port.CaptureInbox
import dev.companion.domain.port.CaptureOrganizer
import dev.companion.domain.port.CodeHost
import dev.companion.domain.port.CodeHostTokenStore
import dev.companion.domain.port.ConnectivityMonitor
import dev.companion.domain.port.ConversationRepository
import dev.companion.domain.port.DuetBridge
import dev.companion.domain.port.DuetNotificationCenter
import dev.companion.domain.port.HardwareInput
import dev.companion.domain.port.LinkOpener
import dev.companion.domain.port.LlmGateway
import dev.companion.domain.port.ModeSelectionStore
import dev.companion.domain.port.NotificationSilencer
import dev.companion.domain.port.Outbox
import dev.companion.domain.port.PowerMonitor
import dev.companion.domain.port.SecretStore
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.SpeechModelRepository
import dev.companion.domain.port.SpeechToText
import dev.companion.domain.port.TextScaleStore
import dev.companion.domain.port.TextToSpeech
import dev.companion.domain.port.ToolServerClient
import dev.companion.domain.port.ToolServerStore
import dev.companion.domain.power.PowerPolicy
import dev.companion.domain.privacy.GuardedCameraPort
import dev.companion.domain.privacy.GuardedSpeechToText
import dev.companion.domain.privacy.PhotoRedactor
import dev.companion.domain.privacy.SensitivePlaceCheck
import dev.companion.domain.speech.Dictation
import dev.companion.domain.tools.ToolCatalog
import dev.companion.domain.usecase.AskClaude
import dev.companion.domain.usecase.ClearHistory
import dev.companion.domain.usecase.DescribeImage
import dev.companion.feature.capture.CaptureSetupViewModel
import dev.companion.feature.capture.CaptureViewModel
import dev.companion.feature.look.LookViewModel
import dev.companion.hardware.AndroidKeyInputSource
import dev.companion.hardware.camera.CameraXCameraPort
import dev.companion.hardware.camera.SysfsCameraMotor
import dev.companion.hardware.capture.EmailIntentCaptureSink
import dev.companion.hardware.devpager.BrowserLinkOpener
import dev.companion.hardware.duet.AndroidDuetBridge
import dev.companion.hardware.duet.AndroidDuetNotificationCenter
import dev.companion.hardware.motion.AndroidAccelerometer
import dev.companion.hardware.motion.AndroidBatterySaver
import dev.companion.hardware.motion.AndroidNotificationSilencer
import dev.companion.hardware.network.AndroidConnectivityMonitor
import dev.companion.hardware.power.AndroidPowerMonitor
import dev.companion.hardware.speech.AndroidTextToSpeech
import dev.companion.hardware.speech.AudioRecordPcmSource
import dev.companion.hardware.speech.VoskSpeechToText
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import javax.inject.Qualifier
import javax.inject.Singleton

/** Process-wide scope for long-lived flows (settings, hardware). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

/**
 * Composition root (ARD §4). The only place that knows which adapter backs each
 * domain port; swap a binding here to port to another device or to test a fake.
 */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    private const val TAG = "Companion"

    @Provides
    @Singleton
    @ApplicationScope
    fun applicationScope(): CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            // A HOME app that crashes on start becomes a crash loop: log background failures instead.
            CoroutineExceptionHandler { _, e -> Log.e(TAG, "Background task failed", e) },
    )

    @Provides
    @Singleton
    fun settingsOverrideStore(@ApplicationContext context: Context): SettingsOverrideStore =
        DataStoreSettingsOverrideStore(context.settingsDataStore)

    // Away from Wi-Fi (F7, ADR-0018): one network callback for the whole app.
    @Provides
    @Singleton
    fun connectivityMonitor(
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
    ): ConnectivityMonitor = AndroidConnectivityMonitor(context, scope)

    /**
     * Settings as they apply now: the layered configuration, adjusted by the
     * data saver while on mobile data (smaller photos, optional saver mode).
     */
    @Provides
    @Singleton
    fun settingsRepository(
        @ApplicationContext context: Context,
        overrides: SettingsOverrideStore,
        connectivity: ConnectivityMonitor,
        @ApplicationScope scope: CoroutineScope,
    ): SettingsRepository {
        val layered =
            LayeredSettingsRepository(
                source = AssetConfigSource(context.assets),
                overrideStore = overrides,
                onInvalidOverride = { Log.w(TAG, "Ignoring invalid on-device settings: ${it.message}") },
            )
        // Shipped defaults are validated by unit tests in CI, so a failure here is unexpected:
        // log it rather than crash the launcher.
        val shared =
            layered.settings
                .catch { e -> Log.e(TAG, "Could not load settings", e) }
                .shareIn(scope, SharingStarted.Eagerly, replay = 1)
        val configured =
            object : SettingsRepository {
                override val settings: Flow<CompanionSettings> = shared
            }
        val effective = DataSaverSettingsRepository(configured, connectivity).settings
        return object : SettingsRepository {
            override val settings: Flow<CompanionSettings> =
                effective.shareIn(scope, SharingStarted.Eagerly, replay = 1)
        }
    }

    @Provides
    @Singleton
    fun secretStore(@ApplicationContext context: Context): SecretStore = KeystoreSecretStore(context.secretsDataStore)

    // Features only learn whether there is a key (ADR-0030); the key itself stays with SecretStore.
    @Provides
    fun apiKeyStatus(secrets: SecretStore): ApiKeyStatus = secrets

    @Provides
    @Singleton
    fun llmGateway(secrets: SecretStore, settings: SettingsRepository): LlmGateway = AnthropicLlmGateway(
        secrets = secrets,
        baseUrl = { settings.settings.first().integrations.proxyBaseUrl },
    )

    /**
     * Encrypted on-device history (ADR-0011), or memory only while `history.persist` is off.
     * Retention runs for the life of the process, since a launcher rarely restarts.
     */
    @Provides
    @Singleton
    fun conversationRepository(
        @ApplicationContext context: Context,
        settings: SettingsRepository,
        @ApplicationScope scope: CoroutineScope,
    ): ConversationRepository {
        val history = settings.settings.map { it.history }
        val saved =
            HistoryStorage.create(
                context = context,
                settings = history,
                // Never log message content; the exception type is enough to diagnose key problems.
                onError = { Log.w(TAG, "History record skipped: ${it.javaClass.simpleName}") },
            )
        scope.launch { saved.enforceRetention() }
        return SwitchableConversationRepository(
            saved = saved,
            volatile = InMemoryConversationRepository(),
            persist = history.map { it.persist },
        )
    }

    @Provides
    fun askClaude(
        llm: LlmGateway,
        conversations: ConversationRepository,
        settings: SettingsRepository,
        tools: ToolCatalog,
    ): AskClaude = AskClaude(llm, conversations, settings, tools = tools)

    // Your own tools (F10, ADR-0016).
    @Provides
    @Singleton
    fun toolServerStore(@ApplicationContext context: Context): ToolServerStore =
        KeystoreToolServerStore(context.secretsDataStore)

    @Provides
    @Singleton
    fun toolServerClient(@ApplicationContext context: Context): ToolServerClient {
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"
        return StreamableHttpToolServerClient(clientVersion = version)
    }

    // One catalog for the app, so its tool-list cache is shared by every screen.
    @Provides
    @Singleton
    fun toolCatalog(store: ToolServerStore, client: ToolServerClient): ToolCatalog = ToolCatalog(store, client)

    @Provides
    fun clearHistory(conversations: ConversationRepository, outbox: Outbox, drainer: OutboxDrainer): ClearHistory =
        ClearHistory(conversations, outbox, onCleared = drainer::forget)

    // Offline queue (F7, ADR-0018): encrypted like history, with its own key.
    @Provides
    @Singleton
    fun outbox(@ApplicationContext context: Context): Outbox =
        // Never log queued content; the exception type is enough to diagnose key problems.
        OutboxStorage.create(context) { Log.w(TAG, "Offline queue unreadable: ${it.javaClass.simpleName}") }

    @Provides
    @Singleton
    fun offlineQueue(outbox: Outbox, connectivity: ConnectivityMonitor, settings: SettingsRepository): OfflineQueue =
        OfflineQueue(outbox, connectivity, settings)

    /** Started once by [dev.companion.app.CompanionApplication]; sends the queue whenever the device is online. */
    @Provides
    @Singleton
    fun outboxDrainer(
        outbox: Outbox,
        connectivity: ConnectivityMonitor,
        settings: SettingsRepository,
        askClaude: AskClaude,
        organizer: CaptureOrganizer,
        inbox: CaptureInbox,
        destinations: CaptureDestinationStore,
        apiKey: ApiKeyStatus,
    ): OutboxDrainer = OutboxDrainer(
        outbox = outbox,
        monitor = connectivity,
        settings = settings,
        askClaude = askClaude,
        organizer = organizer,
        // Only webhooks are retried: the local list is written at once and email needs the user.
        sinks = listOf(WebhookCaptureSink(destinations, settings)),
        inbox = inbox,
        apiKey = apiKey,
    )

    // Mode dial (F3): the selection shares the non-secret settings DataStore.
    @Provides
    @Singleton
    fun modeSelectionStore(@ApplicationContext context: Context): ModeSelectionStore =
        DataStoreModeSelectionStore(context.settingsDataStore)

    @Provides
    @Singleton
    fun modeDial(settings: SettingsRepository, selection: ModeSelectionStore): ModeDial = ModeDial(settings, selection)

    // Text size: the launcher's own, independent of Android's font size; the pick shares the settings DataStore.
    @Provides
    @Singleton
    fun textScaleStore(@ApplicationContext context: Context): TextScaleStore =
        DataStoreTextScaleStore(context.settingsDataStore)

    @Provides
    @Singleton
    fun textSize(settings: SettingsRepository, store: TextScaleStore): TextSize = TextSize(settings, store)

    @Provides
    @Singleton
    fun androidKeyInputSource(
        settings: SettingsRepository,
        @ApplicationScope scope: CoroutineScope,
    ): AndroidKeyInputSource = AndroidKeyInputSource().also { source ->
        scope.launch { settings.settings.collect { source.updateKeyMap(it.keyMap) } }
    }

    @Provides
    @Singleton
    fun simulatedButtonSource(): SimulatedButtonSource = SimulatedButtonSource(clock = SystemClock::uptimeMillis)

    @Provides
    @Singleton
    fun hardwareInput(
        keys: AndroidKeyInputSource,
        simulated: SimulatedButtonSource,
        settings: SettingsRepository,
        @ApplicationScope scope: CoroutineScope,
    ): HardwareInput = GestureHardwareInput(
        sources = listOf(keys.buttons, simulated.buttons),
        keyMap = settings.settings.map { it.keyMap },
        scope = scope,
    )

    // noBackupFilesDir: a large, re-downloadable model has no place in backups.
    @Provides
    @Singleton
    fun speechModelRepository(
        @ApplicationContext context: Context,
        settings: SettingsRepository,
        connectivity: ConnectivityMonitor,
    ): SpeechModelRepository = DownloadingSpeechModelRepository(
        settings = settings,
        modelsDir = File(context.noBackupFilesDir, "speech-models"),
        // Tens of megabytes: wait for Wi-Fi unless network.saver.downloadSpeechModel allows mobile data (F7).
        downloadAllowed = {
            NetworkPolicy.allowsLargeDownload(connectivity.connectivity.value, settings.settings.first().network)
        },
    )

    @Provides
    @Singleton
    fun speechToText(
        @ApplicationContext context: Context,
        models: SpeechModelRepository,
        places: SensitivePlaceCheck,
    ): SpeechToText = // Every feature listens through the privacy guard's sensitive-place check (F16, ADR-0022).
        GuardedSpeechToText(VoskSpeechToText(models, AudioRecordPcmSource(context)), places)

    // Face-down mutes every spoken answer (F4), so the gate wraps the one shared engine.
    @Provides
    @Singleton
    fun textToSpeech(
        @ApplicationContext context: Context,
        settings: SettingsRepository,
        gestures: MotionGestures,
        @ApplicationScope scope: CoroutineScope,
    ): TextToSpeech = QuietAwareTextToSpeech(AndroidTextToSpeech(context, settings), gestures.quiet, scope)

    // Motion gestures (F4, ADR-0012). MainActivity runs them while it is in the foreground.
    @Provides
    @Singleton
    fun accelerometer(@ApplicationContext context: Context): Accelerometer = AndroidAccelerometer(context)

    @Provides
    @Singleton
    fun notificationSilencer(@ApplicationContext context: Context): NotificationSilencer =
        AndroidNotificationSilencer(context)

    @Provides
    @Singleton
    fun batterySaver(@ApplicationContext context: Context): BatterySaver = AndroidBatterySaver(context)

    // Power policy (ADR-0019): one tier for every feature, from battery level, system saver and config/power.json.
    @Provides
    @Singleton
    fun powerPolicy(power: PowerMonitor, batterySaver: BatterySaver, settings: SettingsRepository): PowerPolicy =
        PowerPolicy(power, batterySaver, settings)

    @Provides
    @Singleton
    fun motionGestures(
        accelerometer: Accelerometer,
        silencer: NotificationSilencer,
        powerPolicy: PowerPolicy,
        settings: SettingsRepository,
    ): MotionGestures = MotionGestures(
        accelerometer = accelerometer,
        silencer = silencer,
        // Gestures pause in any tier but NORMAL, not only in the system battery saver.
        batterySaver = powerPolicy.asBatterySaver(),
        settings = settings.settings.map { it.gestures }.distinctUntilChanged(),
    )

    // One CameraX adapter: Look's ViewModel captures through the CameraPort, the viewfinder reads its preview.
    @Provides
    @Singleton
    fun cameraXCameraPort(@ApplicationContext context: Context, settings: SettingsRepository): CameraXCameraPort =
        CameraXCameraPort(context, settings.settings.map { it.camera }.distinctUntilChanged())

    // Every photo passes the privacy guard before any feature sees it (F16, ADR-0022).
    @Provides
    fun cameraPort(camera: CameraXCameraPort, places: SensitivePlaceCheck, redactor: PhotoRedactor): CameraPort =
        GuardedCameraPort(camera, places, redactor)

    @Provides
    @Singleton
    fun cameraMotor(settings: SettingsRepository): CameraMotor =
        SysfsCameraMotor(settings.settings.map { it.camera.motor })

    @Provides
    fun describeImage(askClaude: AskClaude): DescribeImage = DescribeImage(askClaude)

    // Built here rather than with @HiltViewModel so :feature-look needs no DI framework (ADR-0010).
    @Provides
    fun lookViewModel(
        camera: CameraPort,
        motor: CameraMotor,
        hardware: HardwareInput,
        settings: SettingsRepository,
        modeDial: ModeDial,
        describeImage: DescribeImage,
        queue: OfflineQueue,
    ): LookViewModel = LookViewModel(camera, motor, hardware, settings, modeDial, describeImage, queue)

    // Duet pager (F5, ADR-0007).
    @Provides
    @Singleton
    fun duetBridge(@ApplicationContext context: Context, settings: SettingsRepository): DuetBridge =
        AndroidDuetBridge(context, settings)

    @Provides
    @Singleton
    fun duetNotificationCenter(
        @ApplicationContext context: Context,
        settings: SettingsRepository,
        @ApplicationScope scope: CoroutineScope,
    ): DuetNotificationCenter = AndroidDuetNotificationCenter(context, settings, scope)

    // Unscoped: each pager screen's ViewModel owns its own pager state.
    @Provides
    fun duetPager(center: DuetNotificationCenter, bridge: DuetBridge, settings: SettingsRepository): DuetPager =
        DuetPager(center, bridge, settings)

    // Voice capture (F9, ADR-0013).
    @Provides
    @Singleton
    fun captureInbox(@ApplicationContext context: Context): CaptureInbox =
        // Never log capture content; the exception type is enough to diagnose key problems.
        CaptureStorage.create(context) { Log.w(TAG, "Capture list unreadable: ${it.javaClass.simpleName}") }

    @Provides
    @Singleton
    fun captureDestinationStore(@ApplicationContext context: Context): CaptureDestinationStore =
        KeystoreCaptureDestinationStore(context.secretsDataStore)

    @Provides
    fun captureOrganizer(llm: LlmGateway): CaptureOrganizer = ClaudeCaptureOrganizer(llm)

    // Built here rather than with @HiltViewModel so :feature-capture needs no DI framework.
    @Provides
    fun captureViewModel(
        @ApplicationContext context: Context,
        hardware: HardwareInput,
        simulated: SimulatedButtonSource,
        speechToText: SpeechToText,
        organizer: CaptureOrganizer,
        inbox: CaptureInbox,
        destinations: CaptureDestinationStore,
        settings: SettingsRepository,
        queue: OfflineQueue,
        apiKey: ApiKeyStatus,
    ): CaptureViewModel = CaptureViewModel(hardware, inbox, simulated) { scope ->
        VoiceCapture(
            dictation = Dictation(speechToText),
            organizer = organizer,
            sinks =
            listOf(
                LocalListSink(inbox, settings),
                WebhookCaptureSink(destinations, settings),
                EmailIntentCaptureSink(context, destinations, settings),
            ),
            inbox = inbox,
            settings = settings,
            apiKey = apiKey,
            scope = scope,
            queue = queue,
        )
    }

    @Provides
    fun captureSetupViewModel(
        destinations: CaptureDestinationStore,
        settings: SettingsRepository,
    ): CaptureSetupViewModel = CaptureSetupViewModel(destinations, settings)

    // Desk dock (F6, ADR-0014).
    // One battery receiver for the whole app, registered only while something listens.
    @Provides
    @Singleton
    fun powerMonitor(@ApplicationContext context: Context, @ApplicationScope scope: CoroutineScope): PowerMonitor {
        val shared =
            AndroidPowerMonitor(context).status.shareIn(scope, SharingStarted.WhileSubscribed(5_000), replay = 1)
        return object : PowerMonitor {
            override val status: Flow<PowerStatus> = shared
        }
    }

    @Provides
    @Singleton
    fun calendarAccountStore(@ApplicationContext context: Context): CalendarAccountStore =
        KeystoreCalendarAccountStore(context.secretsDataStore)

    @Provides
    @Singleton
    fun calendarSource(settings: SettingsRepository, accounts: CalendarAccountStore): CalendarSource =
        ConfiguredCalendarSource(settings, accounts, ConfiguredCalendarSource.defaultReaders())

    @Provides
    fun generateBrief(llm: LlmGateway, settings: SettingsRepository): GenerateBrief = GenerateBrief(llm, settings)

    // Unscoped: each dock screen's ViewModel owns its own dashboard.
    @Provides
    fun dockDashboard(
        settings: SettingsRepository,
        power: PowerMonitor,
        calendar: CalendarSource,
        duet: DuetNotificationCenter,
        generateBrief: GenerateBrief,
        apiKey: ApiKeyStatus,
    ): DockDashboard = DockDashboard(settings, power, calendar, duet, generateBrief, apiKey, clock = Instant::now)

    // Dev pager (F8, ADR-0015).
    @Provides
    @Singleton
    fun codeHostTokenStore(@ApplicationContext context: Context): CodeHostTokenStore =
        KeystoreCodeHostTokenStore(context.secretsDataStore)

    // Singleton: one HTTP client and one ETag cache for every pager screen.
    @Provides
    @Singleton
    fun codeHost(settings: SettingsRepository, tokens: CodeHostTokenStore): CodeHost = GitHubCodeHost(settings, tokens)

    @Provides
    @Singleton
    fun linkOpener(@ApplicationContext context: Context, settings: SettingsRepository): LinkOpener =
        BrowserLinkOpener(context, settings)

    @Provides
    fun askAboutCheck(llm: LlmGateway, settings: SettingsRepository): AskAboutCheck = AskAboutCheck(llm, settings)

    // Unscoped: each pager screen's ViewModel owns its own pager state.
    @Provides
    fun devPager(
        settings: SettingsRepository,
        codeHost: CodeHost,
        speechToText: SpeechToText,
        askAboutCheck: AskAboutCheck,
        links: LinkOpener,
        apiKey: ApiKeyStatus,
    ): DevPager =
        DevPager(settings, codeHost, Dictation(speechToText), askAboutCheck, links, apiKey, clock = Instant::now)
}
