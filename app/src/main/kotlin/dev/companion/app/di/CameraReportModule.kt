package dev.companion.app.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.companion.data.camerareport.ClaudeSurveillanceIdentifier
import dev.companion.data.camerareport.OsmNotesClient
import dev.companion.domain.camerareport.CameraReporter
import dev.companion.domain.port.CameraMotor
import dev.companion.domain.port.CameraPort
import dev.companion.domain.port.HardwareInput
import dev.companion.domain.port.LlmGateway
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.MapNotes
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.SpeechToText
import dev.companion.domain.port.SurveillanceIdentifier
import dev.companion.domain.speech.Dictation
import dev.companion.feature.camerareport.CameraReportViewModel
import javax.inject.Singleton

/** Report a camera (F15, ADR-0021). Kept apart from AppModule so features stay easy to find. */
@Module
@InstallIn(SingletonComponent::class)
object CameraReportModule {
    @Provides
    @Singleton
    fun mapNotes(settings: SettingsRepository): MapNotes = OsmNotesClient(settings)

    @Provides
    fun surveillanceIdentifier(llm: LlmGateway): SurveillanceIdentifier = ClaudeSurveillanceIdentifier(llm)

    @Provides
    fun cameraReporter(
        identifier: SurveillanceIdentifier,
        notes: MapNotes,
        location: LocationSource,
        settings: SettingsRepository,
    ): CameraReporter = CameraReporter(identifier, notes, location, settings)

    // Built here rather than with @HiltViewModel so :feature-camerareport needs no DI framework.
    @Provides
    fun cameraReportViewModel(
        camera: CameraPort,
        motor: CameraMotor,
        hardware: HardwareInput,
        reporter: CameraReporter,
        speechToText: SpeechToText,
        settings: SettingsRepository,
    ): CameraReportViewModel =
        CameraReportViewModel(camera, motor, hardware, reporter, Dictation(speechToText), settings)
}
