package com.crameuiro.dormancy.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.crameuiro.dormancy.App

/** 开机守护的链式闹钟到点：再对齐一次，然后决定要不要继续盯。 */
class GuardReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? App ?: return
        val pendingResult = goAsync()
        Thread {
            try {
                Guard.tick(context.applicationContext, app.prefs)
            } finally {
                pendingResult.finish()
            }
        }.start()
    }
}
