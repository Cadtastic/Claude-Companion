package dev.companion.domain.privacy

import dev.companion.domain.model.GuardedSense
import dev.companion.domain.model.PlaceVerdict
import dev.companion.domain.model.SpeechError
import dev.companion.domain.model.SpeechResult
import dev.companion.domain.port.SpeechToText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * The microphone, behind the sensitive-place check (F16, ADR-0022). Only
 * guards anything when `privacy.blockInSensitivePlaces` lists MICROPHONE.
 */
public class GuardedSpeechToText(private val speech: SpeechToText, private val places: SensitivePlaceCheck) :
    SpeechToText {
    override fun listen(awaitStop: suspend () -> Unit): Flow<SpeechResult> = flow {
        when (val verdict = places.check(GuardedSense.MICROPHONE)) {
            is PlaceVerdict.Blocked -> emit(SpeechResult.Error(SpeechError.BlockedHere(verdict.placeName)))
            PlaceVerdict.Allowed -> emitAll(speech.listen(awaitStop))
        }
    }

    override suspend fun prepare() {
        speech.prepare()
        // Warms the location cache, so the first press does not wait for a fix.
        places.check(GuardedSense.MICROPHONE)
    }
}
