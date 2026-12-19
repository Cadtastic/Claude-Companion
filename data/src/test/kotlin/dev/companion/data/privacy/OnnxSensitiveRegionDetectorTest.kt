package dev.companion.data.privacy

import dev.companion.data.speech.Download
import dev.companion.data.speech.ModelDownloader
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.DetectorModel
import dev.companion.domain.model.GuardFailure
import dev.companion.domain.model.GuardModelState
import dev.companion.domain.model.PixelImage
import dev.companion.domain.model.PrivacyGuardException
import dev.companion.domain.model.PrivacyGuardSettings
import dev.companion.domain.model.RegionKind
import dev.companion.domain.port.TensorSession
import dev.companion.domain.port.TensorSessionFactory
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OnnxSensitiveRegionDetectorTest {
    @TempDir
    lateinit var dir: File

    private val faceBytes = "face model".toByteArray()
    private val plateBytes = "plate model".toByteArray()
    private val face = DetectorModel("https://models.example/face.onnx", sha(faceBytes))
    private val plate = DetectorModel("https://models.example/plate.onnx", sha(plateBytes))

    private val served = mutableMapOf(
        "https://models.example/face.onnx" to faceBytes,
        "https://models.example/plate.onnx" to plateBytes,
    )
    private val downloads = mutableListOf<String>()
    private val downloader =
        ModelDownloader { url ->
            downloads += url
            val bytes = served[url] ?: throw IOException("offline")
            Download(ByteArrayInputStream(bytes), bytes.size.toLong())
        }

    private val opened = mutableListOf<String>()
    private val closed = mutableListOf<String>()
    private var faceOutputs: Map<String, FloatArray> = emptyFaceOutputs()
    private var faceRuns = 0

    private val sessions =
        TensorSessionFactory { file ->
            val content = file.readText()
            opened += content
            object : TensorSession {
                override fun run(input: FloatArray, shape: LongArray): Map<String, FloatArray> =
                    if (content == "face model") {
                        faceRuns++
                        faceOutputs
                    } else {
                        val count = LpdYuNetPlateDecoder.priors().size / 4
                        mapOf(
                            "loc" to FloatArray(count * 14),
                            "conf" to FloatArray(count * 2),
                            "iou" to FloatArray(count),
                        )
                    }

                override fun close() {
                    closed += content
                }
            }
        }

    private fun detector(
        privacy: PrivacyGuardSettings,
        testScope: kotlinx.coroutines.test.TestScope,
    ): OnnxSensitiveRegionDetector {
        val dispatcher = StandardTestDispatcher(testScope.testScheduler)
        return OnnxSensitiveRegionDetector(
            FakeSettingsRepository(testSettings().copy(privacy = privacy)),
            DetectorModelFiles(File(dir, "models"), downloader),
            sessions,
            ioDispatcher = dispatcher,
            computeDispatcher = dispatcher,
        )
    }

    private val guard get() = PrivacyGuardSettings(faceModel = face, plateModel = plate)

    @Test
    fun `prepare downloads, verifies and loads both models once`() = runTest {
        val detector = detector(guard, this)

        assertEquals(GuardModelState.Ready, detector.prepare())
        assertEquals(GuardModelState.Ready, detector.prepare())

        assertEquals(2, downloads.size)
        assertEquals(listOf("face model", "plate model"), opened)
    }

    @Test
    fun `a download with the wrong hash is rejected and nothing is loaded`() = runTest {
        served["https://models.example/face.onnx"] = "tampered".toByteArray()
        val detector = detector(guard, this)

        assertIs<GuardModelState.Failed>(detector.prepare())
        assertTrue(opened.isEmpty())
        assertTrue(File(dir, "models").listFiles().orEmpty().none { it.name.startsWith(face.sha256) })
    }

    @Test
    fun `offline, detect fails closed`() = runTest {
        served.clear()
        val detector = detector(guard, this)

        val e = assertFailsWith<PrivacyGuardException> { detector.detect(image(), setOf(RegionKind.FACE)) }
        assertEquals(GuardFailure.NOT_READY, e.failure)
    }

    @Test
    fun `faces are mapped back into photo pixels`() = runTest {
        faceOutputs =
            emptyFaceOutputs().also {
                it.getValue("cls_32")[0] = 1f
                it.getValue("obj_32")[0] = 1f
            }
        val detector = detector(guard, this)

        val region = detector.detect(image(960, 720), setOf(RegionKind.FACE)).single()

        assertEquals(RegionKind.FACE, region.kind)
        // Cell (0,0) at stride 32 with zero offsets is a 32 px box centred on the origin; the photo is 1.5x the input.
        assertEquals(-24f, region.box.left, 1e-3f)
        assertEquals(24f, region.box.right, 1e-3f)
    }

    @Test
    fun `large photos are also searched for faces quarter by quarter`() = runTest {
        val detector = detector(guard, this)
        detector.detect(image(1568, 1176), setOf(RegionKind.FACE))
        assertEquals(5, faceRuns)
        detector.detect(image(960, 720), setOf(RegionKind.FACE))
        assertEquals(6, faceRuns)
    }

    @Test
    fun `an inference error fails closed`() = runTest {
        faceOutputs = mapOf("cls_8" to FloatArray(1))
        val detector = detector(guard, this)

        val e = assertFailsWith<PrivacyGuardException> { detector.detect(image(), setOf(RegionKind.FACE)) }
        assertEquals(GuardFailure.REDACTION_FAILED, e.failure)
    }

    @Test
    fun `only the configured models are fetched, and switching off needs none`() = runTest {
        assertEquals(GuardModelState.Ready, detector(guard.copy(redact = setOf(RegionKind.PLATE)), this).prepare())
        assertEquals(listOf("https://models.example/plate.onnx"), downloads)

        assertEquals(GuardModelState.NotRequired, detector(guard.copy(redactPhotos = false), this).prepare())
    }

    @Test
    fun `a damaged file on disk is replaced`() = runTest {
        val files = DetectorModelFiles(File(dir, "models"), downloader)
        val file = files.ensure(face)
        file.writeText("damaged")

        val again = DetectorModelFiles(File(dir, "models"), downloader).ensure(face)

        assertEquals("face model", again.readText())
        assertEquals(2, downloads.size)
    }

    private fun image(width: Int = 64, height: Int = 48) = PixelImage(width, height, IntArray(width * height))

    private fun emptyFaceOutputs(): Map<String, FloatArray> = buildMap {
        for (stride in intArrayOf(8, 16, 32)) {
            val cells = (640 / stride) * (640 / stride)
            put("cls_$stride", FloatArray(cells))
            put("obj_$stride", FloatArray(cells))
            put("bbox_$stride", FloatArray(cells * 4))
        }
    }

    private fun sha(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
