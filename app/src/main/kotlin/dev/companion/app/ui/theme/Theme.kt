package dev.companion.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import dev.companion.domain.model.DisplaySettings

// High-contrast dark scheme for the R1's small screen (PRD accessibility, ARD §7).
private val colors =
    darkColorScheme(
        primary = Color(0xFFFF7A00),
        onPrimary = Color.Black,
        background = Color.Black,
        onBackground = Color.White,
        surface = Color.Black,
        onSurface = Color.White,
    )

/**
 * The launcher's theme. [textScale] replaces Android's font scale for
 * everything inside, so the launcher's text size is its own setting: the
 * system font size neither adds to it nor changes it. Layout sizes in dp
 * still follow the system density.
 */
@Composable
fun CompanionTheme(textScale: Float = DisplaySettings.DEFAULT_TEXT_SCALE, content: @Composable () -> Unit) {
    val system = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density = system.density, fontScale = textScale)) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}
