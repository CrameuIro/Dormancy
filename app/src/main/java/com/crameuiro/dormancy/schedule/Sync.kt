package com.crameuiro.dormancy.schedule

import android.content.Context
import com.crameuiro.dormancy.data.Prefs
import com.crameuiro.dormancy.data.WorkMode
import com.crameuiro.dormancy.power.PowerTool

/**
 * 状态自愈：确保闹钟已注册，并在“应用被系统回收、恰好错过切换时刻”时补上本次切换。
 * 由开机/改时间广播和 15 分钟一次的后台巡检共同调用，调用线程必须不是主线程。
 */
object Sync {

    fun run(context: Context, prefs: Prefs) {
        val state = prefs.state.value
        Scheduler.reschedule(context, state)
        if (!state.scheduleEnabled || state.workMode == WorkMode.NONE) return

        val desired = Scheduler.isInWindow(state.startMinute, state.endMinute, state.days)
        if (state.appliedOn == desired) return

        if (PowerTool.setBatterySaver(state.workMode, desired).isSuccess) {
            prefs.setAppliedOn(desired)
        }
    }
}
