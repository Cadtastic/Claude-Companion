package dev.companion.data.privacy

import dev.companion.data.speech.HttpsModelDownloader
import dev.companion.data.speech.ModelDownloader
import dev.companion.domain.model.DetectorModel
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.security.MessageDigest

/**
 * Keeps the privacy guard's detection models under [dir] (ADR-0022), each in
 * a file named after its pinned SHA-256. A download whose hash differs is
 * deleted, never loaded; a file already on disk is re-hashed once per process
 * before it is first used, so a damaged file is replaced rather than run.
 * Blocking; call it on an IO dispatcher.
 */
public class DetectorModelFiles(
    private val dir: File,
    private val downloader: ModelDownloader = HttpsModelDownloader(),
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    private val verified = mutableSetOf<String>()

    /** The model file, downloading it first when needed. [onProgress] gets a percentage, or null if unknown. */
    @Synchronized
    @Throws(IOException::class)
    public fun ensure(model: DetectorModel, onProgress: (Int?) -> Unit = {}): File {
        val target = File(dir, "${model.sha256}$SUFFIX")
        if (target.isFile && (model.sha256 in verified || sha256(target) == model.sha256)) {
            verified += model.sha256
            return target
        }
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create the privacy model folder")
        val part = File(dir, "${model.sha256}$PART_SUFFIX")
        try {
            val actual = download(model.url, part, onProgress)
            if (actual != model.sha256) throw IOException("Downloaded privacy model does not match its pinned SHA-256")
            target.delete()
            if (!part.renameTo(target)) throw IOException("Could not move the privacy model into place")
            verified += model.sha256
            return target
        } finally {
            part.delete()
        }
    }

    /** Deletes model files other than [keep], for example after the config names a new model. */
    @Synchronized
    public fun prune(keep: Collection<DetectorModel>) {
        val names = keep.map { "${it.sha256}$SUFFIX" }.toSet()
        dir.listFiles().orEmpty().filter { it.isFile && it.name !in names }.forEach { it.delete() }
    }

    private fun download(url: String, part: File, onProgress: (Int?) -> Unit): String {
        val digest = MessageDigest.getInstance("SHA-256")
        downloader.open(url).use { download ->
            val total = download.contentLength
            if (total != null && total > maxBytes) throw IOException("Privacy model is larger than allowed")
            part.outputStream().buffered().use { out ->
                val buffer = ByteArray(BUFFER_SIZE)
                var received = 0L
                var lastPercent: Int? = -1
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Download interrupted")
                    val read = download.body.read(buffer)
                    if (read < 0) break
                    received += read
                    if (received > maxBytes) throw IOException("Privacy model is larger than allowed")
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                    val percent = total?.let { (received * PERCENT / it).toInt().coerceAtMost(PERCENT) }
                    if (percent != lastPercent) {
                        lastPercent = percent
                        onProgress(percent)
                    }
                }
            }
        }
        return digest.digest().toHex()
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    public companion object {
        /** Far above the default models (0.2 MB and 4 MB), low enough to stop a runaway download. */
        public const val DEFAULT_MAX_BYTES: Long = 64L * 1024 * 1024
        private const val SUFFIX = ".onnx"
        private const val PART_SUFFIX = ".part"
        private const val BUFFER_SIZE = 64 * 1024
        private const val PERCENT = 100
    }
}
