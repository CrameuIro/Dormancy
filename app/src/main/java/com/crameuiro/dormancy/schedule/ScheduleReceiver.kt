package com.crameuiro.dormancy.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.crameuiro.dormancy.App
import com.crameuiro.dormancy.data.DiagLog
import com.crameuiro.dormancy.data.Trigger
import com.crameuiro.dormancy.service.DormancyService

/**
 * 所有入口都只做一件事：按“此刻应该在窗口内还是窗口外”重新对齐一次。
 * 开机、充电、解锁这类“错过就没了”的时刻，失败还会排闹钟延后重试；
 * 开机和定时闹钟之后还会启动一小段守护，防止写入被系统启动/电源策略改回去。
 */
class ScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? App ?: return
        val prefs = app.prefs
        val action = intent.action ?: return
        val trigger = triggerOf(action)
        DiagLog.append(context, "recv " + action + " -> " + trigger.name)

        if (trigger == Trigger.BOOT || trigger == Trigger.POWER || trigger == Trigger.SCREEN) {
            Retry.schedule(context, trigger)
        }
        DormancyService.ensure(context)
        when (trigger) {
            Trigger.BOOT -> Guard.arm(context, Guard.BOOT_WINDOW_MS)
            Trigger.ALARM, Trigger.POWER -> Guard.arm(context, Guard.SHORT_WINDOW_MS)
            else -> Unit
        }

        val pendingResult = goAsync()
        Thread {
            try {
                // 解锁（USER_PRESENT）之后系统已经稳定，这时下发的值才留得住，所以顺手做一次复核。
                Sync.run(context, prefs, trigger, verify = trigger == Trigger.SCREEN)
            } finally {
                pendingResult.finish()
            }
        }.start()
    }

    private fun triggerOf(action: String): Trigger = when (action) {
        Intent.ACTION_BOOT_COMPLETED,
        Intent.ACTION_LOCKED_BOOT_COMPLETED,
        Intent.ACTION_MY_PACKAGE_REPLACED -> Trigger.BOOT

        Intent.ACTION_POWER_CONNECTED,
        Intent.ACTION_POWER_DISCONNECTED -> Trigger.POWER

        Intent.ACTION_SCREEN_ON,
        Intent.ACTION_USER_PRESENT -> Trigger.SCREEN

        Intent.ACTION_TIME_CHANGED,
        Intent.ACTION_TIMEZONE_CHANGED -> Trigger.TIME

        else -> Trigger.ALARM
    }
}
