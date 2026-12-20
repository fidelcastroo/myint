package com.myintplus.handler

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import com.myintplus.AppConfig
import com.myintplus.core.LauncherManager
import com.myintplus.update.AppUpdateManager
import com.myintplus.util.LogUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Handles automatic VPN reconnection after device boot or internet recovery
 * while respecting manual user disconnects, quota limits, and update locks.
 */
object AutoReconnectController {
    private const val DEBOUNCE_MS = 3_000L
    private const val MAX_RETRY_PER_OUTAGE = 3

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val registered = AtomicBoolean(false)
    private val wasDisconnected = AtomicBoolean(false)
    private val retryCount = AtomicInteger(0)
    @Volatile
    private var pendingJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun isEnabled(): Boolean =
        MmkvManager.decodeSettingsBool(AppConfig.PREF_AUTO_RECONNECT, false)

    fun setEnabled(enabled: Boolean) {
        MmkvManager.encodeSettings(AppConfig.PREF_AUTO_RECONNECT, enabled)
        if (!enabled) {
            pendingJob?.cancel()
            pendingJob = null
            retryCount.set(0)
        }
        CloudSyncManager.scheduleAutoBackup()
    }

    fun markUserManuallyDisconnected(disconnected: Boolean) {
        MmkvManager.encodeSettings(AppConfig.PREF_USER_MANUALLY_DISCONNECTED, disconnected)
        if (disconnected) {
            pendingJob?.cancel()
            pendingJob = null
            retryCount.set(0)
        }
    }

    fun isUserManuallyDisconnected(): Boolean =
        MmkvManager.decodeSettingsBool(AppConfig.PREF_USER_MANUALLY_DISCONNECTED, false)

    fun canAutoReconnect(context: Context): Boolean {
        if (!isEnabled()) return false
        if (isUserManuallyDisconnected()) return false
        if (!MmkvManager.isSignedIn()) return false
        if (AppUpdateManager.isMandatoryUpdateLocked()) return false
        if (MmkvManager.isQuotaExhausted()) return false
        val selectedGuid = MmkvManager.getSelectServer()
        if (selectedGuid.isNullOrEmpty()) return false
        val profile = MmkvManager.decodeServerConfig(selectedGuid) ?: return false
        if (profile.isExpired()) return false
        if (SettingsManager.isVpnMode()) {
            val prepared = runCatching { VpnService.prepare(context) == null }.getOrDefault(false)
            if (!prepared) return false
        }
        return true
    }

    fun register(context: Context) {
        if (!registered.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (wasDisconnected.getAndSet(false)) {
                    scheduleReconnect(appCtx, reason = "network_restored")
                }
            }

            override fun onLost(network: Network) {
                wasDisconnected.set(true)
                retryCount.set(0)
                pendingJob?.cancel()
            }
        }
        networkCallback = cb
        runCatching {
            cm.registerNetworkCallback(request, cb)
        }.onFailure { err ->
            registered.set(false)
            LogUtil.w(AppConfig.TAG, "AutoReconnect: Failed to register NetworkCallback", err)
        }
    }

    fun triggerAfterBoot(context: Context) {
        val appCtx = context.applicationContext
        if (!canAutoReconnect(appCtx)) {
            LogUtil.i(AppConfig.TAG, "AutoReconnect: Boot conditions not met, skipping")
            return
        }
        attemptStartSafely(appCtx, reason = "boot_completed")
    }

    private fun scheduleReconnect(context: Context, reason: String) {
        if (!canAutoReconnect(context)) return
        val isCoreRunning = MmkvManager.decodeSettingsBool(AppConfig.PREF_VPN_CORE_RUNNING, false)
        if (isCoreRunning) {
            retryCount.set(0)
            return
        }
        if (retryCount.get() >= MAX_RETRY_PER_OUTAGE) {
            LogUtil.w(AppConfig.TAG, "AutoReconnect: Max retries reached for this outage window")
            return
        }
        pendingJob?.cancel()
        pendingJob = scope.launch {
            delay(DEBOUNCE_MS)
            if (!canAutoReconnect(context)) return@launch
            if (MmkvManager.decodeSettingsBool(AppConfig.PREF_VPN_CORE_RUNNING, false)) return@launch
            val attempt = retryCount.incrementAndGet()
            if (attempt > MAX_RETRY_PER_OUTAGE) return@launch
            attemptStartSafely(context, reason = "$reason#$attempt")
        }
    }

    fun attemptStartSafely(context: Context, reason: String) {
        if (!canAutoReconnect(context)) return
        try {
            LogUtil.i(AppConfig.TAG, "AutoReconnect: Starting service (reason=$reason)")
            LauncherManager.startService(context.applicationContext)
        } catch (e: SecurityException) {
            LogUtil.w(AppConfig.TAG, "AutoReconnect: SecurityException starting service", e)
        } catch (e: IllegalStateException) {
            LogUtil.w(AppConfig.TAG, "AutoReconnect: IllegalStateException starting service", e)
        } catch (e: RuntimeException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e.javaClass.name == "android.app.ForegroundServiceStartNotAllowedException"
            ) {
                LogUtil.w(AppConfig.TAG, "AutoReconnect: ForegroundServiceStartNotAllowedException", e)
            } else {
                LogUtil.w(AppConfig.TAG, "AutoReconnect: RuntimeException starting service", e)
            }
        }
    }
}
