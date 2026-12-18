package com.crameuiro.dormancy.schedule

import android.content.Context
import com.crameuiro.dormancy.data.AppState
import com.crameuiro.dormancy.data.Attempt
import com.crameuiro.dormancy.data.DiagLog
import com.crameuiro.dormancy.data.Prefs
import com.crameuiro.dormancy.data.Trigger
import com.crameuiro.dormancy.data.WorkMode
import com.crameuiro.dormancy.power.PowerTool

/**
 * 状态自愈：确保闹钟已注册，并把省电模式拉回到“当前时刻应该有的样子”。
 * 由开机、充电插拔、亮屏解锁、改时间、闹钟触发、后台巡检、开机守护和回到前台共同调用，
 * 调用线程必须不是主线程。
 *
 * 只在这里“开着”或“我们上次开过”的时候动手：定时外如果省电模式是用户手动开的，
 * 后台不做任何事，避免替用户做决定；界面上的询问由 MainScreen 负责。
 *
 * 每次执行都往本地日志里写一行，界面上看不出来的问题（闹钟到底响没响、写进去又被谁改回去）
 * 都能事后从日志里读到。
 */
object Sync {

    /** 开启/关闭后等一会儿再读一次，确认没有被系统策略立刻改回去。 */
    private const val VERIFY_DELAY_MS = 8_000L

    /** 先写 0 清掉残留，等系统处理完这次设置变更；接着写 1 才会被当成一次新的变更。 */
    private const val STALE_RESET_DELAY_MS = 600L

    fun run(
        context: Context,
        prefs: Prefs,
        trigger: Trigger,
        verify: Boolean = false,
    ) {
        val state = prefs.state.value
        Scheduler.reschedule(context, state)
        val tag = trigger.name

        if (!state.scheduleEnabled) {
            DiagLog.append(context, tag + " idle: schedule disabled")
            return
        }
        if (state.days and AppState.ALL_DAYS == 0) {
            DiagLog.append(context, tag + " idle: no days selected")
            return
        }
        if (state.workMode == WorkMode.NONE) {
            DiagLog.append(context, tag + " idle: no work mode")
            return
        }

        val desired = Scheduler.isInWindow(state.startMinute, state.endMinute, state.days)
        val raw = PowerTool.batterySaverRaw(context)
        // Settings.Global.low_power 只是“请求值”，不代表真的开着：设备插着电源时系统会拒绝
        // 开启（BatterySaverStateMachine.enableBatterySaverLocked: if (enable && mIsPowered)
        // return;），但设置值仍留在 1。真正的状态必须问 PowerManager（它读的是
        // BatterySaverController 是否 enabled）。
        val actual = PowerTool.isPowerSaveMode(context)
        val plugged = PowerTool.isPluggedIn(context)
        DiagLog.append(
            context,
            tag + " want=" + flag(desired) + " actual=" + flag(actual) + " low_power=" + raw +
                " plugged=" + flag(plugged) + " sticky=" + PowerTool.stickyRaw(context) +
                " exact=" + Scheduler.canScheduleExact(context)
        )

        if (desired == actual) {
            // 状态已经一致，不需要动。如果还留着反方向的 low_power=1（例如上次充电时留下的），
            // 清掉它：否则以后再写 1 时值没有变化，系统不会重新处理这个设置。
            if (!desired && raw == 1) {
                val cleared = PowerTool.applyBatterySaver(context, state.workMode, false)
                DiagLog.append(
                    context,
                    tag + " clear stale low_power=1 " +
                        if (cleared.isSuccess) "ok" else "failed: " + cleared.exceptionOrNull()?.message
                )
            }
            if (state.appliedOn != desired) prefs.setAppliedOn(desired)
            if (isKeyMoment(trigger)) prefs.recordAttempt(skipped(trigger, desired, raw))
            return
        }

        if (!desired) {
            // 该关但省电模式是用户自己开的：保持不动。
            if (state.appliedOn != true) {
                DiagLog.append(context, tag + " skip: turned on by hand")
                if (isKeyMoment(trigger)) prefs.recordAttempt(skipped(trigger, desired, raw))
                return
            }
        } else if (plugged) {
            // 充电时系统会拒绝开启省电模式。这时不要写 low_power=1：值会留在 1，
            // 拔电后会被当成“已经开了”而跳过。之前的残留也清掉，等拔电广播或下一次巡检再开。
            if (raw == 1) {
                val cleared = PowerTool.applyBatterySaver(context, state.workMode, false)
                DiagLog.append(
                    context,
                    tag + " charging: clear low_power=1 " +
                        if (cleared.isSuccess) "ok" else "failed: " + cleared.exceptionOrNull()?.message
                )
            }
            DiagLog.append(context, tag + " defer: plugged in, battery saver cannot be enabled while powered")
            if (isKeyMoment(trigger)) prefs.recordAttempt(skipped(trigger, desired, raw))
            return
        } else if (raw == 1) {
            // low_power 已经是 1 但系统实际没开（上次充电时写入的残留）。再写一次 1 值不会变，
            // 系统就不会重新处理；先写 0 再写 1，让它重新走一遍开启流程。
            val reset = PowerTool.applyBatterySaver(context, state.workMode, false)
            DiagLog.append(
                context,
                tag + " reset stale low_power=1 " +
                    if (reset.isSuccess) "ok" else "failed: " + reset.exceptionOrNull()?.message
            )
            runCatching { Thread.sleep(STALE_RESET_DELAY_MS) }
        }

        val startedAt = System.currentTimeMillis()
        val result = PowerTool.applyBatterySaver(context, state.workMode, desired)
        val cost = System.currentTimeMillis() - startedAt
        val error = result.exceptionOrNull()
        if (error != null) {
            DiagLog.append(context, tag + " put " + value(desired) + " failed in " + cost + "ms: " + error.message)
            prefs.recordAttempt(failed(trigger, desired, raw, error))
            // 失败大多是开机早期 su 还没就绪，排一小段守护自动补写，不用等用户打开应用。
            Guard.arm(context, Guard.SHORT_WINDOW_MS)
            return
        }
        prefs.setAppliedOn(desired)
        DiagLog.append(context, tag + " put " + value(desired) + " ok in " + cost + "ms")

        var reverted = false
        if (verify) {
            runCatching { Thread.sleep(VERIFY_DELAY_MS) }
            val after = PowerTool.isPowerSaveMode(context)
            reverted = after != desired
            DiagLog.append(
                context,
                tag + " verify actual=" + flag(after) + " low_power=" + PowerTool.batterySaverRaw(context) +
                    if (reverted) " (reverted)" else ""
            )
            if (reverted) Guard.arm(context, Guard.SHORT_WINDOW_MS)
        }
        prefs.recordAttempt(
            Attempt(
                at = System.currentTimeMillis(),
                trigger = trigger,
                enable = desired,
                ok = true,
                reverted = reverted,
                raw = raw,
            )
        )
    }

    /** 开机、充电、解锁这类“关键时刻”即使什么都不用做也要留一条记录，否则无法区分“没触发”和“不需要”。 */
    private fun isKeyMoment(trigger: Trigger): Boolean = trigger == Trigger.BOOT ||
        trigger == Trigger.POWER ||
        trigger == Trigger.SCREEN

    private fun flag(value: Boolean) = if (value) "on" else "off"

    private fun value(value: Boolean) = if (value) "1" else "0"

    private fun skipped(trigger: Trigger, desired: Boolean, raw: Int) = Attempt(
        at = System.currentTimeMillis(),
        trigger = trigger,
        enable = desired,
        ok = true,
        skipped = true,
        raw = raw,
    )

    private fun failed(trigger: Trigger, desired: Boolean, raw: Int, error: Throwable?) = Attempt(
        at = System.currentTimeMillis(),
        trigger = trigger,
        enable = desired,
        ok = false,
        error = error?.message ?: "unknown error",
        raw = raw,
    )
}
