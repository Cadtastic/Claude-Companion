package dev.companion.app

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.companion.app.guard.GuardService
import dev.companion.app.reminders.LocationReminderService
import dev.companion.app.ui.CompanionApp
import dev.companion.app.ui.ScreenRequests
import dev.companion.domain.guard.GuardRuntime
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.SystemBars
import dev.companion.domain.motion.MotionGestures
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.reminders.GeofenceMonitor
import dev.companion.hardware.AndroidKeyInputSource
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The HOME activity. Every key event passes through here first so the R1's PTT
 * button and wheel reach the launcher before the system acts on them.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var keys: AndroidKeyInputSource

    @Inject
    lateinit var gestures: MotionGestures

    @Inject
    lateinit var reminders: GeofenceMonitor

    @Inject
    lateinit var location: LocationSource

    @Inject
    lateinit var guard: GuardRuntime

    @Inject
    lateinit var settings: SettingsRepository

    // The bars the config asks for; reapplied when the window regains focus (a dialog or another app may show them).
    private var systemBars = SystemBars()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ScreenRequests.post(intent)
        setContent { CompanionApp() }
        // Hides the navigation bar (and the status bar, if configured) while the launcher is in front.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                settings.settings
                    .map { it.display.systemBars }
                    // A broken config keeps the defaults rather than taking the HOME app down.
                    .catch { emit(SystemBars()) }
                    .distinctUntilChanged()
                    .collect { bars ->
                        systemBars = bars
                        SystemBarsController.apply(window, bars)
                    }
            }
        }
        // Motion gestures (F4) watch the accelerometer only while the launcher is visible, so the
        // sensor is off whenever the screen is (ADR-0012).
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { gestures.run() } }
        // Location reminders (F11): the watcher is a foreground service, which may only start while the
        // launcher is visible. It then keeps running with the screen off until nothing is left (ADR-0017).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Also restarts it when location comes back (for example GPS switched on again).
                combine(reminders.needed, location.statusChanges()) { needed, status ->
                    needed && status == LocationStatus.READY
                }.distinctUntilChanged().collect { ready ->
                    if (ready) LocationReminderService.start(this@MainActivity)
                }
            }
        }
        // Security guard (F12): the same rule. It runs while the switch is on, a guarded feature exists and
        // location is allowed; the service stops itself when the switch goes off (ADR-0020).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(guard.needed, location.statusChanges()) { needed, status ->
                    needed && status == LocationStatus.READY
                }.distinctUntilChanged().collect { ready ->
                    if (ready) GuardService.start(this@MainActivity)
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) SystemBarsController.apply(window, systemBars)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The launcher is singleTask: a notification tap while it runs arrives here.
        ScreenRequests.post(intent)
    }

    // dispatchKeyEvent is public Activity API; androidx.core marks its own override restricted,
    // which lint reports for the super call. Intercepting here is what lets the launcher see
    // the PTT and wheel keys before any view or the system volume handler.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = keys.dispatch(event) || super.dispatchKeyEvent(event)
}
