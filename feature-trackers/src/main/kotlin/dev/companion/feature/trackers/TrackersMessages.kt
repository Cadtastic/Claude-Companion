package dev.companion.feature.trackers

import dev.companion.domain.model.ScannerStatus
import dev.companion.domain.model.SoundResult
import dev.companion.domain.model.SuspectTracker
import java.util.Locale

/** Every sentence the trackers screen shows, in one place, so it reads consistently and is easy to test. */
object TrackersMessages {
    fun status(scanner: ScannerStatus?, suspects: Int): String = when (scanner) {
        null -> "Not watching. Turn on the security guard to watch for trackers."
        ScannerStatus.NO_PERMISSION -> "Needs nearby devices and precise location to listen for trackers."
        ScannerStatus.BLUETOOTH_OFF -> "Bluetooth is off, so trackers can't be heard."
        ScannerStatus.UNSUPPORTED -> "This device can't scan for Bluetooth trackers."
        ScannerStatus.READY ->
            when (suspects) {
                0 -> "Watching. No tracker is following you."
                1 -> "1 tracker seems to be following you."
                else -> "$suspects trackers seem to be following you."
            }
    }

    fun title(suspect: SuspectTracker): String = suspect.kind.label

    fun details(suspect: SuspectTracker, nowMillis: Long): String {
        val withYou = minutes(suspect.lastSeenMillis - suspect.firstSeenMillis)
        val lastHeard = minutes(nowMillis - suspect.lastSeenMillis)
        val spread = if (suspect.spreadMeters >=
            1_000
        ) {
            String.format(Locale.ROOT, "%.1f km", suspect.spreadMeters / 1_000.0)
        } else {
            "${suspect.spreadMeters} m"
        }
        val heard = if (lastHeard == 0L) "heard just now" else "last heard $lastHeard min ago"
        return "With you for $withYou min across ${suspect.places} places ($spread). ${signal(
            suspect.lastRssi,
        )}, $heard."
    }

    fun signal(rssi: Int): String = when {
        rssi >= NEAR_DBM -> "Very close"
        rssi >= MEDIUM_DBM -> "Close"
        else -> "Some way off"
    }

    fun sound(result: SoundResult): String = when (result) {
        SoundResult.STARTED -> "Asked the tag to play its sound. Listen for it."
        SoundResult.NOT_SUPPORTED -> "This tag doesn't let others play its sound."
        SoundResult.UNREACHABLE -> "Couldn't reach the tag. Move closer and try again."
        SoundResult.REFUSED -> "The tag refused. It may be near its owner again."
        SoundResult.NO_PERMISSION -> "Needs the nearby devices permission to reach the tag."
    }

    fun notice(notice: TrackersNotice): String = when (notice) {
        is TrackersNotice.Sound -> sound(notice.result)
        TrackersNotice.Ignored -> "Ignored. It won't alert again while it keeps this address."
        TrackersNotice.IgnoresCleared -> "Ignored tags forgotten."
        TrackersNotice.SaveFailed -> "Couldn't save that. Try again."
    }

    const val ADVICE: String =
        "If you don't know this tag: check your bags, pockets, coat and car. " +
            "Play its sound if it allows it. If you feel unsafe, go somewhere public and contact the police " +
            "before removing it, since the tag may be evidence. Removing its battery stops it reporting where you are."

    private fun minutes(ms: Long): Long = (ms / 60_000).coerceAtLeast(0)

    private const val NEAR_DBM = -60
    private const val MEDIUM_DBM = -75
}
