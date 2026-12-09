package com.poixtig.trama.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.diagnostics.DiagnosticEntry
import com.poixtig.trama.diagnostics.LogLevel
import com.poixtig.trama.diagnostics.TramaDiagnostics
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import com.poixtig.trama.ui.theme.tramaLiquidGlassPanel

@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val allEntries by TramaDiagnostics.entries.collectAsState()
    var filterMode by remember { mutableIntStateOf(0) } // 0 = 全部, 1 = 错误与崩溃, 2 = 仅崩溃

    val filtered = remember(allEntries, filterMode) {
        when (filterMode) {
            1 -> allEntries.filter { it.level == LogLevel.ERROR || it.level == LogLevel.CRASH || it.level == LogLevel.WARN }
            2 -> allEntries.filter { it.level == LogLevel.CRASH }
            else -> allEntries
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TramaPalette.ObsidianBg)
            .padding(horizontal = 32.dp, vertical = 26.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "运行日志与崩溃报告",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TramaPalette.PureWhite
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "日志文件：${TramaDiagnostics.logFilePath()} · 共 ${allEntries.size} 条记录",
                    style = MaterialTheme.typography.labelMedium,
                    color = TramaPalette.TextMuted
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                var clearFocused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .tramaFocusableGlass(
                            shape = RoundedCornerShape(12.dp),
                            onFocusChange = { clearFocused = it },
                            onClick = { TramaDiagnostics.clear() }
                        )
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = "清空日志",
                        fontSize = 14.sp,
                        color = if (clearFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                    )
                }

                var backFocused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .tramaFocusableGlass(
                            shape = RoundedCornerShape(12.dp),
                            onFocusChange = { backFocused = it },
                            onClick = onBack
                        )
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = "返回",
                        fontSize = 14.sp,
                        color = if (backFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val crashCount = allEntries.count { it.level == LogLevel.CRASH }
            val warnErrCount = allEntries.count { it.level != LogLevel.INFO }
            listOf(
                "全部 (${allEntries.size})",
                "告警 / 错误 ($warnErrCount)",
                "崩溃报告 ($crashCount)"
            ).forEachIndexed { idx, label ->
                var focused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .tramaFocusableGlass(
                            shape = RoundedCornerShape(18.dp),
                            selected = filterMode == idx,
                            onFocusChange = { focused = it },
                            onClick = { filterMode = idx }
                        )
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = label,
                        fontSize = 14.sp,
                        fontWeight = if (filterMode == idx || focused) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (focused) TramaPalette.PureBlack else TramaPalette.PureWhite
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(text = "当前筛选条件下暂无记录", color = TramaPalette.TextSecondary)
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 28.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(filtered) { entry ->
                    DiagnosticRow(entry)
                }
            }
        }
    }
}

@Composable
private fun DiagnosticRow(entry: DiagnosticEntry) {
    val badgeColor = when (entry.level) {
        LogLevel.CRASH -> Color(0xFFEF4444)
        LogLevel.ERROR -> Color(0xFFF97316)
        LogLevel.WARN -> Color(0xFFEAB308)
        LogLevel.INFO -> TramaPalette.TextSecondary
    }
    var expanded by remember { mutableStateOf(entry.level == LogLevel.CRASH) }
    var focused by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .tramaLiquidGlassPanel(shape = RoundedCornerShape(14.dp))
            .tramaFocusableGlass(
                shape = RoundedCornerShape(14.dp),
                focusScale = 1.01f,
                focusedBg = Color(0xFF23232C),
                unfocusedBg = Color.Transparent,
                onFocusChange = { focused = it },
                onClick = { if (entry.detail.isNotBlank()) expanded = !expanded }
            )
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = entry.level.badge,
                color = badgeColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "[${entry.tag}]",
                color = TramaPalette.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = entry.timestamp,
                color = TramaPalette.TextMuted,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.weight(1f))
            if (entry.detail.isNotBlank()) {
                Text(
                    text = if (expanded) "收起堆栈" else "展开堆栈",
                    color = if (focused) TramaPalette.PureWhite else TramaPalette.TextMuted,
                    fontSize = 12.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = entry.message,
            color = TramaPalette.PureWhite,
            fontSize = 14.sp
        )

        if (expanded && entry.detail.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = entry.detail,
                color = TramaPalette.TextSecondary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 16.sp
            )
        }
    }
}
