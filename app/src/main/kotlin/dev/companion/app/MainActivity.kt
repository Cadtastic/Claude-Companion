package dev.companion.app

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import dev.companion.app.ui.CompanionApp
import dev.companion.hardware.AndroidKeyInputSource
import javax.inject.Inject

/**
 * The HOME activity. Every key event passes through here first so the R1's PTT
 * button and wheel reach the launcher before the system acts on them.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var keys: AndroidKeyInputSource

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { CompanionApp() }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = keys.dispatch(event) || super.dispatchKeyEvent(event)
}
