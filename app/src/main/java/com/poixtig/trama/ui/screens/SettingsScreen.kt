package com.poixtig.trama.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.BuildConfig
import com.poixtig.trama.data.cache.TramaCacheManager
import com.poixtig.trama.di.TramaContainer
import com.poixtig.trama.diagnostics.LogLevel
import com.poixtig.trama.diagnostics.TramaDiagnostics
import com.poixtig.trama.domain.model.AspectMode
import com.poixtig.trama.domain.model.VideoQualityFormat
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import com.poixtig.trama.updater.UpdateCheckResult
import com.poixtig.trama.updater.UpdateInfo
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    container: TramaContainer,
    onOpenDiagnostics: () -> Unit,
    onUpdateAvailable: (UpdateInfo) -> Unit,
    firstFocusRequester: FocusRequester,
    leftExitFocusRequester: FocusRequester? = null
) {
    val scope = rememberCoroutineScope()
    val settings by container.libraryStore.settings.collectAsState()
    val logEntries by TramaDiagnostics.entries.collectAsState()
    val crashCount = remember(logEntries) { logEntries.count { it.level == LogLevel.CRASH } }

    var checkingUpdate by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var cacheBytes by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(Unit) {
        cacheBytes = container.cacheManager.totalCacheBytes()
    }

    val leftBridge = if (leftExitFocusRequester != null) {
        Modifier.focusProperties { left = leftExitFocusRequester }
    } else {
        Modifier
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 36.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(text = "设置与诊断", style = MaterialTheme.typography.headlineMedium)

        Spacer(modifier = Modifier.height(4.dp))

        SettingActionRow(
            title = "检查自动更新",
            modifier = Modifier.focusRequester(firstFocusRequester).then(leftBridge),
            value = if (checkingUpdate) "检测中..." else "当前 v${BuildConfig.VERSION_NAME}",
            onClick = {
                if (checkingUpdate) return@SettingActionRow
                checkingUpdate = true
                feedback = ""
                scope.launch {
                    when (val res = container.updateChecker.checkForUpdate()) {
                        is UpdateCheckResult.Available -> {
                            feedback = "发现新版本 v${res.info.versionName}"
                            onUpdateAvailable(res.info)
                        }
                        UpdateCheckResult.UpToDate -> feedback = "当前已是最新版本 v${BuildConfig.VERSION_NAME}"
                        is UpdateCheckResult.Failed -> feedback = res.reason
                    }
                    checkingUpdate = false
                }
            }
        )

        SettingActionRow(
            title = "运行日志与崩溃报告",
            modifier = leftBridge,
            value = if (crashCount > 0) "共 ${logEntries.size} 条 · 含 $crashCount 次崩溃" else "共 ${logEntries.size} 条记录",
            onClick = onOpenDiagnostics
        )

        SettingActionRow(
            title = "默认播放画质",
            modifier = leftBridge,
            value = VideoQualityFormat.fullLabel(settings.preferredQuality),
            onClick = {
                val presets = VideoQualityFormat.SETTING_PRESETS
                val idx = presets.indexOf(settings.preferredQuality)
                val next = presets[(idx + 1) % presets.size]
                container.libraryStore.updateSettings { it.copy(preferredQuality = next) }
            }
        )

        SettingActionRow(
            title = "默认播放倍速",
            modifier = leftBridge,
            value = "${settings.defaultPlaybackSpeed}x",
            onClick = {
                val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
                val idx = speeds.indexOfFirst { kotlin.math.abs(it - settings.defaultPlaybackSpeed) < 0.05f }
                val next = speeds[(idx + 1) % speeds.size]
                container.libraryStore.updateSettings { it.copy(defaultPlaybackSpeed = next) }
            }
        )

        SettingActionRow(
            title = "默认画面比例",
            modifier = leftBridge,
            value = settings.resolvedAspectMode.label,
            onClick = {
                val next = if (settings.resolvedAspectMode == AspectMode.FIT) AspectMode.FILL else AspectMode.FIT
                container.libraryStore.updateSettings { it.copy(aspectMode = next.key) }
            }
        )

        SettingActionRow(
            title = "自动连播下一集",
            modifier = leftBridge,
            value = if (settings.autoPlayNext) "已开启" else "已关闭",
            onClick = {
                container.libraryStore.updateSettings { it.copy(autoPlayNext = !it.autoPlayNext) }
            }
        )

        SettingActionRow(
            title = "返回键先隐藏进度条（沉浸观影）",
            modifier = leftBridge,
            value = if (settings.backHidesHudFirst) "已开启（先隐藏再确认退出）" else "已关闭（直接双击确认退出）",
            onClick = {
                container.libraryStore.updateSettings { it.copy(backHidesHudFirst = !it.backHidesHudFirst) }
            }
        )

        SettingActionRow(
            title = "降低透明度（无障碍高对比）",
            modifier = leftBridge,
            value = if (settings.reduceTransparency) "已开启（纯色模式）" else "关闭（液态玻璃）",
            onClick = {
                container.libraryStore.updateSettings { it.copy(reduceTransparency = !it.reduceTransparency) }
            }
        )

        SettingActionRow(
            title = "减弱动态效果（无障碍）",
            modifier = leftBridge,
            value = if (settings.reduceMotion) "已开启（关闭缩放动效）" else "关闭（标准弹性动效）",
            onClick = {
                container.libraryStore.updateSettings { it.copy(reduceMotion = !it.reduceMotion) }
            }
        )

        SettingActionRow(
            title = "竖屏短剧柔光氛围背景",
            modifier = leftBridge,
            value = if (settings.ambientBackdrop) "已开启" else "已关闭",
            onClick = {
                container.libraryStore.updateSettings { it.copy(ambientBackdrop = !it.ambientBackdrop) }
            }
        )

        SettingActionRow(
            title = "老电视边缘防裁切（Overscan 安全区）",
            modifier = leftBridge,
            value = if (settings.overscanPadding) "已开启（预留 5% 安全边距）" else "关闭（标准边距）",
            onClick = {
                container.libraryStore.updateSettings { it.copy(overscanPadding = !it.overscanPadding) }
            }
        )

        SettingActionRow(
            title = "重载内置红果上游配置",
            modifier = leftBridge,
            value = "upstream.json",
            onClick = {
                scope.launch {
                    val cfg = container.readBundledUpstreamConfig()
                    if (cfg != null) {
                        runCatching { container.dramaRepository.applyUpstreamConfig(cfg) }
                            .onSuccess { feedback = "已重新应用红果上游协议配置" }
                            .onFailure { feedback = it.message ?: "配置应用失败" }
                    }
                }
            }
        )

        SettingActionRow(
            title = "缓存上限（超限自动清理冗余）",
            modifier = leftBridge,
            value = if (settings.cacheLimitMb == TramaCacheManager.DEFAULT_LIMIT_MB) {
                "${settings.cacheLimitMb} MB（推荐）"
            } else {
                "${settings.cacheLimitMb} MB"
            },
            onClick = {
                val presets = TramaCacheManager.PRESET_LIMITS_MB
                val idx = presets.indexOf(settings.cacheLimitMb)
                val nextMb = presets[(idx + 1) % presets.size]
                container.libraryStore.updateSettings { it.copy(cacheLimitMb = nextMb) }
                scope.launch {
                    val report = container.cacheManager.enforceBudget(nextMb, cleanStaleApks = true)
                    cacheBytes = report.afterBytes
                    feedback = if (report.deletedFiles > 0) {
                        "缓存上限已设为 ${nextMb} MB，已自动清理 ${report.deletedFiles} 项冗余"
                    } else {
                        "缓存上限已设为 ${nextMb} MB（超出将自动清理最旧缓存）"
                    }
                }
            }
        )

        SettingActionRow(
            title = "清理应用缓存",
            modifier = leftBridge,
            value = cacheBytes?.let { "${TramaCacheManager.formatBytes(it)} / ${settings.cacheLimitMb} MB" } ?: "计算中...",
            onClick = {
                scope.launch {
                    container.dramaRepository.clearCaches()
                    val report = container.cacheManager.clearAll()
                    cacheBytes = report.afterBytes
                    feedback = "已释放 ${TramaCacheManager.formatBytes((report.beforeBytes - report.afterBytes).coerceAtLeast(0L))} 缓存空间"
                }
            }
        )

        SettingActionRow(
            title = "清空观看历史",
            modifier = leftBridge,
            value = "不可恢复",
            onClick = {
                container.libraryStore.clearHistory()
                feedback = "观看历史已清空"
            }
        )

        if (feedback.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = feedback, color = TramaPalette.PureWhite, fontSize = 14.sp)
        }

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "Trama v${BuildConfig.VERSION_NAME} (armeabi-v7a) · 原生 Kotlin + Media3 + 红果 Go 协议内核",
            style = MaterialTheme.typography.labelMedium,
            color = TramaPalette.TextMuted
        )
    }
}

@Composable
private fun SettingActionRow(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .tramaFocusableGlass(
                shape = RoundedCornerShape(16.dp),
                focusScale = 1.02f,
                onFocusChange = { focused = it },
                onClick = onClick
            )
            .padding(horizontal = 22.dp, vertical = 15.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
            color = if (focused) TramaPalette.PureBlack else TramaPalette.PureWhite
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = if (focused) TramaPalette.PureBlack else TramaPalette.TextSecondary
        )
    }
}
