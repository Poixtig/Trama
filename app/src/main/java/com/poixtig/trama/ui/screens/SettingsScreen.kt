package com.poixtig.trama.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.BuildConfig
import com.poixtig.trama.di.TramaContainer
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(container: TramaContainer) {
    val scope = rememberCoroutineScope()
    val settings by container.libraryStore.settings.collectAsState()
    var feedback by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 36.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(text = "设置与内核", style = MaterialTheme.typography.headlineMedium)

        Spacer(modifier = Modifier.height(6.dp))

        SettingActionRow(
            title = "默认播放倍速",
            value = "${settings.defaultPlaybackSpeed}x",
            onClick = {
                val speeds = listOf(1.0f, 1.25f, 1.5f, 2.0f)
                val idx = speeds.indexOfFirst { kotlin.math.abs(it - settings.defaultPlaybackSpeed) < 0.05f }
                val next = speeds[(idx + 1) % speeds.size]
                container.libraryStore.updateSettings { it.copy(defaultPlaybackSpeed = next) }
            }
        )

        SettingActionRow(
            title = "自动连播下一集",
            value = if (settings.autoPlayNext) "已开启" else "已关闭",
            onClick = {
                container.libraryStore.updateSettings { it.copy(autoPlayNext = !it.autoPlayNext) }
            }
        )

        SettingActionRow(
            title = "竖屏短剧柔光氛围背景",
            value = if (settings.ambientBackdrop) "已开启" else "已关闭",
            onClick = {
                container.libraryStore.updateSettings { it.copy(ambientBackdrop = !it.ambientBackdrop) }
            }
        )

        SettingActionRow(
            title = "重载内置红果上游配置",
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
            title = "清理剧集详情缓存",
            value = "释放空间",
            onClick = {
                scope.launch {
                    container.dramaRepository.clearCaches()
                    feedback = "详情缓存已清理"
                }
            }
        )

        SettingActionRow(
            title = "清空观看历史",
            value = "不可恢复",
            onClick = {
                container.libraryStore.clearHistory()
                feedback = "观看历史已清空"
            }
        )

        if (feedback.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = feedback, color = TramaPalette.PureWhite, fontSize = 14.sp)
        }

        Spacer(modifier = Modifier.weight(1f))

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
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tramaFocusableGlass(
                shape = RoundedCornerShape(14.dp),
                onFocusChange = { focused = it },
                onClick = onClick
            )
            .padding(horizontal = 22.dp, vertical = 16.dp),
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
