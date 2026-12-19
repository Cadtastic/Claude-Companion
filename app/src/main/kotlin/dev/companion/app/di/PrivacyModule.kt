package dev.companion.app.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.companion.data.android.DataStoreSensitivePlaceMarks
import dev.companion.data.android.settingsDataStore
import dev.companion.data.privacy.DetectorModelFiles
import dev.companion.data.privacy.OnnxSensitiveRegionDetector
import dev.companion.domain.port.ImageCodec
import dev.companion.domain.port.LocationReminderStore
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.SensitivePlaceMarks
import dev.companion.domain.port.SensitiveRegionDetector
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.privacy.PhotoRedactor
import dev.companion.domain.privacy.SensitivePlaceCheck
import dev.companion.hardware.privacy.BitmapImageCodec
import dev.companion.hardware.privacy.OrtTensorSessionFactory
import java.io.File
import javax.inject.Singleton

/**
 * Photo privacy guard (F16, ADR-0022). AppModule wraps the camera and the
 * microphone with what this module provides; kept apart to reduce conflicts.
 */
@Module
@InstallIn(SingletonComponent::class)
object PrivacyModule {
    // noBackupFilesDir: the models are re-downloadable and have no place in backups.
    @Provides
    @Singleton
    fun sensitiveRegionDetector(
        @ApplicationContext context: Context,
        settings: SettingsRepository,
    ): SensitiveRegionDetector = OnnxSensitiveRegionDetector(
        settings = settings,
        files = DetectorModelFiles(File(context.noBackupFilesDir, "privacy-models")),
        sessions = OrtTensorSessionFactory(),
    )

    @Provides
    fun imageCodec(): ImageCodec = BitmapImageCodec()

    @Provides
    fun photoRedactor(
        settings: SettingsRepository,
        detector: SensitiveRegionDetector,
        codec: ImageCodec,
    ): PhotoRedactor = PhotoRedactor(settings, detector, codec)

    @Provides
    @Singleton
    fun sensitivePlaceMarks(@ApplicationContext context: Context): SensitivePlaceMarks =
        DataStoreSensitivePlaceMarks(context.settingsDataStore)

    // Singleton: it caches the last fix, so two presses in a row ask the GPS once.
    @Provides
    @Singleton
    fun sensitivePlaceCheck(
        settings: SettingsRepository,
        location: LocationSource,
        places: LocationReminderStore,
        marks: SensitivePlaceMarks,
    ): SensitivePlaceCheck = SensitivePlaceCheck(settings, location, places, marks)
}
