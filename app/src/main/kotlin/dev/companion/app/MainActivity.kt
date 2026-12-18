package dev.companion.app

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.companion.app.ui.CompanionApp
import dev.companion.domain.motion.MotionGestures
import dev.companion.hardware.AndroidKeyInputSource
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { CompanionApp() }
        // Motion gestures (F4) watch the accelerometer only while the launcher is visible, so the
        // sensor is off whenever the screen is (ADR-0012).
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { gestures.run() } }
    }

    // dispatchKeyEvent is public Activity API; androidx.core marks its own override restricted,
    // which lint reports for the super call. Intercepting here is what lets the launcher see
    // the PTT and wheel keys before any view or the system volume handler.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = keys.dispatch(event) || super.dispatchKeyEvent(event)
}
