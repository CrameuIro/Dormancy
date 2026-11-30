package com.crameuiro.dormancy.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.crameuiro.dormancy.data.Trigger

/**
 * 开机、充电、解锁这几个时刻系统可能刚好还没把 su / Shizuku 准备好，一次失败就再也没有第二次机会，
 * 所以排几次延后的重试。
 *
 * 这里特意不用 WorkManager：JobScheduler 会把后台任务压到应用活跃时才执行，实测重试全部挤到
 * 用户打开应用的那一刻才跑。AlarmManager 的 setExactAndAllowWhileIdle 在 Doze 下也能准时唤醒，
 * 和定时开关省电用的是同一套机制。
 */
object Retry {

    private const val ACTION_RETRY = "com.crameuiro.dormancy.action.RETRY"
    const val EXTRA_TRIGGER = "retry_trigger"

    /**
     * 开机后系统会自己把 low_power 归一化一次，写得太早会被覆盖，
     * 所以第一次重试放到 45 秒后，再补两次。
     */
    private val DELAYS_MS = longArrayOf(45_000L, 120_000L, 300_000L)
    private const val BASE_REQUEST_CODE = 7100

    fun schedule(context: Context, trigger: Trigger) {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        for ((index, delay) in DELAYS_MS.withIndex()) {
            runCatching {
                val pendingIntent = pendingIntent(context, index, trigger)
                alarmManager.cancel(pendingIntent)
                val at = System.currentTimeMillis() + delay
                val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                    alarmManager.canScheduleExactAlarms()
                if (exact) {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pendingIntent)
                } else {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pendingIntent)
                }
            }
        }
    }

    fun triggerOf(intent: Intent): Trigger = runCatching {
        Trigger.valueOf(intent.getStringExtra(EXTRA_TRIGGER) ?: Trigger.BOOT.name)
    }.getOrDefault(Trigger.BOOT)

    private fun pendingIntent(context: Context, index: Int, trigger: Trigger): PendingIntent {
        val intent = Intent(context, RetryReceiver::class.java)
            .setAction(ACTION_RETRY)
            .putExtra(EXTRA_TRIGGER, trigger.name)
        return PendingIntent.getBroadcast(
            context,
            BASE_REQUEST_CODE + trigger.ordinal * 10 + index,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
