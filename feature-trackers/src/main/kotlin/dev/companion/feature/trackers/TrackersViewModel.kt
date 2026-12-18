package dev.companion.feature.trackers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.companion.domain.model.ScannerStatus
import dev.companion.domain.model.SoundResult
import dev.companion.domain.model.SuspectTracker
import dev.companion.domain.trackers.UnknownTrackerWatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A one-line result of the last action, shown until the next one. */
sealed interface TrackersNotice {
    data class Sound(val result: SoundResult) : TrackersNotice

    data object Ignored : TrackersNotice

    data object IgnoresCleared : TrackersNotice

    /** The sealed ignore list could not be written; nothing changed. */
    data object SaveFailed : TrackersNotice
}

/**
 * Unknown trackers (F14, ADR-0026): the tags that seem to be following you,
 * with "play sound" for tags that allow it and "ignore" for your own. The
 * watch itself runs under the security guard; this screen only shows it.
 *
 * Plain constructor injection, like the other features: the app module builds this.
 */
class TrackersViewModel(private val watch: UnknownTrackerWatch) : ViewModel() {
    val suspects: StateFlow<List<SuspectTracker>> = watch.suspects

    /** Null while the guard is not running the watch. */
    val scannerStatus: StateFlow<ScannerStatus?> = watch.scannerStatus

    private val mutableNotice = MutableStateFlow<TrackersNotice?>(null)
    val notice: StateFlow<TrackersNotice?> = mutableNotice.asStateFlow()

    private val mutableBusy = MutableStateFlow(false)

    /** True while a sound request is connecting to a tag. */
    val busy: StateFlow<Boolean> = mutableBusy.asStateFlow()

    fun playSound(suspect: SuspectTracker) {
        if (mutableBusy.value) return
        mutableBusy.value = true
        viewModelScope.launch {
            try {
                mutableNotice.value = TrackersNotice.Sound(watch.playSound(suspect))
            } finally {
                mutableBusy.value = false
            }
        }
    }

    fun ignore(suspect: SuspectTracker) {
        save(TrackersNotice.Ignored) { watch.ignore(suspect) }
    }

    fun clearIgnored() {
        save(TrackersNotice.IgnoresCleared) { watch.clearIgnored() }
    }

    private fun save(done: TrackersNotice, action: suspend () -> Unit) {
        viewModelScope.launch {
            mutableNotice.value =
                try {
                    action()
                    done
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    TrackersNotice.SaveFailed
                }
        }
    }
}
