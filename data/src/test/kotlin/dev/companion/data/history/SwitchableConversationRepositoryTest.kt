package dev.companion.data.history

import app.cash.turbine.test
import dev.companion.data.conversation.InMemoryConversationRepository
import dev.companion.domain.model.Message
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SwitchableConversationRepositoryTest {
    private val saved = InMemoryConversationRepository()
    private val volatile = InMemoryConversationRepository()
    private val persist = MutableStateFlow(true)
    private val repo = SwitchableConversationRepository(saved, volatile, persist)

    @Test
    fun `routes by the persist setting`() = runTest {
        repo.append("c1", Message.user("kept"))
        persist.value = false
        repo.append("c1", Message.user("memory only"))

        assertEquals(listOf(Message.user("memory only")), repo.get("c1")!!.messages)
        assertEquals(listOf(Message.user("kept")), saved.get("c1")!!.messages)
    }

    @Test
    fun `observe switches source when the setting changes`() = runTest {
        saved.append("c1", Message.user("kept"))
        repo.observe("c1").test {
            assertEquals(listOf(Message.user("kept")), awaitItem()!!.messages)
            persist.value = false
            assertNull(awaitItem())
        }
    }

    @Test
    fun `clearAll clears both`() = runTest {
        saved.append("c1", Message.user("a"))
        volatile.append("c1", Message.user("b"))
        repo.clearAll()
        assertNull(saved.get("c1"))
        assertNull(volatile.get("c1"))
    }
}
