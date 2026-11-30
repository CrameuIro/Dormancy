package com.crameuiro.dormancy.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.crameuiro.dormancy.App

/**
 * 所有入口都只做一件事：按“此刻应该在窗口内还是窗口外”重新对齐一次。
 * 闹钟提前/延后触发、错过某个切换点、系统改了时间，都能靠这一次对齐自愈。
 */
class ScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? App ?: return
        val prefs = app.prefs
        if (intent.action == null) return
        val pendingResult = goAsync()
        Thread {
            try {
                Sync.run(context, prefs)
            } finally {
                pendingResult.finish()
            }
        }.start()
    }
}
