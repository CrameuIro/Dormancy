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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.crameuiro.dormancy.App
import com.crameuiro.dormancy.R
import com.crameuiro.dormancy.data.DiagLog
import com.crameuiro.dormancy.data.LanguageMode
import com.crameuiro.dormancy.data.ThemeMode
import com.crameuiro.dormancy.data.WorkMode
import com.crameuiro.dormancy.power.PowerTool
import com.crameuiro.dormancy.service.DormancyService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

private const val SHIZUKU_REQUEST_CODE = 1001

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = (context.applicationContext as App).prefs
    val state by prefs.state.collectAsState()
    val scope = rememberCoroutineScope()

    fun setMode(mode: WorkMode) {
        prefs.setWorkMode(mode)
        // 工作方式一变，常驻服务该不该跑也跟着变：NONE 时停掉，其他时候起来。
        DormancyService.ensure(context)
    }

    // Shizuku 授权回调：只有真正授权成功才把工作方式切换过去。
    DisposableEffect(Unit) {
        val listener = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                if (requestCode != SHIZUKU_REQUEST_CODE) return
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    setMode(WorkMode.SHIZUKU)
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
            setMode(WorkMode.SHIZUKU)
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
                setMode(WorkMode.ROOT)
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
                        WorkMode.NONE -> setMode(WorkMode.NONE)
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

            Spacer(modifier = Modifier.height(8.dp))
            VersionFooter()
        }
    }
}

/**
 * 版本号。连点 5 次打开本地运行日志——日志是排查“闹钟到底响没响”的唯一手段，
 * 普通用户用不到，所以藏在这里，不占一个设置项。
 */
@Composable
private fun VersionFooter() {
    val context = LocalContext.current
    val version = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
        }.getOrDefault("")
    }
    var taps by remember { mutableIntStateOf(0) }
    var showLog by remember { mutableStateOf(false) }

    Text(
        text = stringResource(R.string.settings_version, version),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                taps += 1
                if (taps >= 5) {
                    taps = 0
                    showLog = true
                }
            }
            .padding(vertical = 24.dp)
    )

    if (showLog) {
        LogDialog(onDismiss = { showLog = false })
    }
}

@Composable
private fun LogDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val log = remember { DiagLog.read(context) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.diag_log_title)) },
        text = {
            if (log.isBlank()) {
                Text(
                    text = stringResource(R.string.diag_log_empty),
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = log,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(
                        android.content.ClipData.newPlainText("Dormancy log", log.ifBlank { "-" })
                    )
                    toast(context, R.string.diag_log_copied)
                }
            ) {
                Text(stringResource(R.string.diag_log_copy))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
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
