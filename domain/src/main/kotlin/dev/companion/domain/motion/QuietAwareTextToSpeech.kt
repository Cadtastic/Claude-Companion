package dev.companion.domain.motion

import dev.companion.domain.port.TextToSpeech
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/**
 * Wraps a [TextToSpeech] so it stays silent while [quiet] is true (F4): speech
 * in progress stops when quiet starts, and new text is skipped until it ends.
 * Answers still appear on screen; only the voice is muted.
 */
public class QuietAwareTextToSpeech(
    private val delegate: TextToSpeech,
    private val quiet: StateFlow<Boolean>,
    scope: CoroutineScope,
) : TextToSpeech {
    init {
        scope.launch { quiet.filter { it }.collect { delegate.stop() } }
    }

    override suspend fun speak(text: String) {
        if (quiet.value) return
        delegate.speak(text)
    }

    override fun stop(): Unit = delegate.stop()
}
