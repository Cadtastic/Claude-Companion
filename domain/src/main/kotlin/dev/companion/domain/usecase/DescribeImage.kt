package dev.companion.domain.usecase

import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.Message
import dev.companion.domain.model.Role
import kotlinx.coroutines.flow.Flow

/**
 * Asks Claude a question about an image (F2). The image goes before the
 * question, which is the order Claude vision works best with. History, mode
 * selection and saving are [AskClaude]'s job.
 */
public class DescribeImage(private val askClaude: AskClaude) {
    public operator fun invoke(
        conversationId: String,
        image: ImageBytes,
        question: String,
        modeId: String? = null,
    ): Flow<ChatDelta> {
        require(question.isNotBlank()) { "question must not be blank" }
        val message = Message(Role.USER, listOf(ContentPart.Image(image), ContentPart.Text(question.trim())))
        return askClaude(conversationId, message, modeId)
    }
}
