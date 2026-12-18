package dev.companion.hardware.speech

import android.util.Log
import dev.companion.domain.model.SpeechError
import dev.companion.domain.model.SpeechModelState
import dev.companion.domain.model.SpeechResult
import dev.companion.domain.port.SpeechModelRepository
import dev.companion.domain.port.SpeechToText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.IOException

/**
 * Offline speech-to-text with Vosk (ADR-0009). Audio never leaves the device.
 *
 * The model comes from [models], which downloads and verifies it on first use.
 * It is loaded once and kept in memory, so later presses start instantly.
 */
class VoskSpeechToText(private val models: SpeechModelRepository, private val audio: AudioRecordPcmSource) :
    SpeechToText {
    private val modelLock = Mutex()
    private var loaded: Pair<String, Model>? = null

    override fun listen(awaitStop: suspend () -> Unit): Flow<SpeechResult> = channelFlow {
        if (!audio.hasPermission()) {
            send(SpeechResult.Error(SpeechError.MicrophonePermission))
            return@channelFlow
        }
        // Never wait on an install from here: a press during the first download reports it at once,
        // and a failed install is retried only through prepare() (the Retry button), not on every press.
        when (val current = models.state.value) {
            is SpeechModelState.Downloading, SpeechModelState.Installing, is SpeechModelState.Failed ->
                return@channelFlow send(SpeechResult.Error(SpeechError.ModelNotReady(current)))
            else -> Unit
        }
        val model =
            when (val state = models.ensureReady()) {
                is SpeechModelState.Ready -> load(state.path) ?: return@channelFlow send(MODEL_LOAD_FAILED)
                SpeechModelState.NotRequired -> return@channelFlow send(SpeechResult.Error(SpeechError.Disabled))
                else -> return@channelFlow send(SpeechResult.Error(SpeechError.ModelNotReady(state)))
            }

        val recognizer =
            try {
                Recognizer(model, audio.sampleRate.toFloat())
            } catch (e: IOException) {
                Log.e(TAG, "Could not create a recogniser", e)
                return@channelFlow send(SpeechResult.Error(SpeechError.Engine("Could not start recognition")))
            }
        recognizer.use {
            var failed = false
            val capture =
                launch(Dispatchers.IO) {
                    try {
                        recognize(recognizer)
                    } catch (e: MicrophoneUnavailableException) {
                        Log.w(TAG, "Microphone unavailable", e)
                        failed = true
                        send(SpeechResult.Error(SpeechError.MicrophoneUnavailable))
                    } catch (e: SecurityException) {
                        Log.w(TAG, "Microphone permission revoked", e)
                        failed = true
                        send(SpeechResult.Error(SpeechError.MicrophonePermission))
                    }
                }
            val stop = launch { awaitStop() }
            try {
                // Stop on release, or early if the microphone fails.
                select {
                    capture.onJoin {}
                    stop.onJoin {}
                }
            } finally {
                // Even when cancelled, wait until capture has left native code before the recogniser is freed.
                withContext(NonCancellable) {
                    stop.cancel()
                    capture.cancelAndJoin()
                }
            }
            if (!failed) {
                withContext(Dispatchers.IO) { text(recognizer.finalResult, "text") }
                    ?.let { send(SpeechResult.Final(it)) }
            }
        }
    }

    /** Installs and loads the model ahead of the first press, so no speech is lost while it loads. */
    override suspend fun prepare() {
        val state = models.ensureReady()
        if (state is SpeechModelState.Ready) load(state.path)
    }

    private suspend fun ProducerScope<SpeechResult>.recognize(recognizer: Recognizer) {
        var lastPartial = ""
        audio.frames().collect { frame ->
            if (recognizer.acceptWaveForm(frame, frame.size)) {
                lastPartial = ""
                text(recognizer.result, "text")?.let { send(SpeechResult.Final(it)) }
            } else {
                val partial = text(recognizer.partialResult, "partial").orEmpty()
                if (partial != lastPartial) {
                    lastPartial = partial
                    send(SpeechResult.Partial(partial))
                }
            }
        }
    }

    private suspend fun load(path: String): Model? = modelLock.withLock {
        loaded?.takeIf { it.first == path }?.let { return@withLock it.second }
        withContext(Dispatchers.IO) {
            try {
                LibVosk.setLogLevel(LogLevel.WARNINGS)
                val model = Model(path)
                // The previous model is not closed: a capture that started before the switch may still use it.
                // Switching models is rare (a configuration change), so the memory is an acceptable cost.
                loaded = path to model
                model
            } catch (e: IOException) {
                Log.e(TAG, "Could not load the speech model", e)
                null
            }
        }
    }

    private fun text(json: String, key: String): String? = try {
        JSONObject(json).optString(key).trim().takeIf { it.isNotEmpty() }
    } catch (e: JSONException) {
        Log.w(TAG, "Unexpected recogniser output", e)
        null
    }

    private companion object {
        const val TAG = "CompanionStt"
        val MODEL_LOAD_FAILED = SpeechResult.Error(SpeechError.Engine("Could not load the speech model"))
    }
}
