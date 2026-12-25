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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import com.myintplus.handler.QuotaHelper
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
    quotaLabel: String? = null,
    selectedServerExpiresAtMillis: Long? = null,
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
            quotaLabel = quotaLabel,
            expiresAtMillis = selectedServerExpiresAtMillis,
            isRunning = isRunning
        )
    }
}

@Composable
private fun TotalUsageSummaryCard(
    totalUsedBytes: Long,
    quotaBytes: Long?,
    quotaLabel: String? = null,
    expiresAtMillis: Long? = null,
    @Suppress("UNUSED_PARAMETER") isRunning: Boolean
) {
    val themeStyle = LocalMyintThemeStyle.current
    val cardBg = if (themeStyle.isThemed) themeStyle.cardBackground else Color(0xFF14161B)
    val cardBorder = if (themeStyle.isThemed) themeStyle.cardBorder else Color.White.copy(alpha = 0.08f)

    if (quotaBytes == QuotaHelper.QUOTA_UNLIMITED_VALUE || (quotaBytes != null && quotaBytes > 0L)) {
        val isUnlimited = quotaBytes == QuotaHelper.QUOTA_UNLIMITED_VALUE
        val remainingBytes = if (isUnlimited) null else (quotaBytes - totalUsedBytes.coerceAtLeast(0L)).coerceAtLeast(0L)
        val isExhausted = !isUnlimited && (remainingBytes ?: 0L) <= 0L
        val remainingRatio = if (isUnlimited) {
            1f
        } else {
            ((remainingBytes ?: 0L).toDouble() / quotaBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        }
        val titleText = QuotaHelper.formatQuotaTitle(quotaBytes, quotaLabel)
        val usedText = QuotaHelper.formatUsageAmount(totalUsedBytes)
        val totalText = if (isUnlimited) {
            stringResource(R.string.quota_value_unlimited)
        } else {
            QuotaHelper.formatPlanTotal(quotaBytes)
        }
        val expiryText = QuotaHelper.formatQuotaExpiryDate(expiresAtMillis)
        val remainingText = if (isUnlimited) {
            stringResource(R.string.quota_value_unlimited)
        } else {
            QuotaHelper.formatRemainingAmount(remainingBytes ?: 0L)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(cardBg)
                .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .testTag("quota_summary_card"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = titleText,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    letterSpacing = 0.2.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("quota_card_title")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.quota_used_label),
                            fontSize = 11.5.sp,
                            color = Color(0xFF9EA3B0),
                            maxLines = 1
                        )
                        Text(
                            text = usedText,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("quota_used_value")
                        )
                    }

                    // Thin slanted "/" divider matching reference cards
                    Canvas(
                        modifier = Modifier
                            .width(12.dp)
                            .height(34.dp)
                    ) {
                        drawLine(
                            color = Color(0xFF565B68),
                            start = Offset(x = size.width * 0.85f, y = size.height * 0.08f),
                            end = Offset(x = size.width * 0.15f, y = size.height * 0.92f),
                            strokeWidth = 1.4.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }

                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.quota_total_label),
                            fontSize = 11.5.sp,
                            color = Color(0xFF9EA3B0),
                            maxLines = 1
                        )
                        Text(
                            text = totalText,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("quota_total_value")
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(Color.White.copy(alpha = 0.11f))
                )

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.quota_renewal_expiry_label),
                        fontSize = 11.5.sp,
                        color = Color(0xFF9EA3B0),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = expiryText,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("quota_expiry_value")
                    )
                }
            }

            QuotaRingIndicator(
                isUnlimited = isUnlimited,
                remainingRatio = remainingRatio,
                isExhausted = isExhausted,
                remainingText = remainingText,
                modifier = Modifier.size(108.dp)
            )
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(cardBg)
                .border(1.dp, cardBorder, RoundedCornerShape(14.dp))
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
    }
}

@Composable
private fun QuotaRingIndicator(
    isUnlimited: Boolean,
    remainingRatio: Float,
    isExhausted: Boolean,
    remainingText: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.testTag("quota_ring_indicator"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(108.dp)) {
            val strokePx = 8.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            val topLeft = Offset(inset, inset)
            val strokeStyle = Stroke(width = strokePx, cap = StrokeCap.Butt)

            if (isUnlimited) {
                val unlimitedBrush = Brush.sweepGradient(
                    colorStops = arrayOf(
                        0.00f to Color(0xFF2582F7),
                        0.28f to Color(0xFF34C7F4),
                        0.56f to Color(0xFF8B5CF6),
                        0.82f to Color(0xFFE33E68),
                        1.00f to Color(0xFF2582F7),
                    ),
                    center = Offset(size.width / 2f, size.height / 2f)
                )
                rotate(degrees = -90f) {
                    drawArc(
                        brush = unlimitedBrush,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = strokeStyle
                    )
                }
            } else {
                // Dark grey full track
                drawArc(
                    color = if (isExhausted) Color(0xFF452020) else Color(0xFF2E3139),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = strokeStyle
                )
                if (!isExhausted && remainingRatio > 0f) {
                    // Counter-clockwise arc from 12 o'clock: blue -> cyan -> pink-red
                    val sweepBrush = Brush.sweepGradient(
                        colorStops = arrayOf(
                            0.00f to Color(0xFFE33E68),
                            0.25f to Color(0xFF34C7F4),
                            0.55f to Color(0xFF2582F7),
                            0.75f to Color(0xFF2582F7),
                            1.00f to Color(0xFFE33E68),
                        ),
                        center = Offset(size.width / 2f, size.height / 2f)
                    )
                    val sweep = -(360f * remainingRatio.coerceIn(0f, 1f))
                    rotate(degrees = -90f) {
                        drawArc(
                            brush = sweepBrush,
                            startAngle = 0f,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = strokeStyle
                        )
                    }
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            if (!isUnlimited) {
                Text(
                    text = stringResource(R.string.quota_remaining_label),
                    fontSize = 11.sp,
                    color = Color(0xFF9EA3B0),
                    maxLines = 1
                )
            }
            Text(
                text = remainingText,
                fontSize = if (isUnlimited) 17.sp else 16.5.sp,
                fontWeight = FontWeight.Bold,
                color = when {
                    isExhausted -> Color(0xFFEF4444)
                    isUnlimited -> Color(0xFF38BDF8)
                    else -> Color(0xFF1DA1F2)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("quota_remaining_value")
            )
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
