package dev.companion.app

import android.view.Window
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.companion.domain.model.SystemBars

/**
 * Hides Android's system bars inside the launcher (config/display.json
 * `systemBars`). A hidden bar slides back in with a swipe from its edge and
 * hides again on its own, so Back, Home and Recents stay reachable.
 */
internal object SystemBarsController {
    fun apply(window: Window, bars: SystemBars) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.set(WindowInsetsCompat.Type.navigationBars(), hidden = bars.hideNavigationBar)
        controller.set(WindowInsetsCompat.Type.statusBars(), hidden = bars.hideStatusBar)
    }

    private fun WindowInsetsControllerCompat.set(types: Int, hidden: Boolean) {
        if (hidden) hide(types) else show(types)
    }
}
