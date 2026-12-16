package com.poixtig.trama.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import com.poixtig.trama.ui.theme.tramaLiquidGlassPanel

enum class NavTab(val label: String, val icon: ImageVector) {
    HOME("推荐", Icons.Rounded.Home),
    RANKING("榜单", Icons.Rounded.Star),
    CATEGORY("片库", Icons.Rounded.Explore),
    SEARCH("搜索", Icons.Rounded.Search),
    LIBRARY("追剧", Icons.Rounded.Bookmark),
    SETTINGS("设置", Icons.Rounded.Settings)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SidebarNav(
    activeTab: NavTab,
    onSelectTab: (NavTab) -> Unit,
    sidebarFocusRequester: FocusRequester,
    contentFocusRequester: FocusRequester,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .padding(start = 16.dp, top = 16.dp, bottom = 16.dp)
            .width(156.dp)
            .fillMaxHeight()
            .tramaLiquidGlassPanel(shape = RoundedCornerShape(22.dp))
            .padding(vertical = 22.dp, horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .background(
                        Brush.linearGradient(listOf(TramaPalette.AccentLight, TramaPalette.Accent)),
                        CircleShape
                    )
            )
            Text(
                text = "Trama",
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                ),
                color = TramaPalette.PureWhite
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        NavTab.entries.forEachIndexed { idx, tab ->
            val isSelected = tab == activeTab
            SidebarItem(
                tab = tab,
                selected = isSelected,
                modifier = Modifier
                    .then(if (isSelected) Modifier.focusRequester(sidebarFocusRequester) else Modifier)
                    .focusProperties {
                        left = FocusRequester.Cancel
                        right = contentFocusRequester
                        if (idx == 0) up = FocusRequester.Cancel
                        if (idx == NavTab.entries.lastIndex) down = FocusRequester.Cancel
                    },
                onClick = {
                    if (tab == activeTab) {
                        runCatching { contentFocusRequester.requestFocus() }
                    } else {
                        onSelectTab(tab)
                    }
                }
            )
        }
    }
}

@Composable
private fun SidebarItem(
    tab: NavTab,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val fg = when {
        focused -> TramaPalette.PureBlack
        selected -> TramaPalette.AccentText
        else -> TramaPalette.TextSecondary
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .tramaFocusableGlass(
                shape = RoundedCornerShape(14.dp),
                selected = selected,
                focusScale = 1.03f,
                unfocusedBg = Color.Transparent,
                onFocusChange = { focused = it },
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = tab.icon,
            contentDescription = tab.label,
            tint = fg,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = tab.label,
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = fg
        )
    }
}
