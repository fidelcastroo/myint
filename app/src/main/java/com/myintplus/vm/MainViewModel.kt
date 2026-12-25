package com.myintplus.vm

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.myintplus.AppConfig
import com.myintplus.R
import com.myintplus.core.LauncherManager
import com.myintplus.dto.ConnectionTestResult
import com.myintplus.dto.GroupMapItem
import com.myintplus.dto.LocateTarget
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.dto.entities.ServerAffiliationInfo
import com.myintplus.dto.entities.ServersCache
import com.myintplus.dto.entities.SubscriptionCache
import com.myintplus.dto.entities.SubscriptionItem
import com.myintplus.extension.matchesPattern
import com.myintplus.extension.serializable
import com.myintplus.handler.AdminPrivacy
import com.myintplus.handler.AngConfigManager
import com.myintplus.handler.CloudSyncManager
import com.myintplus.handler.CloudSyncResult
import com.myintplus.handler.MessageSyncWorker
import com.myintplus.handler.MessagingOpResult
import com.myintplus.handler.MmkvManager
import com.myintplus.handler.SettingsManager
import com.myintplus.handler.SpeedTestEngine
import com.myintplus.handler.SpeedTestPhase
import com.myintplus.handler.ServerListOrganizer
import com.myintplus.handler.SpeedTestProgress
import com.myintplus.handler.SupabaseMessagingManager
import com.myintplus.helper.MessageHelper
import com.myintplus.ui.mobile.compose.ThemeManager
import com.myintplus.ui.mobile.main.MainAction
import com.myintplus.ui.mobile.main.MainServiceEvent
import com.myintplus.ui.mobile.main.MainStatus
import com.myintplus.ui.mobile.main.MainTestRequests
import com.myintplus.ui.mobile.main.MainUiState
import com.myintplus.ui.mobile.main.component.ServerGroupUiState
import com.myintplus.ui.mobile.main.component.ServerRowUiModel
import com.myintplus.ui.mobile.main.component.buildServerRowUiModel
import com.myintplus.util.LogUtil
import com.myintplus.util.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.PatternSyntaxException

class MainViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle
) : BaseViewModel(application) {

    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default
    private val preloadDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    // Probe results are finite and must remain lossless until the ViewModel coalesces them.
    private val mainServiceEventChannel = Channel<MainServiceEvent>(Channel.UNLIMITED)

    private val serviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val safeIntent = intent ?: return
            val requestId = safeIntent.getStringExtra(MessageHelper.EXTRA_REQUEST_ID).orEmpty()
            val event = when (safeIntent.getIntExtra("key", 0)) {
                AppConfig.MSG_STATE_RUNNING -> MainServiceEvent.StateRunning
                AppConfig.MSG_STATE_NOT_RUNNING -> MainServiceEvent.StateNotRunning
                AppConfig.MSG_STATE_START_SUCCESS -> MainServiceEvent.StateStartSuccess
                AppConfig.MSG_STATE_START_FAILURE -> MainServiceEvent.StateStartFailure(
                    safeIntent.getStringExtra("content")
                )

                AppConfig.MSG_STATE_STOP_SUCCESS -> MainServiceEvent.StateStopSuccess
                AppConfig.MSG_MEASURE_DELAY_RESULT -> safeIntent
                    .serializable<ConnectionTestResult>("content")
                    ?.let { MainServiceEvent.MeasureDelayResult(it, requestId) }

                AppConfig.MSG_MEASURE_DELAY_CANCEL -> MainServiceEvent.MeasureDelayCancelled(requestId)

                AppConfig.MSG_TRAFFIC_STATS_UPDATE -> MainServiceEvent.TrafficStatsUpdated(
                    safeIntent.serializable<Long>("content") ?: -1L
                )

                AppConfig.MSG_MESSAGES_SYNCED -> MainServiceEvent.MessagesSynced(
                    safeIntent.getStringExtra("content") == "true"
                )

                else -> null
            }
            event?.let { mainServiceEventChannel.trySend(it) }
        }
    }

    private fun registerServiceReceiver() {
        runCatching {
            ContextCompat.registerReceiver(
                app,
                serviceReceiver,
                IntentFilter(AppConfig.BROADCAST_ACTION_ACTIVITY),
                Utils.receiverFlags()
            )
            MessageHelper.sendMsg2Service(app, AppConfig.MSG_REGISTER_CLIENT, "")
        }.onFailure {
            LogUtil.e(AppConfig.TAG, "Failed to register main service receiver", it)
        }
    }

    private fun unregisterServiceReceiver() {
        runCatching {
            MessageHelper.sendMsg2Service(app, AppConfig.MSG_UNREGISTER_CLIENT, "")
        }.onFailure {
            LogUtil.e(AppConfig.TAG, "Failed to unregister service client", it)
        }
        runCatching {
            app.unregisterReceiver(serviceReceiver)
        }.onFailure {
            LogUtil.e(AppConfig.TAG, "Failed to unregister main service receiver", it)
        }
        mainServiceEventChannel.close()
    }

    private val initialQuotaState = MmkvManager.getSelectedEffectiveQuotaState(getSelectServer())

    // ---------- UI state ----------
    private val _uiState = MutableStateFlow(
        MainUiState(
            selectedGroupId = getSelectedSubscriptionId(),
            selectedGuid = getSelectServer(),
            confirmRemove = getConfirmRemove(),
            doubleColumnDisplay = getDoubleColumnDisplay(),
            searchQuery = savedStateHandle[SEARCH_QUERY_KEY] ?: "",
            isSignedIn = MmkvManager.isSignedIn(),
            userEmail = MmkvManager.getSignedInEmail(),
            userDisplayName = MmkvManager.getSignedInDisplayName(),
            totalUsedBytes = initialQuotaState.usedBytes,
            quotaBytes = initialQuotaState.quotaBytes,
            quotaLabel = initialQuotaState.quotaLabel,
            selectedServerExpiresAtMillis = initialQuotaState.expiresAtMillis,
            selectedServerIsPublic = initialQuotaState.isPublic,
            isAdmin = MmkvManager.isAdminVerifiedForEmail(MmkvManager.getSignedInEmail()),
            unreadMessagesCount = MmkvManager.getUnreadMessagesCount(),
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    // ---------- Keyword filtering ----------
    private var filterJob: Job? = null

    // ---------- Groups & cache ----------
    private val cacheMutex = Mutex()
    private val groupDataCache = mutableMapOf<String, List<ServersCache>>()
    private val groupUiFlows = ConcurrentHashMap<String, MutableStateFlow<ServerGroupUiState>>()
    private val groupServerFlows = ConcurrentHashMap<String, StateFlow<List<ServersCache>>>()
    private val groupLoadMutexes = ConcurrentHashMap<String, Mutex>()
    private val serverOrderPersistenceJobs = mutableMapOf<String, Job>()

    private var setupGroupJob: Job? = null
    private var preloadJob: Job? = null
    private var selectedGroupLoadJob: Job? = null

    private val testRequests = MainTestRequests()
    private var speedTestJob: Job? = null
    private var messagingSyncJob: Job? = null

    private val initialPageReady = CompletableDeferred<Unit>()

    internal suspend fun awaitInitialProfilePage() = initialPageReady.await()

    // ---------- Service events ----------
    init {
        registerServiceReceiver()
        collectServiceEvents()
        setupGroupTab()
    }

    private fun collectServiceEvents() {
        viewModelScope.launch {
            mainServiceEventChannel.receiveAsFlow().collect { event ->
                handleServiceEvent(event)
            }
        }
    }

    private fun handleServiceEvent(event: MainServiceEvent) {
        when (event) {
            MainServiceEvent.StateRunning -> updateRunningState(true, clearTestingText = false)
            MainServiceEvent.StateNotRunning -> updateRunningState(false, clearTestingText = false)
            MainServiceEvent.StateStartSuccess -> {
                toastSuccess(R.string.toast_services_success)
                updateRunningState(true)
                viewModelScope.launch { SupabaseMessagingManager.syncUserProfileToCloud(force = true) }
            }

            is MainServiceEvent.StateStartFailure -> {
                if (!event.message.isNullOrBlank()) {
                    toastError(event.message)
                } else {
                    toastError(R.string.toast_services_failure)
                }
                updateRunningState(false)
            }

            MainServiceEvent.StateStopSuccess -> {
                updateRunningState(false)
                viewModelScope.launch { SupabaseMessagingManager.syncUserProfileToCloud(force = true) }
            }
            is MainServiceEvent.MeasureDelayResult -> {
                if (!uiState.value.isRunning) return
                _uiState.update { it.copy(isTesting = false, status = MainStatus.ConnectionTest(event.result)) }
            }

            is MainServiceEvent.MeasureDelayCancelled -> {
                //if (testRequests.completeCurrent(event.requestId)) resetTestStatus()
            }

            is MainServiceEvent.TrafficStatsUpdated -> {
                refreshTrafficUsageSnapshot()
            }

            is MainServiceEvent.MessagesSynced -> {
                refreshMessagingFromCache()
                refreshSelectedGuid()
                if (event.serversChanged) {
                    setupGroupTab(forceRefresh = true)
                }
            }
        }
    }

    internal fun formatStatus(status: MainStatus): String = when (status) {
        MainStatus.Disconnected -> getString(R.string.connection_not_connected)
        MainStatus.Connected -> getString(R.string.connection_connected)
        MainStatus.Testing -> getString(R.string.connection_test_testing)
        is MainStatus.TestProgress -> getString(
            R.string.connection_running_task_left,
            status.progress
        )

        is MainStatus.ConnectionTest -> formatConnectionTestResult(status.result)
    }

    private fun formatConnectionTestResult(result: ConnectionTestResult): String {
        val status = if (result.delayMillis >= 0) {
            val delay = getString(R.string.server_test_delay_value, result.delayMillis)
            getString(R.string.connection_test_available, delay)
        } else {
            val detail = result.errorMessage.ifBlank {
                getString(R.string.connection_test_empty_message)
            }
            getString(R.string.connection_test_error, detail)
        }

        if (result.delayMillis < 0 || (result.country == null && result.ipAddress == null)) {
            return status
        }

        val unknown = getString(R.string.value_unknown)
        return "$status\n(${result.country ?: unknown}) ${result.ipAddress ?: unknown}"
    }

    // ---------- Public state accessors ----------
    fun serversForGroup(groupId: String): StateFlow<List<ServersCache>> =
        groupServerFlows.computeIfAbsent(groupId) {
            val groupState = mutableServerGroupState(groupId)
            groupState
                .map { it.servers }
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000),
                    initialValue = groupState.value.servers,
                )
        }

    internal fun serverGroupState(groupId: String): StateFlow<ServerGroupUiState> =
        mutableServerGroupState(groupId).asStateFlow()

    private fun mutableServerGroupState(groupId: String): MutableStateFlow<ServerGroupUiState> =
        groupUiFlows.computeIfAbsent(groupId) { MutableStateFlow(ServerGroupUiState()) }

    private fun isVerifiedAdmin(): Boolean {
        val state = uiState.value
        return AdminPrivacy.isVerifiedAdmin(state.userEmail, state.isAdmin) &&
            MmkvManager.isAdminVerifiedForEmail(state.userEmail)
    }

    // ---------- Action handler ----------
    fun onAction(action: MainAction) {
        when (action) {
            MainAction.Initialize -> initialize()
            MainAction.RefreshGroups -> setupGroupTab(forceRefresh = true)
            is MainAction.SelectGroup -> subscriptionIdChanged(action.groupId)
            is MainAction.SelectServer -> updateSelectedGuid(action.guid)
            is MainAction.RemoveServer -> removeServerAndRefresh(action.guid)
            is MainAction.Search -> filterConfig(action.query)
            is MainAction.ImportBatchConfig -> {
                if (isVerifiedAdmin()) importBatchConfig(action.configText)
                else toastError(R.string.toast_action_not_allowed)
            }
            MainAction.ImportClipboard -> {
                if (isVerifiedAdmin()) importClipboardAsync()
                else toastError(R.string.toast_action_not_allowed)
            }
            is MainAction.LocateHandled -> consumeLocateTarget(action.target)
            is MainAction.MoveServer -> moveServer(action)
            is MainAction.MoveServerStep -> moveServerStep(action)
            is MainAction.RequestServerRenewal -> requestServerRenewal(action)
            MainAction.RefreshMessagingState -> refreshMessagingAndSync()
            MainAction.ToggleSpeedTest -> toggleSpeedTest()
            is MainAction.ToggleFavoriteServer -> toggleFavoriteServer(action.profile)
            is MainAction.SelectFastestServer -> selectFastestServer(action.fallbackGuid)
            MainAction.CancelFastestServerScan -> cancelFastestServerScan()
            is MainAction.UpdateDisplayName -> updateDisplayName(action.newDisplayName)
            MainAction.SignOut -> signOut()

            MainAction.Exit,
            MainAction.ToggleService,
            MainAction.TestCurrentServer,
            MainAction.ImportQRcode,
            MainAction.ImportConfigLocal,
            is MainAction.ImportManually,
            MainAction.RestartService,
            is MainAction.ConnectServer,
            is MainAction.EditServer -> {
                // Handled by Activity via its onAction lambda
            }
        }
    }

    // ---------- Initialization ----------
    fun initialize() {
        viewModelScope.launch(preloadDispatcher) {
            try {
                initialPageReady.await()
                delay(32)
                initAssets()
                val signedEmail = withContext(ioDispatcher) { MmkvManager.getSignedInEmail() }
                if (!signedEmail.isNullOrBlank()) {
                    val normEmail = AdminPrivacy.normalizeEmail(signedEmail)
                    val alreadyRestored = withContext(ioDispatcher) {
                        MmkvManager.getCloudRestoredEmail() == normEmail
                    }
                    val hasLocalPersonal = withContext(ioDispatcher) {
                        MmkvManager.decodeAllServerList().any { guid ->
                            val p = MmkvManager.decodeServerConfig(guid)
                            p != null && !p.isPublicServer && p.subscriptionId != AppConfig.PUBLIC_SERVERS_GROUP_ID
                        }
                    }
                    if (!alreadyRestored && !hasLocalPersonal) {
                        CloudSyncManager.beginSignInRestore()
                        try {
                            val res = CloudSyncManager.restoreFromCloud(app, normEmail)
                            if (res is CloudSyncResult.Restored && res.serverCount > 0) {
                                withContext(ioDispatcher) {
                                    cacheMutex.withLock { groupDataCache.clear() }
                                }
                                setupGroupTab(forceRefresh = true).join()
                            }
                        } finally {
                            CloudSyncManager.endSignInRestore()
                        }
                    }
                    MessageSyncWorker.schedule(app)
                    syncMessagingAndAdminStatus(showErrorToast = false)
                } else {
                    syncPublicServersState(showErrorToast = false)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                LogUtil.e(AppConfig.TAG, "Main background initialization failed", error)
            }
        }
    }

    fun refreshUiSettings() {
        _uiState.update {
            it.copy(
                confirmRemove = getConfirmRemove(),
                doubleColumnDisplay = getDoubleColumnDisplay()
            )
        }
    }

    private fun refreshMessagingFromCache() {
        val email = MmkvManager.getSignedInEmail()
        val effective = MmkvManager.getSelectedEffectiveQuotaState()
        _uiState.update {
            it.copy(
                isAdmin = AdminPrivacy.isVerifiedAdmin(email, MmkvManager.isAdminVerifiedForEmail(email)),
                unreadMessagesCount = MmkvManager.getUnreadMessagesCount(),
                totalUsedBytes = effective.usedBytes,
                quotaBytes = effective.quotaBytes,
                quotaLabel = effective.quotaLabel,
                selectedServerExpiresAtMillis = effective.expiresAtMillis,
                selectedServerIsPublic = effective.isPublic,
            )
        }
    }

    private fun refreshMessagingAndSync() {
        refreshMessagingFromCache()
        messagingSyncJob?.cancel()
        messagingSyncJob = viewModelScope.launch {
            if (MmkvManager.isSignedIn()) {
                syncMessagingAndAdminStatus(showErrorToast = true)
            } else {
                syncPublicServersState(showErrorToast = true)
            }
        }
    }

    private suspend fun syncPublicServersState(showErrorToast: Boolean = false) {
        val summary = SupabaseMessagingManager.syncPublicServersOnly()
        if (summary.removedSelectedServer) {
            LauncherManager.stopService(app)
        } else if (summary.updatedSelectedConnection && uiState.value.isRunning) {
            LauncherManager.restartService(app)
        }
        if (summary.serversChanged) {
            withContext(ioDispatcher) {
                cacheMutex.withLock { groupDataCache.remove(AppConfig.PUBLIC_SERVERS_GROUP_ID) }
            }
            setupGroupTab(forceRefresh = true).join()
        }
        if (showErrorToast && !summary.syncError.isNullOrBlank()) {
            toastError(getString(R.string.sync_servers_error_toast, summary.syncError))
        }
        val effectivePub = withContext(ioDispatcher) { MmkvManager.getSelectedEffectiveQuotaState() }
        _uiState.update {
            it.copy(
                selectedGuid = getSelectServer(),
                totalUsedBytes = effectivePub.usedBytes,
                quotaBytes = effectivePub.quotaBytes,
                quotaLabel = effectivePub.quotaLabel,
                selectedServerExpiresAtMillis = effectivePub.expiresAtMillis,
                selectedServerIsPublic = effectivePub.isPublic,
            )
        }
    }

    private suspend fun syncMessagingAndAdminStatus(showErrorToast: Boolean = false) {
        val email = withContext(ioDispatcher) { MmkvManager.getSignedInEmail() } ?: return
        val verifiedAdmin = SupabaseMessagingManager.verifyIsAdminRpc(email)
        val summary = SupabaseMessagingManager.syncAllForUser(app, postNotifications = false)
        if (summary.removedSelectedServer) {
            LauncherManager.stopService(app)
        } else if (summary.updatedSelectedConnection && uiState.value.isRunning) {
            LauncherManager.restartService(app)
        }
        val quotaExhausted = withContext(ioDispatcher) { MmkvManager.isQuotaExhausted() }
        if (quotaExhausted && uiState.value.isRunning) {
            LauncherManager.stopService(app)
            toastError(R.string.error_quota_exceeded)
        }
        if (summary.serversChanged) {
            withContext(ioDispatcher) {
                cacheMutex.withLock { groupDataCache.clear() }
            }
            setupGroupTab(forceRefresh = true).join()
        }
        if (showErrorToast && !summary.syncError.isNullOrBlank()) {
            toastError(getString(R.string.sync_servers_error_toast, summary.syncError))
        }
        val effective = withContext(ioDispatcher) { MmkvManager.getSelectedEffectiveQuotaState() }
        _uiState.update {
            it.copy(
                selectedGuid = getSelectServer(),
                isAdmin = AdminPrivacy.isVerifiedAdmin(email, verifiedAdmin),
                unreadMessagesCount = summary.unreadCount,
                totalUsedBytes = effective.usedBytes,
                quotaBytes = effective.quotaBytes,
                quotaLabel = effective.quotaLabel,
                selectedServerExpiresAtMillis = effective.expiresAtMillis,
                selectedServerIsPublic = effective.isPublic,
            )
        }
    }

    private fun requestServerRenewal(action: MainAction.RequestServerRenewal) {
        viewModelScope.launch {
            val email = withContext(ioDispatcher) { MmkvManager.getSignedInEmail() }.orEmpty()
            if (email.isBlank()) {
                toastError(R.string.login_error_no_account)
                return@launch
            }
            when (val result = SupabaseMessagingManager.submitRenewalRequest(email, action.serverName)) {
                MessagingOpResult.Success -> {
                    toastSuccess(R.string.toast_renewal_request_sent)
                    syncMessagingAndAdminStatus()
                }

                is MessagingOpResult.Error -> toastError(result.message)
            }
        }
    }

    fun signInWithGoogleAccount(email: String, displayName: String? = null) {
        val cleanEmail = email.trim()
        if (cleanEmail.isEmpty()) {
            toastError(R.string.login_error_no_account)
            _uiState.update { it.copy(authError = getString(R.string.login_error_no_account)) }
            return
        }
        val resolvedName = AdminPrivacy.resolveRealDisplayName(displayName, cleanEmail)
        CloudSyncManager.beginSignInRestore()
        _uiState.update { it.copy(isAuthLoading = true, authError = null) }
        viewModelScope.launch {
            try {
                val result = CloudSyncManager.restoreFromCloud(app, cleanEmail)
                withContext(ioDispatcher) {
                    MmkvManager.setSignedInAccount(cleanEmail, resolvedName)
                }
                val verifiedAdmin = SupabaseMessagingManager.verifyIsAdminRpc(cleanEmail)
                val isVerifiedAdmin = AdminPrivacy.isVerifiedAdmin(cleanEmail, verifiedAdmin)
                if (isVerifiedAdmin) {
                    com.myintplus.update.AppUpdateManager.clearLockForVerifiedAdmin(app)
                } else {
                    com.myintplus.update.AppUpdateManager.checkForUpdates(
                        context = app,
                        userEmail = cleanEmail,
                        force = true,
                    )
                }
                val syncSummary = SupabaseMessagingManager.syncAllForUser(app, postNotifications = false)
                MessageSyncWorker.schedule(app)
                ThemeManager.refresh()
                refreshUiSettings()
                withContext(ioDispatcher) {
                    cacheMutex.withLock { groupDataCache.clear() }
                }
                setupGroupTab(forceRefresh = true).join()
                initialize()
                val effective = withContext(ioDispatcher) { MmkvManager.getSelectedEffectiveQuotaState() }
                _uiState.update {
                    it.copy(
                        isSignedIn = true,
                        userEmail = cleanEmail,
                        userDisplayName = resolvedName,
                        isAuthLoading = false,
                        authError = null,
                        totalUsedBytes = effective.usedBytes,
                        quotaBytes = effective.quotaBytes,
                        quotaLabel = effective.quotaLabel,
                        selectedServerExpiresAtMillis = effective.expiresAtMillis,
                        selectedServerIsPublic = effective.isPublic,
                        isAdmin = isVerifiedAdmin,
                        unreadMessagesCount = syncSummary.unreadCount,
                    )
                }
                if (result is CloudSyncResult.Error) {
                    LogUtil.w(AppConfig.TAG, "CloudSync restore error after sign-in: ${result.message}")
                }
                if (!syncSummary.syncError.isNullOrBlank()) {
                    toastError(getString(R.string.sync_servers_error_toast, syncSummary.syncError))
                }
            } finally {
                CloudSyncManager.endSignInRestore()
            }
        }
    }

    private var fastestScanJob: Job? = null

    private fun toggleFavoriteServer(profile: ProfileItem) {
        val key = ServerListOrganizer.favoriteKey(profile)
        val nowFav = MmkvManager.toggleFavoriteServerKey(key)
        viewModelScope.launch(ioDispatcher) {
            cacheMutex.withLock {
                groupDataCache.remove(AppConfig.FAVORITE_SERVERS_GROUP_ID)
            }
            val currentGroups = _uiState.value.groups
            currentGroups.forEach { group ->
                val servers = loadGroup(group.id, forceRefresh = group.id == AppConfig.FAVORITE_SERVERS_GROUP_ID)
                updateGroupUi(group.id, servers)
            }
        }
        val msgRes = if (nowFav) R.string.favorite_added_toast else R.string.favorite_removed_toast
        toast(getString(msgRes))
    }

    private fun cancelFastestServerScan() {
        fastestScanJob?.cancel()
        fastestScanJob = null
        _uiState.update { it.copy(isScanningFastestServer = false) }
    }

    private fun selectFastestServer(fallbackGuid: String) {
        fastestScanJob?.cancel()
        _uiState.update { it.copy(isScanningFastestServer = true) }
        fastestScanJob = viewModelScope.launch {
            try {
                val now = System.currentTimeMillis()
                val candidates = withContext(ioDispatcher) {
                    val allGuids = (MmkvManager.decodeAllServerList() +
                        MmkvManager.decodeServerList(AppConfig.PUBLIC_SERVERS_GROUP_ID)).distinct()
                    allGuids.mapNotNull { guid ->
                        val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
                        if (profile.isExpired(now)) return@mapNotNull null
                        val host = profile.server?.trim().orEmpty()
                        val port = profile.serverPort?.trim()?.toIntOrNull() ?: 0
                        if (host.isEmpty() || port !in 1..65535) return@mapNotNull null
                        Triple(guid, profile.remarks, host to port)
                    }
                }
                if (candidates.isEmpty()) {
                    updateSelectedGuid(fallbackGuid)
                    toast(getString(R.string.fastest_server_none_responded))
                    return@launch
                }
                // Parallel TCP connect latency probe (NEVER calls record_public_server_usage!)
                val results = withContext(ioDispatcher) {
                    kotlinx.coroutines.coroutineScope {
                        val deferreds = candidates.map { (guid, name, hostPort) ->
                            async {
                                val latency = probeTcpLatencyMs(hostPort.first, hostPort.second)
                                Triple(guid, name, latency)
                            }
                        }
                        deferreds.mapNotNull { def ->
                            runCatching { def.await() }.getOrNull()
                        }
                    }
                }
                val best = results
                    .filter { it.third in 1L..5_000L }
                    .minByOrNull { it.third }
                if (best != null) {
                    updateSelectedGuid(best.first)
                    toast(getString(R.string.fastest_server_selected_toast, best.second, best.third))
                } else {
                    updateSelectedGuid(fallbackGuid)
                    toast(getString(R.string.fastest_server_none_responded))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "Fastest server scan failed", e)
                updateSelectedGuid(fallbackGuid)
                toast(getString(R.string.fastest_server_none_responded))
            } finally {
                _uiState.update { it.copy(isScanningFastestServer = false) }
            }
        }
    }

    private fun probeTcpLatencyMs(host: String, port: Int, timeoutMs: Int = 1800): Long {
        return try {
            val startNs = System.nanoTime()
            java.net.Socket().use { socket ->
                socket.connect(java.net.InetSocketAddress(host, port), timeoutMs)
            }
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            elapsedMs.coerceAtLeast(1L)
        } catch (_: Exception) {
            -1L
        }
    }

    private fun updateDisplayName(newDisplayName: String) {
        val email = _uiState.value.userEmail ?: MmkvManager.getSignedInEmail() ?: return
        val realName = AdminPrivacy.resolveRealDisplayName(newDisplayName, email)
        if (realName.isBlank()) {
            toastError(R.string.display_name_invalid_toast)
            return
        }
        viewModelScope.launch {
            val result = SupabaseMessagingManager.updateUserDisplayName(realName)
            if (result is com.myintplus.handler.MessagingOpResult.Success) {
                _uiState.update { it.copy(userDisplayName = realName) }
                toast(getString(R.string.display_name_saved_toast))
            } else if (result is com.myintplus.handler.MessagingOpResult.Error) {
                _uiState.update { it.copy(userDisplayName = realName) }
                toast(getString(R.string.display_name_saved_toast))
            }
        }
    }

    private fun toggleSpeedTest() {
        val activeJob = speedTestJob
        if (activeJob != null && activeJob.isActive) {
            activeJob.cancel()
            speedTestJob = null
            _uiState.update {
                it.copy(speedTest = it.speedTest.copy(phase = SpeedTestPhase.IDLE))
            }
            return
        }

        _uiState.update {
            it.copy(
                speedTest = SpeedTestProgress(
                    phase = SpeedTestPhase.PING,
                    pingMs = null,
                    downloadMbps = null,
                    uploadMbps = null,
                    errorMessage = null,
                )
            )
        }
        lateinit var launchedJob: Job
        launchedJob = viewModelScope.launch {
            try {
                SpeedTestEngine.runSpeedTest { progress ->
                    if (speedTestJob === launchedJob && launchedJob.isActive) {
                        _uiState.update { it.copy(speedTest = progress) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (speedTestJob === launchedJob) {
                    _uiState.update {
                        it.copy(
                            speedTest = it.speedTest.copy(
                                phase = SpeedTestPhase.ERROR,
                                errorMessage = getString(R.string.speed_test_error_timeout),
                            )
                        )
                    }
                }
            } finally {
                if (speedTestJob === launchedJob) {
                    speedTestJob = null
                }
            }
        }
        speedTestJob = launchedJob
    }

    private fun signOut() {
        speedTestJob?.cancel()
        speedTestJob = null
        messagingSyncJob?.cancel()
        messagingSyncJob = null
        MessageSyncWorker.cancel(app)
        val wasRunning = uiState.value.isRunning
        _uiState.update { it.copy(isAuthLoading = true) }
        viewModelScope.launch {
            withContext(ioDispatcher) {
                if (wasRunning) {
                    kotlinx.coroutines.delay(150L)
                }
                CloudSyncManager.flushBackupBeforeLogout()
                CloudSyncManager.signOut()
                MmkvManager.setUserQuotaBytes(null)
                MmkvManager.setRemoteUsedBytes(0L)
                com.myintplus.update.AppUpdateManager.onUserSignedOut(app)
            }
            val effectiveSignedOut = withContext(ioDispatcher) { MmkvManager.getSelectedEffectiveQuotaState() }
            _uiState.update {
                it.copy(
                    isSignedIn = false,
                    userEmail = null,
                    userDisplayName = null,
                    isAuthLoading = false,
                    authError = null,
                    totalUsedBytes = effectiveSignedOut.usedBytes,
                    quotaBytes = effectiveSignedOut.quotaBytes,
                    quotaLabel = effectiveSignedOut.quotaLabel,
                    selectedServerExpiresAtMillis = effectiveSignedOut.expiresAtMillis,
                    selectedServerIsPublic = effectiveSignedOut.isPublic,
                    speedTest = SpeedTestProgress(),
                    isAdmin = false,
                    unreadMessagesCount = 0,
                )
            }
        }
    }

    fun refreshTrafficUsageSnapshot() {
        viewModelScope.launch(ioDispatcher) {
            MmkvManager.syncServerAffStorage()
            val effective = MmkvManager.getSelectedEffectiveQuotaState()
            val snapshot = cacheMutex.withLock {
                groupDataCache.mapValues { (_, servers) ->
                    servers.map { server ->
                        val latestUsed = MmkvManager.getServerUsedBytes(server.guid)
                        if (latestUsed == server.usedBytes) server else server.copy(usedBytes = latestUsed)
                    }
                }.also { updated ->
                    groupDataCache.putAll(updated)
                }
            }
            snapshot.forEach { (groupId, updatedServers) ->
                val keyword = uiState.value.searchQuery.trim()
                val filteredServers = applyKeywordFilter(updatedServers, keyword)
                mutableServerGroupState(groupId).value = ServerGroupUiState(
                    servers = filteredServers,
                    rows = buildServerRows(groupId, filteredServers),
                    isFiltered = keyword.isNotEmpty()
                )
            }
            _uiState.update {
                it.copy(
                    totalUsedBytes = effective.usedBytes,
                    quotaBytes = effective.quotaBytes,
                    quotaLabel = effective.quotaLabel,
                    selectedServerExpiresAtMillis = effective.expiresAtMillis,
                    selectedServerIsPublic = effective.isPublic,
                )
            }
            if (MmkvManager.isSignedIn()) {
                SupabaseMessagingManager.syncUserProfileToCloud(force = false)
            }
        }
    }

    // ---------- Group & server loading ----------
    private suspend fun buildServersCache(guids: List<String>): List<ServersCache> =
        guids.mapNotNull { guid ->
            currentCoroutineContext().ensureActive()
            val profile = decodeServerConfig(guid) ?: return@mapNotNull null
            val affiliation = decodeAffiliationInfo(guid)
            ServersCache(
                guid = guid,
                profile = profile.copy(),
                testDelayMillis = affiliation?.testDelayMillis ?: 0L,
                usedBytes = affiliation?.usedBytes?.coerceAtLeast(0L) ?: 0L,
            )
        }

    private suspend fun loadGroup(
        groupId: String,
        forceRefresh: Boolean = false
    ): List<ServersCache> {
        val loadMutex = groupLoadMutexes.computeIfAbsent(groupId) { Mutex() }
        return loadMutex.withLock {
            if (!forceRefresh) {
                cacheMutex.withLock { groupDataCache[groupId]?.let { return@withLock it } }
            }
            val servers = buildServersCache(getServerGuidList(groupId))
            currentCoroutineContext().ensureActive()
            cacheMutex.withLock { groupDataCache[groupId] = servers }
            servers
        }
    }

    private fun applyKeywordFilter(servers: List<ServersCache>, keyword: String): List<ServersCache> {
        if (keyword.isEmpty()) return servers
        val regex = try {
            Regex(keyword, RegexOption.IGNORE_CASE)
        } catch (_: PatternSyntaxException) {
            return servers
        }
        return servers.filter { cache ->
            cache.profile.remarks.matchesPattern(regex, keyword)
        }
    }

    private fun updateGroupUi(groupId: String, servers: List<ServersCache>) {
        val keyword = uiState.value.searchQuery.trim()
        val sortedServers = ServerListOrganizer.sortServers(servers)
        val filteredServers = applyKeywordFilter(sortedServers, keyword)
        mutableServerGroupState(groupId).value = ServerGroupUiState(
            servers = filteredServers,
            rows = buildServerRows(groupId, filteredServers),
            isFiltered = keyword.isNotEmpty()
        )
    }

    private fun buildServerRows(groupId: String, servers: List<ServersCache>): List<ServerRowUiModel> {
        val sorted = ServerListOrganizer.sortServers(servers)
        val badges = ServerListOrganizer.computeDuplicateBadges(sorted)
        val favKeys = MmkvManager.getFavoriteServerKeys()
        return sorted.map { server ->
            buildServerRowUiModel(
                server = server,
                duplicateIndexBadge = badges[server.guid],
                isFavorite = ServerListOrganizer.isFavorite(server.profile, favKeys),
            )
        }
    }

    private fun resolveSelectedGroup(groups: List<GroupMapItem>): String {
        val current = uiState.value.selectedGroupId
        val resolved = when {
            groups.isEmpty() -> ""
            groups.any { it.id == current } -> current
            else -> groups.first().id
        }
        if (resolved != current) {
            setSelectedSubscriptionId(resolved)
        }
        return resolved
    }

    private fun radialPreloadOrder(groups: List<GroupMapItem>, selectedIndex: Int): List<String> {
        if (groups.isEmpty()) return emptyList()
        val result = ArrayList<String>((groups.size - 1).coerceAtLeast(0))
        for (distance in 1 until groups.size) {
            val right = selectedIndex + distance
            val left = selectedIndex - distance
            if (right in groups.indices) result += groups[right].id
            if (left in groups.indices) result += groups[left].id
        }
        return result
    }

    fun setupGroupTab(forceRefresh: Boolean = false): Job {
        setupGroupJob?.cancel()
        preloadJob?.cancel()
        selectedGroupLoadJob?.cancel()

        return viewModelScope.launch(ioDispatcher) {
            try {
                if (forceRefresh) {
                    cacheMutex.withLock { groupDataCache.clear() }
                }
                val groups = getSubscriptions().map {
                    GroupMapItem(
                        id = it.guid,
                        remarks = it.subscription.remarks,
                    )
                }
                val selectedGroup = resolveSelectedGroup(groups)
                val validIds = groups.mapTo(HashSet()) { it.id }
                groupUiFlows.keys.removeAll { it !in validIds }
                groupServerFlows.keys.removeAll { it !in validIds }
                groupLoadMutexes.keys.removeAll { it !in validIds }

                val effective = MmkvManager.getSelectedEffectiveQuotaState()
                _uiState.update {
                    it.copy(
                        groups = groups,
                        selectedGroupId = selectedGroup,
                        selectedGuid = getSelectServer(),
                        totalUsedBytes = effective.usedBytes,
                        quotaBytes = effective.quotaBytes,
                        quotaLabel = effective.quotaLabel,
                        selectedServerExpiresAtMillis = effective.expiresAtMillis,
                        selectedServerIsPublic = effective.isPublic,
                    )
                }
                groups.forEach { mutableServerGroupState(it.id) }

                if (groups.isEmpty()) {
                    cacheMutex.withLock { groupDataCache.clear() }
                    return@launch
                }

                val selectedServers = loadGroup(selectedGroup, forceRefresh)
                updateGroupUi(selectedGroup, selectedServers)

                if (!initialPageReady.isCompleted) {
                    initialPageReady.complete(Unit)
                }

                val selectedIndex =
                    groups.indexOfFirst { it.id == selectedGroup }.coerceAtLeast(0)
                val preloadOrder = radialPreloadOrder(groups, selectedIndex)
                preloadJob = viewModelScope.launch(preloadDispatcher) {
                    preloadOrder.forEach { groupId ->
                        ensureActive()
                        delay(32)
                        val servers = loadGroup(groupId, forceRefresh)
                        updateGroupUi(groupId, servers)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to set up group tabs", error)
            } finally {
                if (!initialPageReady.isCompleted) {
                    initialPageReady.complete(Unit)
                }
            }
        }.also { setupGroupJob = it }
    }

    // ---------- Business actions (coroutine-based) ----------
    private fun importClipboardAsync() {
        try {
            val text = Utils.getClipboard(app)
            importBatchConfig(text)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to import config from clipboard", e)
            toastError(R.string.toast_failure)
        }
    }

    private fun importBatchConfig(configText: String) {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    val (count, countSub) = importBatchConfigFromText(
                        configText, uiState.value.selectedGroupId, true
                    )
                    when {
                        count > 0 -> {
                            toast(getString(R.string.title_import_config_count, count))
                            setupGroupTab(forceRefresh = true)
                        }

                        countSub > 0 -> setupGroupTab(forceRefresh = true)
                        else -> toastError(R.string.toast_failure)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Failed to import batch config", e)
                    toastError(R.string.toast_failure)
                }
            }
        }
    }

    fun subscriptionIdChanged(id: String) {
        if (_uiState.value.groups.none { it.id == id }) return
        mutableServerGroupState(id)
        if (uiState.value.selectedGroupId != id) {
            setSelectedSubscriptionId(id)
            _uiState.update { it.copy(selectedGroupId = id) }
        }
        selectedGroupLoadJob?.cancel()
        selectedGroupLoadJob = viewModelScope.launch(ioDispatcher) {
            try {
                updateGroupUi(id, loadGroup(id))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to load selected group: $id", error)
            }
        }
    }

    fun filterConfig(keyword: String) {
        if (keyword == uiState.value.searchQuery) return
        savedStateHandle[SEARCH_QUERY_KEY] = keyword
        _uiState.update { it.copy(searchQuery = keyword) }
        filterJob?.cancel()
        filterJob = viewModelScope.launch(defaultDispatcher) {
            delay(300)
            val snapshot = cacheMutex.withLock { groupDataCache.toMap() }
            ensureActive()
            snapshot.forEach { (groupId, servers) ->
                ensureActive()
                updateGroupUi(groupId, servers)
            }
        }
    }

    fun updateSelectedGuid(guid: String) {
        setSelectServer(guid)
        val effective = MmkvManager.getSelectedEffectiveQuotaState(guid)
        _uiState.update {
            it.copy(
                selectedGuid = guid,
                totalUsedBytes = effective.usedBytes,
                quotaBytes = effective.quotaBytes,
                quotaLabel = effective.quotaLabel,
                selectedServerExpiresAtMillis = effective.expiresAtMillis,
                selectedServerIsPublic = effective.isPublic,
            )
        }
    }

    fun refreshSelectedGuid() {
        val guid = getSelectServer()
        val effective = MmkvManager.getSelectedEffectiveQuotaState(guid)
        _uiState.update {
            it.copy(
                selectedGuid = guid,
                totalUsedBytes = effective.usedBytes,
                quotaBytes = effective.quotaBytes,
                quotaLabel = effective.quotaLabel,
                selectedServerExpiresAtMillis = effective.expiresAtMillis,
                selectedServerIsPublic = effective.isPublic,
            )
        }
    }

    fun removeServerAndRefresh(guid: String) {
        if (guid == uiState.value.selectedGuid && uiState.value.isRunning) {
            toast(R.string.toast_action_not_allowed)
            return
        }
        viewModelScope.launch(ioDispatcher) {
            val profile = decodeServerConfig(guid)
            if (profile?.isPublicServer == true || profile?.subscriptionId == AppConfig.PUBLIC_SERVERS_GROUP_ID) {
                toastError(R.string.public_server_readonly_toast)
                return@launch
            }
            val managedId = profile?.managedServerId
            SupabaseMessagingManager.markManagedServerDismissedLocally(managedId)
            removeServer(guid)
            cacheMutex.withLock { groupDataCache.clear() }
            setupGroupTab(forceRefresh = true).join()
        }
    }

    private fun moveServerStep(action: MainAction.MoveServerStep) {
        viewModelScope.launch {
            val targetGroup = withContext(ioDispatcher) {
                action.groupId.ifEmpty {
                    decodeServerConfig(action.guid)?.subscriptionId?.ifEmpty { AppConfig.DEFAULT_SUBSCRIPTION_ID }
                        ?: AppConfig.DEFAULT_SUBSCRIPTION_ID
                }
            }
            val updatedOrder = withContext(ioDispatcher) {
                val order = MmkvManager.moveServerStepInGroup(targetGroup, action.guid, action.delta)
                if (order != null) {
                    cacheMutex.withLock { groupDataCache.remove(targetGroup) }
                }
                order
            } ?: return@launch

            val servers = withContext(ioDispatcher) { loadGroup(targetGroup, forceRefresh = true) }
            updateGroupUi(targetGroup, servers)
            if (action.groupId != targetGroup) {
                setupGroupTab(forceRefresh = true)
            }
        }
    }

    private fun moveServer(action: MainAction.MoveServer) {
        val groupId = action.groupId
        val groupFlow = groupUiFlows[groupId] ?: return
        val current = groupFlow.value
        if (!current.canReorder(groupId, uiState.value.searchQuery)) return
        groupFlow.value = current.moveServer(action.fromGuid, action.toGuid) ?: return
        // Keep immediate D-pad feedback, but apply queued moves by GUID to the stored index.
        val previousPersistenceJob = serverOrderPersistenceJobs[groupId]
        serverOrderPersistenceJobs[groupId] = viewModelScope.launch {
            previousPersistenceJob?.join()
            val saved = withContext(ioDispatcher) {
                try {
                    val order = moveServerInGroup(groupId, action.fromGuid, action.toGuid)
                    cacheMutex.withLock {
                        val cached = groupDataCache.remove(groupId)?.associateBy { it.guid }
                        if (order != null && cached != null && order.size == cached.size && order.all(cached::containsKey)) {
                            groupDataCache[groupId] = order.map(cached::getValue)
                        }
                    }
                    order != null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    LogUtil.e(AppConfig.TAG, "Failed to save profile order for group: $groupId", error)
                    false
                }
            }
            if (serverOrderPersistenceJobs[groupId] == coroutineContext[Job]) {
                serverOrderPersistenceJobs.remove(groupId)
                if (!saved) setupGroupTab(forceRefresh = true)
            }
        }
    }

    // ---------- Testing ----------
    fun testCurrentServerRealPing() {
        if (!uiState.value.isRunning) return
        _uiState.update { it.copy(isTesting = true, status = MainStatus.Testing) }
        testCurrentServerRealPingService("")
    }

    private fun consumeLocateTarget(target: LocateTarget) {
        _uiState.update { state ->
            if (state.locateTarget == target) state.copy(locateTarget = null) else state
        }
    }

    // ---------- Running state ----------
    private fun updateRunningState(running: Boolean, clearTestingText: Boolean = true) {
        if (!running || clearTestingText) testRequests.invalidateCurrent()
        _uiState.update { state ->
            state.copy(
                isRunning = running,
                isTesting = testRequests.isTesting,
                status = if (!clearTestingText && state.isRunning == running) state.status
                else if (running) MainStatus.Connected else MainStatus.Disconnected
            )
        }
    }

    override fun onCleared() {
        setupGroupJob?.cancel()
        preloadJob?.cancel()
        selectedGroupLoadJob?.cancel()
        filterJob?.cancel()
        speedTestJob?.cancel()
        messagingSyncJob?.cancel()
        unregisterServiceReceiver()
        super.onCleared()
    }

    // ---------- Encapsulated Storage Helpers ----------
    private fun getSelectedSubscriptionId(): String =
        MmkvManager.decodeSettingsString(AppConfig.CACHE_SUBSCRIPTION_ID, "").orEmpty()

    private fun setSelectedSubscriptionId(id: String) {
        MmkvManager.encodeSettings(AppConfig.CACHE_SUBSCRIPTION_ID, id)
    }

    private fun getSelectServer(): String? =
        MmkvManager.getSelectServer()

    private fun setSelectServer(guid: String) {
        MmkvManager.setSelectServer(guid)
    }

    private fun getConfirmRemove(): Boolean =
        MmkvManager.decodeSettingsBool(AppConfig.PREF_CONFIRM_REMOVE, false)

    private fun getDoubleColumnDisplay(): Boolean =
        MmkvManager.decodeSettingsBool(AppConfig.PREF_DOUBLE_COLUMN_DISPLAY, false)

    private fun decodeServerConfig(guid: String): ProfileItem? =
        MmkvManager.decodeServerConfig(guid)

    private fun decodeAffiliationInfo(guid: String): ServerAffiliationInfo? =
        MmkvManager.decodeServerAffiliationInfo(guid)

    private fun removeServer(guid: String) =
        MmkvManager.removeServer(guid)

    private fun moveServerInGroup(groupId: String, fromGuid: String, toGuid: String) =
        MmkvManager.moveServerInGroup(groupId, fromGuid, toGuid)

    private fun initAssets() {
        SettingsManager.initAssets(app, app.assets)
    }

    private fun getSubscriptions(): List<SubscriptionCache> {
        val result = mutableListOf<SubscriptionCache>()
        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_GROUP_ALL_DISPLAY)) {
            result += SubscriptionCache(
                guid = "",
                subscription = SubscriptionItem().apply {
                    remarks = getString(R.string.filter_config_all)
                }
            )
        }
        val personalSubs = MmkvManager.decodeSubscriptions()
            .filter { it.guid != AppConfig.PUBLIC_SERVERS_GROUP_ID }
            .map { cache ->
                if (cache.guid == AppConfig.DEFAULT_SUBSCRIPTION_ID &&
                    (cache.subscription.remarks.isBlank() || cache.subscription.remarks.equals("Default", ignoreCase = true))
                ) {
                    cache.copy(
                        subscription = cache.subscription.copy(
                            remarks = getString(R.string.group_default_personal)
                        )
                    )
                } else {
                    cache
                }
            }
        if (personalSubs.isNotEmpty()) {
            result += personalSubs
        } else if (!MmkvManager.decodeSettingsBool(AppConfig.PREF_GROUP_ALL_DISPLAY)) {
            result += SubscriptionCache(
                guid = AppConfig.DEFAULT_SUBSCRIPTION_ID,
                subscription = SubscriptionItem().apply {
                    remarks = getString(R.string.group_default_personal)
                }
            )
        }
        result += SubscriptionCache(
            guid = AppConfig.FAVORITE_SERVERS_GROUP_ID,
            subscription = SubscriptionItem().apply {
                remarks = getString(R.string.tab_favorites)
            }
        )
        result += SubscriptionCache(
            guid = AppConfig.PUBLIC_SERVERS_GROUP_ID,
            subscription = SubscriptionItem().apply {
                remarks = getString(R.string.tab_public_servers)
            }
        )
        return result
    }

    private fun getServerGuidList(groupId: String): List<String> =
        when (groupId) {
            "" -> MmkvManager.decodeAllServerList()
            AppConfig.FAVORITE_SERVERS_GROUP_ID -> {
                val favKeys = MmkvManager.getFavoriteServerKeys()
                if (favKeys.isEmpty()) {
                    emptyList()
                } else {
                    val allGuids = (MmkvManager.decodeAllServerList() +
                        MmkvManager.decodeServerList(AppConfig.PUBLIC_SERVERS_GROUP_ID)).distinct()
                    allGuids.filter { guid ->
                        val profile = MmkvManager.decodeServerConfig(guid) ?: return@filter false
                        ServerListOrganizer.isFavorite(profile, favKeys)
                    }
                }
            }
            else -> MmkvManager.decodeServerList(groupId)
        }

    private fun importBatchConfigFromText(
        server: String?,
        subscriptionId: String,
        updateUI: Boolean
    ): Pair<Int, Int> = AngConfigManager.importBatchConfig(server, subscriptionId, updateUI)

    private fun testCurrentServerRealPingService(requestId: String) {
        MessageHelper.sendMsg2ServiceForResult(app, AppConfig.MSG_MEASURE_DELAY, requestId) { handled ->
            if (!handled) {
                viewModelScope.launch {
                    _uiState.update { it.copy(isTesting = false) }
                }
            }
        }
    }

    // ---------- Factory ----------
    class Factory(private val application: Application) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            if (modelClass.isAssignableFrom(MainViewModel::class.java)) {
                return MainViewModel(application, extras.createSavedStateHandle()) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }

    private companion object {
        const val SEARCH_QUERY_KEY = "main_search_query"
    }
}
