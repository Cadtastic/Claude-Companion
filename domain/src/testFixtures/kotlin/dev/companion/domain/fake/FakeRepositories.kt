package dev.companion.domain.fake

import dev.companion.domain.model.AlprSettings
import dev.companion.domain.model.Button
import dev.companion.domain.model.CameraReportSettings
import dev.companion.domain.model.CameraSettings
import dev.companion.domain.model.CaptureSettings
import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.model.Conversation
import dev.companion.domain.model.DevPagerSettings
import dev.companion.domain.model.DockSettings
import dev.companion.domain.model.DuetInbox
import dev.companion.domain.model.DuetResult
import dev.companion.domain.model.DuetTarget
import dev.companion.domain.model.Integrations
import dev.companion.domain.model.KeyMap
import dev.companion.domain.model.LookSettings
import dev.companion.domain.model.Message
import dev.companion.domain.model.Mode
import dev.companion.domain.model.NetworkSettings
import dev.companion.domain.model.NotificationAccess
import dev.companion.domain.model.ToolSettings
import dev.companion.domain.port.ApiKeyState
import dev.companion.domain.port.ConversationRepository
import dev.companion.domain.port.DuetBridge
import dev.companion.domain.port.DuetNotificationCenter
import dev.companion.domain.port.ModeSelectionStore
import dev.companion.domain.port.SecretStore
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.TextScaleStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

class InMemoryConversationRepositoryFake : ConversationRepository {
    private val store = MutableStateFlow<Map<String, Conversation>>(emptyMap())

    override suspend fun get(id: String): Conversation? = store.value[id]

    override suspend fun append(conversationId: String, message: Message): Conversation {
        val updated = (store.value[conversationId] ?: Conversation(conversationId)).append(message)
        store.value = store.value + (conversationId to updated)
        return updated
    }

    override fun observe(id: String): Flow<Conversation?> = store.map { it[id] }

    override suspend fun clearAll() {
        store.value = emptyMap()
    }
}

class FakeSettingsRepository(initial: CompanionSettings = testSettings()) : SettingsRepository {
    override val settings: MutableStateFlow<CompanionSettings> = MutableStateFlow(initial)
}

/** In-memory [SecretStore]; also the [dev.companion.domain.port.ApiKeyStatus] that features take. */
class FakeSecretStore(private var key: String? = null) : SecretStore {
    override val keyState: MutableStateFlow<ApiKeyState> =
        MutableStateFlow(if (key == null) ApiKeyState.UNDECIDED else ApiKeyState.SAVED)

    override suspend fun apiKey(): String? = key

    override suspend fun setApiKey(value: String) {
        key = value
        keyState.value = ApiKeyState.SAVED
    }

    override suspend fun skipApiKey() {
        key = null
        keyState.value = ApiKeyState.SKIPPED
    }

    override suspend fun clearApiKey() {
        key = null
        keyState.value = ApiKeyState.UNDECIDED
    }
}

class FakeDuetBridge(var result: DuetResult = DuetResult.DONE) : DuetBridge {
    var opened: Int = 0
        private set

    override suspend fun open(): DuetResult {
        opened++
        return result
    }
}

/** In-memory [DuetNotificationCenter]. Tests set [inbox] and read back what was performed. */
class FakeDuetNotificationCenter(initial: DuetInbox = DuetInbox(NotificationAccess.GRANTED)) : DuetNotificationCenter {
    override val inbox: MutableStateFlow<DuetInbox> = MutableStateFlow(initial)
    val performed: MutableList<Pair<String, DuetTarget>> = mutableListOf()
    val dismissed: MutableList<String> = mutableListOf()
    var accessRequests: Int = 0
        private set
    var refreshes: Int = 0
        private set
    var performResult: DuetResult = DuetResult.DONE

    override suspend fun perform(key: String, target: DuetTarget): DuetResult {
        performed += key to target
        return performResult
    }

    override suspend fun dismiss(key: String): DuetResult {
        dismissed += key
        inbox.value = inbox.value.copy(notifications = inbox.value.notifications.filterNot { it.key == key })
        return DuetResult.DONE
    }

    override suspend fun requestAccess(): DuetResult {
        accessRequests++
        return DuetResult.DONE
    }

    override fun refresh() {
        refreshes++
    }
}

/** Generic settings for tests. Model IDs are placeholders, not recommendations. */
fun testSettings(
    modes: List<Mode> =
        listOf(
            Mode(id = "quick", name = "Quick", model = "test-model-fast", systemPrompt = "Be brief."),
            Mode(id = "deep", name = "Deep", model = "test-model-deep", systemPrompt = "Think carefully."),
        ),
    defaultModeId: String = "quick",
    camera: CameraSettings = CameraSettings(),
    look: LookSettings = LookSettings(),
    dock: DockSettings = DockSettings(),
    capture: CaptureSettings = CaptureSettings(),
    tools: ToolSettings = ToolSettings(),
    devPager: DevPagerSettings = DevPagerSettings(),
    network: NetworkSettings = NetworkSettings(),
    cameraReport: CameraReportSettings = CameraReportSettings(),
    alpr: AlprSettings = AlprSettings(),
): CompanionSettings = CompanionSettings(
    keyMap =
    KeyMap(
        mapOf(
            Button.PTT to "KEYCODE_CAMERA",
            Button.WHEEL_UP to "KEYCODE_VOLUME_UP",
            Button.WHEEL_DOWN to "KEYCODE_VOLUME_DOWN",
            Button.WHEEL_PRESS to null,
        ),
    ),
    modes = modes,
    defaultModeId = defaultModeId,
    integrations =
    Integrations(
        duetBrowserPackage = "com.example.browser",
        duetUrl = "https://duet.example",
        duetNotificationOrigin = "duet.example",
    ),
    camera = camera,
    look = look,
    dock = dock,
    capture = capture,
    tools = tools,
    devPager = devPager,
    network = network,
    cameraReport = cameraReport,
    alpr = alpr,
)

/** In-memory [ModeSelectionStore]; [selections] records every write. */
class InMemoryModeSelectionStore(initial: String? = null) : ModeSelectionStore {
    override val selectedModeId: MutableStateFlow<String?> = MutableStateFlow(initial)
    val selections: MutableList<String> = mutableListOf()

    override suspend fun select(modeId: String) {
        selections += modeId
        selectedModeId.value = modeId
    }
}

/** In-memory [TextScaleStore]. */
class InMemoryTextScaleStore(initial: Float? = null) : TextScaleStore {
    override val textScale: MutableStateFlow<Float?> = MutableStateFlow(initial)

    override suspend fun set(scale: Float) {
        textScale.value = scale
    }

    override suspend fun clear() {
        textScale.value = null
    }
}
