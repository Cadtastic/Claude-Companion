package dev.companion.data.speech

import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.SpeechModelState
import dev.companion.domain.model.SpeechSettings
import dev.companion.domain.model.SttEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DownloadingSpeechModelRepositoryTest {
    @TempDir
    lateinit var dir: File

    private val modelZip =
        zip(
            "vosk-model-test/" to null,
            "vosk-model-test/am/final.mdl" to "acoustic",
            "vosk-model-test/conf/model.conf" to "conf",
        )

    private class RecordingDownloader(var body: ByteArray) : ModelDownloader {
        val urls = mutableListOf<String>()

        override fun open(url: String): Download {
            urls += url
            return Download(ByteArrayInputStream(body), body.size.toLong())
        }
    }

    private val downloader = RecordingDownloader(modelZip)
    private val settings = FakeSettingsRepository(settingsFor(modelZip))

    private var allowed = true

    private fun repository(maxUnpackedBytes: Long = DownloadingSpeechModelRepository.DEFAULT_MAX_UNPACKED_BYTES) =
        DownloadingSpeechModelRepository(
            settings = settings,
            modelsDir = File(dir, "models"),
            downloader = downloader,
            ioDispatcher = Dispatchers.Unconfined,
            maxUnpackedBytes = maxUnpackedBytes,
            downloadAllowed = { allowed },
        )

    @Test
    fun `waits for Wi-Fi before downloading, but an installed model needs no network`() = runTest {
        allowed = false
        val repo = repository()

        assertEquals(SpeechModelState.WaitingForWifi, repo.ensureReady())
        assertEquals(SpeechModelState.WaitingForWifi, repo.state.value)
        assertTrue(downloader.urls.isEmpty())

        allowed = true
        assertIs<SpeechModelState.Ready>(repo.ensureReady())
        allowed = false
        assertIs<SpeechModelState.Ready>(repository().ensureReady())
        assertEquals(1, downloader.urls.size)
    }

    @Test
    fun `downloads, verifies and unpacks the model, using the archive's top folder as the model`() = runTest {
        val repo = repository()

        val state = repo.ensureReady()

        val ready = assertIs<SpeechModelState.Ready>(state)
        assertEquals("acoustic", File(ready.path, "am/final.mdl").readText())
        assertEquals("conf", File(ready.path, "conf/model.conf").readText())
        assertEquals(state, repo.state.value)
        assertEquals(listOf(URL), downloader.urls)
        // Only the installed model is left behind: no archive or staging leftovers.
        assertEquals(listOf(File(ready.path).name), File(dir, "models").list()!!.toList())
    }

    @Test
    fun `an installed model is not downloaded again`() = runTest {
        val repo = repository()
        repo.ensureReady()

        val second = repository().ensureReady()

        assertIs<SpeechModelState.Ready>(second)
        assertEquals(1, downloader.urls.size)
    }

    @Test
    fun `rejects an archive whose hash does not match the pinned one`() = runTest {
        downloader.body = zip("evil/am/final.mdl" to "tampered")

        val state = repository().ensureReady()

        val failed = assertIs<SpeechModelState.Failed>(state)
        assertTrue("SHA-256" in failed.reason)
        assertTrue(File(dir, "models").list()!!.isEmpty())
    }

    @Test
    fun `rejects entries that would escape the model directory`() = runTest {
        val evil = zip("../../escaped.txt" to "boom")
        downloader.body = evil
        settings.settings.value = settingsFor(evil)

        val state = repository().ensureReady()

        assertIs<SpeechModelState.Failed>(state)
        assertFalse(File(dir, "escaped.txt").exists())
        assertFalse(File(dir.parentFile, "escaped.txt").exists())
    }

    @Test
    fun `rejects archives that expand beyond the limit`() = runTest {
        val state = repository(maxUnpackedBytes = 4).ensureReady()

        assertIs<SpeechModelState.Failed>(state)
        assertTrue(File(dir, "models").list()!!.isEmpty())
    }

    @Test
    fun `rejects files that are not zip archives`() = runTest {
        val notZip = "<html>not found</html>".toByteArray()
        downloader.body = notZip
        settings.settings.value = settingsFor(notZip)

        assertIs<SpeechModelState.Failed>(repository().ensureReady())
    }

    @Test
    fun `download failures are reported, not thrown`() = runTest {
        val repo =
            DownloadingSpeechModelRepository(
                settings = settings,
                modelsDir = File(dir, "models"),
                downloader = { throw IOException("offline") },
                ioDispatcher = Dispatchers.Unconfined,
            )

        assertEquals(SpeechModelState.Failed("offline"), repo.ensureReady())
    }

    @Test
    fun `changing the configured model installs the new one and removes the old`() = runTest {
        val repo = repository()
        val first = assertIs<SpeechModelState.Ready>(repo.ensureReady())

        val newer = zip("model/am/final.mdl" to "newer")
        downloader.body = newer
        settings.settings.value = settingsFor(newer)
        val second = assertIs<SpeechModelState.Ready>(repo.ensureReady())

        assertEquals("newer", File(second.path, "am/final.mdl").readText())
        assertFalse(File(first.path).exists())
    }

    @Test
    fun `no engine needs no model`() = runTest {
        settings.settings.value = testSettings().copy(speech = SpeechSettings(sttEngine = SttEngine.NONE))

        assertEquals(SpeechModelState.NotRequired, repository().ensureReady())
        assertEquals(emptyList(), downloader.urls)
    }

    @Test
    fun `the HTTPS downloader refuses plain HTTP`() {
        val error = runCatching { HttpsModelDownloader().open("http://models.example/m.zip") }.exceptionOrNull()

        assertIs<IOException>(error)
    }

    private companion object {
        const val URL = "https://models.example/vosk-model-test.zip"

        fun settingsFor(archive: ByteArray) = testSettings().copy(
            speech = SpeechSettings(sttEngine = SttEngine.VOSK, modelUrl = URL, modelSha256 = sha256(archive)),
        )

        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        /** Builds a zip from (path, content) pairs; a null content makes a directory entry. */
        fun zip(vararg entries: Pair<String, String?>): ByteArray {
            val bytes = ByteArrayOutputStream()
            ZipOutputStream(bytes).use { zip ->
                for ((name, content) in entries) {
                    zip.putNextEntry(ZipEntry(name))
                    content?.let { zip.write(it.toByteArray()) }
                    zip.closeEntry()
                }
            }
            return bytes.toByteArray()
        }
    }
}
