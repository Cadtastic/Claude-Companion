package dev.companion.hardware.duet

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.browser.customtabs.CustomTabsIntent
import dev.companion.domain.model.DuetOpenAs
import dev.companion.domain.model.DuetResult
import dev.companion.domain.port.DuetBridge
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opens the configured Duet URL in the configured browser (ADR-0007). By
 * default it is a Custom Tab, the browser's own page in a panel over the
 * launcher, so sign-in, web push and site isolation stay the browser's and
 * Back returns to the launcher (ADR-0029). A Custom Tab is still a `VIEW`
 * intent, so a browser without Custom Tabs simply opens the page itself.
 * It never falls back to another browser: the user chose a hardened one on
 * purpose, so a missing browser is reported instead.
 */
class AndroidDuetBridge(context: Context, private val settings: SettingsRepository) : DuetBridge {
    private val appContext = context.applicationContext

    override suspend fun open(): DuetResult {
        val integrations =
            withTimeoutOrNull(SETTINGS_TIMEOUT_MS) { settings.settings.first() }?.integrations
                ?: return DuetResult.FAILED
        val intent =
            when (integrations.duetOpenAs) {
                DuetOpenAs.PANEL -> panelIntent()
                DuetOpenAs.BROWSER -> Intent(Intent.ACTION_VIEW)
            }.setData(Uri.parse(integrations.duetUrl))
                .setPackage(integrations.duetBrowserPackage)
                .addCategory(Intent.CATEGORY_BROWSABLE)
                // Started from the application context, so it needs its own task; Back still returns here.
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            appContext.startActivity(intent)
            DuetResult.DONE
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Browser ${integrations.duetBrowserPackage} is not installed", e)
            DuetResult.BROWSER_MISSING
        } catch (e: SecurityException) {
            Log.w(TAG, "Not allowed to open Duet", e)
            DuetResult.FAILED
        }
    }

    /** A Custom Tab with as little chrome as the browser allows, so Duet gets the small screen. */
    private fun panelIntent(): Intent = CustomTabsIntent.Builder()
        .setShowTitle(false)
        .setUrlBarHidingEnabled(true)
        .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
        .build()
        .intent

    private companion object {
        const val TAG = "DuetBridge"
        const val SETTINGS_TIMEOUT_MS = 2_000L
    }
}
