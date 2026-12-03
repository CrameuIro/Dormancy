package com.crameuiro.dormancy.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.crameuiro.dormancy.App
import com.crameuiro.dormancy.R
import com.crameuiro.dormancy.data.AppState
import com.crameuiro.dormancy.data.DiagLog
import com.crameuiro.dormancy.data.Trigger
import com.crameuiro.dormancy.data.WorkMode
import com.crameuiro.dormancy.schedule.Sync
import com.crameuiro.dormancy.ui.MainActivity
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * 常驻前台服务：闹钟和广播在部分类原生系统上不可靠（进程被回收、广播被延迟），
 * 这个服务负责兜底——只要进程活着，就每隔一段时间核对一次省电模式的状态，
 * 发现与计划不符就自己改回来。它不轮询电源状态，只读一个全局设置值，几乎不耗电；
 * 真正执行 su 命令的时机仍然只有“状态不对”的那一次。
 *
 * 界面上的开关决定它的生命周期：开关关闭或没有工作方式时服务停止。
 */
class DormancyService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val checking = AtomicBoolean(false)
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            check()
            handler.postDelayed(this, interval())
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        running = true
        DiagLog.append(this, "service started")
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 从最近任务里划掉界面时也继续跑：定时本身不依赖界面存在。
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(tick)
        DiagLog.append(this, "service stopped")
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? = null

    private fun check() {
        if (!checking.compareAndSet(false, true)) return
        thread(name = "dormancy-check") {
            val powerManager = getSystemService(PowerManager::class.java)
            val wakeLock = powerManager?.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "Dormancy:check"
            )
            try {
                runCatching { wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS) }
                val app = applicationContext as? App ?: return@thread
                val notificationManager = getSystemService(NotificationManager::class.java)
                runCatching { notificationManager?.notify(NOTIFICATION_ID, buildNotification()) }
                Sync.run(this, app.prefs, Trigger.SERVICE, verify = true)
            } catch (t: Throwable) {
                DiagLog.append(this, "service check failed: " + t.message)
            } finally {
                runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
                checking.set(false)
            }
        }
    }

    /** 快到切换时间时一分钟看一次，其余时间五分钟一次。 */
    private fun interval(): Long {
        val app = applicationContext as? App ?: return IDLE_INTERVAL_MS
        val state = app.prefs.state.value
        if (!state.scheduleEnabled || state.workMode == WorkMode.NONE) return IDLE_INTERVAL_MS
        val now = java.time.LocalTime.now()
        val current = now.hour * 60 + now.minute
        val nearStart = minutesUntil(state.startMinute, current) <= NEAR_BOUNDARY_MINUTES
        val nearEnd = minutesUntil(state.endMinute, current) <= NEAR_BOUNDARY_MINUTES
        return if (nearStart || nearEnd) ACTIVE_INTERVAL_MS else IDLE_INTERVAL_MS
    }

    private fun minutesUntil(target: Int, current: Int): Int =
        ((target - current) % MINUTES_PER_DAY + MINUTES_PER_DAY) % MINUTES_PER_DAY

    private fun buildNotification(): Notification {
        val app = applicationContext as? App
        val state: AppState? = app?.prefs?.state?.value
        val text = if (state == null) {
            getString(R.string.service_text)
        } else {
            String.format(
                Locale.getDefault(),
                "%02d:%02d – %02d:%02d",
                state.startMinute / 60,
                state.startMinute % 60,
                state.endMinute / 60,
                state.endMinute % 60
            )
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_schedule)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
    }

    /**
     * 前台服务在系统层面必须挂一个通知，但用户不希望被打扰：
     * 用 IMPORTANCE_NONE 建通道，通知不会出现在通知栏；Android 13 起我们也不再申请通知权限，
     * 系统只会把服务列在“正在运行”的任务里，不会弹任何东西。
     */
    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        runCatching { manager.deleteNotificationChannel(LEGACY_CHANNEL_ID) }
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        runCatching {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.service_channel_name),
                    NotificationManager.IMPORTANCE_NONE
                ).apply {
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                    description = getString(R.string.service_text)
                }
            )
        }.onFailure {
            // 个别 ROM 不接受 NONE，退到 MIN：仍然折叠在最底部，不发声、不亮屏。
            runCatching {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        getString(R.string.service_channel_name),
                        NotificationManager.IMPORTANCE_MIN
                    ).apply { setShowBadge(false) }
                )
            }
        }
    }

    companion object {
        // 通道一旦创建，重要级别就改不了；换一个 id，顺便把 1.3 留下的可见通道删掉。
        private const val CHANNEL_ID = "dormancy-service-silent"
        private const val LEGACY_CHANNEL_ID = "dormancy-service"
        private const val NOTIFICATION_ID = 1001
        private const val ACTIVE_INTERVAL_MS = 60_000L
        private const val IDLE_INTERVAL_MS = 5 * 60_000L
        private const val WAKE_LOCK_TIMEOUT_MS = 60_000L
        private const val NEAR_BOUNDARY_MINUTES = 10
        private const val MINUTES_PER_DAY = 24 * 60

        /** 计划开着且有工作方式才需要常驻，其余情况停掉，不给用户留多余的通知。 */
        fun ensure(context: Context) {
            val app = context.applicationContext as? App ?: return
            val state = app.prefs.state.value
            if (state.scheduleEnabled && state.workMode != WorkMode.NONE) {
                start(context)
            } else {
                stop(context)
            }
        }

        fun start(context: Context) {
            val intent = Intent(context, DormancyService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure { DiagLog.append(context, "service start failed: " + it.message) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, DormancyService::class.java)) }
        }
    }
}
