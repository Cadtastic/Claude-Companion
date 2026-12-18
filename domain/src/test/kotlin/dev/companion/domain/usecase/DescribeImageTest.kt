package dev.companion.domain.usecase

import dev.companion.domain.fake.FakeLlmGateway
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.InMemoryConversationRepositoryFake
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.Role
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DescribeImageTest {
    private val llm = FakeLlmGateway()
    private val describe = DescribeImage(AskClaude(llm, InMemoryConversationRepositoryFake(), FakeSettingsRepository()))
    private val image = ImageBytes(byteArrayOf(9, 8, 7), "image/jpeg")

    @Test
    fun `sends the image before the trimmed question in one user turn`() = runTest {
        describe("look-1", image, "  What is this?  ").toList()

        val message = llm.requests.single().messages.single()
        assertEquals(Role.USER, message.role)
        assertEquals(listOf(ContentPart.Image(image), ContentPart.Text("What is this?")), message.content)
    }

    @Test
    fun `uses the requested mode`() = runTest {
        describe("look-1", image, "Read it", modeId = "deep").toList()

        assertEquals("test-model-deep", llm.requests.single().model)
    }

    @Test
    fun `rejects a blank question`() {
        assertFailsWith<IllegalArgumentException> { describe("look-1", image, " ") }
    }
}
