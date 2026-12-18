package dev.companion.domain.fake

import dev.companion.domain.model.Confidence
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.MapNoteDraft
import dev.companion.domain.model.MapNotesResult
import dev.companion.domain.model.Mode
import dev.companion.domain.model.NearbyNote
import dev.companion.domain.model.PostedNote
import dev.companion.domain.model.SurveillanceAssessment
import dev.companion.domain.model.SurveillanceKind
import dev.companion.domain.port.IdentifyResult
import dev.companion.domain.port.MapNotes
import dev.companion.domain.port.SurveillanceIdentifier
import kotlinx.coroutines.CompletableDeferred

/** Answers every photo with [result]; [calls] records the mode and token cap used. */
class FakeSurveillanceIdentifier(var result: IdentifyResult = IdentifyResult.Identified(alprAssessment())) :
    SurveillanceIdentifier {
    val calls = mutableListOf<Pair<Mode, Long>>()

    /** Complete this to let a pending [identify] return; null answers straight away. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun identify(photo: ImageBytes, mode: Mode, maxTokens: Long): IdentifyResult {
        calls += mode to maxTokens
        gate?.await()
        return result
    }
}

/** In-memory notes service; [created] holds every posted note. */
class FakeMapNotes(
    var nearby: MapNotesResult<List<NearbyNote>> = MapNotesResult.Ok(emptyList()),
    var createResult: MapNotesResult<PostedNote>? = null,
) : MapNotes {
    val created = mutableListOf<MapNoteDraft>()
    val lookups = mutableListOf<Pair<GeoPoint, Int>>()

    /** Complete this to let a pending [create] finish; null answers straight away. */
    var createGate: CompletableDeferred<Unit>? = null

    override suspend fun openNotesNear(point: GeoPoint, radiusMeters: Int): MapNotesResult<List<NearbyNote>> {
        lookups += point to radiusMeters
        return nearby
    }

    override suspend fun create(note: MapNoteDraft): MapNotesResult<PostedNote> {
        createGate?.await()
        createResult?.let { return it }
        created += note
        val id = created.size.toLong()
        return MapNotesResult.Ok(PostedNote(id, "https://notes.example/note/$id"))
    }
}

fun alprAssessment(confidence: Confidence = Confidence.HIGH): SurveillanceAssessment = SurveillanceAssessment(
    kind = SurveillanceKind.ALPR,
    confidence = confidence,
    description = "A black camera on a pole facing the road, with a small solar panel.",
)

fun testPhoto(): ImageBytes = ImageBytes(byteArrayOf(1, 2, 3), "image/jpeg")
