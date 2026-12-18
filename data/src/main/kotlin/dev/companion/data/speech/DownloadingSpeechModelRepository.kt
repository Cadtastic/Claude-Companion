package dev.companion.data.speech

import dev.companion.domain.model.SpeechModelState
import dev.companion.domain.model.SpeechSettings
import dev.companion.domain.model.SttEngine
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.SpeechModelRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/**
 * Installs the speech model named in [SpeechSettings] under [modelsDir]
 * (ADR-0009):
 *
 * 1. Download the archive over HTTPS into a temporary file, hashing as it goes.
 * 2. Reject it unless its SHA-256 equals the pinned [SpeechSettings.modelSha256].
 * 3. Unpack into a staging directory, refusing entries that would escape it
 *    and archives that expand beyond [maxUnpackedBytes].
 * 4. Move the model into place and mark it complete, then delete older models.
 *
 * Each model lives in a directory named after its hash, so changing the
 * configured model installs the new one and a half-finished install is never
 * mistaken for a complete one.
 *
 * A download starts only when [downloadAllowed] says so (F7, ADR-0018): the
 * model is tens of megabytes, too much for mobile data by default. Until then
 * the state is [SpeechModelState.WaitingForWifi].
 */
public class DownloadingSpeechModelRepository(
    private val settings: SettingsRepository,
    private val modelsDir: File,
    private val downloader: ModelDownloader = HttpsModelDownloader(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxArchiveBytes: Long = DEFAULT_MAX_ARCHIVE_BYTES,
    private val maxUnpackedBytes: Long = DEFAULT_MAX_UNPACKED_BYTES,
    private val downloadAllowed: suspend () -> Boolean = { true },
) : SpeechModelRepository {
    private val mutableState = MutableStateFlow<SpeechModelState>(SpeechModelState.Missing)
    override val state: StateFlow<SpeechModelState> = mutableState.asStateFlow()

    private val mutex = Mutex()

    override suspend fun ensureReady(): SpeechModelState = mutex.withLock {
        val speech = settings.settings.first().speech
        val next =
            if (speech.sttEngine == SttEngine.NONE) {
                SpeechModelState.NotRequired
            } else {
                val target = File(modelsDir, "${speech.sttEngine.name.lowercase()}-${speech.modelSha256}")
                if (File(target, COMPLETE_MARKER).isFile) {
                    SpeechModelState.Ready(target.path)
                } else if (!downloadAllowed()) {
                    SpeechModelState.WaitingForWifi
                } else {
                    withContext(ioDispatcher) { install(speech, target) }
                }
            }
        mutableState.value = next
        next
    }

    private suspend fun install(speech: SpeechSettings, target: File): SpeechModelState {
        val archive = File(modelsDir, "${target.name}.download")
        val staging = File(modelsDir, "${target.name}.staging")
        return try {
            if (!modelsDir.isDirectory && !modelsDir.mkdirs()) throw IOException("Cannot create $modelsDir")
            mutableState.value = SpeechModelState.Downloading(percent = null)
            download(speech, archive)
            mutableState.value = SpeechModelState.Installing
            staging.deleteRecursively()
            unpack(archive, staging)
            val root = modelRoot(staging)
            target.deleteRecursively()
            if (!root.renameTo(target)) throw IOException("Could not move the model into place")
            File(target, COMPLETE_MARKER).writeText(speech.modelSha256)
            deleteOtherModels(keep = target)
            SpeechModelState.Ready(target.path)
        } catch (e: IOException) {
            SpeechModelState.Failed(e.message ?: e.javaClass.simpleName)
        } catch (e: CancellationException) {
            mutableState.value = SpeechModelState.Missing
            throw e
        } finally {
            archive.delete()
            staging.deleteRecursively()
        }
    }

    private suspend fun download(speech: SpeechSettings, archive: File) {
        val digest = MessageDigest.getInstance("SHA-256")
        downloader.open(speech.modelUrl).use { download ->
            val total = download.contentLength
            if (total != null && total > maxArchiveBytes) throw IOException("Model archive is larger than allowed")
            archive.outputStream().buffered().use { out ->
                val buffer = ByteArray(BUFFER_SIZE)
                var received = 0L
                var lastPercent: Int? = -1
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = download.body.read(buffer)
                    if (read < 0) break
                    received += read
                    if (received > maxArchiveBytes) throw IOException("Model archive is larger than allowed")
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                    val percent = total?.let { (received * PERCENT / it).toInt().coerceAtMost(PERCENT) }
                    if (percent != lastPercent) {
                        lastPercent = percent
                        mutableState.value = SpeechModelState.Downloading(percent)
                    }
                }
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != speech.modelSha256) {
            throw IOException("Downloaded model does not match its pinned SHA-256 (got $actual)")
        }
    }

    private suspend fun unpack(archive: File, staging: File) {
        if (!staging.mkdirs()) throw IOException("Cannot create $staging")
        val stagingRoot = staging.canonicalPath + File.separator
        var unpacked = 0L
        var entries = 0
        try {
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    currentCoroutineContext().ensureActive()
                    if (++entries > MAX_ENTRIES) throw IOException("Model archive has too many entries")
                    val out = File(staging, entry.name)
                    // Zip Slip: an entry such as "../../x" must not write outside the staging directory.
                    if (!out.canonicalPath.startsWith(stagingRoot)) throw IOException("Unsafe path in model archive")
                    if (entry.isDirectory) {
                        if (!out.isDirectory && !out.mkdirs()) throw IOException("Cannot create ${entry.name}")
                        continue
                    }
                    out.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) throw IOException("Cannot create $it") }
                    out.outputStream().buffered().use { sink ->
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            unpacked += read
                            if (unpacked > maxUnpackedBytes) throw IOException("Model archive expands beyond the limit")
                            sink.write(buffer, 0, read)
                        }
                    }
                }
            }
        } catch (e: ZipException) {
            throw IOException("Model archive is not a valid zip file", e)
        }
    }

    /** Model archives usually wrap everything in one top-level folder; use it as the model directory. */
    private fun modelRoot(staging: File): File {
        val children = staging.listFiles().orEmpty()
        if (children.isEmpty()) throw IOException("Model archive is empty")
        return children.singleOrNull()?.takeIf { it.isDirectory } ?: staging
    }

    private fun deleteOtherModels(keep: File) {
        modelsDir.listFiles().orEmpty().filter { it != keep && it.isDirectory }.forEach { it.deleteRecursively() }
    }

    public companion object {
        /** 2 GiB: far above any small on-device model, low enough to protect storage from a runaway download. */
        public const val DEFAULT_MAX_ARCHIVE_BYTES: Long = 2L * 1024 * 1024 * 1024
        public const val DEFAULT_MAX_UNPACKED_BYTES: Long = 4L * 1024 * 1024 * 1024
        internal const val COMPLETE_MARKER: String = ".complete"
        private const val MAX_ENTRIES = 100_000
        private const val BUFFER_SIZE = 64 * 1024
        private const val PERCENT = 100
    }
}
