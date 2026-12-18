package dev.companion.hardware.capture

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.companion.domain.capture.CaptureText
import dev.companion.domain.model.Capture
import dev.companion.domain.model.SinkOutcome
import dev.companion.domain.model.SinkType
import dev.companion.domain.port.CaptureDestinationStore
import dev.companion.domain.port.CaptureSink
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Email-to-self (F9): opens the device's mail app with the capture pre-filled
 * for the address set on the device. Nothing is sent until the user presses
 * Send there, so the launcher never holds mail credentials. "Delivered" means
 * the draft was handed to the mail app.
 */
class EmailIntentCaptureSink(
    context: Context,
    private val destinations: CaptureDestinationStore,
    private val settings: SettingsRepository,
) : CaptureSink {
    private val appContext = context.applicationContext

    override val type: SinkType = SinkType.EMAIL

    override suspend fun deliver(capture: Capture): SinkOutcome {
        val to = destinations.destinations.first().emailTo ?: return SinkOutcome.NotConfigured
        val includeTranscript = settings.settings.first().capture.includeTranscript
        val intent =
            Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
                .putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
                .putExtra(Intent.EXTRA_SUBJECT, CaptureText.subject(capture))
                .putExtra(Intent.EXTRA_TEXT, CaptureText.body(capture, includeTranscript))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return withContext(Dispatchers.Main) {
            try {
                appContext.startActivity(intent)
                SinkOutcome.Delivered
            } catch (_: ActivityNotFoundException) {
                SinkOutcome.Failed("no email app")
            } catch (_: SecurityException) {
                SinkOutcome.Failed("not allowed to open email")
            }
        }
    }
}
