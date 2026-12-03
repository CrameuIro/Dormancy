package com.crameuiro.dormancy

import android.app.Application
import android.content.Context
import com.crameuiro.dormancy.data.LocaleHelper
import com.crameuiro.dormancy.data.Prefs
import com.crameuiro.dormancy.schedule.Watchdog
import com.crameuiro.dormancy.service.DormancyService

class App : Application() {

    lateinit var prefs: Prefs
        private set

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(LocaleHelper.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        Watchdog.ensure(this)
        DormancyService.ensure(this)
    }
}
