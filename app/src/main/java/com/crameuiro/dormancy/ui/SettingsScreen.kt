package com.crameuiro.dormancy.ui

import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.crameuiro.dormancy.App
import com.crameuiro.dormancy.R
import com.crameuiro.dormancy.data.Attempt
import com.crameuiro.dormancy.data.LanguageMode
import com.crameuiro.dormancy.data.ThemeMode
import com.crameuiro.dormancy.data.Trigger
import com.crameuiro.dormancy.data.WorkMode
import com.crameuiro.dormancy.power.PowerTool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val SHIZUKU_REQUEST_CODE = 1001

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = (context.applicationContext as App).prefs
    val state by prefs.state.collectAsState()
    val scope = rememberCoroutineScope()

    // Shizuku 授权回调：只有真正授权成功才把工作方式切换过去。
    DisposableEffect(Unit) {
        val listener = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                if (requestCode != SHIZUKU_REQUEST_CODE) return
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    prefs.setWorkMode(WorkMode.SHIZUKU)
                } else {
                    toast(context, R.string.toast_shizuku_denied)
                }
            }
        }
        try {
            Shizuku.addRequestPermissionResultListener(listener)
        } catch (t: Throwable) {
            // Shizuku 未运行，注册失败属正常情况。
        }
        onDispose {
            try {
                Shizuku.removeRequestPermissionResultListener(listener)
            } catch (t: Throwable) {
                // binder 已失效时忽略
            }
        }
    }

    fun pickShizuku() {
        if (!PowerTool.isShizukuInstalled(context)) {
            toast(context, R.string.toast_shizuku_not_installed)
            return
        }
        if (!PowerTool.shizukuAlive()) {
            toast(context, R.string.toast_shizuku_not_running)
            return
        }
        if (PowerTool.shizukuGranted()) {
            prefs.setWorkMode(WorkMode.SHIZUKU)
            return
        }
        try {
            Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
        } catch (t: Throwable) {
            toast(context, R.string.toast_shizuku_not_running)
        }
    }

    fun pickRoot() {
        scope.launch {
            val usable = withContext(Dispatchers.IO) { PowerTool.rootUsable() }
            if (usable) {
                prefs.setWorkMode(WorkMode.ROOT)
            } else {
                toast(context, R.string.toast_root_denied)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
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
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            SectionTitle(stringResource(R.string.settings_section_work_mode))
            ChipRow(
                options = listOf(
                    WorkMode.NONE to stringResource(R.string.settings_mode_none),
                    WorkMode.SHIZUKU to stringResource(R.string.settings_mode_shizuku),
                    WorkMode.ROOT to stringResource(R.string.settings_mode_root),
                ),
                selected = state.workMode,
                onSelect = { mode ->
                    when (mode) {
                        WorkMode.NONE -> prefs.setWorkMode(WorkMode.NONE)
                        WorkMode.SHIZUKU -> pickShizuku()
                        WorkMode.ROOT -> pickRoot()
                    }
                }
            )
            Text(
                text = stringResource(
                    when (state.workMode) {
                        WorkMode.NONE -> R.string.settings_mode_none_desc
                        WorkMode.SHIZUKU -> R.string.settings_mode_shizuku_desc
                        WorkMode.ROOT -> R.string.settings_mode_root_desc
                    }
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 8.dp)
            )

            Spacer(modifier = Modifier.height(20.dp))
            SectionTitle(stringResource(R.string.settings_section_theme))
            ChipRow(
                options = listOf(
                    ThemeMode.SYSTEM to stringResource(R.string.settings_theme_system),
                    ThemeMode.LIGHT to stringResource(R.string.settings_theme_light),
                    ThemeMode.DARK to stringResource(R.string.settings_theme_dark),
                ),
                selected = state.themeMode,
                onSelect = { prefs.setThemeMode(it) }
            )

            Spacer(modifier = Modifier.height(20.dp))
            SectionTitle(stringResource(R.string.settings_section_language))
            ChipRow(
                options = listOf(
                    LanguageMode.SYSTEM to stringResource(R.string.language_system),
                    LanguageMode.ZH_HANS to stringResource(R.string.language_zh_hans),
                    LanguageMode.ZH_HANT to stringResource(R.string.language_zh_hant),
                    LanguageMode.EN to stringResource(R.string.language_en),
                ),
                selected = state.language,
                onSelect = { mode ->
                    if (mode != state.language) {
                        prefs.setLanguage(mode)
                        (context as? android.app.Activity)?.recreate()
                    }
                }
            )

            Spacer(modifier = Modifier.height(24.dp))
            GithubCard()

            Spacer(modifier = Modifier.height(24.dp))
            SectionTitle(stringResource(R.string.diag_title))
            DiagnosticCard()
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

private fun toast(context: android.content.Context, resId: Int) {
    Toast.makeText(context, resId, Toast.LENGTH_SHORT).show()
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 8.dp)
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChipRow(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            FilterChip(
                selected = isSelected,
                onClick = { onSelect(value) },
                label = { Text(label) },
                leadingIcon = if (isSelected) {
                    {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(FilterChipDefaults.IconSize)
                        )
                    }
                } else {
                    null
                }
            )
        }
    }
}

@Composable
private fun DiagnosticCard() {
    val context = LocalContext.current
    val prefs = (context.applicationContext as App).prefs
    val attempts by prefs.attempts.collectAsState()
    val saverOn = remember(attempts) { PowerTool.isBatterySaverOn(context) }
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.diag_device),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = stringResource(if (saverOn) R.string.diag_on else R.string.diag_off),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            if (attempts.isEmpty()) {
                Text(
                    text = stringResource(R.string.diag_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                attempts.forEach { attempt ->
                    AttemptRow(attempt)
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun AttemptRow(attempt: Attempt) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = attemptTime(attempt.at),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = triggerLabel(attempt.trigger),
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(if (attempt.enable) R.string.diag_on else R.string.diag_off),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = when {
                    !attempt.ok -> stringResource(R.string.diag_result_failed)
                    attempt.reverted -> stringResource(R.string.diag_result_reverted)
                    attempt.skipped -> stringResource(R.string.diag_result_skipped)
                    else -> stringResource(R.string.diag_result_ok)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = when {
                    !attempt.ok -> MaterialTheme.colorScheme.error
                    attempt.reverted -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
        if (attempt.raw >= 0) {
            Text(
                text = "low_power = " + attempt.raw,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!attempt.error.isNullOrBlank()) {
            Text(
                text = attempt.error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private val attemptTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

private fun attemptTime(at: Long): String =
    Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(attemptTimeFormatter)

@Composable
private fun triggerLabel(trigger: Trigger): String = stringResource(
    when (trigger) {
        Trigger.BOOT -> R.string.diag_trigger_boot
        Trigger.POWER -> R.string.diag_trigger_power
        Trigger.SCREEN -> R.string.diag_trigger_screen
        Trigger.TIME -> R.string.diag_trigger_time
        Trigger.ALARM -> R.string.diag_trigger_alarm
        Trigger.WATCHDOG -> R.string.diag_trigger_watchdog
        Trigger.APP -> R.string.diag_trigger_app
    }
)

@Composable
private fun GithubCard() {
    val context = LocalContext.current
    val url = stringResource(R.string.github_url)
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    try {
                        context.startActivity(
                            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (t: Throwable) {
                        Toast.makeText(context, url, Toast.LENGTH_LONG).show()
                    }
                }
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_github),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_github_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
