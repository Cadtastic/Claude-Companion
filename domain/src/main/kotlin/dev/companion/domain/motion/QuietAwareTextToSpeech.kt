package dev.companion.domain.motion

import dev.companion.domain.port.TextToSpeech
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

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
        // Also stops speech that is not running through speak() here, such as an engine still finishing.
        scope.launch { quiet.filter { it }.collect { delegate.stop() } }
    }

    override suspend fun speak(text: String) {
        if (quiet.value) return
        // The engine may take a while to start; if quiet begins meanwhile, cancel rather than let it play.
        coroutineScope {
            val speaking = async { delegate.speak(text) }
            val quieted = async { quiet.first { it } }
            select {
                speaking.onAwait {}
                quieted.onAwait {}
            }
            coroutineContext.cancelChildren()
        }
    }

    override fun stop(): Unit = delegate.stop()
}
