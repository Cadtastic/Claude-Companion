package dev.companion.hardware.duet

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.browser.customtabs.CustomTabsIntent
import dev.companion.domain.model.DuetOpenAs
import dev.companion.domain.model.DuetResult
import dev.companion.domain.port.DuetBridge
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference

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

    // The launcher's activity while it is in front. Starting the tab from it keeps the tab in the
    // launcher's own task, so it sits over the launcher (no extra Recents entry) and Back closes it.
    private var foreground: WeakReference<Activity>? = null

    init {
        (appContext as? Application)?.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityResumed(activity: Activity) {
                    foreground = WeakReference(activity)
                }

                override fun onActivityPaused(activity: Activity) {
                    if (foreground?.get() === activity) foreground = null
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

                override fun onActivityStarted(activity: Activity) = Unit

                override fun onActivityStopped(activity: Activity) = Unit

                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
    }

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
        val activity = foreground?.get()?.takeUnless { it.isFinishing }
        return try {
            // Without an activity in front, the application context needs a task of its own.
            if (activity != null) {
                activity.startActivity(intent)
            } else {
                appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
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
