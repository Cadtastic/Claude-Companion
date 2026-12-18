package dev.companion.domain.port

import dev.companion.domain.model.DuetInbox
import dev.companion.domain.model.DuetResult
import dev.companion.domain.model.DuetTarget
import kotlinx.coroutines.flow.Flow

/**
 * Opens Duet's web client in the configured browser (ADR-0007). Uses a public
 * `VIEW` intent only; it never automates the browser.
 */
public fun interface DuetBridge {
    public suspend fun open(): DuetResult
}

/**
 * Duet notifications posted by the configured browser for the configured Duet
 * origin (F5). Implementations read notifications through Android's
 * notification listener and only ever fire intents the notification itself
 * carries.
 */
public interface DuetNotificationCenter {
    /** Current inbox. Emits on every change and when access changes. */
    public val inbox: Flow<DuetInbox>

    /** Fires the notification's content intent or one of its actions. */
    public suspend fun perform(key: String, target: DuetTarget): DuetResult

    /** Removes the notification from the system shade. */
    public suspend fun dismiss(key: String): DuetResult

    /** Opens the system screen where the user grants notification access. */
    public suspend fun requestAccess(): DuetResult

    /** Re-checks access (for example when the screen resumes) and asks the system to reconnect if needed. */
    public fun refresh()
}
