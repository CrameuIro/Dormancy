package com.crameuiro.dormancy.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.crameuiro.dormancy.App
import com.crameuiro.dormancy.data.DiagLog

/** 重试闹钟到点：后台再对齐一次，并做 8 秒后的复核。 */
class RetryReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? App ?: return
        val trigger = Retry.triggerOf(intent)
        DiagLog.append(context, "recv retry -> " + trigger.name)
        val pendingResult = goAsync()
        Thread {
            try {
                runCatching { Sync.run(context.applicationContext, app.prefs, trigger, verify = true) }
            } finally {
                pendingResult.finish()
            }
        }.start()
    }
}
