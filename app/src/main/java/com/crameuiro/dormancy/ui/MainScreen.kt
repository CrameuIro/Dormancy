package com.crameuiro.dormancy.ui

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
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
import com.crameuiro.dormancy.App
import com.crameuiro.dormancy.R
import com.crameuiro.dormancy.data.AppState
import com.crameuiro.dormancy.data.WorkMode
import com.crameuiro.dormancy.power.PowerTool
import com.crameuiro.dormancy.schedule.Scheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** 点击计划条目后依次弹出的流程：开始时间 → 结束时间 → 星期。 */
private enum class PickerStage { NONE, START, END, DAYS }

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

    var pickerStage by remember { mutableStateOf(PickerStage.NONE) }
    var showKeepSaverDialog by remember { mutableStateOf(false) }

    fun disableSchedule(alsoDisableSaver: Boolean) {
        prefs.setScheduleEnabled(false)
        Scheduler.reschedule(context, prefs.state.value)
        if (!alsoDisableSaver) return
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                val saved = prefs.state.value.workMode
                // 优先用用户已选的工作方式；未选时退回任意可用的方式，避免对话框点了“关闭”却什么也没发生。
                val candidates = if (saved != WorkMode.NONE) {
                    listOf(saved, WorkMode.ROOT, WorkMode.SHIZUKU)
                } else {
                    listOf(WorkMode.ROOT, WorkMode.SHIZUKU)
                }
                var done = false
                for (mode in candidates) {
                    if (!PowerTool.isModeUsable(context, mode)) continue
                    if (PowerTool.setBatterySaver(mode, false).isSuccess) {
                        done = true
                        break
                    }
                }
                done
            }
            if (ok) {
                prefs.setAppliedOn(false)
            } else {
                Toast.makeText(context, R.string.toast_need_work_mode, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun onSwitch(checked: Boolean) {
        if (!checked) {
            // 只看设备的真实状态：即使省电模式是用户手动开的、或应用记忆与实际不同步，也能正确询问。
            val saverOn = PowerTool.isBatterySaverOn(context)
            if (saverOn) {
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
            val newState = prefs.state.value
            Scheduler.reschedule(context, newState)
            if (Scheduler.isInWindow(newState.startMinute, newState.endMinute, newState.days)) {
                val applied = withContext(Dispatchers.IO) { PowerTool.setBatterySaver(mode, true) }
                if (applied.isSuccess) prefs.setAppliedOn(true)
            }
            requestExactAlarmPermission(context) { intent -> exactAlarmLauncher.launch(intent) }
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
                rangeText = stringResource(
                    R.string.main_time_range,
                    formatMinute(state.startMinute),
                    formatMinute(state.endMinute)
                ),
                daysText = daysLabel(state.days),
                onClick = { pickerStage = PickerStage.START }
            )
        }
    }

    if (pickerStage == PickerStage.START) {
        TimePickerDialog(
            title = stringResource(R.string.main_time_start),
            initialMinute = prefs.state.value.startMinute,
            onDismiss = { pickerStage = PickerStage.NONE },
            onConfirm = { minute ->
                val current = prefs.state.value
                if (minute == current.endMinute) {
                    pickerStage = PickerStage.NONE
                    Toast.makeText(context, R.string.toast_same_time, Toast.LENGTH_SHORT).show()
                } else {
                    prefs.setStartMinute(minute)
                    Scheduler.reschedule(context, prefs.state.value)
                    // 保存开始时间后紧接着询问结束时间，省掉一次多余的点击。
                    pickerStage = PickerStage.END
                }
            }
        )
    }

    if (pickerStage == PickerStage.END) {
        TimePickerDialog(
            title = stringResource(R.string.main_time_end),
            initialMinute = prefs.state.value.endMinute,
            onDismiss = { pickerStage = PickerStage.NONE },
            onConfirm = { minute ->
                val current = prefs.state.value
                if (minute == current.startMinute) {
                    Toast.makeText(context, R.string.toast_same_time, Toast.LENGTH_SHORT).show()
                } else {
                    prefs.setEndMinute(minute)
                    Scheduler.reschedule(context, prefs.state.value)
                    pickerStage = PickerStage.DAYS
                }
            }
        )
    }

    if (pickerStage == PickerStage.DAYS) {
        WeekdayDialog(
            initialDays = prefs.state.value.days,
            onDismiss = { pickerStage = PickerStage.NONE },
            onConfirm = { mask ->
                if (mask and AppState.ALL_DAYS == 0) {
                    Toast.makeText(context, R.string.toast_weekday_none, Toast.LENGTH_SHORT).show()
                } else {
                    prefs.setDays(mask)
                    Scheduler.reschedule(context, prefs.state.value)
                    pickerStage = PickerStage.NONE
                }
            }
        )
    }

    if (showKeepSaverDialog) {
        KeepSaverDialog(
            onDismiss = {
                showKeepSaverDialog = false
                disableSchedule(false)
            },
            onTurnOff = {
                showKeepSaverDialog = false
                disableSchedule(true)
            },
            onKeep = {
                showKeepSaverDialog = false
                disableSchedule(false)
            }
        )
    }
}

@Composable
private fun KeepSaverDialog(
    onDismiss: () -> Unit,
    onTurnOff: () -> Unit,
    onKeep: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_turn_off_saver_title)) },
        text = { Text(stringResource(R.string.dialog_turn_off_saver_text)) },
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

@Composable
private fun daysLabel(days: Int): String {
    if (days and AppState.ALL_DAYS == AppState.ALL_DAYS) {
        return stringResource(R.string.main_days_every_day)
    }
    return (1..7)
        .filter { days and dayBit(it) != 0 }
        .joinToString(", ") { dayName(it) }
}

private fun requestExactAlarmPermission(context: Context, launch: (Intent) -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
    if (alarmManager.canScheduleExactAlarms()) return
    try {
        launch(
            Intent(
                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                Uri.parse("package:" + context.packageName)
            )
        )
        Toast.makeText(context, R.string.toast_exact_alarm, Toast.LENGTH_LONG).show()
    } catch (t: Throwable) {
        // 部分 ROM 没有这个设置页，忽略即可，Scheduler 会退化为非精确闹钟。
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
    daysText: String,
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
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = daysText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
