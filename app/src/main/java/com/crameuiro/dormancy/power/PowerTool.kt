package com.crameuiro.dormancy.power

import android.content.Context
import android.content.pm.PackageManager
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
     * 直接读 Settings.Global 的 low_power 值判断省电模式当前是否开启。
     * 读全局设置不需要权限，也不依赖工作方式，即使用户手动开启过也能读出来。
     */
    fun isBatterySaverOn(context: Context): Boolean = batterySaverRaw(context) == 1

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

    private fun execRoot(command: String): Result<String> = runCatching {
        val process = ProcessBuilder("su", "-c", command)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroy()
            error("su timeout")
        }
        if (process.exitValue() != 0) {
            error(output.ifBlank { "su exit code " + process.exitValue() })
        }
        output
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
            process.destroy()
            error("shizuku timeout")
        }
        val output = process.inputStream.bufferedReader().use { it.readText() }
        if (process.exitValue() != 0) {
            error(output.ifBlank { "shizuku exit code " + process.exitValue() })
        }
        output
    }
}
