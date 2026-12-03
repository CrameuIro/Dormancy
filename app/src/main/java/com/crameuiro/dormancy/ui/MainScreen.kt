package com.crameuiro.dormancy.ui

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.crameuiro.dormancy.App
import com.crameuiro.dormancy.R
import com.crameuiro.dormancy.data.AppState
import com.crameuiro.dormancy.data.DiagLog
import com.crameuiro.dormancy.data.Prefs
import com.crameuiro.dormancy.data.Trigger
import com.crameuiro.dormancy.data.WorkMode
import com.crameuiro.dormancy.power.PowerTool
import com.crameuiro.dormancy.schedule.Scheduler
import com.crameuiro.dormancy.schedule.Sync
import com.crameuiro.dormancy.service.DormancyService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** 点击计划条目后依次弹出的流程：开始时间 → 结束时间 → 星期。 */
private enum class PickerStage { NONE, START, END, DAYS }

/** 三步都确认后才写回设置，中途取消等于什么都没改。 */
private data class ScheduleDraft(val start: Int, val end: Int, val days: Int)

private fun dayBit(dayOfWeek: Int): Int = 1 shl (dayOfWeek - 1)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val prefs = (context.applicationContext as App).prefs
    val state by prefs.state.collectAsState()
    val scope = rememberCoroutineScope()

    // 用 ActivityResult 启动系统权限页，避免在后台线程里调 startActivity 造成返回后界面状态异常。
    val exactAlarmLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { }
    val batteryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        // 电池优化页返回后再问“闹钟与提醒”，两个系统页面不会互相打断。
        requestExactAlarmPermission(context) { intent -> exactAlarmLauncher.launch(intent) }
    }

    // 这两项都是装好之后的一次性设置，第一次进入应用就问完，不等到开开关才弹。
    LaunchedEffect(Unit) {
        if (prefs.batteryPromptShown()) return@LaunchedEffect
        prefs.markBatteryPromptShown()
        val opened = requestBatteryExemption(context) { intent -> batteryLauncher.launch(intent) }
        if (!opened) {
            requestExactAlarmPermission(context) { intent -> exactAlarmLauncher.launch(intent) }
        }
    }

    var pickerStage by remember { mutableStateOf(PickerStage.NONE) }
    var draft by remember { mutableStateOf<ScheduleDraft?>(null) }
    var showKeepSaverDialog by remember { mutableStateOf(false) }
    // 对话框里的“关闭”是否连定时一起停用：关主开关时是，改时间后不是。
    var dialogStopsSchedule by remember { mutableStateOf(false) }

    // 回到前台时再对齐一次：从系统设置页返回、从后台切回都可能错过切换时刻。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch { withContext(Dispatchers.IO) { Sync.run(context, prefs, Trigger.APP) } }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun turnOffSaver() {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { setSaverBlocking(context, prefs, false) }
            if (ok) {
                prefs.setAppliedOn(false)
            } else {
                val usable = withContext(Dispatchers.IO) { anyModeUsable(context) }
                if (!usable) {
                    DiagLog.append(context, "turn off: no usable work mode")
                    Toast.makeText(context, R.string.toast_need_work_mode, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun disableSchedule(alsoDisableSaver: Boolean) {
        prefs.setScheduleEnabled(false)
        Scheduler.reschedule(context, prefs.state.value)
        DormancyService.ensure(context)
        if (alsoDisableSaver) turnOffSaver()
    }

    /** 时间/星期改完后立刻对齐：在窗口内就开，不在窗口内且省电模式开着就问用户。 */
    fun applyScheduleChange() {
        val current = prefs.state.value
        Scheduler.reschedule(context, current)
        if (!current.scheduleEnabled || current.workMode == WorkMode.NONE) return
        if (Scheduler.isInWindow(current.startMinute, current.endMinute, current.days)) {
            // 设备本来就在省电模式里就不再执行一次 su：多一次没必要的写入既慢，
            // 也容易在个别机型上拿到一个假失败，然后弹出与事实不符的提示。
            if (PowerTool.isBatterySaverOn(context)) {
                prefs.setAppliedOn(true)
                return
            }
            scope.launch {
                val ok = withContext(Dispatchers.IO) { setSaverBlocking(context, prefs, true) }
                if (ok) {
                    prefs.setAppliedOn(true)
                } else {
                    // 只有“一个可用身份都没有”才需要用户动手；其它失败交给常驻服务下一轮补救。
                    val usable = withContext(Dispatchers.IO) { anyModeUsable(context) }
                    if (!usable) {
                        DiagLog.append(context, "apply change: no usable work mode")
                        Toast.makeText(context, R.string.toast_need_work_mode, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        } else if (PowerTool.isBatterySaverOn(context)) {
            dialogStopsSchedule = false
            showKeepSaverDialog = true
        } else {
            prefs.setAppliedOn(false)
        }
    }

    fun onSwitch(checked: Boolean) {
        if (!checked) {
            // 只看设备的真实状态：即使省电模式是用户手动开的、或应用记忆与实际不同步，也能正确询问。
            if (PowerTool.isBatterySaverOn(context)) {
                dialogStopsSchedule = true
                showKeepSaverDialog = true
            } else {
                disableSchedule(false)
            }
            return
        }
        val mode = prefs.state.value.workMode
        if (mode == WorkMode.NONE) {
            // 没有工作方式时先把用户带到设置页，避免只弹一个 toast 却不知去哪里设置。
            Toast.makeText(context, R.string.toast_need_work_mode, Toast.LENGTH_SHORT).show()
            onOpenSettings()
            return
        }
        val modeName = context.getString(
            if (mode == WorkMode.ROOT) R.string.settings_mode_root else R.string.settings_mode_shizuku
        )
        scope.launch {
            val usable = withContext(Dispatchers.IO) { PowerTool.isModeUsable(context, mode) }
            if (!usable) {
                Toast.makeText(
                    context,
                    context.getString(R.string.toast_mode_unavailable, modeName),
                    Toast.LENGTH_LONG
                ).show()
                onOpenSettings()
                return@launch
            }
            prefs.setScheduleEnabled(true)
            // 开启后立刻让常驻服务起来，之后即使广播和闹钟被系统吞掉也有兜底。
            DormancyService.ensure(context)
            val newState = prefs.state.value
            Scheduler.reschedule(context, newState)
            if (Scheduler.isInWindow(newState.startMinute, newState.endMinute, newState.days)) {
                val applied = withContext(Dispatchers.IO) { PowerTool.applyBatterySaver(context, mode, true) }
                if (applied.isSuccess) prefs.setAppliedOn(true)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = stringResource(R.string.main_settings)
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            ScheduleCard(
                enabled = state.scheduleEnabled,
                modeLine = if (state.workMode == WorkMode.NONE) {
                    stringResource(R.string.main_mode_none)
                } else {
                    stringResource(
                        R.string.main_mode_label,
                        stringResource(
                            if (state.workMode == WorkMode.ROOT) R.string.settings_mode_root
                            else R.string.settings_mode_shizuku
                        )
                    )
                },
                onCheckedChange = { onSwitch(it) }
            )

            ScheduleRowCard(
                rangeText = rangeLabel(state.startMinute, state.endMinute, state.days),
                daysText = daysLabel(state.startMinute, state.endMinute, state.days),
                onClick = {
                    draft = ScheduleDraft(state.startMinute, state.endMinute, state.days)
                    pickerStage = PickerStage.START
                }
            )
        }
    }

    if (pickerStage == PickerStage.START) {
        TimePickerDialog(
            title = stringResource(R.string.main_time_start),
            initialMinute = draft?.start ?: state.startMinute,
            onDismiss = {
                pickerStage = PickerStage.NONE
                draft = null
            },
            onConfirm = { minute ->
                draft = (draft ?: ScheduleDraft(state.startMinute, state.endMinute, state.days))
                    .copy(start = minute)
                // 保存开始时间后紧接着询问结束时间，省掉一次多余的点击。
                pickerStage = PickerStage.END
            }
        )
    }

    if (pickerStage == PickerStage.END) {
        TimePickerDialog(
            title = stringResource(R.string.main_time_end),
            initialMinute = draft?.end ?: state.endMinute,
            onDismiss = {
                pickerStage = PickerStage.NONE
                draft = null
            },
            onConfirm = { minute ->
                draft = (draft ?: ScheduleDraft(state.startMinute, state.endMinute, state.days))
                    .copy(end = minute)
                pickerStage = PickerStage.DAYS
            }
        )
    }

    if (pickerStage == PickerStage.DAYS) {
        WeekdayDialog(
            initialDays = draft?.days ?: state.days,
            onDismiss = {
                pickerStage = PickerStage.NONE
                draft = null
            },
            onConfirm = { mask ->
                if (mask and AppState.ALL_DAYS == 0) {
                    Toast.makeText(context, R.string.toast_weekday_none, Toast.LENGTH_SHORT).show()
                } else {
                    val pending = draft ?: ScheduleDraft(state.startMinute, state.endMinute, mask)
                    prefs.setStartMinute(pending.start)
                    prefs.setEndMinute(pending.end)
                    prefs.setDays(mask)
                    pickerStage = PickerStage.NONE
                    draft = null
                    applyScheduleChange()
                }
            }
        )
    }

    if (showKeepSaverDialog) {
        KeepSaverDialog(
            text = stringResource(
                if (dialogStopsSchedule) R.string.dialog_turn_off_saver_text
                else R.string.dialog_turn_off_saver_change_text
            ),
            onDismiss = {
                showKeepSaverDialog = false
                if (dialogStopsSchedule) disableSchedule(false)
            },
            onTurnOff = {
                showKeepSaverDialog = false
                if (dialogStopsSchedule) disableSchedule(true) else turnOffSaver()
            },
            onKeep = {
                showKeepSaverDialog = false
                if (dialogStopsSchedule) disableSchedule(false)
            }
        )
    }
}

/** 候选身份：已选的工作方式优先，其次 root，最后 Shizuku。 */
private fun candidates(prefs: Prefs): List<WorkMode> {
    val saved = prefs.state.value.workMode
    return if (saved != WorkMode.NONE) {
        listOf(saved, WorkMode.ROOT, WorkMode.SHIZUKU)
    } else {
        listOf(WorkMode.ROOT, WorkMode.SHIZUKU)
    }
}

/** 是否至少有一个身份真的能用；读它要执行 su，必须放在 IO 线程。 */
private fun anyModeUsable(context: Context): Boolean {
    val app = context.applicationContext as? App ?: return false
    return candidates(app.prefs).any { PowerTool.isModeUsable(context, it) }
}

/** 按“已选工作方式 → root → Shizuku”的顺序找一个能用的身份执行切换。 */
private fun setSaverBlocking(context: Context, prefs: Prefs, enable: Boolean): Boolean {
    for (mode in candidates(prefs)) {
        if (!PowerTool.isModeUsable(context, mode)) {
            DiagLog.append(context, "toggle $mode: not usable")
            continue
        }
        val result = PowerTool.applyBatterySaver(context, mode, enable)
        if (result.isSuccess) return true
        DiagLog.append(context, "toggle $mode failed: " + result.exceptionOrNull()?.message)
    }
    return false
}

@Composable
private fun KeepSaverDialog(
    text: String,
    onDismiss: () -> Unit,
    onTurnOff: () -> Unit,
    onKeep: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_turn_off_saver_title)) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onTurnOff) {
                Text(stringResource(R.string.action_turn_off_saver))
            }
        },
        dismissButton = {
            TextButton(onClick = onKeep) {
                Text(stringResource(R.string.action_keep_saver))
            }
        }
    )
}

@Composable
private fun WeekdayDialog(
    initialDays: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var selected by remember { mutableStateOf(initialDays and AppState.ALL_DAYS) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.weekday_dialog_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                for (dayOfWeek in 1..7) {
                    val checked = selected and dayBit(dayOfWeek) != 0
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selected = if (checked) {
                                    selected and dayBit(dayOfWeek).inv()
                                } else {
                                    selected or dayBit(dayOfWeek)
                                }
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { value ->
                                selected = if (value) {
                                    selected or dayBit(dayOfWeek)
                                } else {
                                    selected and dayBit(dayOfWeek).inv()
                                }
                            }
                        )
                        Text(
                            text = dayName(dayOfWeek),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected) }) {
                Text(stringResource(R.string.action_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

private fun formatMinute(minuteOfDay: Int): String =
    String.format(Locale.getDefault(), "%02d:%02d", minuteOfDay / 60, minuteOfDay % 60)

private fun dayName(dayOfWeek: Int): String =
    DayOfWeek.of(dayOfWeek).getDisplayName(TextStyle.SHORT, Locale.getDefault())

/** 开始与结束相同 = 全天模式；同时选中每天时就是“始终”。 */
@Composable
private fun rangeLabel(startMinute: Int, endMinute: Int, days: Int): String {
    if (startMinute != endMinute) {
        return stringResource(
            R.string.main_time_range,
            formatMinute(startMinute),
            formatMinute(endMinute)
        )
    }
    return if (days and AppState.ALL_DAYS == AppState.ALL_DAYS) {
        stringResource(R.string.main_always)
    } else {
        stringResource(R.string.main_all_day)
    }
}

@Composable
private fun daysLabel(startMinute: Int, endMinute: Int, days: Int): String? {
    // “始终”不需要再列出星期。
    if (startMinute == endMinute && days and AppState.ALL_DAYS == AppState.ALL_DAYS) return null
    if (days and AppState.ALL_DAYS == AppState.ALL_DAYS) {
        return stringResource(R.string.main_days_every_day)
    }
    return (1..7)
        .filter { days and dayBit(it) != 0 }
        .joinToString(", ") { dayName(it) }
}

/** 返回是否真的打开了系统页面，调用方据此把后续的权限询问排到返回之后。 */
private fun requestExactAlarmPermission(context: Context, launch: (Intent) -> Unit): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return false
    if (alarmManager.canScheduleExactAlarms()) return false
    return try {
        launch(
            Intent(
                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                Uri.parse("package:" + context.packageName)
            )
        )
        Toast.makeText(context, R.string.toast_exact_alarm, Toast.LENGTH_LONG).show()
        true
    } catch (t: Throwable) {
        // 部分 ROM 没有这个设置页，忽略即可，Scheduler 会退化为非精确闹钟。
        false
    }
}

/** 请求电池优化豁免，避免系统在打盹时把常驻服务和闹钟一起掐掉。返回是否真的打开了系统页面。 */
private fun requestBatteryExemption(context: Context, launch: (Intent) -> Unit): Boolean {
    val powerManager = context.getSystemService(PowerManager::class.java) ?: return false
    if (powerManager.isIgnoringBatteryOptimizations(context.packageName)) return false
    return try {
        launch(
            Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + context.packageName)
            )
        )
        true
    } catch (t: Throwable) {
        // 部分 ROM 没有这个页面。
        false
    }
}

@Composable
private fun ScheduleCard(
    enabled: Boolean,
    modeLine: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onCheckedChange(!enabled) }
                .padding(start = 20.dp, end = 16.dp, top = 18.dp, bottom = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.main_schedule_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = modeLine,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            // 整行可点，开关只负责展示，避免点开关时触发两次。
            Switch(checked = enabled, onCheckedChange = null)
        }
    }
}

@Composable
private fun ScheduleRowCard(
    rangeText: String,
    daysText: String?,
    onClick: () -> Unit,
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_schedule),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.main_schedule_item_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = rangeText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (daysText != null) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = daysText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
