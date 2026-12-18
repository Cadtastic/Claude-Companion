package dev.companion.data.camerareport

import dev.companion.domain.fake.FakeLlmGateway
import dev.companion.domain.fake.testPhoto
import dev.companion.domain.model.CameraHousing
import dev.companion.domain.model.CameraMount
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.Confidence
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.IdentifyFailure
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.Mode
import dev.companion.domain.model.StopReason
import dev.companion.domain.model.SurveillanceKind
import dev.companion.domain.port.IdentifyResult
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClaudeSurveillanceIdentifierTest {
    private val mode =
        Mode(id = "quick", name = "Quick", model = "test-model", systemPrompt = "Be brief.", maxTokens = 500)

    private fun identified(answer: String) =
        assertIs<IdentifyResult.Identified>(ClaudeSurveillanceIdentifier.parse(answer)).assessment

    @Test
    fun `sends the photo then the question, with its own prompt and the smaller token cap`() = runTest {
        val llm = FakeLlmGateway(FakeLlmGateway.answer("""{"kind":"alpr","confidence":"high"}"""))

        val result = ClaudeSurveillanceIdentifier(llm).identify(testPhoto(), mode, maxTokens = 1024)

        assertIs<IdentifyResult.Identified>(result)
        val request = llm.requests.single()
        assertEquals(ClaudeSurveillanceIdentifier.PROMPT, request.systemPrompt)
        assertEquals(500L, request.maxTokens)
        val parts = request.messages.single().content
        assertIs<ContentPart.Image>(parts[0])
        assertEquals(ClaudeSurveillanceIdentifier.QUESTION, assertIs<ContentPart.Text>(parts[1]).text)
    }

    @Test
    fun `reads every field, tolerating a code fence`() {
        val assessment =
            identified(
                """
                ```json
                {"kind":"ALPR","confidence":"medium","housing":"fixed","mount":"pole","brand":"Flock Safety",
                 "description":"Black camera on a pole with a solar panel."}
                ```
                """.trimIndent(),
            )

        assertEquals(SurveillanceKind.ALPR, assessment.kind)
        assertEquals(Confidence.MEDIUM, assessment.confidence)
        assertEquals(CameraHousing.FIXED, assessment.housing)
        assertEquals(CameraMount.POLE, assessment.mount)
        assertEquals("Flock Safety", assessment.brand)
        assertEquals("Black camera on a pole with a solar panel.", assessment.description)
    }

    @Test
    fun `unknown values fall back to safe defaults and odd brands are dropped`() {
        val assessment =
            identified("""{"kind":"camera","confidence":"certain","housing":"box","mount":"tree","brand":"a=b; c"}""")

        assertEquals(Confidence.LOW, assessment.confidence)
        assertEquals(CameraHousing.UNKNOWN, assessment.housing)
        assertEquals(CameraMount.UNKNOWN, assessment.mount)
        assertNull(assessment.brand)
        assertNull(identified("""{"kind":"camera","brand":"null"}""").brand)
    }

    @Test
    fun `a description cannot add lines and is capped`() {
        val assessment = identified("""{"kind":"camera","description":"one\ntwo ${"x".repeat(400)}"}""")

        assertTrue(assessment.description.startsWith("one two "))
        assertEquals(240, assessment.description.length)
    }

    @Test
    fun `an unknown kind or no JSON is unreadable`() {
        assertEquals(
            IdentifyResult.Failed(IdentifyFailure.Unreadable),
            ClaudeSurveillanceIdentifier.parse("""{"kind":"spaceship"}"""),
        )
        assertEquals(
            IdentifyResult.Failed(IdentifyFailure.Unreadable),
            ClaudeSurveillanceIdentifier.parse("I think it is a camera."),
        )
    }

    @Test
    fun `refusals, API errors and truncated answers are reported`() = runTest {
        suspend fun run(vararg deltas: ChatDelta) =
            ClaudeSurveillanceIdentifier(FakeLlmGateway(deltas.toList())).identify(testPhoto(), mode, 100)

        assertEquals(IdentifyResult.Failed(IdentifyFailure.Refused("x")), run(ChatDelta.Refused("x")))
        assertEquals(
            IdentifyResult.Failed(IdentifyFailure.Llm(LlmError.Network)),
            run(ChatDelta.Failed(LlmError.Network)),
        )
        assertEquals(
            IdentifyResult.Failed(IdentifyFailure.Unreadable),
            run(ChatDelta.Text("{\"kind\":\"alpr\""), ChatDelta.Completed(StopReason.MAX_TOKENS, usage = null)),
        )
    }
}
