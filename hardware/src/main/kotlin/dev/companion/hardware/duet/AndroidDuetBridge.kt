package dev.companion.hardware.duet

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import dev.companion.domain.model.DuetResult
import dev.companion.domain.port.DuetBridge
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opens the configured Duet URL in the configured browser with a plain `VIEW`
 * intent (ADR-0007). It never falls back to another browser: the user chose a
 * hardened one on purpose, so a missing browser is reported instead.
 */
class AndroidDuetBridge(context: Context, private val settings: SettingsRepository) : DuetBridge {
    private val appContext = context.applicationContext

    override suspend fun open(): DuetResult {
        val integrations =
            withTimeoutOrNull(SETTINGS_TIMEOUT_MS) { settings.settings.first() }?.integrations
                ?: return DuetResult.FAILED
        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(integrations.duetUrl))
                .setPackage(integrations.duetBrowserPackage)
                .addCategory(Intent.CATEGORY_BROWSABLE)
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

    private companion object {
        const val TAG = "DuetBridge"
        const val SETTINGS_TIMEOUT_MS = 2_000L
    }
}
