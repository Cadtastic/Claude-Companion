package dev.companion.domain.port

import dev.companion.domain.model.DuetNotification
import kotlinx.coroutines.flow.Flow

/** Talks to the official Claude app through public Android mechanisms only (ADR-0002). */
public interface DuetBridge {
    public fun open()

    public val notifications: Flow<DuetNotification>
}
