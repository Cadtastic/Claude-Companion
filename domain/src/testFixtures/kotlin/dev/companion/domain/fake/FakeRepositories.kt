package dev.companion.domain.fake

import dev.companion.domain.model.Button
import dev.companion.domain.model.CameraSettings
import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.model.Conversation
import dev.companion.domain.model.DuetNotification
import dev.companion.domain.model.Integrations
import dev.companion.domain.model.KeyMap
import dev.companion.domain.model.LookSettings
import dev.companion.domain.model.Message
import dev.companion.domain.model.Mode
import dev.companion.domain.port.ConversationRepository
import dev.companion.domain.port.DuetBridge
import dev.companion.domain.port.SecretStore
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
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
}

class FakeSettingsRepository(initial: CompanionSettings = testSettings()) : SettingsRepository {
    override val settings: MutableStateFlow<CompanionSettings> = MutableStateFlow(initial)
}

class FakeSecretStore(private var key: String? = null) : SecretStore {
    override suspend fun apiKey(): String? = key

    override suspend fun setApiKey(value: String) {
        key = value
    }

    override suspend fun clearApiKey() {
        key = null
    }
}

class FakeDuetBridge : DuetBridge {
    var opened: Int = 0
        private set
    override val notifications: MutableSharedFlow<DuetNotification> = MutableSharedFlow(extraBufferCapacity = 16)

    override fun open() {
        opened++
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
)
