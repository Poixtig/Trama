package com.poixtig.trama.ui.components

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.poixtig.trama.ui.theme.TramaPalette
import kotlinx.coroutines.delay

/**
 * Unified Trama Cinema Obsidian Exit Confirmation Dialog (replaces raw Android Toast).
 */
@Composable
fun TramaExitConfirmDialog(
    onDismiss: () -> Unit,
    onConfirmExit: () -> Unit
) {
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(40); runCatching { cancelFocus.requestFocus() } }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(
            Modifier.fillMaxSize().background(Color(0xB805060A))
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BACK) {
                        onDismiss(); true
                    } else false
                },
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier.width(400.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(TramaPalette.SolidPanel, RoundedCornerShape(24.dp))
                    .border(1.dp, TramaPalette.HairlineBorder, RoundedCornerShape(24.dp))
                    .padding(26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("确认退出 Trama？", color = TramaPalette.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text("按「取消」继续观看短剧，或确认退出应用", color = TramaPalette.TextSecondary, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TramaExitBtn("取消", primary = false, modifier = Modifier.weight(1f).focusRequester(cancelFocus), onClick = onDismiss)
                    TramaExitBtn("确认退出", primary = true, modifier = Modifier.weight(1f), onClick = onConfirmExit)
                }
            }
        }
    }
}

@Composable
private fun TramaExitBtn(
    label: String,
    primary: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val bg = when {
        focused -> TramaPalette.PureWhite
        primary -> TramaPalette.GlassFocused
        else -> TramaPalette.SurfaceCard
    }
    val fg = if (focused) TramaPalette.PureBlack else TramaPalette.TextPrimary
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bg, RoundedCornerShape(12.dp))
            .border(1.dp, if (focused) TramaPalette.FocusBorder else TramaPalette.HairlineBorder, RoundedCornerShape(12.dp))
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && (ev.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || ev.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ENTER)) {
                    onClick(); true
                } else false
            }
            .padding(vertical = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = fg, fontSize = 14.sp, fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium)
    }
}
