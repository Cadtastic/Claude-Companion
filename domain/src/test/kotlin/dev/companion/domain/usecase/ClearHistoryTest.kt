package dev.companion.domain.usecase

import dev.companion.domain.fake.InMemoryConversationRepositoryFake
import dev.companion.domain.fake.InMemoryOutbox
import dev.companion.domain.model.Message
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClearHistoryTest {
    @Test
    fun `deletes every conversation`() = runTest {
        val conversations = InMemoryConversationRepositoryFake()
        conversations.append("walkie-talkie", Message.user("hi"))
        conversations.append("look-1", Message.user("what is this?"))

        ClearHistory(conversations)()

        assertNull(conversations.get("walkie-talkie"))
        assertNull(conversations.get("look-1"))
    }

    @Test
    fun `also empties the offline queue`() = runTest {
        val outbox = InMemoryOutbox()

        var forgotten = false

        ClearHistory(InMemoryConversationRepositoryFake(), outbox, onCleared = { forgotten = true })()

        assertTrue(outbox.cleared)
        assertTrue(forgotten)
    }
}
