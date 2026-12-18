package dev.companion.domain.usecase

import dev.companion.domain.fake.FakeLlmGateway
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.InMemoryConversationRepositoryFake
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.Effort
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.Message
import dev.companion.domain.model.Mode
import dev.companion.domain.model.Role
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AskClaudeTest {
    private val llm = FakeLlmGateway()
    private val conversations = InMemoryConversationRepositoryFake()
    private val settings = FakeSettingsRepository()
    private val askClaude = AskClaude(llm, conversations, settings, historyLimit = 4)

    @Test
    fun `uses the default mode and streams the answer`() = runTest {
        val deltas = askClaude("c1", Message.user("hi")).toList()

        val text = deltas.filterIsInstance<ChatDelta.Text>().joinToString("") { it.text }
        assertEquals("Hello from a fake Claude.", text)
        val request = llm.requests.single()
        assertEquals("test-model-fast", request.model)
        assertEquals("Be brief.", request.systemPrompt)
        assertEquals(listOf(Message.user("hi")), request.messages)
    }

    @Test
    fun `uses the requested mode with its effort and token limit`() = runTest {
        settings.settings.value =
            testSettings(
                modes =
                listOf(
                    Mode("quick", "Quick", "m1", "Be brief."),
                    Mode(
                        "deep",
                        "Deep",
                        "m2",
                        "",
                        effort = Effort.HIGH,
                        maxTokens = 1_000,
                        refusalFallback = false,
                    ),
                ),
            )

        askClaude("c1", Message.user("hi"), modeId = "deep").toList()

        val request = llm.requests.single()
        assertEquals("m2", request.model)
        assertNull(request.systemPrompt)
        assertEquals(Effort.HIGH, request.effort)
        assertEquals(1_000, request.maxTokens)
        assertEquals(false, request.refusalFallback)
    }

    @Test
    fun `saves the exchange after a completed answer and sends it as history next time`() = runTest {
        askClaude("c1", Message.user("first")).toList()
        llm.script = FakeLlmGateway.answer("second answer")
        askClaude("c1", Message.user("second")).toList()

        val history = conversations.get("c1")!!.messages
        assertEquals(4, history.size)
        assertEquals(Message.assistant("second answer"), history.last())
        assertEquals(
            listOf(Role.USER, Role.ASSISTANT, Role.USER),
            llm.requests
                .last()
                .messages
                .map { it.role },
        )
    }

    @Test
    fun `history is trimmed to the limit and starts with a user turn`() = runTest {
        val limited = AskClaude(llm, conversations, settings, historyLimit = 3)
        repeat(3) { limited("c1", Message.user("q$it")).toList() }

        // History [q0, a0, q1, a1] -> last 3 = [a0, q1, a1] -> leading assistant dropped -> [q1, a1] + q2.
        val sent = llm.requests.last().messages
        assertEquals(Message.user("q1"), sent.first())
        assertEquals(Message.user("q2"), sent.last())
        assertEquals(3, sent.size)
    }

    @Test
    fun `failed or refused answers are not saved`() = runTest {
        llm.script = listOf(ChatDelta.Text("partial"), ChatDelta.Failed(LlmError.Network))
        askClaude("c1", Message.user("hi")).toList()
        llm.script = listOf(ChatDelta.Refused("cyber"))
        askClaude("c1", Message.user("hi")).toList()

        assertNull(conversations.get("c1"))
    }

    @Test
    fun `earlier images are replaced by a placeholder in later requests`() = runTest {
        val image = ImageBytes(byteArrayOf(1), "image/jpeg")
        val withImage = Message(Role.USER, listOf(ContentPart.Image(image), ContentPart.Text("what is this?")))
        askClaude("c1", withImage).toList()
        askClaude("c1", Message.user("and now?")).toList()

        assertEquals(
            listOf(ContentPart.Image(image), ContentPart.Text("what is this?")),
            llm.requests[0].messages[0].content,
        )
        assertEquals(
            listOf(ContentPart.Text(AskClaude.IMAGE_PLACEHOLDER), ContentPart.Text("what is this?")),
            llm.requests[1].messages[0].content,
        )
        assertEquals(withImage, conversations.get("c1")!!.messages[0], "history keeps the image")
    }
}
