package com.crameuiro.dormancy.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class WorkMode { NONE, SHIZUKU, ROOT }

/** 触发一次状态对齐的来源，用于诊断展示。 */
enum class Trigger { BOOT, POWER, SCREEN, TIME, ALARM, WATCHDOG, APP, GUARD, SERVICE }

/** 一次下发尝试的记录：什么时候、因为什么、想开还是关、结果如何。 */
data class Attempt(
    val at: Long,
    val trigger: Trigger,
    val enable: Boolean,
    val ok: Boolean,
    val error: String? = null,
    val reverted: Boolean = false,
    /** 检查过但无需改变（设备状态已经正确）。 */
    val skipped: Boolean = false,
    /** 检查时读到的 low_power 原始值；-1 表示没读到。 */
    val raw: Int = -1,
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class LanguageMode { SYSTEM, ZH_HANS, ZH_HANT, EN }

data class AppState(
    val workMode: WorkMode,
    val themeMode: ThemeMode,
    val language: LanguageMode,
    val scheduleEnabled: Boolean,
    val startMinute: Int,
    val endMinute: Int,
    /** 开启日：bit0=周一 … bit6=周日。 */
    val days: Int = ALL_DAYS,
    /** 最近一次实际下发的状态；null 表示未知（刚安装或从未执行过）。 */
    val appliedOn: Boolean? = null,
) {
    companion object {
        const val ALL_DAYS = 0x7F
    }
}

class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        migrate()
    }

    private val _state = MutableStateFlow(read())
    val state: StateFlow<AppState> = _state.asStateFlow()

    private val _attempts = MutableStateFlow(readAttempts())
    val attempts: StateFlow<List<Attempt>> = _attempts.asStateFlow()

    /** 只保留最近几次，够定位问题即可。 */
    fun recordAttempt(attempt: Attempt) {
        val next = (listOf(attempt) + _attempts.value).take(MAX_ATTEMPTS)
        sp.edit().putString(KEY_ATTEMPTS, encodeAttempts(next)).apply()
        _attempts.value = next
    }

    /**
     * 旧版本没有“星期”概念、默认时间也是 23:00。升级时补上默认开启日；
     * 只有用户从未改过时间（仍是旧默认值）时才把时间一并迁到新的 22:00 – 07:00。
     */
    private fun migrate() {
        if (sp.contains(KEY_DAYS)) return
        val start = sp.getInt(KEY_START, LEGACY_START)
        val end = sp.getInt(KEY_END, LEGACY_END)
        val editor = sp.edit().putInt(KEY_DAYS, AppState.ALL_DAYS)
        if (start == LEGACY_START && end == LEGACY_END) {
            editor.putInt(KEY_START, DEFAULT_START).putInt(KEY_END, DEFAULT_END)
        }
        editor.apply()
    }

    private fun read(): AppState {
        val workModes = WorkMode.entries
        val themeModes = ThemeMode.entries
        val languages = LanguageMode.entries
        return AppState(
            workMode = workModes.getOrElse(sp.getInt(KEY_WORK_MODE, 0)) { WorkMode.NONE },
            themeMode = themeModes.getOrElse(sp.getInt(KEY_THEME, 0)) { ThemeMode.SYSTEM },
            language = languages.getOrElse(sp.getInt(KEY_LANGUAGE, 0)) { LanguageMode.SYSTEM },
            scheduleEnabled = sp.getBoolean(KEY_ENABLED, false),
            startMinute = sp.getInt(KEY_START, DEFAULT_START),
            endMinute = sp.getInt(KEY_END, DEFAULT_END),
            days = sp.getInt(KEY_DAYS, AppState.ALL_DAYS) and AppState.ALL_DAYS,
            appliedOn = when (sp.getInt(KEY_APPLIED, APPLIED_UNKNOWN)) {
                APPLIED_OFF -> false
                APPLIED_ON -> true
                else -> null
            },
        )
    }

    private fun readAttempts(): List<Attempt> = runCatching {
        val raw = sp.getString(KEY_ATTEMPTS, null) ?: return emptyList()
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                add(
                    Attempt(
                        at = item.getLong("at"),
                        trigger = Trigger.valueOf(item.getString("trigger")),
                        enable = item.getBoolean("enable"),
                        ok = item.getBoolean("ok"),
                        error = if (item.isNull("error")) null else item.getString("error"),
                        reverted = item.optBoolean("reverted", false),
                        skipped = item.optBoolean("skipped", false),
                        raw = item.optInt("raw", -1),
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun encodeAttempts(list: List<Attempt>): String {
        val array = JSONArray()
        for (attempt in list) {
            array.put(
                JSONObject()
                    .put("at", attempt.at)
                    .put("trigger", attempt.trigger.name)
                    .put("enable", attempt.enable)
                    .put("ok", attempt.ok)
                    .put("error", attempt.error ?: JSONObject.NULL)
                    .put("reverted", attempt.reverted)
                    .put("skipped", attempt.skipped)
                    .put("raw", attempt.raw)
            )
        }
        return array.toString()
    }

    fun setWorkMode(mode: WorkMode) = update { it.copy(workMode = mode) }

    fun setThemeMode(mode: ThemeMode) = update { it.copy(themeMode = mode) }

    fun setLanguage(mode: LanguageMode) = update { it.copy(language = mode) }

    fun setScheduleEnabled(value: Boolean) = update { it.copy(scheduleEnabled = value) }

    fun setStartMinute(minute: Int) = update { it.copy(startMinute = minute) }

    fun setEndMinute(minute: Int) = update { it.copy(endMinute = minute) }

    fun setDays(mask: Int) = update { it.copy(days = mask and AppState.ALL_DAYS) }

    fun setAppliedOn(value: Boolean?) = update { it.copy(appliedOn = value) }

    /** 电池优化豁免只在第一次进入应用时问一次，问过就不再打扰。 */
    fun batteryPromptShown(): Boolean = sp.getBoolean(KEY_BATTERY_PROMPT, false)

    fun markBatteryPromptShown() {
        sp.edit().putBoolean(KEY_BATTERY_PROMPT, true).apply()
    }

    private fun update(block: (AppState) -> AppState) {
        val next = block(_state.value)
        sp.edit()
            .putInt(KEY_WORK_MODE, next.workMode.ordinal)
            .putInt(KEY_THEME, next.themeMode.ordinal)
            .putInt(KEY_LANGUAGE, next.language.ordinal)
            .putBoolean(KEY_ENABLED, next.scheduleEnabled)
            .putInt(KEY_START, next.startMinute)
            .putInt(KEY_END, next.endMinute)
            .putInt(KEY_DAYS, next.days)
            .putInt(
                KEY_APPLIED,
                when (next.appliedOn) {
                    true -> APPLIED_ON
                    false -> APPLIED_OFF
                    null -> APPLIED_UNKNOWN
                }
            )
            .apply()
        _state.value = next
    }

    companion object {
        const val PREFS_NAME = "powersaver"
        const val KEY_LANGUAGE = "language_mode"

        private const val KEY_WORK_MODE = "work_mode"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_ENABLED = "schedule_enabled"
        private const val KEY_START = "start_minute"
        private const val KEY_END = "end_minute"
        private const val KEY_DAYS = "days"
        private const val KEY_APPLIED = "applied_on"
        private const val KEY_ATTEMPTS = "attempts"
        private const val KEY_BATTERY_PROMPT = "battery_prompt_shown"
        private const val MAX_ATTEMPTS = 6
        private const val APPLIED_UNKNOWN = -1
        private const val APPLIED_OFF = 0
        private const val APPLIED_ON = 1
        private const val LEGACY_START = 23 * 60
        private const val LEGACY_END = 7 * 60
        private const val DEFAULT_START = 22 * 60
        private const val DEFAULT_END = 7 * 60
    }
}
