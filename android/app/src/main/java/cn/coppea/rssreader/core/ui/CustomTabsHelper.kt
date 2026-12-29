package cn.coppea.rssreader.core.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent

object CustomTabsHelper {
    private const val DARK_TOOLBAR_COLOR = 0xFF000000.toInt()
    private const val LIGHT_TOOLBAR_COLOR = 0xFFF7F7FA.toInt()

    fun openUrl(
        context: Context,
        rawUrl: String,
        isDark: Boolean,
        useCustomTabs: Boolean,
    ): Boolean {
        val clean = rawUrl.trim()
        if (!clean.startsWith("http://", ignoreCase = true) &&
            !clean.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        val uri = runCatching { Uri.parse(clean) }.getOrNull() ?: return false
        val activity = context.findActivity()

        if (useCustomTabs) {
            val launched = runCatching {
                val colorParams = CustomTabColorSchemeParams.Builder()
                    .setToolbarColor(if (isDark) DARK_TOOLBAR_COLOR else LIGHT_TOOLBAR_COLOR)
                    .setNavigationBarColor(if (isDark) DARK_TOOLBAR_COLOR else LIGHT_TOOLBAR_COLOR)
                    .build()
                val tabsIntent = CustomTabsIntent.Builder()
                    .setColorScheme(
                        if (isDark) CustomTabsIntent.COLOR_SCHEME_DARK else CustomTabsIntent.COLOR_SCHEME_LIGHT,
                    )
                    .setDefaultColorSchemeParams(colorParams)
                    .setShowTitle(true)
                    .setUrlBarHidingEnabled(true)
                    .setShareState(CustomTabsIntent.SHARE_STATE_ON)
                    .build()
                if (activity == null) {
                    tabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                tabsIntent.launchUrl(activity ?: context, uri)
                true
            }.getOrDefault(false)
            if (launched) return true
        }

        return try {
            val viewIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                if (activity == null) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            (activity ?: context).startActivity(viewIntent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
