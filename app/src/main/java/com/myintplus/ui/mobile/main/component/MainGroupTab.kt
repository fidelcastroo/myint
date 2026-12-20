package com.myintplus.ui.mobile.main.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.myintplus.AppConfig
import com.myintplus.R
import com.myintplus.dto.GroupMapItem
import com.myintplus.dto.entities.ServersCache
import com.myintplus.ui.mobile.compose.LocalMyintThemeStyle
import com.myintplus.vm.MainViewModel
import kotlinx.coroutines.flow.StateFlow

private val TAB_BAR_PADDING = 4.dp
private val TAB_SPACING = 2.dp
private val TAB_HEIGHT = 40.dp
private val SELECTED_TAB_MARGIN = 12.dp
private val FAVORITE_GOLD = Color(0xFFF5B731)

/**
 * Triple capsule tab bar matching the reference design:
 * Left: "Bana Özel" + circular count badge
 * Middle: gold outlined star + "Favorilerim" (no count badge)
 * Right: "Herkese Açık" + circular count badge
 */
@Composable
fun GroupTabBar(
    groups: List<GroupMapItem>,
    selectedTabIndex: Int,
    mainViewModel: MainViewModel,
    onTabClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedIndex = selectedTabIndex.coerceIn(0, groups.lastIndex)
    val themeStyle = LocalMyintThemeStyle.current
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        shape = CircleShape,
        color = if (themeStyle.isThemed) themeStyle.tabBarBackground else Color(0xFF1A1C22),
        border = BorderStroke(
            width = if (themeStyle.isThemed) 1.dp else 0.7.dp,
            color = if (themeStyle.isThemed) themeStyle.tabBarBorder else Color.White.copy(alpha = 0.08f),
        ),
        shadowElevation = 3.dp,
    ) {
        BoxWithConstraints {
            val barPaddingPx = with(LocalDensity.current) { TAB_BAR_PADDING.roundToPx() }
            val availablePx = constraints.maxWidth - 2 * barPaddingPx
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(TAB_BAR_PADDING),
            ) {
                EqualOrNaturalTabsLayout(availablePx = availablePx) {
                    groups.forEachIndexed { index, group ->
                        key(group.id) {
                            val serverFlow = remember(group.id, mainViewModel) {
                                mainViewModel.serversForGroup(group.id)
                            }
                            GroupTabItem(
                                group = group,
                                selected = index == selectedIndex,
                                serverFlow = serverFlow,
                                onClick = { onTabClick(index) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EqualOrNaturalTabsLayout(
    availablePx: Int,
    content: @Composable () -> Unit,
) {
    Layout(content = content) { measurables, _ ->
        if (measurables.isEmpty()) return@Layout layout(0, 0) {}
        val spacing = TAB_SPACING.roundToPx()
        val tabHeight = TAB_HEIGHT.roundToPx()
        val count = measurables.size
        val gaps = spacing * (count - 1)
        val natural = measurables.map { it.maxIntrinsicWidth(tabHeight) }
        val equalShare = (availablePx - gaps) / count
        val widths = when {
            availablePx <= 0 -> natural
            natural.all { it <= equalShare } -> List(count) { equalShare }
            natural.sum() + gaps <= availablePx -> {
                val extra = (availablePx - gaps - natural.sum()) / count
                natural.map { it + extra }
            }
            else -> natural
        }
        val placeables = measurables.mapIndexed { i, measurable ->
            measurable.measure(Constraints.fixed(widths[i], tabHeight))
        }
        layout(widths.sum() + gaps, tabHeight) {
            var x = 0
            placeables.forEach { placeable ->
                placeable.placeRelative(x, 0)
                x += placeable.width + spacing
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupTabItem(
    group: GroupMapItem,
    selected: Boolean,
    serverFlow: StateFlow<List<ServersCache>>,
    onClick: () -> Unit,
) {
    val servers by serverFlow.collectAsStateWithLifecycle()
    val isFavoritesTab = group.id == AppConfig.FAVORITE_SERVERS_GROUP_ID
    // Favorites tab intentionally has NO count badge (matches reference design)
    val count = if (group.id.isEmpty() || isFavoritesTab) 0 else servers.size
    val themeStyle = LocalMyintThemeStyle.current
    val bringIntoView = remember { BringIntoViewRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val marginPx = with(LocalDensity.current) { SELECTED_TAB_MARGIN.toPx() }

    LaunchedEffect(selected, size) {
        if (selected && size != IntSize.Zero) {
            bringIntoView.bringIntoView(
                Rect(-marginPx, 0f, size.width + marginPx, size.height.toFloat()),
            )
        }
    }

    val pillColor by animateColorAsState(
        targetValue = when {
            selected && themeStyle.isThemed -> themeStyle.activeTabFill
            selected -> Color(0xFF3E424D)
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = 210),
        label = "tab_pill_bg",
    )
    val textColor by animateColorAsState(
        targetValue = when {
            selected && themeStyle.isThemed -> themeStyle.activeTabText
            selected -> Color.White
            else -> Color(0xFF9EA3B0)
        },
        animationSpec = tween(durationMillis = 210),
        label = "tab_text_fg",
    )

    val testTag = when (group.id) {
        AppConfig.DEFAULT_SUBSCRIPTION_ID -> "group_tab_personal"
        AppConfig.FAVORITE_SERVERS_GROUP_ID -> "group_tab_favorites"
        AppConfig.PUBLIC_SERVERS_GROUP_ID -> "group_tab_public"
        else -> "group_tab_${group.id}"
    }

    Row(
        modifier = Modifier
            .bringIntoViewRequester(bringIntoView)
            .onSizeChanged { size = it }
            .clip(CircleShape)
            .background(pillColor)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 10.dp)
            .testTag(testTag),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isFavoritesTab) {
            Icon(
                painter = painterResource(R.drawable.ic_star_outline_24dp),
                contentDescription = null,
                tint = FAVORITE_GOLD,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(5.dp))
        }
        val displayRemarks = when {
            group.id == AppConfig.FAVORITE_SERVERS_GROUP_ID -> stringResource(R.string.tab_favorites)
            group.id == AppConfig.DEFAULT_SUBSCRIPTION_ID &&
                (group.remarks.isBlank() || group.remarks.equals("Default", ignoreCase = true)) -> {
                stringResource(R.string.group_default_personal)
            }
            else -> group.remarks
        }
        Text(
            text = displayRemarks,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        if (count > 0) {
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) Color(0xFF282B33)
                        else Color(0xFF2B2F39),
                    )
                    .padding(horizontal = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = if (selected) Color.White else Color(0xFFCED2DC),
                    maxLines = 1,
                )
            }
        }
    }
}
