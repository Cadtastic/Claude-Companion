package dev.companion.hardware.speech

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import java.io.IOException

/** The microphone could not be opened or stopped delivering audio. */
class MicrophoneUnavailableException(message: String) : IOException(message)

/**
 * 16-bit mono PCM from the microphone, in chunks of about [chunkMs]. Recording
 * starts when the flow is collected and stops, releasing the microphone, when
 * the collection ends.
 */
class AudioRecordPcmSource(
    private val context: Context,
    val sampleRate: Int = DEFAULT_SAMPLE_RATE,
    private val chunkMs: Int = DEFAULT_CHUNK_MS,
) {
    fun hasPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Throws [SecurityException] without the microphone permission, [MicrophoneUnavailableException] if busy. */
    // The permission is checked right before AudioRecord is created; lint cannot see across the flow builder.
    @SuppressLint("MissingPermission")
    fun frames(): Flow<ShortArray> = flow {
        if (!hasPermission()) throw SecurityException("RECORD_AUDIO not granted")
        val minBuffer = AudioRecord.getMinBufferSize(sampleRate, CHANNEL, ENCODING)
        if (minBuffer <= 0) throw MicrophoneUnavailableException("Unsupported audio format")
        val chunk = ShortArray(sampleRate * chunkMs / MS_PER_SECOND)
        val record =
            try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    CHANNEL,
                    ENCODING,
                    maxOf(minBuffer, chunk.size * BYTES_PER_SAMPLE * BUFFERED_CHUNKS),
                )
            } catch (e: IllegalArgumentException) {
                throw MicrophoneUnavailableException("Unsupported audio format: ${e.message}")
            }
        try {
            if (record.state != AudioRecord.STATE_INITIALIZED) throw MicrophoneUnavailableException("Microphone busy")
            try {
                record.startRecording()
            } catch (e: IllegalStateException) {
                throw MicrophoneUnavailableException("Microphone busy: ${e.message}")
            }
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw MicrophoneUnavailableException("Microphone busy")
            }
            while (currentCoroutineContext().isActive) {
                val read = record.read(chunk, 0, chunk.size)
                if (read < 0) throw MicrophoneUnavailableException("Microphone read failed ($read)")
                if (read > 0) emit(chunk.copyOf(read))
            }
        } finally {
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
            record.release()
        }
    }.flowOn(Dispatchers.IO)

    companion object {
        /** What small on-device speech models expect. */
        const val DEFAULT_SAMPLE_RATE: Int = 16_000
        const val DEFAULT_CHUNK_MS: Int = 100
        private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        private const val MS_PER_SECOND = 1_000
        private const val BYTES_PER_SAMPLE = 2
        private const val BUFFERED_CHUNKS = 4
    }
}
