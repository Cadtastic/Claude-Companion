package dev.companion.hardware.speech

import android.content.Context
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import dev.companion.domain.model.SpeechSettings
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.TextToSpeech
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import android.speech.tts.TextToSpeech as PlatformTts

/**
 * Speaks through Android's text-to-speech API with whichever engine is
 * installed (ADR-0009). The de-Googled OS ships none, so install an open-source
 * engine such as RHVoice or eSpeak NG from F-Droid (docs/configuration.md#speech).
 * With no engine, answers are shown but not spoken.
 */
class AndroidTextToSpeech(private val context: Context, private val settings: SettingsRepository) : TextToSpeech {
    private val engineLock = Mutex()

    @Volatile
    private var engine: PlatformTts? = null

    /** Engine package the current [engine] was created for, or that last failed to start. */
    private var enginePackage: String? = null

    @Volatile
    private var engineFailed = false
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    override suspend fun speak(text: String) {
        val speech = settings.settings.first().speech
        val tts = engineFor(speech) ?: return
        val id = UUID.randomUUID().toString()
        val done = CompletableDeferred<Unit>()
        pending[id] = done
        try {
            tts.setSpeechRate(speech.ttsRate)
            if (tts.speak(text, PlatformTts.QUEUE_ADD, null, id) != PlatformTts.SUCCESS) return
            done.await()
        } catch (e: CancellationException) {
            tts.stop()
            throw e
        } finally {
            pending.remove(id)
        }
    }

    override fun stop() {
        // A missing engine may have been installed since; try again on the next answer.
        engineFailed = false
        engine?.stop()
        pending.values.forEach { it.complete(Unit) }
    }

    private suspend fun engineFor(speech: SpeechSettings): PlatformTts? = engineLock.withLock {
        if (engine != null && enginePackage == speech.ttsEngine) return@withLock engine
        if (engineFailed && enginePackage == speech.ttsEngine) return@withLock null
        engine?.shutdown()
        engine = null
        enginePackage = speech.ttsEngine
        engine = start(speech.ttsEngine)
        engineFailed = engine == null
        engine
    }

    private suspend fun start(packageName: String?): PlatformTts? = withContext(Dispatchers.Main) {
        var created: PlatformTts? = null
        val status =
            suspendCancellableCoroutine { continuation ->
                // onInit can fire again if the engine process restarts; only the first call matters here.
                val listener = PlatformTts.OnInitListener { if (continuation.isActive) continuation.resume(it) }
                created =
                    if (packageName == null) {
                        PlatformTts(context, listener)
                    } else {
                        PlatformTts(context, listener, packageName)
                    }
                continuation.invokeOnCancellation { created?.shutdown() }
            }
        val tts = created ?: return@withContext null
        if (status != PlatformTts.SUCCESS) {
            Log.w(TAG, "No text-to-speech engine available (${packageName ?: "system default"}); answers stay silent")
            tts.shutdown()
            return@withContext null
        }
        tts.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String) = Unit

                override fun onDone(utteranceId: String) = finish(utteranceId)

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String) = finish(utteranceId)

                override fun onError(utteranceId: String, errorCode: Int) = finish(utteranceId)

                override fun onStop(utteranceId: String, interrupted: Boolean) = finish(utteranceId)
            },
        )
        tts
    }

    private fun finish(utteranceId: String) {
        pending[utteranceId]?.complete(Unit)
    }

    private companion object {
        const val TAG = "CompanionTts"
    }
}
