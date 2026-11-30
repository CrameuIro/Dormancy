package com.crameuiro.dormancy.data

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * 应用内语言覆盖。Android 13 的 per-app language 只覆盖部分场景，
 * 这里统一在 attachBaseContext 中包装 Context，保证 Compose 取到的 resources 是目标语言。
 */
object LocaleHelper {

    private val SUPPORTED: Map<LanguageMode, Locale> = mapOf(
        LanguageMode.ZH_HANS to Locale.SIMPLIFIED_CHINESE,
        LanguageMode.ZH_HANT to Locale.TRADITIONAL_CHINESE,
        LanguageMode.EN to Locale.ENGLISH,
    )

    fun currentMode(context: Context): LanguageMode {
        val raw = context.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(Prefs.KEY_LANGUAGE, 0)
        return LanguageMode.entries.getOrElse(raw) { LanguageMode.SYSTEM }
    }

    fun wrap(base: Context): Context {
        val locale = SUPPORTED[currentMode(base)] ?: return base
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }
}
