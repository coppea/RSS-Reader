package cn.coppea.rssreader.core.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent

object CustomTabsHelper {
    /**
     * Opens [rawUrl] in a Chrome Custom Tab. `CustomTabsIntent.launchUrl` automatically falls
     * back to a plain ACTION_VIEW browser intent when no installed browser supports Custom Tabs;
     * returns false only when no activity can handle the URL so callers can show a fallback.
     */
    fun openUrl(
        context: Context,
        rawUrl: String,
    ): Boolean {
        val clean = rawUrl.trim()
        if (!isOpenableHttpUrl(clean)) return false
        val uri = runCatching { Uri.parse(clean) }.getOrNull() ?: return false
        val activity = context.findActivity()
        val launcher = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .build()
        if (activity == null) {
            launcher.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return try {
            launcher.launchUrl(activity ?: context, uri)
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

/** Pure URL guard so the capability check stays testable on the JVM. */
internal fun isOpenableHttpUrl(rawUrl: String): Boolean {
    val clean = rawUrl.trim()
    if (clean.isEmpty()) return false
    if (!clean.startsWith("http://", ignoreCase = true) &&
        !clean.startsWith("https://", ignoreCase = true)
    ) {
        return false
    }
    val authority = clean
        .substringAfter("://")
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
    return authority.isNotBlank() && authority.none { it.isWhitespace() }
}
