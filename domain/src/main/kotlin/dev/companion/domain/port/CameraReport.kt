package dev.companion.domain.port

import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.IdentifyFailure
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.MapNoteDraft
import dev.companion.domain.model.MapNotesResult
import dev.companion.domain.model.Mode
import dev.companion.domain.model.NearbyNote
import dev.companion.domain.model.PostedNote
import dev.companion.domain.model.SurveillanceAssessment

/**
 * Asks Claude whether a photo shows a surveillance camera (F15, ADR-0021).
 * Only the photo is sent: never the location.
 */
public fun interface SurveillanceIdentifier {
    /** Never throws for API failures; returns [IdentifyResult.Failed] instead. */
    public suspend fun identify(photo: ImageBytes, mode: Mode, maxTokens: Long): IdentifyResult
}

public sealed interface IdentifyResult {
    public data class Identified(val assessment: SurveillanceAssessment) : IdentifyResult

    public data class Failed(val reason: IdentifyFailure) : IdentifyResult
}

/** A public map notes service; OpenStreetMap notes by default (ADR-0021). */
public interface MapNotes {
    /** Open notes within [radiusMeters] of [point]. */
    public suspend fun openNotesNear(point: GeoPoint, radiusMeters: Int): MapNotesResult<List<NearbyNote>>

    /** Posts [note] publicly. Called only after the person confirmed the exact text. */
    public suspend fun create(note: MapNoteDraft): MapNotesResult<PostedNote>
}
