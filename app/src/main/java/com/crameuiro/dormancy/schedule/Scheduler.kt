package com.crameuiro.dormancy.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.crameuiro.dormancy.data.AppState
import com.crameuiro.dormancy.data.DiagLog
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap

object Scheduler {

    const val ACTION_ENABLE = "com.crameuiro.dormancy.action.ENABLE"
    const val ACTION_DISABLE = "com.crameuiro.dormancy.action.DISABLE"

    /** 每次巡检都会重新排一次闹钟，只在计划内容变化时记一行，免得把日志刷满。 */
    @Volatile
    private var lastPlanLog: String? = null
    private val lastAlarmLogs = ConcurrentHashMap<String, String>()

    fun isDayEnabled(days: Int, day: DayOfWeek): Boolean =
        days and (1 shl (day.value - 1)) != 0

    /** 开始与结束时间相同 = 0 分钟窗口，表示选中的日子里全天开启。 */
    fun isAllDay(startMinute: Int, endMinute: Int): Boolean = startMinute == endMinute

    /**
     * 某个时刻是否落在计划窗口内。跨零点时 [0:00, end) 这一段归属于前一天，
     * 所以周末不开启时，周六 00:30 仍算在周五晚上的窗口里。
     * 全天模式下窗口没有起止，只看当天是否被选中。
     */
    fun isInWindow(
        startMinute: Int,
        endMinute: Int,
        days: Int,
        now: LocalDateTime = LocalDateTime.now(),
    ): Boolean {
        if (days and AppState.ALL_DAYS == 0) return false
        if (isAllDay(startMinute, endMinute)) return isDayEnabled(days, now.dayOfWeek)
        val current = now.hour * 60 + now.minute
        val today = now.dayOfWeek
        return if (startMinute < endMinute) {
            isDayEnabled(days, today) && current >= startMinute && current < endMinute
        } else {
            when {
                current >= startMinute -> isDayEnabled(days, today)
                current < endMinute -> isDayEnabled(days, today.minus(1L))
                else -> false
            }
        }
    }

    /** Android 12+ 需要“闹钟与提醒”权限才能排精确闹钟；没有时只能退化为非精确。 */
    fun canScheduleExact(context: Context): Boolean {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
    }

    fun reschedule(context: Context, state: AppState) {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        alarmManager.cancel(pendingIntent(context, ACTION_ENABLE, PendingIntent.FLAG_UPDATE_CURRENT))
        alarmManager.cancel(pendingIntent(context, ACTION_DISABLE, PendingIntent.FLAG_UPDATE_CURRENT))
        if (!state.scheduleEnabled || state.days and AppState.ALL_DAYS == 0) {
            val planLine = "plan none"
            if (lastPlanLog != planLine) {
                lastPlanLog = planLine
                DiagLog.append(context, planLine)
            }
            return
        }
        val now = LocalDateTime.now()
        // 跨零点窗口的“关闭”落在开启日的次日，因此判断是否开启要看前一天。
        val endAnchor = if (state.startMinute > state.endMinute) 1 else 0
        val enableAt = nextOccurrence(state.startMinute, state.days, now, 0)
        enableAt?.let { scheduleAt(context, ACTION_ENABLE, it) }
        // 全天 / 始终没有关闭时刻，不排关闭闹钟。
        val disableAt = if (isAllDay(state.startMinute, state.endMinute)) {
            null
        } else {
            nextOccurrence(state.endMinute, state.days, now, endAnchor)?.also {
                scheduleAt(context, ACTION_DISABLE, it)
            }
        }
        val planLine = "plan enable=" + short(enableAt) + " disable=" + short(disableAt) +
            " exact=" + canScheduleExact(context)
        if (lastPlanLog != planLine) {
            lastPlanLog = planLine
            DiagLog.append(context, planLine)
        }
    }

    private fun short(at: LocalDateTime?): String =
        at?.format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) ?: "none"

    private fun nextOccurrence(
        minuteOfDay: Int,
        days: Int,
        now: LocalDateTime,
        anchorOffsetDays: Int,
    ): LocalDateTime? {
        val target = LocalTime.of(minuteOfDay / 60, minuteOfDay % 60)
        var date = now.toLocalDate()
        repeat(15) {
            val candidate = LocalDateTime.of(date, target)
            val anchor = date.minusDays(anchorOffsetDays.toLong()).dayOfWeek
            if (candidate.isAfter(now.plusSeconds(5)) && isDayEnabled(days, anchor)) return candidate
            date = date.plusDays(1)
        }
        return null
    }

    private fun scheduleAt(context: Context, action: String, at: LocalDateTime) {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        val pendingIntent = pendingIntent(context, action, PendingIntent.FLAG_UPDATE_CURRENT)
        val millis = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        val alarmLine = "alarm " + action.substringAfterLast('.') + " at " + short(at) + " exact=" + exact
        if (lastAlarmLogs.put(action, alarmLine) != alarmLine) DiagLog.append(context, alarmLine)
        try {
            if (exact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pendingIntent)
            }
        } catch (e: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pendingIntent)
        }
    }

    private fun pendingIntent(context: Context, action: String, extraFlags: Int): PendingIntent {
        val intent = Intent(context, ScheduleReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            context,
            action.hashCode(),
            intent,
            extraFlags or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
