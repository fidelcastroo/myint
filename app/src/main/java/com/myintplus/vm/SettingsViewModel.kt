package com.myintplus.vm

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.net.toUri
import androidx.lifecycle.viewModelScope
import com.myintplus.AppConfig
import com.myintplus.R
import com.myintplus.core.LauncherManager
import com.myintplus.handler.CloudSyncManager
import com.myintplus.handler.MmkvManager
import com.myintplus.handler.MtuPreset
import com.myintplus.handler.MtuResolver
import com.myintplus.handler.SettingsManager
import com.myintplus.helper.MessageHelper
import com.myintplus.root.RootManager
import com.myintplus.util.LocalNetworkIpResolver
import com.myintplus.util.LogUtil
import com.myintplus.util.Utils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsViewModel(application: Application) : BaseViewModel(application) {

    private val _systemVpnSettingsAvailable = MutableStateFlow(false)
    val systemVpnSettingsAvailable: StateFlow<Boolean> = _systemVpnSettingsAvailable.asStateFlow()

    private val _isIgnoringBatteryOptimizations = MutableStateFlow(true)
    val isIgnoringBatteryOptimizations: StateFlow<Boolean> = _isIgnoringBatteryOptimizations.asStateFlow()

    private val _localLanIp = MutableStateFlow<String?>(null)
    val localLanIp: StateFlow<String?> = _localLanIp.asStateFlow()

    private val _socksPort = MutableStateFlow(AppConfig.PORT_SOCKS.toInt())
    val socksPort: StateFlow<Int> = _socksPort.asStateFlow()

    private val _httpPort = MutableStateFlow(AppConfig.PORT_SOCKS.toInt() + 1)
    val httpPort: StateFlow<Int> = _httpPort.asStateFlow()

    private val _mtuSummary = MutableStateFlow("")
    val mtuSummary: StateFlow<String> = _mtuSummary.asStateFlow()

    private val _lastCloudSyncMillis = MutableStateFlow(0L)
    val lastCloudSyncMillis: StateFlow<Long> = _lastCloudSyncMillis.asStateFlow()

    private val _isSignedIn = MutableStateFlow(false)
    val isSignedIn: StateFlow<Boolean> = _isSignedIn.asStateFlow()

    suspend fun refreshSystemVpnSettingsAvailability() {
        _systemVpnSettingsAvailable.value = withContext(Dispatchers.IO) {
            // Android exposes the VPN page, not a direct link to the Always-on VPN switch.
            Intent(Settings.ACTION_VPN_SETTINGS).resolveActivity(getApplication<Application>().packageManager) != null
        }
    }

    fun refreshBatteryOptimizationState() {
        val context = getApplication<Application>()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            _isIgnoringBatteryOptimizations.value = true
            return
        }
        val pm = context.getSystemService(PowerManager::class.java)
        _isIgnoringBatteryOptimizations.value = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    fun refreshLocalProxyState() {
        _socksPort.value = SettingsManager.getSocksPort()
        _httpPort.value = SettingsManager.getHttpPort()
        viewModelScope.launch {
            _localLanIp.value = withContext(Dispatchers.IO) {
                LocalNetworkIpResolver.resolveLocalIpv4Address()
            }
        }
    }

    fun refreshMtuState() {
        val app = getApplication<Application>()
        val preset = MtuResolver.getSelectedPreset()
        val effectiveMtu = MtuResolver.resolveEffectiveMtu(app, preset = preset)
        val presetLabel = when (preset) {
            MtuPreset.AUTO -> app.getString(R.string.mtu_preset_auto)
            MtuPreset.COMPATIBLE -> app.getString(R.string.mtu_preset_compatible)
            MtuPreset.STANDARD -> app.getString(R.string.mtu_preset_standard)
            MtuPreset.HIGH -> app.getString(R.string.mtu_preset_high)
            MtuPreset.CUSTOM -> app.getString(R.string.mtu_preset_custom)
        }
        _mtuSummary.value = app.getString(R.string.mtu_summary_format, presetLabel, effectiveMtu)
    }

    fun refreshCloudBackupState() {
        _isSignedIn.value = MmkvManager.isSignedIn()
        _lastCloudSyncMillis.value = MmkvManager.getLastCloudSyncMillis()
    }

    fun syncCloudBackupNow() {
        if (!MmkvManager.isSignedIn()) {
            toastError(R.string.cloud_sync_sign_in_required)
            return
        }
        launchLoading {
            val synced = CloudSyncManager.backupToCloudNow(showToast = false)
            refreshCloudBackupState()
            if (synced) {
                toastSuccess(R.string.cloud_sync_success_toast)
            } else {
                toastError(R.string.cloud_sync_failed_toast)
            }
        }
    }

    fun copyProxyValue(label: String, value: String) {
        val app = getApplication<Application>()
        Utils.setClipboard(app, value)
        toastSuccess(app.getString(R.string.local_proxy_copied_toast, label))
    }

    fun onAllowLanToggled(enabled: Boolean) {
        val app = getApplication<Application>()
        MmkvManager.encodeSettings(AppConfig.PREF_ALLOW_LAN, enabled)
        refreshLocalProxyState()
        LauncherManager.restartService(app)
    }

    fun onSocksUdpToggled(enabled: Boolean) {
        val app = getApplication<Application>()
        MmkvManager.encodeSettings(AppConfig.PREF_SOCKS_ENABLE_UDP, enabled)
        LauncherManager.restartService(app)
    }

    fun onKeepAliveWakeLockToggled(enabled: Boolean) {
        val app = getApplication<Application>()
        MmkvManager.encodeSettings(AppConfig.PREF_SOCKS_KEEP_ALIVE_WAKELOCK, enabled)
        MessageHelper.sendMsg2Service(app, AppConfig.MSG_SYNC_KEEP_ALIVE_LOCKS, "")
    }

    fun onHideVpnIconToggled(enabled: Boolean) {
        val app = getApplication<Application>()
        MmkvManager.encodeSettings(AppConfig.PREF_HIDE_VPN_ICON, enabled)
        MessageHelper.sendSyncVpnNotification(app, enabled)
    }

    fun requestIgnoreBatteryOptimizations(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        try {
            val intent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                "package:${context.packageName}".toUri()
            )
            context.startActivity(intent)
        } catch (error: Exception) {
            LogUtil.w(AppConfig.TAG, "Direct battery optimization prompt failed, opening settings", error)
            try {
                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (fallbackError: Exception) {
                LogUtil.e(AppConfig.TAG, "Cannot open battery optimization settings", fallbackError)
            }
        }
    }

    fun openSystemVpnSettings(context: Context) {
        try {
            context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
        } catch (error: ActivityNotFoundException) {
            reportSystemVpnSettingsFailure(error)
        } catch (error: SecurityException) {
            reportSystemVpnSettingsFailure(error)
        }
    }

    fun openModeHelp(context: Context) {
        Utils.openUri(context, AppConfig.WHATSAPP_SUPPORT_URL)
    }

    private fun reportSystemVpnSettingsFailure(error: RuntimeException) {
        LogUtil.e(AppConfig.TAG, "Cannot open system VPN settings", error)
        toastError(R.string.toast_system_vpn_settings_unavailable)
    }

    /**
     * Checks for root access and requests it if necessary.
     * Updates [isLoading] during the process.
     */
    fun checkAndRequestRoot(onSuccess: () -> Unit) {
        launchLoading {
            val hasRoot = withContext(Dispatchers.IO) {
                RootManager.refresh()
            }
            if (hasRoot) {
                onSuccess()
            } else {
                toastError(R.string.toast_root_required)
            }
        }
    }

    /**
     * Validates if the given string is a valid observatory duration.
     * Shows error toast if invalid.
     * @return The trimmed value if valid, null otherwise.
     */
    fun validateObservatoryDuration(value: String): String? {
        val duration = value.trim()
        return if (AppConfig.OBSERVATORY_DURATION_PATTERN.matches(duration)) {
            duration
        } else {
            toastError(R.string.toast_invalid_observatory_duration)
            null
        }
    }

    /**
     * Validates if the given string is a valid observatory sampling value.
     * Shows error toast if invalid.
     * @return The value if valid, null otherwise.
     */
    fun validateObservatorySampling(value: String): String? {
        val sampling = value.trim().toIntOrNull()?.takeIf { it > 0 }
        return if (sampling != null) {
            sampling.toString()
        } else {
            toastError(R.string.toast_invalid_observatory_sampling)
            null
        }
    }
}
