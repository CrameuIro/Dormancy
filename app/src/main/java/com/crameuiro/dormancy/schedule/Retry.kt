package com.crameuiro.dormancy.schedule

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.crameuiro.dormancy.App
import com.crameuiro.dormancy.data.Trigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * 开机、充电、解锁这几个时刻系统可能刚好还没把 su / Shizuku 准备好，
 * 一次失败就再也不会有第二次机会，所以用 WorkManager 排几次延后的重试：
 * 任务存在本地数据库里，进程被杀、应用被回收都不会丢，到点由系统重新拉起执行。
 */
object Retry {

    private val DELAYS_SECONDS = listOf(15L, 90L, 300L)
    private const val KEY_TRIGGER = "trigger"

    fun schedule(context: Context, trigger: Trigger) {
        runCatching {
            val workManager = WorkManager.getInstance(context)
            for (delay in DELAYS_SECONDS) {
                val request = OneTimeWorkRequestBuilder<RetryWorker>()
                    .setInitialDelay(delay, TimeUnit.SECONDS)
                    .setInputData(workDataOf(KEY_TRIGGER to trigger.name))
                    .build()
                workManager.enqueueUniqueWork(
                    "dormancy-retry-" + delay,
                    ExistingWorkPolicy.KEEP,
                    request,
                )
            }
        }
    }
}

class RetryWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? App ?: return Result.success()
        val trigger = runCatching {
            Trigger.valueOf(inputData.getString("trigger") ?: Trigger.BOOT.name)
        }.getOrDefault(Trigger.BOOT)
        withContext(Dispatchers.IO) {
            runCatching { Sync.run(applicationContext, app.prefs, trigger, verify = true) }
        }
        return Result.success()
    }
}
