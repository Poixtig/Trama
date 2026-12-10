package com.poixtig.trama.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.poixtig.trama.diagnostics.DiagnosticEntry
import com.poixtig.trama.diagnostics.LogLevel
import com.poixtig.trama.diagnostics.TramaDiagnostics
import com.poixtig.trama.diagnostics.TramaLanLogServer
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import com.poixtig.trama.ui.theme.tramaLiquidGlassPanel
import kotlinx.coroutines.delay

@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val allEntries by TramaDiagnostics.entries.collectAsState()
    var filterMode by remember { mutableIntStateOf(0) } // 0 = 全部, 1 = 告警/错误, 2 = 崩溃报告
    var showQrExport by remember { mutableStateOf(false) }

    val exportFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        delay(80L)
        runCatching { exportFocusRequester.requestFocus() }
    }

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
            .padding(horizontal = 28.dp, vertical = 24.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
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

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                var exportFocused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .focusRequester(exportFocusRequester)
                        .tramaFocusableGlass(
                            shape = RoundedCornerShape(12.dp),
                            selected = true,
                            onFocusChange = { exportFocused = it },
                            onClick = { showQrExport = true }
                        )
                        .padding(horizontal = 18.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = "扫码导出完整日志",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (exportFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                    )
                }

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
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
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

        Spacer(modifier = Modifier.height(12.dp))

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(text = "当前筛选条件下暂无记录", color = TramaPalette.TextSecondary)
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp, start = 4.dp, end = 4.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(filtered) { entry ->
                    DiagnosticRow(entry)
                }
            }
        }
    }

    if (showQrExport) {
        LanQrExportDialog(
            totalCount = allEntries.size,
            crashCount = allEntries.count { it.level == LogLevel.CRASH },
            onDismiss = {
                showQrExport = false
                runCatching { exportFocusRequester.requestFocus() }
            }
        )
    }
}

@Composable
private fun LanQrExportDialog(
    totalCount: Int,
    crashCount: Int,
    onDismiss: () -> Unit
) {
    val server = remember { TramaLanLogServer() }
    var lanUrl by remember { mutableStateOf<String?>(null) }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val closeFocusRequester = remember { FocusRequester() }

    DisposableEffect(Unit) {
        val url = server.start()
        if (url != null) {
            lanUrl = url
            qrBitmap = TramaLanLogServer.generateQrBitmap(url, sizePx = 320)
        } else {
            errorMsg = "无法启动局域网导出服务，请确认电视已连接 Wi-Fi 或有线网络"
        }
        onDispose {
            server.stop()
            qrBitmap?.recycle()
            qrBitmap = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        LaunchedEffect(Unit) {
            delay(80L)
            runCatching { closeFocusRequester.requestFocus() }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xC2050507)),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .width(640.dp)
                    .tramaLiquidGlassPanel(
                        shape = RoundedCornerShape(24.dp),
                        elevated = true
                    )
                    .padding(28.dp),
                horizontalArrangement = Arrangement.spacedBy(26.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left: Crisp white-padded QR code box
                Box(
                    modifier = Modifier
                        .size(210.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .padding(10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = qrBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "局域网扫码导出日志二维码",
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            text = "二维码不可用",
                            color = Color.Black,
                            fontSize = 13.sp
                        )
                    }
                }

                // Right: Instructions + LAN URL + Close button
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "手机扫码导出诊断包",
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        color = TramaPalette.PureWhite
                    )

                    Text(
                        text = "已打包运行日志与崩溃报告（共 $totalCount 条 · 含 $crashCount 次崩溃），包含设备型号、堆内存与完整调用栈。",
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 19.sp),
                        color = TramaPalette.TextSecondary
                    )

                    if (errorMsg != null) {
                        Text(
                            text = errorMsg.orEmpty(),
                            color = TramaPalette.Danger,
                            fontSize = 13.sp
                        )
                    } else if (lanUrl != null) {
                        Text(
                            text = "1. 确保手机与电视连接同一局域网 Wi-Fi\n2. 手机扫码打开页面，点击「下载完整诊断包 (.txt)」",
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = TramaPalette.TextPrimary
                        )
                        Text(
                            text = lanUrl.orEmpty(),
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFF93C5FD)
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    var closeFocused by remember { mutableStateOf(false) }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .focusRequester(closeFocusRequester)
                            .tramaFocusableGlass(
                                selected = true,
                                onFocusChange = { closeFocused = it },
                                onClick = onDismiss
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "关闭导出服务",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (closeFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                        )
                    }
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
            .tramaFocusableGlass(
                shape = RoundedCornerShape(14.dp),
                focusScale = 1.01f,
                focusedBg = Color(0xFF23232C),
                unfocusedBg = TramaPalette.SurfaceCard,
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
            if (entry.threadName.isNotBlank()) {
                Text(
                    text = "(${entry.threadName})",
                    color = TramaPalette.TextMuted,
                    fontSize = 12.sp
                )
            }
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
