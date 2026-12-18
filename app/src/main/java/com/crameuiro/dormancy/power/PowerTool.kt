package com.crameuiro.dormancy.power

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import com.crameuiro.dormancy.data.WorkMode
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuRemoteProcess
import java.io.IOException
import java.util.concurrent.TimeUnit

object PowerTool {

    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val TIMEOUT_SECONDS = 20L

    fun isShizukuInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun shizukuAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (t: Throwable) {
        false
    }

    fun shizukuGranted(): Boolean = try {
        !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    fun shizukuUsable(): Boolean = shizukuAlive() && shizukuGranted()

    fun rootUsable(): Boolean = execRoot("id -u").getOrNull()?.trim()?.startsWith("0") == true

    fun isModeUsable(context: Context, mode: WorkMode): Boolean = when (mode) {
        WorkMode.ROOT -> rootUsable()
        WorkMode.SHIZUKU -> shizukuUsable()
        WorkMode.NONE -> false
    }

    /**
     * 省电模式是否真的开着。Settings.Global 的 low_power 只是“请求值”：设备插着电源时
     * 系统会拒绝开启（BatterySaverStateMachine.enableBatterySaverLocked:
     * if (enable && mIsPowered) return;），但设置值仍会留在 1。
     * 所以必须问 PowerManager（它读的是 BatterySaverController 是否 enabled）。
     */
    fun isBatterySaverOn(context: Context): Boolean = isPowerSaveMode(context)

    fun isPowerSaveMode(context: Context): Boolean = try {
        context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
    } catch (t: Throwable) {
        false
    }

    /**
     * 是否接着电源（有线 / 无线 / Dock）。系统用来拒绝开启省电模式的 mIsPowered
     * 正是由插头类型（plugType != 0）得出的，所以这里读同一个信号。
     */
    fun isPluggedIn(context: Context): Boolean = try {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        (intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    } catch (t: Throwable) {
        false
    }

    /** 原始值（0/1，读不到时返回 -1）。开机早期这个值可能还是上次关机前的残留。 */
    fun batterySaverRaw(context: Context): Int = try {
        Settings.Global.getInt(context.contentResolver, "low_power", 0)
    } catch (t: Throwable) {
        -1
    }

    /**
     * 系统把“用户自己开关过省电模式”持久化在 low_power_sticky 里，开机后 BatterySaverController
     * 会参考它决定 low_power 的初值。只用于日志，方便判断是谁把值改回去的。
     */
    fun stickyRaw(context: Context): Int = try {
        Settings.Global.getInt(context.contentResolver, "low_power_sticky", -1)
    } catch (t: Throwable) {
        -1
    }

    fun setBatterySaver(mode: WorkMode, enable: Boolean): Result<Unit> {
        val command = "settings put global low_power " + if (enable) "1" else "0"
        val result = when (mode) {
            WorkMode.ROOT -> execRoot(command)
            WorkMode.SHIZUKU -> execShizuku(command)
            WorkMode.NONE -> Result.failure(IOException("no work mode selected"))
        }
        return result.map { }
    }

    /**
     * 下发并读回校验。命令的退出状态在开机早期并不可靠（su 刚起来时可能拿不到退出码，
     * 却已经把设置写进去了），所以以“读回来的值对不对”作为成功与否的最终依据，
     * 避免明明成功却当成失败去弹提示、或者排一堆没必要的重试。
     */
    fun applyBatterySaver(context: Context, mode: WorkMode, enable: Boolean): Result<Unit> {
        val result = setBatterySaver(mode, enable)
        if (result.isSuccess) return result
        val target = if (enable) 1 else 0
        if (batterySaverRaw(context) == target) return Result.success(Unit)
        return result
    }

    private fun execRoot(command: String): Result<String> = runCatching {
        val process = ProcessBuilder("su", "-c", command)
            .redirectErrorStream(true)
            .start()
        val output = StringBuilder()
        val reader = Thread {
            runCatching { output.append(process.inputStream.bufferedReader().use { it.readText() }) }
        }
        reader.start()
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            runCatching { process.destroy() }
            error("su timeout")
        }
        reader.join(1_000)
        val text = output.toString()
        // 进程可能已经结束但退出码取不到（IllegalThreadStateException: process hasn't exited），
        // 这种情况按成功处理，真正的判定交给上层读回校验。
        val code = runCatching { process.exitValue() }.getOrDefault(0)
        if (code != 0 && text.isNotBlank()) error(text)
        text
    }

    /**
     * Shizuku 13.x 的 newProcess 改成了私有方法，这里用反射调用。
     * 需要在混淆规则里保留 rikka.shizuku.Shizuku#newProcess，否则 release 包会失败。
     */
    private fun newRemoteProcess(command: Array<String>): ShizukuRemoteProcess {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        )
        method.isAccessible = true
        return method.invoke(null, command, null, null) as ShizukuRemoteProcess
    }

    private fun execShizuku(command: String): Result<String> = runCatching {
        if (!shizukuAlive()) error("shizuku is not running")
        if (!shizukuGranted()) error("shizuku permission not granted")
        val process = newRemoteProcess(arrayOf("sh", "-c", command))
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            runCatching { process.destroy() }
            error("shizuku timeout")
        }
        val output = process.inputStream.bufferedReader().use { it.readText() }
        // 同上：退出码取不到时不要误判为失败。
        val code = runCatching { process.exitValue() }.getOrDefault(0)
        if (code != 0 && output.isNotBlank()) error(output)
        output
    }
}
