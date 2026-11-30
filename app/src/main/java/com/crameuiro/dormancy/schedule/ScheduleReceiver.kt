package com.crameuiro.dormancy.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.crameuiro.dormancy.App
import com.crameuiro.dormancy.data.WorkMode
import com.crameuiro.dormancy.power.PowerTool

class ScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? App ?: return
        val prefs = app.prefs
        val action = intent.action ?: return
        val pendingResult = goAsync()
        Thread {
            try {
                if (action == Scheduler.ACTION_ENABLE || action == Scheduler.ACTION_DISABLE) {
                    val enable = action == Scheduler.ACTION_ENABLE
                    val state = prefs.state.value
                    if (state.scheduleEnabled && state.workMode != WorkMode.NONE) {
                        if (PowerTool.setBatterySaver(state.workMode, enable).isSuccess) {
                            prefs.setAppliedOn(enable)
                        }
                    }
                    Scheduler.reschedule(context, prefs.state.value)
                } else {
                    // 开机、改时间、时区变化、应用更新：补排闹钟并按需自愈
                    Sync.run(context, prefs)
                }
            } finally {
                pendingResult.finish()
            }
        }.start()
    }
}
