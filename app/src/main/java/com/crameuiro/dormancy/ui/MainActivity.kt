package com.crameuiro.dormancy.ui

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.crameuiro.dormancy.App
import com.crameuiro.dormancy.data.LocaleHelper
import com.crameuiro.dormancy.ui.theme.DormancyTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = (application as App).prefs
        setContent {
            val state by prefs.state.collectAsState()
            DormancyTheme(themeMode = state.themeMode) {
                var showSettings by rememberSaveable { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                // 返回手势进度 0f..1f：预测性返回时用它实时位移设置页。
                val backProgress = remember { Animatable(0f) }

                // 预测性返回：手势拖动时设置页跟着手指走；松手取消则回弹，完成则真正返回。
                PredictiveBackHandler(enabled = showSettings) { progress ->
                    try {
                        // activity 1.9 起回调参数是 Flow<BackEventCompat>，进度在 event.progress 里。
                        progress.collect { backProgress.snapTo(it.progress) }
                        showSettings = false
                    } finally {
                        if (showSettings) {
                            scope.launch { backProgress.animateTo(0f, tween(220)) }
                        }
                    }
                }

                // 退场动画结束后把位移归零，避免下次进入设置页时残留偏移。
                LaunchedEffect(showSettings) {
                    if (!showSettings) {
                        delay(340)
                        backProgress.snapTo(0f)
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    MainScreen(onOpenSettings = { showSettings = true })
                    AnimatedVisibility(
                        visible = showSettings,
                        enter = slideInHorizontally(tween(300)) { it } + fadeIn(tween(200)),
                        exit = fadeOut(tween(180)),
                    ) {
                        Surface(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { translationX = backProgress.value * size.width },
                            color = MaterialTheme.colorScheme.background,
                        ) {
                            SettingsScreen(onBack = { showSettings = false })
                        }
                    }
                }
            }
        }
    }
}
