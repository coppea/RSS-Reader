package cn.coppea.rssreader.feature.rss

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

object SyncScheduler {
    private const val WORK_NAME = "rss_bg_sync"

    fun schedule(context: Context, intervalHours: Int, wifiOnly: Boolean) {
        val wm = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
        if (intervalHours <= 0) {
            runCatching { wm.cancelUniqueWork(WORK_NAME) }
            return
        }
        val safeHours = intervalHours.coerceAtLeast(1).toLong()
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val req = PeriodicWorkRequestBuilder<BackgroundSyncWorker>(safeHours, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        runCatching {
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
