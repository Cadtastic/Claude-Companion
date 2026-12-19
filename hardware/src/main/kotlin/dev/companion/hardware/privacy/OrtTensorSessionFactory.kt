package dev.companion.hardware.privacy

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import dev.companion.domain.port.TensorSession
import dev.companion.domain.port.TensorSessionFactory
import java.io.File
import java.io.IOException
import java.nio.FloatBuffer

/**
 * Runs the privacy guard's detection models with ONNX Runtime on the CPU
 * (ADR-0022). No Google Play services, no network, no NNAPI: the CPU path
 * behaves the same on every GSI.
 */
class OrtTensorSessionFactory(private val threads: Int = DEFAULT_THREADS) : TensorSessionFactory {
    override fun open(model: File): TensorSession {
        val environment = OrtEnvironment.getEnvironment()
        return try {
            val options =
                OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(threads)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
            OrtTensorSession(environment, environment.createSession(model.path, options))
        } catch (e: OrtException) {
            throw IOException("Could not load the privacy model: ${e.message}", e)
        }
    }

    private class OrtTensorSession(private val environment: OrtEnvironment, private val session: OrtSession) :
        TensorSession {
        private val inputName = session.inputNames.first()

        override fun run(input: FloatArray, shape: LongArray): Map<String, FloatArray> = try {
            OnnxTensor.createTensor(environment, FloatBuffer.wrap(input), shape).use { tensor ->
                session.run(mapOf(inputName to tensor)).use { result ->
                    result.associate { (name, value) ->
                        val buffer =
                            (value as? OnnxTensor)?.floatBuffer
                                ?: throw IOException("Output '$name' is not a float tensor")
                        name to FloatArray(buffer.remaining()).also { buffer.get(it) }
                    }
                }
            }
        } catch (e: OrtException) {
            throw IOException("Privacy model failed: ${e.message}", e)
        }

        override fun close() = session.close()
    }

    private companion object {
        /** The Helio P35 has 4 big cores; leave the rest for the UI. */
        const val DEFAULT_THREADS = 2
    }
}
