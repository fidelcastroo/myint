package com.myintplus.ui.mobile.main.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.handler.AdminPrivacy
import com.myintplus.ui.mobile.compose.LocalDarkTheme
import com.myintplus.ui.mobile.compose.LocalMyintThemeStyle
import com.myintplus.ui.mobile.compose.NewYearSnowAndSantaOverlay
import com.myintplus.ui.mobile.compose.ThemeCanvasBackdrop
import com.myintplus.ui.mobile.main.MainAction
import com.myintplus.vm.MainViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun MainScreen(
    mainViewModel: MainViewModel,
    onAction: (MainAction) -> Unit,
    onNavigate: (MainDestination) -> Unit,
) {
    val uiState by mainViewModel.uiState.collectAsStateWithLifecycle()
    val groups = uiState.groups
    val isLoading by mainViewModel.isLoading.collectAsStateWithLifecycle()
    val isRunning = uiState.isRunning
    val displayText = mainViewModel.formatStatus(uiState.status)
    val selectedGuid = uiState.selectedGuid
    val doubleColumnDisplay = uiState.doubleColumnDisplay
    val confirmRemove = uiState.confirmRemove
    val isVerifiedAdmin = AdminPrivacy.isVerifiedAdmin(uiState.userEmail, uiState.isAdmin)

    val isDarkTheme = LocalDarkTheme.current
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var showAddConfigSheet by rememberSaveable { mutableStateOf(false) }
    val searchQuery = uiState.searchQuery
    var showRemoveConfirm by rememberSaveable(stateSaver = ServerDeleteTarget.Saver) {
        mutableStateOf<ServerDeleteTarget?>(null)
    }

    var shareTarget by remember { mutableStateOf<Triple<String, ProfileItem, String>?>(null) }
    var fastestChoiceTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    val removeServer: (String, String) -> Unit = { guid, profileName ->
        if (confirmRemove) {
            showRemoveConfirm = ServerDeleteTarget(guid, profileName)
        } else {
            onAction(MainAction.RemoveServer(guid))
        }
    }

    val pagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { groups.size.coerceAtLeast(1) }
    )

    LaunchedEffect(groups, uiState.selectedGroupId) {
        if (groups.isEmpty()) return@LaunchedEffect
        val selectedIndex = groups.indexOfFirst { it.id == uiState.selectedGroupId }
            .takeIf { it >= 0 } ?: 0
        if (!pagerState.isScrollInProgress && pagerState.settledPage != selectedIndex) {
            pagerState.scrollToPage(selectedIndex)
        }
    }

    val latestGroups by rememberUpdatedState(groups)
    var bottomBarHeightPx by remember { mutableIntStateOf(0) }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                val currentGroups = latestGroups
                if (page in currentGroups.indices) {
                    onAction(MainAction.SelectGroup(currentGroups[page].id))
                }
            }
    }

    MainDialogs(
        showRemoveConfirm = showRemoveConfirm,
        onDismissRemove = { showRemoveConfirm = null },
        onConfirmRemove = { guid -> showRemoveConfirm = null; onAction(MainAction.RemoveServer(guid)) }
    )

    if (showAddConfigSheet && isVerifiedAdmin) {
        AddConfigBottomSheet(
            onDismiss = { showAddConfigSheet = false },
            onAction = onAction
        )
    }

    fastestChoiceTarget?.let { (targetGuid, targetName) ->
        FastestServerChoiceDialog(
            serverName = targetName,
            onSelectFastest = {
                fastestChoiceTarget = null
                onAction(MainAction.SelectFastestServer(targetGuid))
            },
            onSelectThis = {
                fastestChoiceTarget = null
                onAction(MainAction.SelectServer(targetGuid))
            },
            onDismiss = { fastestChoiceTarget = null },
        )
    }
    if (shareTarget != null) {
        val (guid, profile, groupId) = shareTarget!!
        ShareMethodDialog(
            guid = guid,
            profile = profile,
            groupId = groupId,
            onDismiss = { shareTarget = null },
            onAction = onAction,
            onRemove = removeServer,
        )
    }

    val themeStyle = LocalMyintThemeStyle.current

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            MainDrawerContent(
                drawerState = drawerState,
                userEmail = uiState.userEmail,
                userDisplayName = uiState.userDisplayName,
                isAdmin = uiState.isAdmin,
                unreadMessagesCount = uiState.unreadMessagesCount,
                onSignOut = {
                    scope.launch { drawerState.close() }
                    onAction(MainAction.SignOut)
                },
                onUpdateDisplayName = { newName ->
                    onAction(MainAction.UpdateDisplayName(newName))
                },
                onNavigate = { route ->
                    scope.launch { drawerState.close() }
                    onNavigate(route)
                }
            )
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(themeStyle.background)
        ) {
            ThemeCanvasBackdrop(
                preset = themeStyle.preset,
                modifier = Modifier.fillMaxSize(),
            )
            Scaffold(
                containerColor = if (themeStyle.isThemed) Color.Transparent else MaterialTheme.colorScheme.background,
                contentWindowInsets = ScaffoldDefaults.contentWindowInsets,
            topBar = {
                MainTopBar(
                    isLoading = isLoading,
                    showSearch = showSearch,
                    searchQuery = searchQuery,
                    totalUsedBytes = uiState.totalUsedBytes,
                    quotaBytes = uiState.quotaBytes,
                    quotaLabel = uiState.quotaLabel,
                    selectedServerExpiresAtMillis = uiState.selectedServerExpiresAtMillis,
                    isRunning = isRunning,
                    unreadMessagesCount = uiState.unreadMessagesCount,
                    showAddButton = isVerifiedAdmin,
                    onSearchQueryChange = { onAction(MainAction.Search(it)) },
                    onSearchClose = {
                        onAction(MainAction.Search(""))
                        showSearch = false
                    },
                    onSearchToggle = { show: Boolean -> showSearch = show },
                    onMenuClick = { scope.launch { drawerState.open() } },
                    onMessagesClick = { onNavigate(MainDestination.Messages) },
                    onAddClick = { if (isVerifiedAdmin) showAddConfigSheet = true },
                    onAction = onAction,
                    onMoreMenuAction = { action ->
                        when (action) {
                            MainMoreMenuAction.RestartService -> onAction(MainAction.RestartService)
                            MainMoreMenuAction.RefreshList -> {
                                onAction(MainAction.RefreshGroups)
                                onAction(MainAction.RefreshMessagingState)
                            }
                        }
                    }
                )
            },
            floatingActionButton = {},
        ) { innerPadding ->
            val layoutDirection = LocalLayoutDirection.current
            val bottomBarHeight = with(LocalDensity.current) { bottomBarHeightPx.toDp() }

            Box(Modifier.fillMaxSize()) {
                if (groups.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = innerPadding.calculateStartPadding(layoutDirection),
                                top = innerPadding.calculateTopPadding(),
                                end = innerPadding.calculateEndPadding(layoutDirection)
                            )
                    ) {
                        if (groups.size > 1) {
                            GroupTabBar(
                                groups = groups,
                                selectedTabIndex = pagerState.currentPage.coerceIn(0, groups.lastIndex),
                                mainViewModel = mainViewModel,
                                onTabClick = { targetIndex ->
                                    scope.launch {
                                        pagerState.navigateToPageOptimized(
                                            targetPage = targetIndex,
                                            animateAdjacentPage = true
                                        )
                                    }
                                }
                            )
                        }

                        FastestServerScanningBanner(
                            visible = uiState.isScanningFastestServer,
                            onCancel = { onAction(MainAction.CancelFastestServerScan) },
                        )
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.fillMaxSize(),
                            userScrollEnabled = true,
                            beyondViewportPageCount = 1,
                            key = { page -> groups.getOrNull(page)?.id ?: "group-page-$page" }
                        ) { page ->
                            val group = groups.getOrNull(page) ?: return@HorizontalPager

                            GroupPagerPage(
                                groupId = group.id,
                                mainViewModel = mainViewModel,
                                selectedGuid = selectedGuid,
                                isRunning = isRunning,
                                locateTarget = uiState.locateTarget,
                                doubleColumnDisplay = doubleColumnDisplay,
                                searchQuery = searchQuery,
                                speedTestState = uiState.speedTest,
                                onToggleSpeedTest = { onAction(MainAction.ToggleSpeedTest) },
                                onSelectServer = { guid ->
                                    val profile = com.myintplus.handler.MmkvManager.decodeServerConfig(guid)
                                    val serverName = profile?.remarks?.takeIf { it.isNotBlank() } ?: "Sunucu"
                                    val isExpired = profile?.isExpired() == true
                                    if (isExpired) {
                                        onAction(MainAction.SelectServer(guid))
                                    } else {
                                        fastestChoiceTarget = guid to serverName
                                    }
                                },
                                onToggleFavorite = { profile ->
                                    onAction(MainAction.ToggleFavoriteServer(profile))
                                },
                                onBackToPersonal = {
                                    val personalIdx = groups.indexOfFirst { it.id == com.myintplus.AppConfig.DEFAULT_SUBSCRIPTION_ID }
                                        .takeIf { it >= 0 } ?: 0
                                    scope.launch {
                                        pagerState.navigateToPageOptimized(personalIdx, animateAdjacentPage = true)
                                    }
                                },
                                onConnectServer = { guid -> onAction(MainAction.ConnectServer(guid)) },
                                onEditServer = { guid, profile -> onAction(MainAction.EditServer(guid, profile)) },
                                onShareServer = { guid, profile ->
                                    shareTarget = Triple(guid, profile, group.id)
                                },
                                onMoreServer = { guid, profile ->
                                    shareTarget = Triple(guid, profile, group.id)
                                },
                                onRemoveServer = removeServer,
                                onRequestRenewal = { guid, serverName ->
                                    onAction(MainAction.RequestServerRenewal(guid, serverName))
                                },
                                contentPadding = PaddingValues(
                                    start = 0.dp,
                                    top = 8.dp,
                                    end = 0.dp,
                                    bottom = bottomBarHeight + 12.dp
                                )
                            )
                        }
                    }
                }
                MainBottomBar(
                    displayText = displayText,
                    isRunning = isRunning,
                    isDarkTheme = isDarkTheme,
                    onAction = onAction,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .onSizeChanged { bottomBarHeightPx = it.height }
                )
            }
        }
        NewYearSnowAndSantaOverlay(
            modifier = Modifier.fillMaxSize()
        )
        }
    }
}
