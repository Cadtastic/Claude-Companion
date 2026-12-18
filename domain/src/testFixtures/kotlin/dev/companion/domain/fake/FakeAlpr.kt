package dev.companion.domain.fake

import dev.companion.domain.model.AlprAlert
import dev.companion.domain.model.AlprArea
import dev.companion.domain.model.AlprMapResult
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.port.AlprAlerts
import dev.companion.domain.port.AlprCache
import dev.companion.domain.port.AlprMap

/** Answers every query with [result] and records each one in [queries]. */
class FakeAlprMap(var result: AlprMapResult = AlprMapResult.Ok(emptyList())) : AlprMap {
    data class Query(val center: GeoPoint, val radiusMeters: Int)

    val queries = mutableListOf<Query>()

    override suspend fun camerasNear(center: GeoPoint, radiusMeters: Int): AlprMapResult {
        queries += Query(center, radiusMeters)
        return result
    }
}

class InMemoryAlprCache(var area: AlprArea? = null) : AlprCache {
    var saves: Int = 0
        private set
    var failSaves: Boolean = false

    override suspend fun load(): AlprArea? = area

    override suspend fun save(area: AlprArea) {
        check(!failSaves) { "storage failed" }
        saves++
        this.area = area
    }

    override suspend fun clear() {
        area = null
    }
}

class RecordingAlprAlerts : AlprAlerts {
    val shown = mutableListOf<Pair<AlprAlert, String>>()

    override suspend fun show(alert: AlprAlert, text: String) {
        shown += alert to text
    }
}
