package com.poixtig.trama.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import com.poixtig.trama.ui.theme.tramaLiquidGlassPanel
import com.poixtig.trama.updater.UpdateChecker
import com.poixtig.trama.updater.UpdateInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun UpdateDialog(
    info: UpdateInfo,
    updateChecker: UpdateChecker,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }

    val updateBtnFocusRequester = remember { FocusRequester() }
    val laterBtnFocusRequester = remember { FocusRequester() }

    Dialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !downloading,
            dismissOnClickOutside = false
        )
    ) {
        LaunchedEffect(info.versionName) {
            delay(80L)
            runCatching { updateBtnFocusRequester.requestFocus() }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xB8050507)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .width(560.dp)
                    .tramaLiquidGlassPanel(
                        shape = RoundedCornerShape(24.dp),
                        elevated = true
                    )
                    .padding(30.dp)
            ) {
                Text(
                    text = "发现新版本 v${info.versionName}",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TramaPalette.PureWhite
                )

                Spacer(modifier = Modifier.height(12.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = info.releaseNotes.ifBlank { "包含体验与稳定性优化，建议立即更新。" },
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                        color = TramaPalette.TextSecondary
                    )
                }

                if (downloading) {
                    Spacer(modifier = Modifier.height(18.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        color = TramaPalette.PureWhite,
                        trackColor = Color(0x33FFFFFF),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "正在下载安装包 ${(progress * 100).toInt()}% ...",
                        style = MaterialTheme.typography.labelMedium,
                        color = TramaPalette.TextPrimary
                    )
                }

                errorMsg?.let { err ->
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TramaPalette.Danger
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    var updateFocused by remember { mutableStateOf(false) }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .focusRequester(updateBtnFocusRequester)
                            .focusProperties { right = laterBtnFocusRequester }
                            .tramaFocusableGlass(
                                selected = true,
                                onFocusChange = { updateFocused = it },
                                onClick = {
                                    if (downloading) return@tramaFocusableGlass
                                    downloading = true
                                    errorMsg = null
                                    progress = 0f
                                    downloadJob?.cancel()
                                    downloadJob = scope.launch {
                                        val result = updateChecker.downloadAndInstall(info) { p ->
                                            progress = p
                                        }
                                        downloading = false
                                        result.onFailure { e ->
                                            if (e !is kotlinx.coroutines.CancellationException) {
                                                errorMsg = e.message ?: "下载失败，请稍后重试"
                                            }
                                        }
                                    }
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (downloading) "下载中..." else "立即下载并安装",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (updateFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                        )
                    }

                    var laterFocused by remember { mutableStateOf(false) }
                    Box(
                        modifier = Modifier
                            .height(48.dp)
                            .focusRequester(laterBtnFocusRequester)
                            .focusProperties { left = updateBtnFocusRequester }
                            .tramaFocusableGlass(
                                onFocusChange = { laterFocused = it },
                                onClick = {
                                    if (downloading) {
                                        downloadJob?.cancel()
                                        downloadJob = null
                                        downloading = false
                                        progress = 0f
                                        errorMsg = "已取消下载"
                                    } else {
                                        onDismiss()
                                    }
                                }
                            )
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (downloading) "取消下载" else "稍后再说",
                            fontSize = 15.sp,
                            color = if (laterFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                        )
                    }
                }
            }
        }
    }
}
