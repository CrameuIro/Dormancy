package com.crameuiro.dormancy.schedule

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.crameuiro.dormancy.App
import com.crameuiro.dormancy.data.Trigger
import java.util.concurrent.TimeUnit

/**
 * 后台巡检：进程被划掉、被系统回收后，AlarmManager 的闹钟仍在，
 * 但为了兜住“闹钟被 ROM 清掉 / 恰好错点”的情况，再挂一个 15 分钟的周期性任务做自愈。
 */
class WatchdogWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? App ?: return Result.success()
        runCatching { Sync.run(applicationContext, app.prefs, Trigger.WATCHDOG) }
        return Result.success()
    }
}

object Watchdog {

    private const val UNIQUE_NAME = "powersaver-watchdog"

    fun ensure(context: Context) {
        runCatching {
            val request = PeriodicWorkRequestBuilder<WatchdogWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
