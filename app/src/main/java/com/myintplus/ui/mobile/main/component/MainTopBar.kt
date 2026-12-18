package com.myintplus.ui.mobile.main.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.myintplus.R
import com.myintplus.extension.toQuotaCompactString
import com.myintplus.extension.toQuotaPlanGbString
import com.myintplus.extension.toQuotaUsageString
import com.myintplus.ui.mobile.compose.LocalMyintThemeStyle
import com.myintplus.ui.mobile.compose.verticalScrollbar
import com.myintplus.ui.mobile.main.MainAction

@Composable
fun MainTopBar(
    isLoading: Boolean,
    showSearch: Boolean,
    searchQuery: String,
    totalUsedBytes: Long = 0L,
    quotaBytes: Long? = null,
    isRunning: Boolean = false,
    unreadMessagesCount: Int = 0,
    showAddButton: Boolean = false,
    onSearchQueryChange: (String) -> Unit,
    onSearchClose: () -> Unit,
    onSearchToggle: (Boolean) -> Unit,
    onMenuClick: () -> Unit,
    onMessagesClick: () -> Unit = {},
    onAddClick: () -> Unit,
    onAction: (MainAction) -> Unit,
    onMoreMenuAction: (MainMoreMenuAction) -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    val moreMenuScrollState = rememberScrollState()
    val statusBarHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarHeight = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val maxMenuHeight = LocalConfiguration.current.screenHeightDp.dp - statusBarHeight - navBarHeight - 20.dp
    val searchFocusRequester = remember { FocusRequester() }
    val themeStyle = LocalMyintThemeStyle.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (themeStyle.isThemed) Color.Transparent else MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            CircleActionButton(
                iconRes = R.drawable.ic_menu_24dp,
                contentDescription = stringResource(R.string.acc_open_menu),
                highlightBorder = themeStyle.highlightMenuButtonBorder,
                onClick = onMenuClick
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircleActionButton(
                    iconRes = R.drawable.ic_messages_24dp,
                    contentDescription = stringResource(R.string.acc_messages),
                    badgeCount = unreadMessagesCount,
                    modifier = Modifier.testTag("messages_button"),
                    onClick = onMessagesClick
                )
                CircleActionButton(
                    iconRes = R.drawable.ic_search_24dp,
                    contentDescription = stringResource(R.string.acc_search),
                    onClick = {
                        onSearchToggle(true)
                        searchFocusRequester.requestFocus()
                    }
                )
                if (showAddButton) {
                    CircleActionButton(
                        iconRes = R.drawable.ic_add_24dp,
                        contentDescription = stringResource(R.string.acc_add),
                        modifier = Modifier.testTag("add_config_button"),
                        onClick = onAddClick
                    )
                }
                Box(modifier = Modifier.wrapContentSize(Alignment.TopEnd)) {
                    CircleActionButton(
                        iconRes = R.drawable.ic_more_vert_24dp,
                        contentDescription = stringResource(R.string.acc_more),
                        onClick = { showMenu = true }
                    )
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                        scrollState = moreMenuScrollState,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .heightIn(max = maxMenuHeight)
                            .verticalScrollbar(moreMenuScrollState)
                    ) {
                        MoreMenuContent { action ->
                            showMenu = false
                            onMoreMenuAction(action)
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = isLoading,
            enter = expandVertically(),
            exit = shrinkVertically()
        ) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = stringResource(R.string.title_server),
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
            color = MaterialTheme.colorScheme.onBackground
        )

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 42.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(themeStyle.cardBackground)
                .then(
                    if (themeStyle.isThemed) {
                        Modifier.border(1.dp, themeStyle.cardBorder, RoundedCornerShape(12.dp))
                    } else Modifier
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(searchFocusRequester),
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = stringResource(R.string.menu_item_search),
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        innerTextField()
                    }
                }
            )
            if (searchQuery.isNotEmpty() || showSearch) {
                if (searchQuery.isNotEmpty()) {
                    Spacer(modifier = Modifier.width(6.dp))
                    IconButton(
                        onClick = onSearchClose,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            painter = painterResource(android.R.drawable.ic_menu_close_clear_cancel),
                            contentDescription = stringResource(R.string.action_clear),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        TotalUsageSummaryCard(
            totalUsedBytes = totalUsedBytes,
            quotaBytes = quotaBytes,
            isRunning = isRunning
        )
    }
}

@Composable
private fun TotalUsageSummaryCard(
    totalUsedBytes: Long,
    quotaBytes: Long?,
    @Suppress("UNUSED_PARAMETER") isRunning: Boolean
) {
    val themeStyle = LocalMyintThemeStyle.current
    if (quotaBytes == -1L) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(themeStyle.cardBackground)
                .border(
                    1.dp,
                    if (themeStyle.isThemed) themeStyle.cardBorder else Color(0xFF232329),
                    RoundedCornerShape(16.dp)
                )
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag("quota_summary_card"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF00D4FF),
                                Color(0xFF4F6DF5),
                                Color(0xFFA855F7),
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                InfinitySymbolIcon(modifier = Modifier.size(26.dp))
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stringResource(R.string.quota_unlimited_title),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.quota_unlimited_subtitle),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stringResource(R.string.quota_spent_label),
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                Text(
                    text = totalUsedBytes.toQuotaUsageString(),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
            }
        }
    } else if (quotaBytes == null || quotaBytes <= 0L) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(themeStyle.cardBackground)
                .border(
                    1.dp,
                    if (themeStyle.isThemed) themeStyle.cardBorder else Color(0xFF232329),
                    RoundedCornerShape(14.dp)
                )
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag("quota_summary_card"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.quota_default_usage_title),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(
                    R.string.server_quota_spent,
                    totalUsedBytes.toQuotaUsageString()
                ),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    } else {
        val remainingBytes = (quotaBytes - totalUsedBytes).coerceAtLeast(0L)
        val isExhausted = remainingBytes <= 0L
        val remainingFraction = (remainingBytes.toDouble() / quotaBytes.toDouble())
            .toFloat()
            .coerceIn(0f, 1f)
        val segmentCount = 20
        val activeSegments = if (isExhausted) {
            0
        } else {
            kotlin.math.ceil(remainingFraction * segmentCount).toInt().coerceIn(1, segmentCount)
        }
        val amberCardBg = Color(0xFF1A170E)
        val amberBorder = if (isExhausted) Color(0xFF6B2323) else Color(0xFF3A311A)
        val amberAccent = Color(0xFFF59E0B)
        val redAccent = Color(0xFFEF4444)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(amberCardBg)
                .border(1.dp, amberBorder, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag("quota_summary_card"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = remainingBytes.toQuotaCompactString(),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isExhausted) redAccent else amberAccent,
                        maxLines = 1
                    )
                    Text(
                        text = stringResource(
                            R.string.quota_remaining_detail,
                            totalUsedBytes.toQuotaCompactString()
                        ),
                        fontSize = 12.sp,
                        color = Color(0xFFD6CEB8),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (isExhausted) redAccent.copy(alpha = 0.18f) else Color(0xFF2B2312)
                        )
                        .border(
                            1.dp,
                            if (isExhausted) redAccent.copy(alpha = 0.6f) else Color(0xFF4D3E1C),
                            RoundedCornerShape(8.dp)
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (isExhausted) {
                            stringResource(R.string.quota_exhausted_badge)
                        } else {
                            stringResource(R.string.quota_plan_badge, quotaBytes.toQuotaPlanGbString())
                        },
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isExhausted) redAccent else amberAccent,
                        maxLines = 1
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (index in 0 until segmentCount) {
                    val isLit = index < activeSegments
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(
                                when {
                                    isLit -> amberAccent
                                    isExhausted -> Color(0xFF452020)
                                    else -> Color(0xFF3A311A)
                                }
                            )
                    )
                }
            }
        }
    }
}

@Composable
private fun InfinitySymbolIcon(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cy = h * 0.5f
        val leftCx = w * 0.28f
        val rightCx = w * 0.72f
        val rx = w * 0.22f
        val ry = h * 0.28f
        val path = Path().apply {
            moveTo(w * 0.5f, cy)
            cubicTo(
                w * 0.42f, cy - ry * 1.15f,
                leftCx - rx, cy - ry * 1.15f,
                leftCx - rx, cy
            )
            cubicTo(
                leftCx - rx, cy + ry * 1.15f,
                w * 0.42f, cy + ry * 1.15f,
                w * 0.5f, cy
            )
            cubicTo(
                w * 0.58f, cy - ry * 1.15f,
                rightCx + rx, cy - ry * 1.15f,
                rightCx + rx, cy
            )
            cubicTo(
                rightCx + rx, cy + ry * 1.15f,
                w * 0.58f, cy + ry * 1.15f,
                w * 0.5f, cy
            )
        }
        drawPath(
            path = path,
            color = Color.White,
            style = Stroke(
                width = w * 0.11f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}

@Composable
private fun CircleActionButton(
    iconRes: Int,
    contentDescription: String,
    modifier: Modifier = Modifier,
    badgeCount: Int = 0,
    highlightBorder: Boolean = false,
    onClick: () -> Unit
) {
    val themeStyle = LocalMyintThemeStyle.current
    val ringColor = when {
        highlightBorder -> themeStyle.primary
        themeStyle.isThemed -> themeStyle.cardBorder
        else -> null
    }
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(themeStyle.cardBackground)
                .then(
                    if (ringColor != null) Modifier.border(1.dp, ringColor, CircleShape)
                    else Modifier
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = contentDescription,
                tint = if (highlightBorder) themeStyle.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp)
            )
        }
        if (badgeCount > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 4.dp, end = 4.dp)
                    .defaultMinSize(minWidth = 17.dp, minHeight = 17.dp)
                    .clip(CircleShape)
                    .background(com.myintplus.ui.mobile.compose.IosRed)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                    color = androidx.compose.ui.graphics.Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
    }
}
