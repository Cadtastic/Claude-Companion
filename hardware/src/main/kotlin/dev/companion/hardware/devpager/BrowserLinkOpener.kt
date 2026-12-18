package dev.companion.hardware.devpager

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import dev.companion.domain.port.LinkOpener
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opens `https://` links in the browser configured for Duet
 * (`integrations.duetBrowserPackage`) with a plain `VIEW` intent. Like the
 * Duet bridge it never falls back to another browser: the user chose a
 * hardened one on purpose.
 */
class BrowserLinkOpener(context: Context, private val settings: SettingsRepository) : LinkOpener {
    private val appContext = context.applicationContext

    override suspend fun open(url: String): Boolean {
        if (!url.startsWith("https://")) return false
        val browser =
            withTimeoutOrNull(SETTINGS_TIMEOUT_MS) { settings.settings.first() }?.integrations?.duetBrowserPackage
                ?: return false
        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .setPackage(browser)
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            appContext.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Browser $browser is not installed", e)
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "Not allowed to open a link", e)
            false
        }
    }

    private companion object {
        const val TAG = "LinkOpener"
        const val SETTINGS_TIMEOUT_MS = 2_000L
    }
}
