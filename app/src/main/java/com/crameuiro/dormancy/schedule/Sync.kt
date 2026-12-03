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
        val actual = raw == 1
        DiagLog.append(
            context,
            tag + " want=" + flag(desired) + " low_power=" + raw +
                " sticky=" + PowerTool.stickyRaw(context) +
                " exact=" + Scheduler.canScheduleExact(context)
        )

        if (desired == actual) {
            // 值已经是目标状态，不需要动。刚开机时这个值可能还是残留的 1，
            // 那种情况下系统会在启动过程中自己把它清成 0，随后的守护或解锁会补上。
            if (state.appliedOn != desired) prefs.setAppliedOn(desired)
            if (isKeyMoment(trigger)) prefs.recordAttempt(skipped(trigger, desired, raw))
            return
        }

        // 该关但省电模式是用户自己开的：保持不动。
        if (!desired && state.appliedOn != true) {
            DiagLog.append(context, tag + " skip: turned on by hand")
            if (isKeyMoment(trigger)) prefs.recordAttempt(skipped(trigger, desired, raw))
            return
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
            val after = PowerTool.batterySaverRaw(context)
            reverted = (after == 1) != desired
            DiagLog.append(
                context,
                tag + " verify low_power=" + after + if (reverted) " (reverted)" else ""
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
