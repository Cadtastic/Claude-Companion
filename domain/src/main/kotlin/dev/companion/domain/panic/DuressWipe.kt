package dev.companion.domain.panic

import kotlinx.coroutines.CancellationException

/**
 * Erases the launcher's own data after a duress PIN, when the user turned
 * that on (F17, ADR-0023): conversation history and the offline queue,
 * captures, places, tool servers, tokens and the API key. Each step is a
 * store's existing clear operation, most of which also destroy their
 * Keystore key, so nothing written before can be read back.
 *
 * It never touches the panic store, so the alert keeps going, and it is not
 * a factory reset: the OS, other apps and their data are left alone.
 * A failing step is reported and the rest still run.
 */
public class DuressWipe(private val steps: List<suspend () -> Unit>, private val onError: (Exception) -> Unit = {}) {
    public suspend operator fun invoke() {
        for (step in steps) {
            try {
                step()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e)
            }
        }
    }
}
