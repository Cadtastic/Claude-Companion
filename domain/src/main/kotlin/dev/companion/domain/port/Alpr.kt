package dev.companion.domain.port

import dev.companion.domain.model.AlprAlert
import dev.companion.domain.model.AlprArea
import dev.companion.domain.model.AlprMapResult
import dev.companion.domain.model.GeoPoint

/**
 * Where plate readers are mapped (F13, ADR-0027): OpenStreetMap through an
 * Overpass server. Only a coarse circle is sent, never a fix.
 */
public fun interface AlprMap {
    /** Cameras within [radiusMeters] of [center]. Never throws for network or server failures. */
    public suspend fun camerasNear(center: GeoPoint, radiusMeters: Int): AlprMapResult
}

/** The last downloaded area, kept sealed on the device for offline use. */
public interface AlprCache {
    /** The saved area, or null when none is saved or it can't be read. */
    public suspend fun load(): AlprArea?

    public suspend fun save(area: AlprArea)

    /** Deletes the area and its key. */
    public suspend fun clear()
}

/** Shows a warning, for example as a notification. Speaking it is the watcher's job. */
public fun interface AlprAlerts {
    public suspend fun show(alert: AlprAlert, text: String)
}
