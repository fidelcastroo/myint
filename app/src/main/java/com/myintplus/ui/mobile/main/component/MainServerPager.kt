package com.myintplus.ui.mobile.main.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.myintplus.AppConfig
import com.myintplus.R
import com.myintplus.dto.LocateTarget
import com.myintplus.dto.MessagingFormatter
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.dto.entities.ServersCache
import com.myintplus.extension.moveItem
import com.myintplus.extension.toQuotaUsageString
import com.myintplus.handler.AdminPrivacy
import com.myintplus.handler.QuotaHelper
import com.myintplus.ui.mobile.compose.SantaHatOverlay
import com.myintplus.ui.mobile.compose.rememberIsNewYearSeasonActive
import com.myintplus.handler.SpeedTestProgress
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import com.myintplus.ui.mobile.compose.CircularCountryFlag
import com.myintplus.ui.mobile.compose.IosGreen
import com.myintplus.ui.mobile.compose.IosRed
import com.myintplus.ui.mobile.compose.LocalMyintThemeStyle
import com.myintplus.ui.mobile.compose.ReorderableGridItem
import com.myintplus.ui.mobile.compose.ReorderableListItem
import com.myintplus.ui.mobile.compose.verticalScrollbar
import com.myintplus.ui.mobile.main.MainAction
import com.myintplus.vm.MainViewModel
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import sh.calvin.reorderable.rememberReorderableLazyListState
import kotlin.math.abs

@Immutable
internal data class ServerRowUiModel(
    val guid: String,
    val profile: ProfileItem,
    val remarks: String,
    val usedBytes: Long = 0L,
    val expiresAtMillis: Long? = null,
    val isManagedServer: Boolean = false,
    val isPublicServer: Boolean = false,
    val isUpdatedBadge: Boolean = false,
    val expiresDateFormatted: String = "",
    val countryCode: String? = null,
    val duplicateIndexBadge: Int? = null,
    val isFavorite: Boolean = false,
)

@Immutable
internal data class ServerGroupUiState(
    val servers: List<ServersCache> = emptyList(),
    val rows: List<ServerRowUiModel> = emptyList(),
    val isFiltered: Boolean = false,
) {
    fun canReorder(groupId: String, searchQuery: String): Boolean =
        groupId.isNotEmpty() &&
            groupId != AppConfig.PUBLIC_SERVERS_GROUP_ID &&
            groupId != AppConfig.FAVORITE_SERVERS_GROUP_ID &&
            searchQuery.isEmpty() &&
            !isFiltered

    fun moveServer(fromGuid: String, toGuid: String): ServerGroupUiState? {
        if (isFiltered) return null
        val from = servers.indexOfFirst { it.guid == fromGuid }
        val to = servers.indexOfFirst { it.guid == toGuid }
        if (from == to || from < 0 || to < 0) return null
        return ServerGroupUiState(
            servers = servers.toMutableList().apply { moveItem(from, to) },
            rows = rows.toMutableList().apply { moveItem(from, to) }
        )
    }
}

internal fun buildServerRowUiModel(
    server: ServersCache,
    duplicateIndexBadge: Int? = null,
    isFavorite: Boolean = false,
): ServerRowUiModel {
    val profile = server.profile
    val safeRemarks = AdminPrivacy.maskSensitiveText(profile.remarks).ifBlank { profile.remarks }
    val isPublic = profile.isPublicServer || profile.subscriptionId == AppConfig.PUBLIC_SERVERS_GROUP_ID
    val expiresDateFormatted = profile.expiresAtMillis
        ?.takeIf { it > 0L }
        ?.let(MessagingFormatter::formatTurkishDateTime)
        .orEmpty()
    return ServerRowUiModel(
        guid = server.guid,
        profile = profile,
        remarks = safeRemarks,
        usedBytes = server.usedBytes.coerceAtLeast(0L),
        expiresAtMillis = profile.expiresAtMillis,
        isManagedServer = profile.isManagedServer,
        isPublicServer = isPublic,
        isUpdatedBadge = QuotaHelper.isUpdatedBadgeVisible(
            isUpdatedBadge = profile.isUpdatedBadge,
            updatedBadgeAtMillis = profile.updatedBadgeAtMillis,
            remoteUpdatedAtMillis = profile.remoteUpdatedAtMillis,
        ),
        expiresDateFormatted = expiresDateFormatted,
        countryCode = profile.countryCode,
        duplicateIndexBadge = duplicateIndexBadge,
        isFavorite = isFavorite,
    )
}

private const val SPEED_TEST_HEADER_KEY = "speed_test_and_servers_header"

@Composable
fun GroupPagerPage(
    groupId: String,
    mainViewModel: MainViewModel,
    selectedGuid: String?,
    isRunning: Boolean = false,
    locateTarget: LocateTarget?,
    doubleColumnDisplay: Boolean,
    searchQuery: String,
    speedTestState: SpeedTestProgress,
    onToggleSpeedTest: () -> Unit,
    onSelectServer: (String) -> Unit,
    onConnectServer: (String) -> Unit = onSelectServer,
    onEditServer: (String, ProfileItem) -> Unit,
    onShareServer: (String, ProfileItem) -> Unit,
    onMoreServer: (String, ProfileItem) -> Unit,
    onRemoveServer: (String, String) -> Unit,
    onRequestRenewal: (String, String) -> Unit = { _, _ -> },
    onToggleFavorite: (ProfileItem) -> Unit = {},
    onBackToPersonal: () -> Unit = {},
    contentPadding: PaddingValues
) {
    val groupStateFlow = remember(groupId) {
        mainViewModel.serverGroupState(groupId)
    }
    val groupState by groupStateFlow.collectAsStateWithLifecycle()
    val canReorder = false // Deterministic TR-first & base-name sorting owns server order
    val groupLocateTarget = locateTarget?.takeIf { it.groupId == groupId }
    val actions = remember(
        onSelectServer,
        onConnectServer,
        onEditServer,
        onShareServer,
        onMoreServer,
        onRemoveServer,
        onRequestRenewal,
        onToggleFavorite,
        onBackToPersonal,
    ) {
        ServerRowActions(
            select = onSelectServer,
            connect = onConnectServer,
            edit = onEditServer,
            share = onShareServer,
            more = onMoreServer,
            remove = onRemoveServer,
            requestRenewal = onRequestRenewal,
            toggleFavorite = onToggleFavorite,
            backToPersonal = onBackToPersonal,
        )
    }

    ServerListPage(
        groupId = groupId,
        rows = groupState.rows,
        selectedGuid = selectedGuid,
        isRunning = isRunning,
        locateTarget = groupLocateTarget,
        canReorder = canReorder,
        doubleColumnDisplay = doubleColumnDisplay,
        speedTestState = speedTestState,
        onToggleSpeedTest = onToggleSpeedTest,
        actions = actions,
        onLocateHandled = { groupLocateTarget?.let { mainViewModel.onAction(MainAction.LocateHandled(it)) } },
        onMoveServer = { from, to ->
            mainViewModel.onAction(MainAction.MoveServer(groupId, from, to))
        },
        contentPadding = contentPadding
    )
}

private class ServerRowActions(
    val select: (String) -> Unit,
    val connect: (String) -> Unit,
    val edit: (String, ProfileItem) -> Unit,
    val share: (String, ProfileItem) -> Unit,
    val more: (String, ProfileItem) -> Unit,
    val remove: (String, String) -> Unit,
    val requestRenewal: (String, String) -> Unit,
    val toggleFavorite: (ProfileItem) -> Unit = {},
    val backToPersonal: () -> Unit = {},
)

private fun cardItemShape(index: Int, totalCount: Int): Shape = when {
    totalCount <= 1 -> RoundedCornerShape(16.dp)
    index == 0 -> RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    index == totalCount - 1 -> RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
    else -> RectangleShape
}

@Composable
private fun ServerListPage(
    groupId: String,
    rows: List<ServerRowUiModel>,
    selectedGuid: String?,
    isRunning: Boolean,
    locateTarget: LocateTarget?,
    canReorder: Boolean,
    doubleColumnDisplay: Boolean,
    speedTestState: SpeedTestProgress,
    onToggleSpeedTest: () -> Unit,
    actions: ServerRowActions,
    onLocateHandled: () -> Unit,
    onMoveServer: (String, String) -> Unit,
    contentPadding: PaddingValues
) {
    fun move(from: Any?, to: Any?) {
        if (from is String && to is String && from != SPEED_TEST_HEADER_KEY && to != SPEED_TEST_HEADER_KEY) {
            onMoveServer(from, to)
        }
    }

    val isPublicTab = groupId == AppConfig.PUBLIC_SERVERS_GROUP_ID
    val headerTitle = stringResource(
        if (isPublicTab) R.string.tab_public_servers else R.string.title_servers_header
    )
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val maxGroupUsedBytes = remember(rows) { rows.maxOfOrNull { it.usedBytes } ?: 0L }
    val themeStyle = LocalMyintThemeStyle.current
    val cardBorder = remember(themeStyle) {
        if (themeStyle.isThemed) BorderStroke(1.dp, themeStyle.cardBorder) else null
    }
    if (false && doubleColumnDisplay) {
        val reorderableGridState = if (canReorder) {
            rememberReorderableLazyGridState(gridState) { from, to ->
                move(from.key, to.key)
            }
        } else null

        LocateTargetEffect(locateTarget, rows, gridState, onLocateHandled)

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = gridState,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
                .verticalScrollbar(gridState),
            contentPadding = contentPadding
        ) {
            item(
                span = { GridItemSpan(maxLineSpan) },
                key = SPEED_TEST_HEADER_KEY,
                contentType = "speed_test_header"
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SpeedTestCard(
                        state = speedTestState,
                        onToggleSpeedTest = onToggleSpeedTest
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    DailyTipCard()
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = headerTitle,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (rows.isEmpty() && groupId == AppConfig.FAVORITE_SERVERS_GROUP_ID) {
                item(
                    span = { GridItemSpan(maxLineSpan) },
                    key = "favorite_servers_empty",
                    contentType = "favorite_empty"
                ) {
                    FavoriteServersEmptyCard(onBackToPersonal = actions.backToPersonal)
                }
            } else if (rows.isEmpty() && isPublicTab) {
                item(
                    span = { GridItemSpan(maxLineSpan) },
                    key = "public_servers_empty",
                    contentType = "public_empty"
                ) {
                    PublicServersEmptyCard()
                }
            } else {
                itemsIndexed(
                    items = rows,
                    key = { _, item -> item.guid },
                    contentType = { _, _ -> "server_row" }
                ) { _, row ->
                    val content: @Composable () -> Unit = {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = themeStyle.cardBackground,
                            border = cardBorder,
                        ) {
                            ServerItemColumn(
                                row = row,
                                isSelected = row.guid == selectedGuid,
                                isRunning = isRunning,
                                maxGroupUsedBytes = maxGroupUsedBytes,
                                actions = actions
                            )
                        }
                    }
                    if (canReorder && reorderableGridState != null) {
                        ReorderableItem(
                            reorderableGridState,
                            key = row.guid
                        ) { isDragging ->
                            ReorderableGridItem(
                                scope = this,
                                isDragging = isDragging
                            ) { content() }
                        }
                    } else {
                        content()
                    }
                }
            }
        }
    } else {
        val reorderableState = if (canReorder) {
            rememberReorderableLazyListState(listState) { from, to ->
                move(from.key, to.key)
            }
        } else null

        LocateTargetEffect(locateTarget, rows, listState, onLocateHandled)

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .verticalScrollbar(listState),
            contentPadding = contentPadding
        ) {
            item(
                key = SPEED_TEST_HEADER_KEY,
                contentType = "speed_test_header"
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    SpeedTestCard(
                        state = speedTestState,
                        onToggleSpeedTest = onToggleSpeedTest
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    DailyTipCard()
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = headerTitle,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
            }
            if (rows.isEmpty() && isPublicTab) {
                item(
                    key = "public_servers_empty",
                    contentType = "public_empty"
                ) {
                    Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                        PublicServersEmptyCard()
                    }
                }
            } else if (rows.isEmpty() && groupId == AppConfig.FAVORITE_SERVERS_GROUP_ID) {
                item(
                    key = "favorite_servers_empty",
                    contentType = "favorite_empty"
                ) {
                    Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                        FavoriteServersEmptyCard(onBackToPersonal = actions.backToPersonal)
                    }
                }
            } else {
                itemsIndexed(
                    items = rows,
                    key = { _, item -> item.guid },
                    contentType = { _, _ -> "server_row" }
                ) { index, row ->
                    val shape = cardItemShape(index, rows.size)
                    val showDivider = index < rows.lastIndex

                    if (canReorder && reorderableState != null) {
                        ReorderableItem(
                            reorderableState,
                            key = row.guid
                        ) { isDragging ->
                            val itemScope = this
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                shape = shape,
                                color = themeStyle.cardBackground,
                                border = cardBorder,
                            ) {
                                Column {
                                    ReorderableListItem(
                                        scope = itemScope,
                                        isDragging = isDragging
                                    ) {
                                        ServerItemRow(
                                            row = row,
                                            isSelected = row.guid == selectedGuid,
                                            isRunning = isRunning,
                                            maxGroupUsedBytes = maxGroupUsedBytes,
                                            actions = actions
                                        )
                                    }
                                    if (showDivider) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(start = 16.dp),
                                            thickness = 0.5.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            shape = shape,
                            color = themeStyle.cardBackground,
                            border = cardBorder,
                        ) {
                            Column {
                                ServerItemRow(
                                    row = row,
                                    isSelected = row.guid == selectedGuid,
                                    isRunning = isRunning,
                                    maxGroupUsedBytes = maxGroupUsedBytes,
                                    actions = actions
                                )
                                if (showDivider) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 16.dp),
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteServersEmptyCard(onBackToPersonal: () -> Unit) {
    val themeStyle = LocalMyintThemeStyle.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("favorite_servers_empty"),
        shape = RoundedCornerShape(16.dp),
        color = themeStyle.cardBackground,
        border = if (themeStyle.isThemed) BorderStroke(1.dp, themeStyle.cardBorder) else null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_star_outline_24dp),
                contentDescription = null,
                tint = Color(0xFFF5B731),
                modifier = Modifier.size(34.dp),
            )
            Text(
                text = stringResource(R.string.favorites_empty_title),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.favorites_empty_subtitle),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onBackToPersonal,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("favorites_back_personal_button"),
            ) {
                Text(text = stringResource(R.string.favorites_empty_action))
            }
        }
    }
}

@Composable
private fun ServerLeadingFlagOrIcon(
    countryCode: String?,
    modifier: Modifier = Modifier,
) {
    if (!countryCode.isNullOrBlank()) {
        CircularCountryFlag(
            countryCode = countryCode,
            size = 40.dp,
            modifier = modifier,
        )
    } else {
        val isHolidayActive = rememberIsNewYearSeasonActive()
        Box(
            modifier = modifier.size(40.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF262A34))
                    .border(0.8.dp, Color.White.copy(alpha = 0.08f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_myint_logo),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = Color.White.copy(alpha = 0.85f),
                )
            }
            if (isHolidayActive) {
                SantaHatOverlay(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(24.dp)
                        .offset(x = 4.dp, y = (-7).dp),
                )
            }
        }
    }
}

@Composable
private fun DuplicateNumberBadge(
    number: Int,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 22.dp, minHeight = 20.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF22252E))
            .border(0.9.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(6.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = number.toString(),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFFD5D8E2),
            maxLines = 1,
        )
    }
}

@Composable
private fun FavoriteStarButton(
    isFavorite: Boolean,
    guid: String,
    onClick: () -> Unit,
) {
    val gold = Color(0xFFF5B731)
    val inactiveGray = Color(0xFF6E737D)
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(36.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .testTag("server_favorite_${guid}"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(
                if (isFavorite) R.drawable.ic_star_filled_24dp
                else R.drawable.ic_star_outline_24dp
            ),
            contentDescription = stringResource(
                if (isFavorite) R.string.acc_favorite_remove
                else R.string.acc_favorite_add
            ),
            tint = if (isFavorite) gold else inactiveGray,
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
private fun PublicServersEmptyCard() {
    val themeStyle = LocalMyintThemeStyle.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("public_servers_empty"),
        shape = RoundedCornerShape(16.dp),
        color = themeStyle.cardBackground,
        border = if (themeStyle.isThemed) BorderStroke(1.dp, themeStyle.cardBorder) else null,
    ) {
        Text(
            text = stringResource(R.string.public_servers_empty),
            fontSize = 13.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(18.dp)
        )
    }
}

@Composable
private fun LocateTargetEffect(
    target: LocateTarget?,
    rows: List<ServerRowUiModel>,
    state: LazyListState,
    onHandled: () -> Unit,
) {
    if (target == null) return
    LaunchedEffect(target, rows) {
        val index = rows.indexOfFirst { it.guid == target.serverGuid }
        if (index < 0) return@LaunchedEffect
        val targetLazyIndex = index + 1
        val offset = if (index == 0) 0 else -state.layoutInfo.viewportSize.height / 3
        state.scrollToItem(targetLazyIndex, offset)
        onHandled()
    }
}

@Composable
private fun LocateTargetEffect(
    target: LocateTarget?,
    rows: List<ServerRowUiModel>,
    state: LazyGridState,
    onHandled: () -> Unit,
) {
    if (target == null) return
    LaunchedEffect(target, rows) {
        val index = rows.indexOfFirst { it.guid == target.serverGuid }
        if (index < 0) return@LaunchedEffect
        val targetLazyIndex = index + 1
        val offset = if (index == 0) 0 else -state.layoutInfo.viewportSize.height / 3
        state.scrollToItem(targetLazyIndex, offset)
        onHandled()
    }
}

@Composable
private fun ServerItemRow(
    row: ServerRowUiModel,
    isSelected: Boolean,
    isRunning: Boolean,
    maxGroupUsedBytes: Long,
    actions: ServerRowActions
) {
    ServerListItem(
        row = row,
        isSelected = isSelected,
        isRunning = isRunning,
        maxGroupUsedBytes = maxGroupUsedBytes,
        doubleColumnDisplay = false,
        actions = actions
    )
}

@Composable
private fun ServerItemColumn(
    row: ServerRowUiModel,
    isSelected: Boolean,
    isRunning: Boolean,
    maxGroupUsedBytes: Long,
    actions: ServerRowActions
) {
    ServerListItem(
        row = row,
        isSelected = isSelected,
        isRunning = isRunning,
        maxGroupUsedBytes = maxGroupUsedBytes,
        doubleColumnDisplay = true,
        actions = actions
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServerListItem(
    row: ServerRowUiModel,
    isSelected: Boolean,
    isRunning: Boolean,
    maxGroupUsedBytes: Long,
    doubleColumnDisplay: Boolean,
    actions: ServerRowActions
) {
    val selectedStateDescription = if (isSelected) {
        stringResource(R.string.acc_selected_server)
    } else {
        null
    }

    val durationInfo = remember(row.expiresAtMillis) {
        MessagingFormatter.formatRemainingDuration(row.expiresAtMillis)
    }
    val isExpired = durationInfo?.isExpired == true

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                if (selectedStateDescription != null) {
                    stateDescription = selectedStateDescription
                }
            }
            .clickable { actions.select(row.guid) }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 64.dp)
                .height(IntrinsicSize.Min)
                .padding(
                    start = if (isSelected) 0.dp else 16.dp,
                    end = if (row.isPublicServer) 12.dp else 8.dp,
                    top = 12.dp,
                    bottom = if (isExpired && !row.isPublicServer) 6.dp else 12.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .padding(start = 6.dp, end = 7.dp)
                        .width(3.dp)
                        .fillMaxHeight()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (isExpired) IosRed else MaterialTheme.colorScheme.primary)
                )
            }

            ServerLeadingFlagOrIcon(
                countryCode = row.countryCode,
                modifier = Modifier.padding(end = 12.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                if (row.isPublicServer) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = row.remarks,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isExpired) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.bodyLarge.copy(lineBreak = LineBreak.Paragraph),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (row.duplicateIndexBadge != null) {
                            DuplicateNumberBadge(
                                number = row.duplicateIndexBadge,
                                modifier = Modifier.testTag("server_dup_badge_${row.guid}"),
                            )
                        }
                        FavoriteStarButton(
                            isFavorite = row.isFavorite,
                            guid = row.guid,
                            onClick = { actions.toggleFavorite(row.profile) },
                        )
                    }
                    Spacer(modifier = Modifier.height(5.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ServerBadgePill(
                            text = stringResource(R.string.public_server_badge),
                            bgColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            fgColor = MaterialTheme.colorScheme.primary,
                        )
                        if (durationInfo != null) {
                            ServerBadgePill(
                                text = durationInfo.formattedLabel,
                                bgColor = if (durationInfo.isExpired) IosRed.copy(alpha = 0.18f) else IosGreen.copy(alpha = 0.16f),
                                fgColor = if (durationInfo.isExpired) IosRed else IosGreen,
                            )
                        }
                        if (row.isUpdatedBadge && !isExpired) {
                            ServerBadgePill(
                                text = stringResource(R.string.server_badge_updated),
                                bgColor = IosGreen.copy(alpha = 0.18f),
                                fgColor = IosGreen,
                                modifier = Modifier.testTag("server_updated_badge_${row.guid}"),
                            )
                        }
                    }
                    if (row.expiresDateFormatted.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(5.dp))
                        Text(
                            text = stringResource(R.string.public_server_expires_date, row.expiresDateFormatted),
                            fontSize = 11.5.sp,
                            color = if (isExpired) IosRed else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = row.remarks,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.bodyLarge.copy(lineBreak = LineBreak.Paragraph),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (row.duplicateIndexBadge != null) {
                            DuplicateNumberBadge(
                                number = row.duplicateIndexBadge,
                                modifier = Modifier.testTag("server_dup_badge_${row.guid}"),
                            )
                        }
                        FavoriteStarButton(
                            isFavorite = row.isFavorite,
                            guid = row.guid,
                            onClick = { actions.toggleFavorite(row.profile) },
                        )
                    }
                    if (durationInfo != null || (row.isUpdatedBadge && !isExpired)) {
                        Spacer(modifier = Modifier.height(4.dp))
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (durationInfo != null) {
                                val badgeBg = if (durationInfo.isExpired) {
                                    IosRed.copy(alpha = 0.18f)
                                } else {
                                    IosGreen.copy(alpha = 0.16f)
                                }
                                val badgeFg = if (durationInfo.isExpired) IosRed else IosGreen
                                ServerBadgePill(
                                    text = durationInfo.formattedLabel,
                                    bgColor = badgeBg,
                                    fgColor = badgeFg,
                                )
                            }
                            if (row.isUpdatedBadge && !isExpired) {
                                ServerBadgePill(
                                    text = stringResource(R.string.server_badge_updated),
                                    bgColor = IosGreen.copy(alpha = 0.18f),
                                    fgColor = IosGreen,
                                    modifier = Modifier.testTag("server_updated_badge_${row.guid}"),
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    val rowBarFraction = if (row.usedBytes > 0L && maxGroupUsedBytes > 0L) {
                        (row.usedBytes.toFloat() / maxGroupUsedBytes.toFloat()).coerceIn(0.08f, 1f)
                    } else {
                        0f
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val usedQuotaLabel = remember(row.usedBytes) { row.usedBytes.toQuotaUsageString() }
                        Text(
                            text = stringResource(R.string.server_quota_spent, usedQuotaLabel),
                            fontSize = 11.sp,
                            color = if (row.usedBytes > 0L) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(3.dp)
                                .clip(RoundedCornerShape(1.5.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        ) {
                            if (rowBarFraction > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(rowBarFraction)
                                        .height(3.dp)
                                        .clip(RoundedCornerShape(1.5.dp))
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                                        )
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            if (row.isPublicServer) {
                val isConnectedHere = isSelected && isRunning && !isExpired
                val connectBg = when {
                    isExpired -> IosRed.copy(alpha = 0.12f)
                    isConnectedHere -> IosGreen.copy(alpha = 0.18f)
                    else -> MaterialTheme.colorScheme.primary
                }
                val connectFg = when {
                    isExpired -> IosRed
                    isConnectedHere -> IosGreen
                    else -> MaterialTheme.colorScheme.onPrimary
                }
                val connectLabel = when {
                    isExpired -> durationInfo?.formattedLabel.orEmpty()
                    isConnectedHere -> stringResource(R.string.public_server_connected)
                    else -> stringResource(R.string.public_server_connect)
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = connectBg,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 72.dp, minHeight = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = !isExpired) { actions.connect(row.guid) }
                        .testTag("public_connect_${row.guid}")
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = if (doubleColumnDisplay) 10.dp else 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = connectLabel,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = connectFg,
                            maxLines = 1,
                        )
                    }
                }
            } else {
                IconButton(
                    onClick = { actions.more(row.guid, row.profile) },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("server_more_${row.guid}")
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_more_vert_24dp),
                        contentDescription = stringResource(R.string.acc_more),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        if (isExpired && !row.isPublicServer) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 14.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = IosRed.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, IosRed.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { actions.remove(row.guid, row.remarks) }
                        .testTag("expired_delete_${row.guid}")
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                        Text(
                            text = stringResource(R.string.action_delete),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = IosRed,
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .weight(1.4f)
                        .defaultMinSize(minHeight = 40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { actions.requestRenewal(row.guid, row.remarks) }
                        .testTag("expired_renew_${row.guid}")
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                        Text(
                            text = stringResource(R.string.action_request_renewal),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerBadgePill(
    text: String,
    bgColor: Color,
    fgColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = fgColor,
            maxLines = 1,
        )
    }
}

internal suspend fun PagerState.navigateToPageOptimized(
    targetPage: Int,
    animateAdjacentPage: Boolean = true
) {
    if (pageCount <= 0) return
    val target = targetPage.coerceIn(0, pageCount - 1)
    val current = settledPage.coerceIn(0, pageCount - 1)
    if (target == current) return

    if (abs(target - current) == 1 && animateAdjacentPage) {
        animateScrollToPage(target)
    } else {
        scrollToPage(target)
    }
}
