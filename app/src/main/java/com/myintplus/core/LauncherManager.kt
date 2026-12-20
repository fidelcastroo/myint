package com.myintplus.core

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import com.myintplus.AppConfig
import com.myintplus.R
import com.myintplus.extension.isComplexType
import com.myintplus.extension.toast
import com.myintplus.extension.toastError
import com.myintplus.handler.MmkvManager
import com.myintplus.handler.SettingsManager
import com.myintplus.helper.MessageHelper
import com.myintplus.root.RootManager
import com.myintplus.service.CoreProxyOnlyService
import com.myintplus.service.CoreRootService
import com.myintplus.service.CoreVpnService
import com.myintplus.update.AppUpdateManager
import com.myintplus.util.LogUtil
import com.myintplus.util.Utils

object LauncherManager {

    fun startServiceFromToggle(context: Context): Boolean {
        if (AppUpdateManager.isMandatoryUpdateLocked()) {
            context.toastError(R.string.update_error_blocked_vpn)
            return false
        }
        if (MmkvManager.getSelectServer().isNullOrEmpty()) {
            context.toast(R.string.app_tile_first_use)
            return false
        }
        try {
            startContextService(context)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "LauncherManager: ${e.message}", e)
            context.toast(e.message ?: e.javaClass.simpleName)
            return false
        }
        return true
    }

    fun startService(context: Context, guid: String? = null) {
        LogUtil.i(AppConfig.TAG, "LauncherManager: startService from ${context::class.java.simpleName}")

        if (guid != null) {
            MmkvManager.setSelectServer(guid)
        }

        try {
            startContextService(context)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "LauncherManager: ${e.message}", e)
            context.toast(e.message ?: e.javaClass.simpleName)
        }
    }

    fun stopService(context: Context) {
        //context.toast(R.string.toast_services_stop)
        MmkvManager.encodeSettings(AppConfig.PREF_VPN_SHOULD_STAY_CONNECTED, false)
        MmkvManager.encodeSettings(AppConfig.PREF_USER_MANUALLY_DISCONNECTED, true)
        MessageHelper.sendMsg2Service(context, AppConfig.MSG_STATE_STOP, "")
    }

    /** Restarts the active daemon without starting a stopped service. */
    fun restartService(context: Context) {
        if (AppUpdateManager.isMandatoryUpdateLocked()) {
            stopService(context)
            return
        }
        MessageHelper.sendMsg2Service(context, AppConfig.MSG_STATE_RESTART, "")
    }

    /** Restarts the active daemon, or delegates to the caller's permission-aware start flow. */
    fun restartServiceOrStart(context: Context, startIfStopped: () -> Unit) {
        if (AppUpdateManager.isMandatoryUpdateLocked()) {
            stopService(context)
            context.toastError(R.string.update_error_blocked_vpn)
            return
        }
        MessageHelper.sendMsg2ServiceForResult(context, AppConfig.MSG_STATE_RESTART, "") { handled ->
            if (!handled) startIfStopped()
        }
    }

    @Throws(Exception::class)
    private fun startContextService(context: Context) {
        if (AppUpdateManager.isMandatoryUpdateLocked()) {
            LogUtil.w(AppConfig.TAG, "LauncherManager: Mandatory update lock active, blocking start")
            error(context.getString(R.string.update_error_blocked_vpn))
        }
        // Note: isRunning check is removed here to avoid loading Native libraries in the UI process.
        // The check is performed in CoreServiceManager when the service starts in the daemon process.

        val guid = MmkvManager.getSelectServer()
            ?: run {
                LogUtil.e(AppConfig.TAG, "LauncherManager: No server selected")
                error(context.getString(R.string.app_tile_first_use))
            }

        val config = MmkvManager.decodeServerConfig(guid)
            ?: run {
                LogUtil.e(AppConfig.TAG, "LauncherManager: Failed to decode server config")
                error(context.getString(R.string.toast_config_file_invalid))
            }

        if (config.isExpired()) {
            LogUtil.w(AppConfig.TAG, "LauncherManager: Selected server is expired")
            error(context.getString(R.string.error_server_expired))
        }

        if (MmkvManager.isQuotaExhausted()) {
            LogUtil.w(AppConfig.TAG, "LauncherManager: User quota exhausted")
            error(context.getString(R.string.error_quota_exceeded))
        }

        if (!config.configType.isComplexType()
            && !Utils.isValidUrl(config.server)
            && !Utils.isPureIpAddress(config.server.orEmpty())
        ) {
            LogUtil.e(AppConfig.TAG, "LauncherManager: Invalid server configuration")
            error(context.getString(R.string.toast_config_file_invalid))
        }

        SettingsManager.refreshRuntimeSocksPort()

        if (config.insecure == true && config.pinnedCA256.isNullOrEmpty()) {
            context.toastError(R.string.toast_allow_insecure_deprecated)
            Utils.setClipboard(context, context.getString(R.string.toast_allow_insecure_deprecated))
        }

        context.toast(R.string.toast_services_start)

        val isRootMode = SettingsManager.isRootMode()
        if (isRootMode && !RootManager.isRootAvailable()) {
            LogUtil.e(AppConfig.TAG, "LauncherManager: root mode requires root but none available")
            error(context.getString(R.string.toast_root_required))
        }

        val intent = if (isRootMode) {
            LogUtil.i(AppConfig.TAG, "LauncherManager: Starting Root service")
            Intent(context.applicationContext, CoreRootService::class.java)
        } else if (SettingsManager.isVpnMode()) {
            LogUtil.i(AppConfig.TAG, "LauncherManager: Starting VPN service")
            Intent(context.applicationContext, CoreVpnService::class.java)
        } else {
            LogUtil.i(AppConfig.TAG, "LauncherManager: Starting Proxy service")
            Intent(context.applicationContext, CoreProxyOnlyService::class.java)
        }

        try {
            MmkvManager.encodeSettings(AppConfig.PREF_VPN_SHOULD_STAY_CONNECTED, true)
            MmkvManager.encodeSettings(AppConfig.PREF_USER_MANUALLY_DISCONNECTED, false)
            ContextCompat.startForegroundService(context, intent)
        } catch (e: SecurityException) {
            LogUtil.e(AppConfig.TAG, "LauncherManager: Missing permission to start foreground service", e)
            throw IllegalStateException(e.message ?: e.javaClass.simpleName, e)
        } catch (e: RuntimeException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e.javaClass.name == "android.app.ForegroundServiceStartNotAllowedException"
            ) {
                LogUtil.e(AppConfig.TAG, "LauncherManager: Foreground service start not allowed", e)
                throw IllegalStateException(e.message ?: e.javaClass.simpleName, e)
            }
            throw e
        }
    }
}
