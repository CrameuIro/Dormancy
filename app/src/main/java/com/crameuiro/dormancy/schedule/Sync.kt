package com.crameuiro.dormancy.schedule

import android.content.Context
import com.crameuiro.dormancy.data.AppState
import com.crameuiro.dormancy.data.Prefs
import com.crameuiro.dormancy.data.WorkMode
import com.crameuiro.dormancy.power.PowerTool

/**
 * 状态自愈：确保闹钟已注册，并把省电模式拉回到“当前时刻应该有的样子”。
 * 由开机、充电插拔、亮屏解锁、改时间、闹钟触发和 15 分钟巡检共同调用，调用线程必须不是主线程。
 *
 * 只在这里“开着”或“我们上次开过”的时候动手：定时外如果省电模式是用户手动开的，
 * 后台不做任何事，避免替用户做决定；界面上的询问由 MainScreen 负责。
 */
object Sync {

    fun run(context: Context, prefs: Prefs) {
        val state = prefs.state.value
        Scheduler.reschedule(context, state)
        if (!state.scheduleEnabled) return
        if (state.days and AppState.ALL_DAYS == 0) return
        if (state.workMode == WorkMode.NONE) return

        val desired = Scheduler.isInWindow(state.startMinute, state.endMinute, state.days)
        val actual = PowerTool.isBatterySaverOn(context)
        if (desired == actual) {
            // 实际状态已经对了，只需要把“上一次是我们设置”的记账补齐。
            if (state.appliedOn != desired) prefs.setAppliedOn(desired)
            return
        }
        // 该关但省电模式是用户自己开的：保持不动。
        if (!desired && state.appliedOn != true) return
        if (PowerTool.setBatterySaver(state.workMode, desired).isSuccess) {
            prefs.setAppliedOn(desired)
        }
    }
}
