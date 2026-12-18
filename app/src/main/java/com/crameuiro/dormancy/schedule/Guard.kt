package com.crameuiro.dormancy.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.crameuiro.dormancy.data.AppState
import com.crameuiro.dormancy.data.DiagLog
import com.crameuiro.dormancy.data.Prefs
import com.crameuiro.dormancy.data.Trigger
import com.crameuiro.dormancy.data.WorkMode
import com.crameuiro.dormancy.power.PowerTool

/**
 * 开机守护。
 *
 * 系统启动过程会在开机后的一段时间里把 low_power 重置回 0，单次写入留不住，所以开机后
 * 再盯一段时间：每隔 [TICK_MS] 醒一次核对，发现被改回去就补写。连续 [STABLE_TICKS] 次
 * 都读到正确的值就提前结束，不会一直跑下去。全程用链式闹钟（每次醒来自动排下一次），
 * 没有常驻进程、没有轮询。
 */
object Guard {

    const val ACTION_TICK = "com.crameuiro.dormancy.action.GUARD"

    /** 开机后盯 10 分钟，覆盖系统启动过程里会改写 low_power 的那一段。 */
    const val BOOT_WINDOW_MS = 10 * 60_000L

    /** 闹钟/电源事件后只需要盯一小会儿。 */
    const val SHORT_WINDOW_MS = 3 * 60_000L

    private const val PREFS_NAME = "guard"
    private const val KEY_UNTIL = "until"
    private const val KEY_STABLE = "stable"
    private const val REQUEST_CODE = 7300
    private const val TICK_MS = 30_000L
    private const val FIRST_DELAY_MS = 30_000L
    private const val STABLE_TICKS = 3

    fun arm(context: Context, windowMs: Long) {
        val sp = prefs(context)
        sp.edit()
            .putLong(KEY_UNTIL, System.currentTimeMillis() + windowMs)
            .putInt(KEY_STABLE, 0)
            .apply()
        scheduleTick(context, FIRST_DELAY_MS)
        DiagLog.append(
            context,
            "guard armed for " + windowMs / 60_000 + " min exact=" + Scheduler.canScheduleExact(context)
        )
    }

    fun tick(context: Context, appPrefs: Prefs) {
        val sp = prefs(context)
        val until = sp.getLong(KEY_UNTIL, 0L)
        val now = System.currentTimeMillis()
        DiagLog.append(context, "guard tick entered")
        if (until <= 0L) {
            DiagLog.append(context, "guard tick ignored: not armed")
            return
        }
        val state = appPrefs.state.value
        if (now > until) {
            disarm(context, "window expired")
            return
        }
        if (!state.scheduleEnabled || state.days and AppState.ALL_DAYS == 0 || state.workMode == WorkMode.NONE) {
            disarm(context, "schedule disabled")
            return
        }

        Sync.run(context, appPrefs, Trigger.GUARD, verify = true)

        val desired = Scheduler.isInWindow(state.startMinute, state.endMinute, state.days)
        val actual = PowerTool.isPowerSaveMode(context)
        val raw = PowerTool.batterySaverRaw(context)
        val stable = if (desired == actual) sp.getInt(KEY_STABLE, 0) + 1 else 0
        sp.edit().putInt(KEY_STABLE, stable).apply()
        DiagLog.append(
            context,
            "guard tick want=" + flag(desired) + " actual=" + flag(actual) +
                " low_power=" + raw + " stable=" + stable
        )
        if (stable >= STABLE_TICKS) {
            disarm(context, "state is stable")
            return
        }
        if (now + TICK_MS > until) {
            disarm(context, "window expired")
            return
        }
        scheduleTick(context, TICK_MS)
    }

    fun clear(context: Context) {
        prefs(context).edit().putLong(KEY_UNTIL, 0L).putInt(KEY_STABLE, 0).apply()
        context.getSystemService(AlarmManager::class.java)
            .cancel(tickIntent(context, PendingIntent.FLAG_UPDATE_CURRENT))
    }

    private fun disarm(context: Context, reason: String) {
        clear(context)
        DiagLog.append(context, "guard done: " + reason)
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun flag(value: Boolean) = if (value) "on" else "off"

    private fun scheduleTick(context: Context, delayMs: Long) {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        val triggerAt = System.currentTimeMillis() + delayMs
        val pendingIntent = tickIntent(context, PendingIntent.FLAG_UPDATE_CURRENT)
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        try {
            if (exact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
        } catch (e: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        }
    }

    private fun tickIntent(context: Context, flags: Int): PendingIntent {
        val intent = Intent(context, GuardReceiver::class.java).setAction(ACTION_TICK)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            flags or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
