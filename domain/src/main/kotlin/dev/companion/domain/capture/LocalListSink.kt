package dev.companion.domain.capture

import dev.companion.domain.model.Capture
import dev.companion.domain.model.SinkOutcome
import dev.companion.domain.model.SinkType
import dev.companion.domain.port.CaptureInbox
import dev.companion.domain.port.CaptureSink
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/** Keeps captures in the encrypted on-device list ([CaptureInbox]), trimmed to the configured size. */
public class LocalListSink(private val inbox: CaptureInbox, private val settings: SettingsRepository) : CaptureSink {
    override val type: SinkType = SinkType.LOCAL

    override suspend fun deliver(capture: Capture): SinkOutcome = try {
        inbox.add(capture, settings.settings.first().capture.localMaxCaptures)
        SinkOutcome.Delivered
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SinkOutcome.Failed(e.javaClass.simpleName)
    }
}
