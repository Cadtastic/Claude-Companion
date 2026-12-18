package dev.companion.data.history

import app.cash.turbine.test
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.HistorySettings
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.Message
import dev.companion.domain.model.Role
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

@OptIn(ExperimentalCoroutinesApi::class)
class EncryptedConversationRepositoryTest {
    private val keys = SoftwareKeySource()
    private val store = InMemoryHistoryStore()
    private val settings = MutableStateFlow(HistorySettings())
    private var now = 1_000.days.inWholeMilliseconds
    private val errors = mutableListOf<Throwable>()

    private fun TestScope.repository(cipher: HistoryCipher = AesGcmHistoryCipher(keys)) =
        EncryptedConversationRepository(
            store = store,
            cipher = cipher,
            settings = settings,
            clock = { now },
            cryptoDispatcher = StandardTestDispatcher(testScheduler),
            onError = { errors += it },
        )

    @Test
    fun `saves messages in order and encrypted`() = runTest {
        val repo = repository()
        repo.append("c1", Message.user("my secret question"))
        val conversation = repo.append("c1", Message.assistant("an answer"))

        assertEquals(listOf("my secret question", "an answer"), conversation.texts())
        assertEquals(conversation, repository().get("c1"), "a new instance reads what was saved")
        assertNull(repo.get("other"))
        assertTrue(store.all.none { String(it.payload, Charsets.ISO_8859_1).contains("secret") })
    }

    @Test
    fun `drops messages past the retention window`() = runTest {
        settings.value = HistorySettings(retentionDays = 2)
        val repo = repository()
        repo.append("c1", Message.user("old"))
        now += 3.days.inWholeMilliseconds

        assertNull(repo.get("c1"), "expired messages are hidden before they are deleted")
        repo.append("c1", Message.user("new"))

        assertEquals(listOf("new"), repo.get("c1")!!.texts())
        assertEquals(1, store.all.size, "appending deletes expired rows")
    }

    @Test
    fun `keeps only the newest messages of a conversation`() = runTest {
        settings.value = HistorySettings(maxMessagesPerConversation = 2)
        val repo = repository()
        repo.append("other", Message.user("untouched"))
        listOf("1", "2", "3").forEach { repo.append("c1", Message.user(it)) }

        assertEquals(listOf("2", "3"), repo.get("c1")!!.texts())
        assertEquals(listOf("untouched"), repo.get("other")!!.texts())
    }

    @Test
    fun `strips images unless storeImages is on`() = runTest {
        val repo = repository()
        val photo = Message(Role.USER, listOf(ContentPart.Image(ImageBytes(byteArrayOf(7), "image/png"))))

        repo.append("c1", photo)
        settings.value = HistorySettings(storeImages = true)
        repo.append("c2", photo)

        assertEquals(listOf(MessageCodec.IMAGE_NOT_SAVED), repo.get("c1")!!.texts())
        assertEquals(photo, repo.get("c2")!!.messages.single())
    }

    @Test
    fun `skips records that were altered or moved and reports them once`() = runTest {
        val repo = repository()
        repo.append("c1", Message.user("first"))
        repo.append("c1", Message.user("second"))
        val (first, second) = store.all
        store.replace(StoredRecord(first.id, first.conversationId, first.createdAtMillis + 1, first.payload))
        store.replace(StoredRecord(second.id, "c2", second.createdAtMillis, second.payload))

        val fresh = repository()
        assertNull(fresh.get("c1"))
        assertNull(fresh.get("c2"))
        fresh.get("c2")
        assertEquals(2, errors.size)
    }

    @Test
    fun `carries on without saving when the key is unavailable`() = runTest {
        val repo = repository()
        keys.available = false

        val conversation = repo.append("c1", Message.user("hi"))

        assertEquals(listOf("hi"), conversation.texts())
        assertTrue(store.all.isEmpty())
        assertEquals(1, errors.size)
    }

    @Test
    fun `turning persist off wipes saved history`() = runTest {
        val repo = repository()
        repo.append("c1", Message.user("hi"))

        settings.value = HistorySettings(persist = false)
        repo.prune()

        assertTrue(store.all.isEmpty())
        assertNull(repo.get("c1"))
    }

    @Test
    fun `enforceRetention prunes on a schedule`() = runTest {
        settings.value = HistorySettings(retentionDays = 1)
        val repo = repository()
        repo.append("c1", Message.user("hi"))
        val job = launch { repo.enforceRetention(interval = 1.hours) }
        runCurrent()
        assertEquals(1, store.all.size)

        now += 2.days.inWholeMilliseconds
        advanceTimeBy(1.hours + 1.hours / 2)

        assertTrue(store.all.isEmpty())
        job.cancel()
    }

    @Test
    fun `observe follows new messages and clearAll`() = runTest {
        val repo = repository()
        repo.observe("c1").test {
            assertNull(awaitItem())
            repo.append("c1", Message.user("hi"))
            assertEquals(listOf("hi"), awaitItem()!!.texts())
            repo.clearAll()
            assertNull(awaitItem())
        }
        assertFalse(errors.any())
    }

    @Test
    fun `clearAll destroys the key so leftover rows cannot be read`() = runTest {
        val repo = repository()
        repo.append("c1", Message.user("hi"))
        val leftover = store.all.single()
        repo.clearAll()
        store.insert(leftover.conversationId, leftover.createdAtMillis, leftover.payload)

        assertNull(repo.get("c1"))
        assertEquals(1, errors.size)
    }

    @Test
    fun `a runtime Keystore failure never breaks the conversation`() = runTest {
        val repo = repository()
        repo.append("c1", Message.user("saved"))
        keys.failure = { java.security.ProviderException("Keystore operation failed") }
        keys.available = false

        val conversation = repo.append("c1", Message.user("not saved"))

        assertEquals(listOf("saved", "not saved"), conversation.texts())
        assertNull(repository().get("c1"), "a fresh reader cannot open anything either, but does not throw")
    }

    @Test
    fun `a database failure never breaks the conversation`() = runTest {
        val repo = repository()
        store.failure = IllegalStateException("disk full")

        val conversation = repo.append("c1", Message.user("hi"))

        assertEquals(listOf("hi"), conversation.texts())
        assertNull(repo.get("c1"))
        assertTrue(errors.isNotEmpty())
    }

    @Test
    fun `retention keeps running after a failed prune`() = runTest {
        settings.value = HistorySettings(retentionDays = 1)
        val repo = repository()
        repo.append("c1", Message.user("hi"))
        store.failure = IllegalStateException("busy")
        val job = launch { repo.enforceRetention(interval = 1.hours) }
        runCurrent()

        store.failure = null
        now += 2.days.inWholeMilliseconds
        advanceTimeBy(1.hours + 1.hours / 2)

        assertTrue(store.all.isEmpty())
        job.cancel()
    }

    @Test
    fun `prune removes rows stamped in the future and applies a lowered limit`() = runTest {
        val repo = repository()
        listOf("1", "2", "3").forEach { repo.append("c1", Message.user(it)) }
        store.insert("c2", now + 30.days.inWholeMilliseconds, byteArrayOf(1))

        settings.value = HistorySettings(maxMessagesPerConversation = 2)
        repo.prune()

        assertEquals(listOf("2", "3"), repo.get("c1")!!.texts())
        assertTrue(store.all.none { it.conversationId == "c2" })
    }

    @Test
    fun `turns saved in the same millisecond get distinct stamps`() = runTest {
        val repo = repository()
        repo.append("c1", Message.user("q"))
        repo.append("c1", Message.assistant("a"))

        val (first, second) = store.all
        assertTrue(second.createdAtMillis > first.createdAtMillis)
    }

    private fun dev.companion.domain.model.Conversation.texts(): List<String> =
        messages.flatMap { m -> m.content.filterIsInstance<ContentPart.Text>().map { it.text } }
}
