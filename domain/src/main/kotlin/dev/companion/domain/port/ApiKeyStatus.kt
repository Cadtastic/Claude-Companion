package dev.companion.domain.port

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** What the person decided about the optional Claude API key (ADR-0030). */
public enum class ApiKeyState {
    /** Not asked yet, or everything was wiped: first-run setup asks. */
    UNDECIDED,

    /** The person chose to use the launcher without a key. */
    SKIPPED,

    /** A key is stored on the device. */
    SAVED,
}

/**
 * Whether Claude can be called at all, for features that adapt when it can't.
 * It never exposes the key itself; only the code that calls Claude or sets
 * the key up needs [SecretStore].
 */
public interface ApiKeyStatus {
    public val keyState: Flow<ApiKeyState>
}

/** True while a key is stored, updated as it is added or removed. */
public val ApiKeyStatus.hasKey: Flow<Boolean>
    get() = keyState.map { it == ApiKeyState.SAVED }.distinctUntilChanged()

public suspend fun ApiKeyStatus.hasKeyNow(): Boolean = keyState.first() == ApiKeyState.SAVED
