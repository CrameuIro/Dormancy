package com.crameuiro.dormancy.schedule

import android.content.Context
import com.crameuiro.dormancy.data.AppState
import com.crameuiro.dormancy.data.Attempt
import com.crameuiro.dormancy.data.Prefs
import com.crameuiro.dormancy.data.Trigger
import com.crameuiro.dormancy.data.WorkMode
import com.crameuiro.dormancy.power.PowerTool

/**
 * 状态自愈：确保闹钟已注册，并把省电模式拉回到“当前时刻应该有的样子”。
 * 由开机、充电插拔、亮屏解锁、改时间、闹钟触发、后台巡检和回到前台共同调用，调用线程必须不是主线程。
 *
 * 只在这里“开着”或“我们上次开过”的时候动手：定时外如果省电模式是用户手动开的，
 * 后台不做任何事，避免替用户做决定；界面上的询问由 MainScreen 负责。
 */
object Sync {

    /** 开启/关闭后等一会儿再读一次，确认没有被系统策略立刻改回去。 */
    private const val VERIFY_DELAY_MS = 8_000L

    /** 强制重新下发时，先写反值、停一会儿再写目标值，让系统观察到一次真实的设置变化。 */
    private const val FORCE_TOGGLE_DELAY_MS = 400L

    fun run(
        context: Context,
        prefs: Prefs,
        trigger: Trigger,
        verify: Boolean = false,
        force: Boolean = false,
    ) {
        val state = prefs.state.value
        Scheduler.reschedule(context, state)
        if (!state.scheduleEnabled) return
        if (state.days and AppState.ALL_DAYS == 0) return
        if (state.workMode == WorkMode.NONE) return

        val desired = Scheduler.isInWindow(state.startMinute, state.endMinute, state.days)
        val raw = PowerTool.batterySaverRaw(context)
        val actual = raw == 1

        if (desired == actual) {
            // 刚开机时这个值可能还是上次关机前残留的 1，而系统要等启动流程走完才真正应用。
            // 这种“值说开着、其实没开”的情况不能相信：先写 0 制造一次变化，再写回 1。
            if (!(force && desired)) {
                if (state.appliedOn != desired) prefs.setAppliedOn(desired)
                if (isKeyMoment(trigger)) prefs.recordAttempt(skipped(trigger, desired, raw))
                return
            }
            val toggle = PowerTool.setBatterySaver(state.workMode, false)
            if (toggle.isFailure) {
                prefs.recordAttempt(failed(trigger, desired, raw, toggle.exceptionOrNull()))
                return
            }
            runCatching { Thread.sleep(FORCE_TOGGLE_DELAY_MS) }
        }

        // 该关但省电模式是用户自己开的：保持不动。
        if (!desired && state.appliedOn != true) {
            if (isKeyMoment(trigger)) prefs.recordAttempt(skipped(trigger, desired, raw))
            return
        }

        val result = PowerTool.setBatterySaver(state.workMode, desired)
        if (result.isFailure) {
            prefs.recordAttempt(failed(trigger, desired, raw, result.exceptionOrNull()))
            return
        }
        prefs.setAppliedOn(desired)
        var reverted = false
        if (verify) {
            runCatching { Thread.sleep(VERIFY_DELAY_MS) }
            reverted = PowerTool.isBatterySaverOn(context) != desired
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
    private fun isKeyMoment(trigger: Trigger): Boolean =
        trigger == Trigger.BOOT || trigger == Trigger.POWER || trigger == Trigger.SCREEN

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
