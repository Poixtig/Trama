package com.poixtig.trama.ui.components

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaContentSurface
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import com.poixtig.trama.ui.theme.tramaLiquidGlassPanel
import kotlinx.coroutines.delay

private val NINE_KEY_ITEMS = listOf(
    "1" to "1",
    "2" to "ABC",
    "3" to "DEF",
    "4" to "GHI",
    "5" to "JKL",
    "6" to "MNO",
    "7" to "PQRS",
    "8" to "TUV",
    "9" to "WXYZ"
)

private val FULL_KEY_ROWS = listOf(
    listOf("A", "B", "C", "D", "E", "F"),
    listOf("G", "H", "I", "J", "K", "L"),
    listOf("M", "N", "O", "P", "Q", "R"),
    listOf("S", "T", "U", "V", "W", "X"),
    listOf("Y", "Z", "1", "2", "3", "4"),
    listOf("5", "6", "7", "8", "9", "0")
)

/**
 * Monochrome Cinema Obsidian TV Keyboard panel inspired by OndaTvKeyboard:
 * - Instant 9-key Cross-Wheel / Full 36-key toggle
 * - Offline Pinyin candidate bar (returns focus to keyboard after committing)
 * - System IME fallback button + deterministic left-exit bridge to SidebarNav
 */
@Composable
fun TramaTvKeyboardPanel(
    query: String,
    pinyinCandidates: List<String>,
    firstFocusRequester: FocusRequester,
    leftExitFocusRequester: FocusRequester?,
    onQueryChange: (String) -> Unit,
    onCommitCandidate: (String) -> Unit,
    onExecuteSearch: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var useNineKey by remember { mutableStateOf(true) }
    var imeMode by remember { mutableStateOf(false) }
    var crossWheel by remember { mutableStateOf<Pair<String, String>?>(null) }
    var lastWheelDigit by remember { mutableStateOf("") }

    val crossWheelFocus = remember { FocusRequester() }
    val imeFocusRequester = remember { FocusRequester() }
    val nineKeyFocusMap = remember { mutableMapOf<String, FocusRequester>() }

    LaunchedEffect(crossWheel) {
        if (crossWheel != null) {
            delay(40L)
            runCatching { crossWheelFocus.requestFocus() }
        } else if (lastWheelDigit.isNotEmpty()) {
            val digit = lastWheelDigit
            lastWheelDigit = ""
            delay(30L)
            runCatching { nineKeyFocusMap[digit]?.requestFocus() ?: firstFocusRequester.requestFocus() }
        }
    }

    LaunchedEffect(imeMode) {
        if (imeMode) {
            delay(50L)
            runCatching { imeFocusRequester.requestFocus() }
        }
    }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .tramaContentSurface(shape = RoundedCornerShape(22.dp))
            .padding(16.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header + 9-key/Full toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "搜索短剧",
                    color = TramaPalette.PureWhite,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallKeyPill(
                        label = if (useNineKey) "全键盘" else "九宫格",
                        onClick = {
                            useNineKey = !useNineKey
                            imeMode = false
                            crossWheel = null
                        }
                    )
                    SmallKeyPill(
                        label = if (imeMode) "内置键盘" else "系统输入",
                        selected = imeMode,
                        onClick = {
                            imeMode = !imeMode
                            crossWheel = null
                        }
                    )
                }
            }

            // Query display box or system IME input field
            if (imeMode) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF1D1D25))
                        .border(1.5.dp, TramaPalette.PureWhite, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) {
                        Text("使用系统输入法输入剧名...", color = TramaPalette.TextMuted, fontSize = 14.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { onQueryChange(it.take(32)) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.titleMedium.copy(color = TramaPalette.PureWhite, fontSize = 15.sp),
                        cursorBrush = SolidColor(TramaPalette.PureWhite),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            imeMode = false
                            onExecuteSearch(query)
                        }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(imeFocusRequester)
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF1A1A22))
                        .border(1.dp, TramaPalette.HairlineBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = query.ifEmpty { "输入拼音首字母或关键词..." },
                        color = if (query.isEmpty()) TramaPalette.TextMuted else TramaPalette.PureWhite,
                        fontSize = 15.sp,
                        fontWeight = if (query.isEmpty()) FontWeight.Normal else FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Offline Pinyin candidate bar
            AnimatedVisibility(visible = pinyinCandidates.isNotEmpty() && !imeMode) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(pinyinCandidates.take(8)) { word ->
                        SmallKeyPill(
                            label = word,
                            onClick = {
                                onCommitCandidate(word)
                                runCatching { firstFocusRequester.requestFocus() }
                            }
                        )
                    }
                }
            }

            // Action bar: Search / Backspace / Clear
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                KeyActionButton(
                    label = "搜索",
                    selected = true,
                    modifier = Modifier
                        .weight(1.3f)
                        .focusRequester(firstFocusRequester)
                        .then(
                            if (leftExitFocusRequester != null) {
                                Modifier.focusProperties { left = leftExitFocusRequester }
                            } else {
                                Modifier
                            }
                        ),
                    onClick = { onExecuteSearch(query) }
                )
                KeyActionButton(
                    label = "退格",
                    modifier = Modifier.weight(1f),
                    onClick = { if (query.isNotEmpty()) onQueryChange(query.dropLast(1)) }
                )
                KeyActionButton(
                    label = "清空",
                    modifier = Modifier.weight(0.9f),
                    onClick = { onQueryChange("") }
                )
            }

            // Keyboard Body
            if (!imeMode) {
                if (useNineKey) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (row in 0 until 3) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                for (col in 0 until 3) {
                                    val (digit, letters) = NINE_KEY_ITEMS[row * 3 + col]
                                    val req = nineKeyFocusMap.getOrPut(digit) { FocusRequester() }
                                    NineKeyCap(
                                        digit = digit,
                                        letters = if (digit == "1") "数字1" else letters,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .focusRequester(req)
                                            .then(
                                                if (col == 0 && leftExitFocusRequester != null) {
                                                    Modifier.focusProperties { left = leftExitFocusRequester }
                                                } else {
                                                    Modifier
                                                }
                                            ),
                                        onClick = {
                                            if (digit == "1") {
                                                onQueryChange((query + "1").take(32))
                                            } else {
                                                lastWheelDigit = digit
                                                crossWheel = digit to letters
                                            }
                                        }
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(42.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            KeyActionButton(
                                label = "0",
                                modifier = Modifier
                                    .weight(1f)
                                    .then(
                                        if (leftExitFocusRequester != null) {
                                            Modifier.focusProperties { left = leftExitFocusRequester }
                                        } else {
                                            Modifier
                                        }
                                    ),
                                onClick = { onQueryChange((query + "0").take(32)) }
                            )
                            KeyActionButton(
                                label = "空格",
                                modifier = Modifier.weight(2f),
                                onClick = { onQueryChange((query + " ").take(32)) }
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FULL_KEY_ROWS.forEach { rowKeys ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                rowKeys.forEachIndexed { colIdx, ch ->
                                    FullKeyCap(
                                        label = ch,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .then(
                                                if (colIdx == 0 && leftExitFocusRequester != null) {
                                                    Modifier.focusProperties { left = leftExitFocusRequester }
                                                } else {
                                                    Modifier
                                                }
                                            ),
                                        onClick = { onQueryChange((query + ch.lowercase()).take(32)) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Cross-Wheel character picker overlay for 9-key D-Pad ergonomics
        val activeWheel = crossWheel
        if (activeWheel != null) {
            val (digit, letters) = activeWheel
            val chars = letters.map { it.toString() }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color(0xCC09090B), RoundedCornerShape(18.dp))
                    .focusGroup()
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_BACK) {
                            crossWheel = null
                            true
                        } else {
                            false
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .tramaLiquidGlassPanel(shape = RoundedCornerShape(20.dp), elevated = true)
                        .padding(18.dp)
                ) {
                    Text(
                        text = "选择字母或数字（返回取消）",
                        color = TramaPalette.TextSecondary,
                        fontSize = 12.sp
                    )
                    // Top letter
                    if (chars.isNotEmpty()) {
                        WheelKeyCap(
                            label = chars[0],
                            modifier = Modifier.focusRequester(crossWheelFocus),
                            onClick = {
                                onQueryChange((query + chars[0].lowercase()).take(32))
                                crossWheel = null
                            }
                        )
                    }
                    // Middle row: Left - Center(digit) - Right
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (chars.size > 1) {
                            WheelKeyCap(
                                label = chars[1],
                                onClick = {
                                    onQueryChange((query + chars[1].lowercase()).take(32))
                                    crossWheel = null
                                }
                            )
                        }
                        WheelKeyCap(
                            label = digit,
                            onClick = {
                                onQueryChange((query + digit).take(32))
                                crossWheel = null
                            }
                        )
                        if (chars.size > 2) {
                            WheelKeyCap(
                                label = chars[2],
                                onClick = {
                                    onQueryChange((query + chars[2].lowercase()).take(32))
                                    crossWheel = null
                                }
                            )
                        }
                    }
                    // Bottom letter (4th letter on 7/9)
                    if (chars.size > 3) {
                        WheelKeyCap(
                            label = chars[3],
                            onClick = {
                                onQueryChange((query + chars[3].lowercase()).take(32))
                                crossWheel = null
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallKeyPill(
    label: String,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .tramaFocusableGlass(
                shape = RoundedCornerShape(9.dp),
                selected = selected,
                focusScale = 1.04f,
                onFocusChange = { focused = it },
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (focused) TramaPalette.PureBlack else TramaPalette.PureWhite
        )
    }
}

@Composable
private fun KeyActionButton(
    label: String,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .height(38.dp)
            .tramaFocusableGlass(
                shape = RoundedCornerShape(11.dp),
                selected = selected,
                focusScale = 1.03f,
                onFocusChange = { focused = it },
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (focused) TramaPalette.PureBlack else TramaPalette.PureWhite
        )
    }
}

@Composable
private fun NineKeyCap(
    digit: String,
    letters: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .tramaFocusableGlass(
                shape = RoundedCornerShape(12.dp),
                focusScale = 1.04f,
                onFocusChange = { focused = it },
                onClick = onClick
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = digit,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = if (focused) TramaPalette.PureBlack else TramaPalette.PureWhite
        )
        Text(
            text = letters,
            fontSize = 11.sp,
            color = if (focused) Color(0xFF2B2B30) else TramaPalette.TextSecondary
        )
    }
}

@Composable
private fun FullKeyCap(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .tramaFocusableGlass(
                shape = RoundedCornerShape(9.dp),
                focusScale = 1.05f,
                onFocusChange = { focused = it },
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (focused) TramaPalette.PureBlack else TramaPalette.PureWhite
        )
    }
}

@Composable
private fun WheelKeyCap(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .size(48.dp)
            .tramaFocusableGlass(
                shape = RoundedCornerShape(12.dp),
                focusScale = 1.06f,
                onFocusChange = { focused = it },
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = if (focused) TramaPalette.PureBlack else TramaPalette.PureWhite
        )
    }
}
