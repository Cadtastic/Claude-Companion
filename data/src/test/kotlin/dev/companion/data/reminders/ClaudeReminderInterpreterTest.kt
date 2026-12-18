package dev.companion.data.reminders

import dev.companion.domain.fake.FakeLlmGateway
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.InterpretFailure
import dev.companion.domain.model.Mode
import dev.companion.domain.model.ReminderCommand
import dev.companion.domain.model.ReminderTrigger
import dev.companion.domain.model.StopReason
import dev.companion.domain.port.InterpretResult
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClaudeReminderInterpreterTest {
    private fun understood(answer: String) =
        (ClaudeReminderInterpreter.parse(answer) as InterpretResult.Understood).command

    @Test
    fun `reads each action`() {
        assertEquals(
            ReminderCommand.Remind("Office", "call Sam", ReminderTrigger.ARRIVE),
            understood("""{"action":"remind","place":"Office","here":false,"trigger":"arrive","text":"call Sam"}"""),
        )
        assertEquals(
            ReminderCommand.Remind(null, "take keys", ReminderTrigger.LEAVE),
            understood(
                """```json
                {"action":"remind","place":null,"here":true,"trigger":"leave","text":"take keys"}
                ```""",
            ),
        )
        assertEquals(ReminderCommand.SavePlace("gym"), understood("""{"action":"save_place","place":"gym"}"""))
        assertEquals(ReminderCommand.ForgetPlace("gym"), understood("""{"action":"forget_place","place":"gym"}"""))
        assertEquals(ReminderCommand.Cancel(null), understood("""{"action":"cancel"}"""))
        assertEquals(ReminderCommand.Unclear, understood("""{"action":"order_pizza"}"""))
    }

    @Test
    fun `incomplete commands are unclear and junk is unreadable`() {
        assertEquals(ReminderCommand.Unclear, understood("""{"action":"remind","place":"gym"}"""))
        assertEquals(ReminderCommand.Unclear, understood("""{"action":"remind","text":"x","here":false}"""))
        assertEquals(ReminderCommand.Unclear, understood("""{"action":"save_place"}"""))
        assertEquals(InterpretResult.Failed(InterpretFailure.Unreadable), ClaudeReminderInterpreter.parse("sure!"))
        assertEquals(InterpretResult.Failed(InterpretFailure.Unreadable), ClaudeReminderInterpreter.parse("{nope}"))
    }

    @Test
    fun `sends names and transcript only, with the mode's model`() = runTest {
        val llm =
            FakeLlmGateway(
                listOf(
                    ChatDelta.Text("""{"action":"cancel","place":"gym"}"""),
                    ChatDelta.Completed(StopReason.END_TURN, null),
                ),
            )
        val mode = Mode(id = "quick", name = "Quick", model = "m", systemPrompt = "ignored", maxTokens = 500)
        val result = ClaudeReminderInterpreter(
            llm,
        ).interpret("cancel gym", listOf("gym", "Office"), mode, maxTokens = 1_024)
        assertEquals(InterpretResult.Understood(ReminderCommand.Cancel("gym")), result)
        val request = llm.requests.single()
        assertEquals("m", request.model)
        assertEquals(500, request.maxTokens)
        assertEquals(ClaudeReminderInterpreter.PROMPT, request.systemPrompt)
        val sent = request.messages.single().toString()
        assertTrue("""["gym","Office"]""" in sent)
        assertFalse("ignored" in request.systemPrompt.orEmpty())
    }

    @Test
    fun `a cut-off answer is unreadable`() = runTest {
        val llm =
            FakeLlmGateway(listOf(ChatDelta.Text("{\"action\":"), ChatDelta.Completed(StopReason.MAX_TOKENS, null)))
        val mode = Mode(id = "quick", name = "Quick", model = "m", systemPrompt = "")
        assertEquals(
            InterpretResult.Failed(InterpretFailure.Unreadable),
            ClaudeReminderInterpreter(llm).interpret("x", emptyList(), mode, 100),
        )
    }
}
