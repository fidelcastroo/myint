package com.myintplus.ui.mobile.main

import android.accounts.AccountManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.myintplus.AppConfig
import com.myintplus.R
import com.myintplus.core.LauncherManager
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.enums.EConfigType
import com.myintplus.enums.PermissionType
import com.myintplus.extension.toast
import com.myintplus.extension.toastError
import com.myintplus.handler.AdminPrivacy
import com.myintplus.handler.MmkvManager
import com.myintplus.handler.SettingsChangeManager
import com.myintplus.handler.SettingsManager
import com.myintplus.service.InternetBlockVpnService
import com.myintplus.ui.mobile.AdminPanelActivity
import com.myintplus.ui.mobile.InternetBlockerActivity
import com.myintplus.ui.mobile.base.HelperBaseComponentActivity
import com.myintplus.ui.mobile.MessagesActivity
import com.myintplus.vm.MainViewModel
import com.myintplus.ui.mobile.auth.LoginScreen
import com.myintplus.ui.mobile.server.ProfileEditorResult
import com.myintplus.ui.mobile.server.ServerCustomConfigActivity
import com.myintplus.ui.mobile.server.ServerGroupActivity
import com.myintplus.ui.mobile.server.ServerHttpActivity
import com.myintplus.ui.mobile.server.ServerHysteria2Activity
import com.myintplus.ui.mobile.server.ServerMasqueActivity
import com.myintplus.ui.mobile.server.ServerProxyChainActivity
import com.myintplus.ui.mobile.server.ServerShadowsocksActivity
import com.myintplus.ui.mobile.server.ServerSocksActivity
import com.myintplus.ui.mobile.server.ServerTrojanActivity
import com.myintplus.ui.mobile.server.ServerVlessActivity
import com.myintplus.ui.mobile.server.ServerVmessActivity
import com.myintplus.ui.mobile.server.ServerWireguardActivity
import com.myintplus.ui.mobile.SettingsActivity
import com.myintplus.ui.mobile.main.component.MainDestination
import com.myintplus.ui.mobile.main.component.MainScreen
import com.myintplus.ui.mobile.update.ForcedUpdateScreen
import com.myintplus.update.AppUpdateManager
import com.myintplus.update.UpdateUiState
import com.myintplus.util.LogUtil
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

open class MainActivity : HelperBaseComponentActivity() {

    protected val mainViewModel: MainViewModel by viewModels {
        MainViewModel.Factory(application)
    }

    private var hasPerformedInitialUpdateCheck = false

    private val chooseGoogleAccountLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val accountName = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
                if (!accountName.isNullOrBlank()) {
                    mainViewModel.signInWithGoogleAccount(accountName)
                } else {
                    toastError(R.string.login_error_no_account)
                }
            }
        }

    private val requestVpnPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == RESULT_OK) startV2Ray()
        }

    private val profileEditorLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val data = result.data ?: return@registerForActivityResult
            val action = data.getStringExtra(ProfileEditorResult.EXTRA_ACTION)
                ?: return@registerForActivityResult
            if (action != ProfileEditorResult.ACTION_SAVED &&
                action != ProfileEditorResult.ACTION_DELETED
            ) return@registerForActivityResult
            val restartService = data.getBooleanExtra(
                ProfileEditorResult.EXTRA_RESTART_SERVICE, false
            )
            val selectedProfileSaved = action == ProfileEditorResult.ACTION_SAVED &&
                    data.getStringExtra(ProfileEditorResult.EXTRA_GUID) == mainViewModel.uiState.value.selectedGuid
            mainViewModel.onAction(MainAction.RefreshGroups)
            if (restartService || selectedProfileSaved) LauncherManager.restartService(this)
        }

    private val settingsActivityLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            val restartService = SettingsChangeManager.consumeRestartService()
            val refreshGroups = SettingsChangeManager.consumeSetupGroupTab()
            mainViewModel.refreshUiSettings()
            mainViewModel.onAction(MainAction.RefreshMessagingState)
            if (refreshGroups) mainViewModel.onAction(MainAction.RefreshGroups)
            if (restartService) LauncherManager.restartService(this)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mainViewModel.onAction(MainAction.Initialize)
        handleDeepLinkIntent(intent)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                val signedInEmail = MmkvManager.getSignedInEmail()
                if (!signedInEmail.isNullOrBlank()) {
                    AppUpdateManager.checkForUpdates(
                        context = this@MainActivity,
                        userEmail = signedInEmail,
                        force = !hasPerformedInitialUpdateCheck,
                    )
                    hasPerformedInitialUpdateCheck = true
                } else {
                    AppUpdateManager.clearLockForSignedOut(this@MainActivity)
                }
                mainViewModel.refreshTrafficUsageSnapshot()
                mainViewModel.onAction(MainAction.RefreshMessagingState)

                while (true) {
                    delay(AppUpdateManager.FOREGROUND_POLL_INTERVAL_MS)
                    val activeEmail = MmkvManager.getSignedInEmail()
                    if (activeEmail.isNullOrBlank()) {
                        AppUpdateManager.clearLockForSignedOut(this@MainActivity)
                        continue
                    }
                    val state = mainViewModel.uiState.value
                    val isAdmin = AdminPrivacy.isVerifiedAdmin(activeEmail, state.isAdmin) &&
                        MmkvManager.isAdminVerifiedForEmail(activeEmail)
                    if (!isAdmin) {
                        AppUpdateManager.checkForUpdates(
                            context = this@MainActivity,
                            userEmail = activeEmail,
                            force = false,
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AppUpdateManager.onActivityResumed(this)
        mainViewModel.refreshTrafficUsageSnapshot()
    }

    override fun onStop() {
        super.onStop()
        com.myintplus.handler.SeasonalLauncherIconSync.syncNow(this)
        com.myintplus.handler.SeasonalLauncherIconSync.scheduleNextBoundary(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(AppConfig.EXTRA_REFRESH_AFTER_IMPORT, false)) {
            mainViewModel.onAction(MainAction.RefreshGroups)
        }
        handleDeepLinkIntent(intent)
    }

    private fun handleDeepLinkIntent(intent: Intent?) {
        val safeIntent = intent ?: return
        if (!safeIntent.getBooleanExtra(AppConfig.EXTRA_OPEN_MESSAGES, false)) return
        if (!mainViewModel.uiState.value.isSignedIn) return
        safeIntent.removeExtra(AppConfig.EXTRA_OPEN_MESSAGES)
        navigateTo(MainDestination.Messages)
    }

    private fun maybeRequestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_NOTIFICATION_PROMPT_SHOWN, false)) return
        MmkvManager.encodeSettings(AppConfig.PREF_NOTIFICATION_PROMPT_SHOWN, true)
        checkAndRequestPermission(PermissionType.POST_NOTIFICATIONS) {}
    }

    @Composable
    override fun ScreenContent() {
        val updateState by AppUpdateManager.uiState.collectAsStateWithLifecycle()
        val uiState by mainViewModel.uiState.collectAsStateWithLifecycle()
        val hasActiveSession = uiState.isSignedIn && !uiState.userEmail.isNullOrBlank()
        val isAdminAccount = hasActiveSession &&
            AdminPrivacy.isVerifiedAdmin(uiState.userEmail, uiState.isAdmin) &&
            MmkvManager.isAdminVerifiedForEmail(uiState.userEmail)
        if (hasActiveSession && !isAdminAccount && updateState !is UpdateUiState.Hidden) {
            ForcedUpdateScreen(
                state = updateState,
                onUpdateClick = { AppUpdateManager.startDownloadOrInstall(this) },
            )
            return
        }

        BackHandler { moveTaskToBack(false) }
        LaunchedEffect(uiState.isSignedIn) {
            if (uiState.isSignedIn) {
                maybeRequestNotificationPermissionIfNeeded()
                handleDeepLinkIntent(intent)
            }
        }
        if (!uiState.isSignedIn) {
            LoginScreen(
                isLoading = uiState.isAuthLoading,
                errorMessage = uiState.authError,
                onGoogleSignInClick = ::launchGoogleAccountPicker
            )
            return
        }
        MainContent(mainViewModel, ::handleMainAction, ::navigateTo)
    }

    @Composable
    protected open fun MainContent(
        mainViewModel: MainViewModel,
        onAction: (MainAction) -> Unit,
        onNavigate: (MainDestination) -> Unit
    ) {
        MainScreen(mainViewModel, onAction, onNavigate)
    }

    private fun isVerifiedAdmin(): Boolean {
        val state = mainViewModel.uiState.value
        return AdminPrivacy.isVerifiedAdmin(state.userEmail, state.isAdmin) &&
            MmkvManager.isAdminVerifiedForEmail(state.userEmail)
    }

    private fun handleMainAction(action: MainAction) {
        when (action) {
            MainAction.ToggleService -> handleFabAction()
            MainAction.TestCurrentServer -> handleLayoutTestClick()
            MainAction.ImportQRcode -> if (isVerifiedAdmin()) importQRcode() else toastError(R.string.toast_action_not_allowed)
            MainAction.ImportConfigLocal -> if (isVerifiedAdmin()) importConfigLocal() else toastError(R.string.toast_action_not_allowed)
            is MainAction.ImportManually -> if (isVerifiedAdmin()) importManually(action.type) else toastError(R.string.toast_action_not_allowed)
            MainAction.RestartService -> LauncherManager.restartServiceOrStart(this, ::requestServiceStart)
            MainAction.SignOut -> {
                LauncherManager.stopService(this)
                mainViewModel.onAction(MainAction.SignOut)
            }
            MainAction.Exit -> {
                LauncherManager.stopService(this)
                finishAndRemoveTask()
            }
            is MainAction.SelectServer -> setSelectServer(action.guid)
            is MainAction.ConnectServer -> connectServerFromCard(action.guid)
            is MainAction.EditServer -> {
                if (action.profile.isPublicServer || action.profile.subscriptionId == AppConfig.PUBLIC_SERVERS_GROUP_ID) {
                    toastError(R.string.public_server_readonly_toast)
                } else if (isVerifiedAdmin()) {
                    editServer(action.guid, action.profile)
                } else {
                    toastError(R.string.toast_action_not_allowed)
                }
            }
            else -> mainViewModel.onAction(action)
        }
    }

    private fun launchGoogleAccountPicker() {
        try {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                AccountManager.newChooseAccountIntent(
                    null,
                    null,
                    arrayOf("com.google"),
                    null,
                    null,
                    null,
                    null
                )
            } else {
                @Suppress("DEPRECATION")
                AccountManager.newChooseAccountIntent(
                    null,
                    null,
                    arrayOf("com.google"),
                    false,
                    null,
                    null,
                    null,
                    null
                )
            }
            chooseGoogleAccountLauncher.launch(intent)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to launch Google account picker", e)
            toastError(R.string.login_error_no_account)
        }
    }

    private fun navigateTo(destination: MainDestination) {
        val intent = when (destination) {
            MainDestination.InternetBlocker -> Intent(this, InternetBlockerActivity::class.java)
            MainDestination.Messages -> Intent(this, MessagesActivity::class.java)
            MainDestination.Settings -> Intent(this, SettingsActivity::class.java)
            MainDestination.AdminPanel -> {
                if (!isVerifiedAdmin()) {
                    toastError(R.string.error_admin_unauthorized)
                    return
                }
                Intent(this, AdminPanelActivity::class.java)
            }
        }
        settingsActivityLauncher.launch(intent)
    }

    private fun handleFabAction() {
        if (mainViewModel.uiState.value.isRunning) {
            LauncherManager.stopService(this)
        } else {
            requestServiceStart()
        }
    }

    private fun isSelectedServerExpired(): ProfileItem? {
        val guid = mainViewModel.uiState.value.selectedGuid ?: return null
        val profile = MmkvManager.decodeServerConfig(guid) ?: return null
        return profile.takeIf { it.isExpired() }
    }

    private fun expiredServerErrorRes(profile: ProfileItem?): Int =
        if (profile?.isPublicServer == true || profile?.subscriptionId == AppConfig.PUBLIC_SERVERS_GROUP_ID) {
            R.string.error_public_server_expired
        } else {
            R.string.error_server_expired
        }

    private fun requestServiceStart() {
        if (AppUpdateManager.isMandatoryUpdateLocked()) {
            toastError(R.string.update_error_blocked_vpn)
            return
        }
        if (MmkvManager.isQuotaExhausted()) {
            toastError(R.string.error_quota_exceeded)
            return
        }
        isSelectedServerExpired()?.let { expired ->
            toastError(expiredServerErrorRes(expired))
            return
        }
        if (!SettingsManager.isVpnMode()) {
            startV2Ray()
            return
        }
        continueVpnPermissionAndStart()
    }

    private fun continueVpnPermissionAndStart() {
        val intent = VpnService.prepare(this)
        if (intent == null) startV2Ray() else requestVpnPermission.launch(intent)
    }

    private fun handleLayoutTestClick() {
        if (mainViewModel.uiState.value.isRunning) {
            mainViewModel.testCurrentServerRealPing()
        }
    }

    private fun startV2Ray() {
        if (AppUpdateManager.isMandatoryUpdateLocked()) {
            toastError(R.string.update_error_blocked_vpn)
            return
        }
        if (MmkvManager.isQuotaExhausted()) {
            toastError(R.string.error_quota_exceeded)
            return
        }
        val guid = mainViewModel.uiState.value.selectedGuid
        if (guid.isNullOrEmpty()) {
            toast(R.string.title_file_chooser)
            return
        }
        val selectedProfile = MmkvManager.decodeServerConfig(guid)
        if (selectedProfile?.isExpired() == true) {
            toastError(expiredServerErrorRes(selectedProfile))
            return
        }
        if (Build.VERSION.SDK_INT >= 37
        ) {
            checkAndRequestPermission(PermissionType.ACCESS_LOCAL_NETWORK) {}
        }
        maybePromptIgnoreBatteryOptimizations()
        LauncherManager.startService(this)
    }

    private fun maybePromptIgnoreBatteryOptimizations() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_BATTERY_PROMPT_SHOWN, false)) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            MmkvManager.encodeSettings(AppConfig.PREF_BATTERY_PROMPT_SHOWN, true)
            return
        }
        MmkvManager.encodeSettings(AppConfig.PREF_BATTERY_PROMPT_SHOWN, true)
        try {
            val intent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                "package:$packageName".toUri()
            )
            startActivity(intent)
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "Battery optimization dialog unavailable", e)
        }
    }

    private fun importManually(createConfigType: Int) {
        val intent = when (createConfigType) {
            EConfigType.POLICYGROUP.value -> Intent(this, ServerGroupActivity::class.java)
            EConfigType.PROXYCHAIN.value -> Intent(this, ServerProxyChainActivity::class.java)
            EConfigType.VMESS.value -> Intent(this, ServerVmessActivity::class.java)
            EConfigType.VLESS.value -> Intent(this, ServerVlessActivity::class.java)
            EConfigType.SHADOWSOCKS.value -> Intent(this, ServerShadowsocksActivity::class.java)
            EConfigType.SOCKS.value -> Intent(this, ServerSocksActivity::class.java)
            EConfigType.HTTP.value -> Intent(this, ServerHttpActivity::class.java)
            EConfigType.TROJAN.value -> Intent(this, ServerTrojanActivity::class.java)
            EConfigType.WIREGUARD.value -> Intent(this, ServerWireguardActivity::class.java)
            EConfigType.HYSTERIA2.value -> Intent(this, ServerHysteria2Activity::class.java)
            EConfigType.MASQUE.value -> Intent(this, ServerMasqueActivity::class.java)
            else -> Intent(this, ServerHttpActivity::class.java).apply {
                putExtra("createConfigType", createConfigType)
            }
        }.apply {
            putExtra("subscriptionId", mainViewModel.uiState.value.selectedGroupId)
        }
        profileEditorLauncher.launch(intent)
    }

    private fun importQRcode() {
        launchQRCodeScanner { scanResult ->
            if (scanResult != null) {
                mainViewModel.onAction(MainAction.ImportBatchConfig(scanResult))
            }
        }
    }

    private fun importConfigLocal() {
        launchFileChooser { uri ->
            if (uri == null) return@launchFileChooser
            try {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                    mainViewModel.onAction(MainAction.ImportBatchConfig(reader.readText()))
                }
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to read content from URI", e)
            }
        }
    }

    private fun editServer(guid: String, profile: ProfileItem) {
        val activityClass = when (profile.configType) {
            EConfigType.CUSTOM, EConfigType.CUSTOM_OUTBOUND -> ServerCustomConfigActivity::class.java
            EConfigType.POLICYGROUP -> ServerGroupActivity::class.java
            EConfigType.PROXYCHAIN -> ServerProxyChainActivity::class.java
            EConfigType.VMESS -> ServerVmessActivity::class.java
            EConfigType.VLESS -> ServerVlessActivity::class.java
            EConfigType.SHADOWSOCKS -> ServerShadowsocksActivity::class.java
            EConfigType.SOCKS -> ServerSocksActivity::class.java
            EConfigType.HTTP -> ServerHttpActivity::class.java
            EConfigType.TROJAN -> ServerTrojanActivity::class.java
            EConfigType.WIREGUARD -> ServerWireguardActivity::class.java
            EConfigType.HYSTERIA2 -> ServerHysteria2Activity::class.java
            EConfigType.MASQUE -> ServerMasqueActivity::class.java
            else -> ServerHttpActivity::class.java
        }
        val intent = Intent(this, activityClass).apply {
            putExtra("guid", guid)
            putExtra("isRunning", mainViewModel.uiState.value.isRunning)
            putExtra("createConfigType", profile.configType.value)
            putExtra("subscriptionId", mainViewModel.uiState.value.selectedGroupId)
        }
        profileEditorLauncher.launch(intent)
    }

    private fun setSelectServer(guid: String) {
        val profile = MmkvManager.decodeServerConfig(guid)
        if (profile?.isExpired() == true) {
            toastError(expiredServerErrorRes(profile))
            return
        }
        val selected = mainViewModel.uiState.value.selectedGuid
        if (guid != selected) {
            mainViewModel.updateSelectedGuid(guid)
            LauncherManager.restartService(this)
        }
    }

    private fun connectServerFromCard(guid: String) {
        val profile = MmkvManager.decodeServerConfig(guid)
        if (profile?.isExpired() == true) {
            toastError(expiredServerErrorRes(profile))
            return
        }
        val wasSelected = mainViewModel.uiState.value.selectedGuid == guid
        if (!wasSelected) {
            mainViewModel.updateSelectedGuid(guid)
        }
        if (mainViewModel.uiState.value.isRunning) {
            if (!wasSelected) {
                LauncherManager.restartService(this)
            }
        } else {
            requestServiceStart()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_B) {
            moveTaskToBack(false)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}
