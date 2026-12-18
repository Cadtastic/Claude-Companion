package dev.companion.data.capture

import dev.companion.domain.fake.FakeLlmGateway
import dev.companion.domain.model.CaptureItem
import dev.companion.domain.model.CaptureKind
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.Effort
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.Mode
import dev.companion.domain.model.OrganizeFailure
import dev.companion.domain.model.StopReason
import dev.companion.domain.port.OrganizeResult
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClaudeCaptureOrganizerTest {
    private val mode =
        Mode(
            id = "quick",
            name = "Quick",
            model = "test-model",
            systemPrompt = "Chatty persona",
            effort = Effort.LOW,
            maxTokens = 2_000,
            refusalFallback = false,
        )

    private fun answer(text: String) = FakeLlmGateway(
        listOf(ChatDelta.Text(text), ChatDelta.Completed(StopReason.END_TURN, usage = null)),
    )

    @Test
    fun `uses the mode's model but its own prompt and a capped token limit`() = runTest {
        val llm = answer("""{"items":[{"kind":"task","title":"Buy milk","details":"","due":null,"tags":[]}]}""")

        ClaudeCaptureOrganizer(llm).organize("buy milk", mode, instructions = "Use British spelling.", 4_096)

        val request = llm.requests.single()
        assertEquals("test-model", request.model)
        assertEquals(Effort.LOW, request.effort)
        assertEquals(2_000, request.maxTokens)
        assertEquals(false, request.refusalFallback)
        val system = request.systemPrompt.orEmpty()
        assertTrue(system.startsWith(ClaudeCaptureOrganizer.BASE_PROMPT))
        assertTrue(system.endsWith("Use British spelling."))
        assertTrue("Chatty persona" !in system)
        val text = (request.messages.single().content.single() as ContentPart.Text).text
        assertEquals("<transcript>\nbuy milk\n</transcript>", text)
    }

    @Test
    fun `reads tasks and notes`() = runTest {
        val llm =
            answer(
                """
                ```json
                {"items":[
                  {"kind":"task","title":" Call the plumber ","details":"about the sink","due":"Friday","tags":["Home"," home",""]},
                  {"kind":"idea","title":"Garden lights","extra":1},
                  {"kind":"task","title":"   "},
                  "junk"
                ]}
                ```
                """.trimIndent(),
            )

        val result = ClaudeCaptureOrganizer(llm).organize("ramble", mode, "", 4_096)

        assertEquals(
            OrganizeResult.Organized(
                listOf(
                    CaptureItem(CaptureKind.TASK, "Call the plumber", "about the sink", "Friday", listOf("home")),
                    CaptureItem(CaptureKind.NOTE, "Garden lights"),
                ),
            ),
            result,
        )
    }

    @Test
    fun `unreadable answers fail so the caller keeps the transcript`() {
        for (bad in listOf("", "Sure! Here you go.", "{\"items\": [", "{\"items\": []}", "{\"notes\": 1}", "[1]")) {
            assertEquals(
                OrganizeResult.Failed(OrganizeFailure.Unreadable),
                ClaudeCaptureOrganizer.parse(bad),
                "for answer '$bad'",
            )
        }
    }

    @Test
    fun `a cut-off answer is unreadable`() = runTest {
        val llm =
            FakeLlmGateway(
                listOf(
                    ChatDelta.Text("""{"items":[{"kind":"task","title":"A"}]}"""),
                    ChatDelta.Completed(StopReason.MAX_TOKENS, null),
                ),
            )

        assertEquals(
            OrganizeResult.Failed(OrganizeFailure.Unreadable),
            ClaudeCaptureOrganizer(llm).organize("x", mode, "", 100),
        )
    }

    @Test
    fun `API failures and refusals are passed on`() = runTest {
        assertEquals(
            OrganizeResult.Failed(OrganizeFailure.Llm(LlmError.Network)),
            ClaudeCaptureOrganizer(
                FakeLlmGateway(listOf(ChatDelta.Failed(LlmError.Network))),
            ).organize("x", mode, "", 10),
        )
        assertEquals(
            OrganizeResult.Failed(OrganizeFailure.Refused("cyber")),
            ClaudeCaptureOrganizer(FakeLlmGateway(listOf(ChatDelta.Refused("cyber")))).organize("x", mode, "", 10),
        )
    }

    @Test
    fun `item count is capped`() {
        val many = (1..80).joinToString(",") { """{"kind":"note","title":"n$it"}""" }
        val result = ClaudeCaptureOrganizer.parse("""{"items":[$many]}""") as OrganizeResult.Organized
        assertEquals(ClaudeCaptureOrganizer.MAX_ITEMS, result.items.size)
    }
}
