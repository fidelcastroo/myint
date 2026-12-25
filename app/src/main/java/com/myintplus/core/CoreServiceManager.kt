package com.myintplus.core

import android.app.Activity
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.system.OsConstants
import androidx.core.content.ContextCompat
import com.myintplus.AppConfig
import com.myintplus.R
import com.myintplus.contracts.IDialerService
import com.myintplus.contracts.ServiceControl
import com.myintplus.dto.ConnectionTestResult
import com.myintplus.dto.OutboundTrafficStat
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.enums.BrowserDialerMode
import com.myintplus.enums.NotificationChannelType
import com.myintplus.extension.delay
import com.myintplus.extension.isNotNullEmpty
import com.myintplus.handler.MmkvManager
import com.myintplus.handler.MtuPreset
import com.myintplus.handler.MtuResolver
import com.myintplus.handler.NotificationManager
import com.myintplus.handler.SettingsManager
import com.myintplus.handler.SpeedtestManager
import com.myintplus.handler.SupabaseMessagingManager
import com.myintplus.helper.MessageHelper
import com.myintplus.helper.NotificationHelper
import com.myintplus.service.DialerNativeService
import com.myintplus.service.DialerWebviewService
import com.myintplus.service.NetworkMonitor
import com.myintplus.util.LogUtil
import com.myintplus.util.Utils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.ProcessFinder
import java.lang.ref.SoftReference
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean

object CoreServiceManager {

    private const val TRAFFIC_POLL_INTERVAL_MS = 3000L
    private const val TRAFFIC_DISK_SYNC_TICKS = 5
    private const val TRAFFIC_CLOUD_REPORT_INTERVAL_MS = 60_000L
    private const val AUTO_MTU_HANDOVER_DEBOUNCE_MS = 1500L
    private const val DEFAULT_HANDOVER_DEBOUNCE_MS = 1000L

    private val coreController: CoreController = CoreNativeManager.newCoreController(CoreCallback())
    private val mMsgReceive = ReceiveMessageHandler()
    private var currentConfig: ProfileItem? = null
    private var processFinder: XrayProcessFinder? = null
    private var browserDialer: IDialerService? = null
    private var networkMonitor: NetworkMonitor? = null
    private val connectionTestScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val trafficStatsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val trafficStatsLock = Any()

    @Volatile
    private var activeServerGuid: String? = null

    @Volatile
    private var trafficStatsJob: Job? = null

    private var pendingCloudDownloadBytes: Long = 0L
    private var pendingCloudUploadBytes: Long = 0L
    private var pendingCloudUsageManagedServerId: String = ""
    private var pendingCloudUsageGuid: String = ""
    private var pendingCloudUsageIsPublic: Boolean = false
    private var pendingCloudUsageServerName: String = ""
    private var lastCloudUsageReportTimeMs: Long = 0L

    @Volatile
    private var isReloading = false

    @Volatile
    private var currentlyAppliedMtu: Int? = null

    private val quotaStopTriggered = AtomicBoolean(false)
    private val publicUsageRecordedInSession = AtomicBoolean(false)

    private val socksLockSync = Any()
    private var socksWakeLock: PowerManager.WakeLock? = null
    private var socksWifiLock: WifiManager.WifiLock? = null

    /** Tun descriptor the core was started with, null in the proxy only and root run modes. */
    private var currentVpnInterface: ParcelFileDescriptor? = null

    var serviceControl: SoftReference<ServiceControl>? = null
        set(value) {
            field = value
            val service = value?.get()?.getService()
            CoreNativeManager.initCoreEnv(service)
            if (service != null && processFinder == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                processFinder = XrayProcessFinder(service)
                coreController.registerProcessFinder(processFinder)
            }
        }

    /**
     * Checks if the V2Ray service is running.
     * @return True if the service is running, false otherwise.
     */
    fun isRunning() = coreController.isRunning

    /**
     * Gets the name of the currently running server.
     * @return The name of the running server.
     */
    fun getRunningServerName() = currentConfig?.remarks.orEmpty()

    /**
     * Refer to the official documentation for [registerReceiver](https://developer.android.com/reference/androidx/core/content/ContextCompat#registerReceiver(android.content.Context,android.content.BroadcastReceiver,android.content.IntentFilter,int):
     * `registerReceiver(Context, BroadcastReceiver, IntentFilter, int)`.
     * Starts the V2Ray core service.
     */
    fun startCoreLoop(vpnInterface: ParcelFileDescriptor?): Boolean {
        if (isRunning()) {
            LogUtil.w(AppConfig.TAG, "StartCore-Manager: Core already running")
            return false
        }

        val service = getService()
        if (service == null) {
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: Service is null")
            return false
        }

        try {
            doStartCoreLoop(service, vpnInterface)
            return true
        } catch (e: Exception) {
            MmkvManager.setVpnCoreRunning(false)
            releaseSocksKeepAliveLocks()
            val message = e.message?.takeUnless { it.isBlank() } ?: e.javaClass.simpleName
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: $message", e)
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_FAILURE, message)
            NotificationManager.cancelNotification()
            return false
        }
    }

    @Throws(Exception::class)
    private fun doStartCoreLoop(service: Service, vpnInterface: ParcelFileDescriptor?) {
        val mFilter = IntentFilter(AppConfig.BROADCAST_ACTION_SERVICE)
        ContextCompat.registerReceiver(service, mMsgReceive, mFilter, Utils.receiverFlags())

        currentVpnInterface = vpnInterface
        launchCore(service, vpnInterface)
        startNetworkMonitor(service)
    }

    @Throws(Exception::class)
    private fun launchCore(service: Service, vpnInterface: ParcelFileDescriptor?, isReload: Boolean = false) {
        val guid = MmkvManager.getSelectServer() ?: error("No server selected")
        val config = MmkvManager.decodeServerConfig(guid) ?: error("Failed to decode server config")

        LogUtil.i(AppConfig.TAG, "StartCore-Manager: Starting core loop for ${config.remarks}")
        val result = CoreConfigManager.getV2rayConfig(service, guid)
        LogUtil.d(AppConfig.TAG, result.content)
        if (!result.status) {
            error(result.errorMessage.ifBlank { "Failed to get V2Ray config" })
        }

        currentConfig = config
        var tunFd = vpnInterface?.fd ?: 0
        val dialerMode = BrowserDialerMode.from(config.browserDialerMode)
        val dialerAddr = if (dialerMode != null) {
            "127.0.0.1:${Utils.findRandomFreePort()}"
        } else {
            ""
        }
        if (SettingsManager.isUsingHevTun()) {
            tunFd = 0
        }

        NotificationManager.showNotification(currentConfig)
        if (dialerAddr.isNotNullEmpty()) {
            CoreNativeManager.reconcileBrowserDialer(dialerAddr)
        }
        coreController.startLoop(result.content, tunFd)

        if (!isRunning()) {
            error("Core failed to start")
        }

        if (browserDialer != null) {
            browserDialer!!.stop()
            browserDialer = null
        }
        when (dialerMode) {
            BrowserDialerMode.OKHTTP -> {
                browserDialer = DialerNativeService()
                browserDialer!!.start(service, dialerAddr)
            }

            BrowserDialerMode.WEBVIEW -> {
                browserDialer = DialerWebviewService()
                browserDialer!!.start(service, dialerAddr)
            }

            else -> {}
        }

        activeServerGuid = guid
        synchronized(trafficStatsLock) {
            if (!isReload) {
                lastCloudUsageReportTimeMs = System.currentTimeMillis()
            }
            if (pendingCloudUsageServerName.isBlank()) {
                pendingCloudUsageServerName = config.remarks
                pendingCloudUsageManagedServerId = config.managedServerId.orEmpty()
                pendingCloudUsageGuid = guid
                pendingCloudUsageIsPublic = config.isPublicServer || config.subscriptionId == AppConfig.PUBLIC_SERVERS_GROUP_ID
            }
        }
        syncSocksKeepAliveLocks(service)

        quotaStopTriggered.set(false)
        MmkvManager.setVpnCoreRunning(true)
        if (!isReload) {
            publicUsageRecordedInSession.set(false)
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_SUCCESS, "")
            val isPublicSrv = config.isPublicServer
            val remoteServerId = config.managedServerId?.trim().orEmpty()
            if (isPublicSrv && SupabaseMessagingManager.isValidSupabaseUuid(remoteServerId)) {
                val srvName = config.remarks
                schedulePublicServerUsageRecordWhenConnected(
                    serverGuid = guid,
                    remoteServerId = remoteServerId,
                    serverName = srvName,
                )
            }
        }
        startTrafficStatsPolling()
        LogUtil.i(AppConfig.TAG, "StartCore-Manager: Core started successfully")
    }

    private fun schedulePublicServerUsageRecordWhenConnected(
        serverGuid: String,
        remoteServerId: String,
        serverName: String,
    ) {
        connectionTestScope.launch {
            delay(1_500L)
            if (!isRunning() || activeServerGuid != serverGuid) return@launch
            val delayMs = runCatching {
                coreController.measureDelay(SettingsManager.getDelayTestUrl())
            }.getOrDefault(-1L)
            val confirmedConnected = if (delayMs >= 0L) {
                true
            } else {
                if (!isRunning() || activeServerGuid != serverGuid) return@launch
                val fallbackDelay = runCatching {
                    coreController.measureDelay(SettingsManager.getDelayTestUrl(true))
                }.getOrDefault(-1L)
                fallbackDelay >= 0L
            }
            if (!confirmedConnected || !isRunning() || activeServerGuid != serverGuid) {
                return@launch
            }
            if (!publicUsageRecordedInSession.compareAndSet(false, true)) {
                return@launch
            }
            runCatching {
                SupabaseMessagingManager.recordPublicServerUsage(
                    serverId = remoteServerId,
                    serverName = serverName,
                )
            }.onFailure { err ->
                publicUsageRecordedInSession.set(false)
                LogUtil.w(AppConfig.TAG, "recordPublicServerUsage silent fail for $remoteServerId", err)
            }
        }
    }

    /**
     * Stops the V2Ray core service.
     * Unregisters broadcast receivers, stops notifications, and shuts down plugins.
     * @return True if the core was stopped successfully, false otherwise.
     */
    fun stopCoreLoop(): Boolean {
        connectionTestScope.coroutineContext.cancelChildren()
        stopTrafficStatsPolling()
        val service = getService() ?: return false

        // Flush remaining Go-side traffic counters synchronously BEFORE stopping the core loop.
        pollAndFlushTrafficStats(syncDisk = true, forceCloudReport = true, allowQuotaCutoff = false)
        activeServerGuid = null
        publicUsageRecordedInSession.set(false)
        MmkvManager.setVpnCoreRunning(false)
        releaseSocksKeepAliveLocks()
        updateAppliedVpnMtu(null)

        networkMonitor?.unregister()
        networkMonitor = null
        currentVpnInterface = null

        if (isRunning()) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    coreController.stopLoop()
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to stop V2Ray loop", e)
                }
            }
        }

        // Close existing browser dialer
        CoreNativeManager.reconcileBrowserDialer("")
        if (browserDialer != null) {
            browserDialer!!.stop()
            browserDialer = null
        }

        MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_STOP_SUCCESS, "")
        NotificationManager.cancelNotification()

        try {
            service.unregisterReceiver(mMsgReceive)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to unregister receiver", e)
        }

        return true
    }

    /**
     * Subscribes to upstream network changes for whichever run mode is active.
     * All three services share this manager, so the tunnel recovers from a handover in proxy only
     * and root mode as well, not just behind the VPN interface.
     */
    fun updateAppliedVpnMtu(mtu: Int?) {
        currentlyAppliedMtu = mtu
    }

    private fun startNetworkMonitor(service: Service) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        if (networkMonitor != null) return

        val connectivity = service.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        networkMonitor = NetworkMonitor(
            connectivity = connectivity,
            onUnderlyingNetworksChanged = { networks -> serviceControl?.get()?.setUnderlyingNetworks(networks) },
            onHandover = { handleNetworkHandover() },
            handoverDebounceMsProvider = {
                if (SettingsManager.isVpnMode() && MtuResolver.getSelectedPreset() == MtuPreset.AUTO) {
                    AUTO_MTU_HANDOVER_DEBOUNCE_MS
                } else {
                    DEFAULT_HANDOVER_DEBOUNCE_MS
                }
            },
        ).also { it.register() }
    }

    private fun handleNetworkHandover() {
        val control = serviceControl?.get() ?: return
        val service = control.getService()
        if (!isRunning()) return

        if (SettingsManager.isVpnMode() && MtuResolver.getSelectedPreset() == MtuPreset.AUTO) {
            val targetMtu = SettingsManager.getVpnMtu(service)
            val appliedMtu = currentlyAppliedMtu
            if (appliedMtu != null && targetMtu != appliedMtu) {
                LogUtil.i(
                    AppConfig.TAG,
                    "StartCore-Manager: Auto MTU changed ($appliedMtu -> $targetMtu), restarting VPN service"
                )
                val appContext = service.applicationContext
                CoroutineScope(Dispatchers.Default).launch {
                    control.stopService()
                    delay(500L)
                    LauncherManager.startService(appContext)
                }
                return
            }
        }
        reloadCore()
    }

    fun syncSocksKeepAliveLocks(service: Service) {
        val shouldHold = isRunning() &&
            SettingsManager.isAllowLanEnabled() &&
            SettingsManager.isSocksKeepAliveWakeLockEnabled()
        if (!shouldHold) {
            releaseSocksKeepAliveLocks()
            return
        }
        synchronized(socksLockSync) {
            val appContext = service.applicationContext
            try {
                if (socksWakeLock == null) {
                    val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                    socksWakeLock = pm?.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,
                        "myintplus:SocksWakeLock"
                    )?.apply {
                        setReferenceCounted(false)
                    }
                }
                if (socksWakeLock?.isHeld == false) {
                    socksWakeLock?.acquire()
                }
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "StartCore-Manager: Failed to acquire WakeLock for SOCKS5 keep-alive", e)
            }

            try {
                if (socksWifiLock == null) {
                    val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    socksWifiLock = wm?.let { createSocksWifiLock(it) }?.apply {
                        setReferenceCounted(false)
                    }
                }
                if (socksWifiLock?.isHeld == false) {
                    socksWifiLock?.acquire()
                }
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "StartCore-Manager: Failed to acquire WifiLock for SOCKS5 keep-alive", e)
            }
        }
    }

    private fun createSocksWifiLock(wifiManager: WifiManager): WifiManager.WifiLock {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            wifiManager.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "myintplus:SocksWifiLock")
        } else {
            createLegacyHighPerfWifiLock(wifiManager)
        }
    }

    // Fallback for Android < Q where WIFI_MODE_FULL_LOW_LATENCY does not exist; remove when minSdk >= 29.
    @Suppress("DEPRECATION")
    private fun createLegacyHighPerfWifiLock(wifiManager: WifiManager): WifiManager.WifiLock {
        return wifiManager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "myintplus:SocksWifiLock")
    }

    fun releaseSocksKeepAliveLocks() {
        synchronized(socksLockSync) {
            try {
                if (socksWakeLock?.isHeld == true) {
                    socksWakeLock?.release()
                }
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "StartCore-Manager: Failed to release WakeLock", e)
            } finally {
                socksWakeLock = null
            }

            try {
                if (socksWifiLock?.isHeld == true) {
                    socksWifiLock?.release()
                }
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "StartCore-Manager: Failed to release WifiLock", e)
            } finally {
                socksWifiLock = null
            }
        }
    }

    /**
     * Restarts the core in place after the upstream network changed: the service, the notification
     * and the VPN interface all stay up, so nothing of this is visible.
     *
     * The config is rebuilt on purpose, outbound server domains are resolved while building it and
     * an address resolved on a network that is gone can be unusable on the new one.
     *
     * @return True if the core is running again.
     */
    private fun reloadCore(): Boolean {
        if (isReloading) return false
        val service = getService() ?: return false
        if (!isRunning()) return false

        return try {
            val tunFd = currentVpnInterface

            isReloading = true
            connectionTestScope.coroutineContext.cancelChildren()
            stopTrafficStatsPolling()
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: Core reload start...")

            pollAndFlushTrafficStats(syncDisk = true, forceCloudReport = true)
            coreController.stopLoop()
            launchCore(service, tunFd, isReload = true)

            LogUtil.i(AppConfig.TAG, "StartCore-Manager: Core reload finished")
            true
        } catch (e: Exception) {
            val message = e.message?.takeUnless { it.isBlank() } ?: e.javaClass.simpleName
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to reload core: $message", e)
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_FAILURE, message)
            false
        } finally {
            isReloading = false
        }
    }

    private fun startTrafficStatsPolling() {
        trafficStatsJob?.cancel()
        trafficStatsJob = trafficStatsScope.launch {
            var tick = 0
            while (isActive && isRunning()) {
                kotlinx.coroutines.delay(TRAFFIC_POLL_INTERVAL_MS)
                if (!isActive || !isRunning()) break
                tick++
                pollAndFlushTrafficStats(syncDisk = tick % TRAFFIC_DISK_SYNC_TICKS == 0)
            }
        }
    }

    private fun stopTrafficStatsPolling() {
        trafficStatsJob?.cancel()
        trafficStatsJob = null
    }

    private fun pollAndFlushTrafficStats(
        syncDisk: Boolean,
        forceCloudReport: Boolean = false,
        allowQuotaCutoff: Boolean = true,
    ) {
        val service = getService()
        val guid = activeServerGuid ?: MmkvManager.getSelectServer()
        var delta = 0L
        var totalUsedBytes = -1L
        var cloudDownloadToReport = 0L
        var cloudUploadToReport = 0L
        var cloudServerToReport = ""
        var cloudManagedIdToReport = ""
        var cloudGuidToReport = ""
        var cloudIsPublicToReport = false
        var remainingPendingCloudBytes = 0L

        synchronized(trafficStatsLock) {
            if (!isRunning() || guid.isNullOrBlank()) {
                if (syncDisk) {
                    MmkvManager.syncServerAffStorage()
                }
            } else {
                try {
                    val stats = queryAllOutboundTrafficStats()
                        .filter { it.tag != AppConfig.TAG_DIRECT && it.tag != AppConfig.TAG_BLOCKED }
                    var deltaDownload = 0L
                    var deltaUpload = 0L
                    stats.forEach { stat ->
                        val v = stat.value.coerceAtLeast(0L)
                        when {
                            stat.direction.equals(AppConfig.DOWNLINK, ignoreCase = true) -> deltaDownload += v
                            stat.direction.equals(AppConfig.UPLINK, ignoreCase = true) -> deltaUpload += v
                            else -> deltaDownload += v
                        }
                    }
                    delta = deltaDownload + deltaUpload
                    if (delta > 0L) {
                        MmkvManager.addServerUsedBytes(guid, delta, forceSync = syncDisk)
                        totalUsedBytes = MmkvManager.getTotalUsedBytes()
                        val currentServerName = currentConfig?.remarks.orEmpty()
                        val pendingTotal = pendingCloudDownloadBytes + pendingCloudUploadBytes
                        val currentManagedId = currentConfig?.managedServerId.orEmpty()
                        val currentIsPublic = currentConfig?.let { it.isPublicServer || it.subscriptionId == AppConfig.PUBLIC_SERVERS_GROUP_ID } ?: false
                        val switchedServer = pendingTotal > 0L && (
                            (pendingCloudUsageGuid.isNotBlank() && guid != pendingCloudUsageGuid) ||
                                (pendingCloudUsageServerName.isNotBlank() && currentServerName.isNotBlank() && pendingCloudUsageServerName != currentServerName)
                            )
                        if (switchedServer) {
                            cloudDownloadToReport = pendingCloudDownloadBytes
                            cloudUploadToReport = pendingCloudUploadBytes
                            cloudServerToReport = pendingCloudUsageServerName
                            cloudManagedIdToReport = pendingCloudUsageManagedServerId
                            cloudGuidToReport = pendingCloudUsageGuid
                            cloudIsPublicToReport = pendingCloudUsageIsPublic
                            pendingCloudDownloadBytes = deltaDownload
                            pendingCloudUploadBytes = deltaUpload
                            pendingCloudUsageServerName = currentServerName
                            pendingCloudUsageManagedServerId = currentManagedId
                            pendingCloudUsageGuid = guid
                            pendingCloudUsageIsPublic = currentIsPublic
                            lastCloudUsageReportTimeMs = System.currentTimeMillis()
                        } else {
                            pendingCloudDownloadBytes += deltaDownload
                            pendingCloudUploadBytes += deltaUpload
                            if (currentServerName.isNotBlank()) {
                                pendingCloudUsageServerName = currentServerName
                            }
                            if (currentManagedId.isNotBlank()) {
                                pendingCloudUsageManagedServerId = currentManagedId
                            }
                            pendingCloudUsageGuid = guid
                            pendingCloudUsageIsPublic = currentIsPublic
                        }
                    } else if (syncDisk) {
                        MmkvManager.syncServerAffStorage()
                        totalUsedBytes = MmkvManager.getTotalUsedBytes()
                    }
                } catch (e: Exception) {
                    LogUtil.w(AppConfig.TAG, "StartCore-Manager: Failed to flush traffic stats: ${e.message}")
                    if (syncDisk) {
                        MmkvManager.syncServerAffStorage()
                    }
                }
            }

            val now = System.currentTimeMillis()
            val pendingTotal = pendingCloudDownloadBytes + pendingCloudUploadBytes
            if ((cloudDownloadToReport + cloudUploadToReport) == 0L &&
                pendingTotal > 0L &&
                (forceCloudReport || (now - lastCloudUsageReportTimeMs) >= TRAFFIC_CLOUD_REPORT_INTERVAL_MS)
            ) {
                cloudDownloadToReport = pendingCloudDownloadBytes
                cloudUploadToReport = pendingCloudUploadBytes
                cloudServerToReport = pendingCloudUsageServerName.ifBlank { currentConfig?.remarks.orEmpty() }
                cloudManagedIdToReport = pendingCloudUsageManagedServerId.ifBlank { currentConfig?.managedServerId.orEmpty() }
                cloudGuidToReport = pendingCloudUsageGuid.ifBlank { guid.orEmpty() }
                cloudIsPublicToReport = pendingCloudUsageIsPublic || (currentConfig?.let { it.isPublicServer || it.subscriptionId == AppConfig.PUBLIC_SERVERS_GROUP_ID } ?: false)
                pendingCloudDownloadBytes = 0L
                pendingCloudUploadBytes = 0L
                lastCloudUsageReportTimeMs = now
            }
            remainingPendingCloudBytes = pendingCloudDownloadBytes + pendingCloudUploadBytes
        }

        if ((cloudDownloadToReport + cloudUploadToReport) > 0L) {
            val deltaTotal = cloudDownloadToReport + cloudUploadToReport
            trafficStatsScope.launch {
                val reported = if (cloudManagedIdToReport.isNotBlank()) {
                    val srvOk = SupabaseMessagingManager.incrementServerTraffic(
                        serverId = cloudManagedIdToReport,
                        downloadBytes = cloudDownloadToReport,
                        uploadBytes = cloudUploadToReport,
                    )
                    if (srvOk && cloudGuidToReport.isNotBlank()) {
                        MmkvManager.updateServerRemoteUsage(cloudGuidToReport, deltaTotal)
                    }
                    if (!cloudIsPublicToReport) {
                        val userOk = SupabaseMessagingManager.incrementUserTraffic(
                            downloadBytes = cloudDownloadToReport,
                            uploadBytes = cloudUploadToReport,
                            serverName = cloudServerToReport,
                        )
                        if (userOk) {
                            MmkvManager.setRemoteUsedBytes(MmkvManager.getRemoteUsedBytes() + deltaTotal)
                        }
                        srvOk || userOk
                    } else {
                        srvOk
                    }
                } else {
                    val userOk = SupabaseMessagingManager.incrementUserTraffic(
                        downloadBytes = cloudDownloadToReport,
                        uploadBytes = cloudUploadToReport,
                        serverName = cloudServerToReport,
                    )
                    if (userOk) {
                        MmkvManager.setRemoteUsedBytes(MmkvManager.getRemoteUsedBytes() + deltaTotal)
                    }
                    userOk
                }
                if (!reported) {
                    synchronized(trafficStatsLock) {
                        if (pendingCloudUsageServerName.isBlank() || pendingCloudUsageServerName == cloudServerToReport) {
                            pendingCloudDownloadBytes += cloudDownloadToReport
                            pendingCloudUploadBytes += cloudUploadToReport
                            if (pendingCloudUsageServerName.isBlank()) {
                                pendingCloudUsageServerName = cloudServerToReport
                                pendingCloudUsageManagedServerId = cloudManagedIdToReport
                                pendingCloudUsageGuid = cloudGuidToReport
                                pendingCloudUsageIsPublic = cloudIsPublicToReport
                            }
                        }
                    }
                }
            }
        }

        if (service != null && (delta > 0L || syncDisk) && totalUsedBytes >= 0L) {
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_TRAFFIC_STATS_UPDATE, totalUsedBytes)
        }

        val pendingForQuota = remainingPendingCloudBytes + cloudDownloadToReport + cloudUploadToReport
        if (allowQuotaCutoff && isRunning() && MmkvManager.isQuotaExhausted(extraPendingBytes = pendingForQuota)) {
            triggerQuotaExhaustedStop(service)
        }
    }

    private fun triggerQuotaExhaustedStop(service: Service?) {
        if (!quotaStopTriggered.compareAndSet(false, true)) return
        var flushDownload = 0L
        var flushUpload = 0L
        var flushServer = ""
        var flushManagedId = ""
        var flushGuid = ""
        var flushIsPublic = false
        synchronized(trafficStatsLock) {
            flushDownload = pendingCloudDownloadBytes
            flushUpload = pendingCloudUploadBytes
            flushServer = pendingCloudUsageServerName.ifBlank { currentConfig?.remarks.orEmpty() }
            flushManagedId = pendingCloudUsageManagedServerId.ifBlank { currentConfig?.managedServerId.orEmpty() }
            flushGuid = pendingCloudUsageGuid.ifBlank { activeServerGuid.orEmpty() }
            flushIsPublic = pendingCloudUsageIsPublic || (currentConfig?.let { it.isPublicServer || it.subscriptionId == AppConfig.PUBLIC_SERVERS_GROUP_ID } ?: false)
            pendingCloudDownloadBytes = 0L
            pendingCloudUploadBytes = 0L
            lastCloudUsageReportTimeMs = System.currentTimeMillis()
        }
        if ((flushDownload + flushUpload) > 0L) {
            val deltaTotal = flushDownload + flushUpload
            trafficStatsScope.launch {
                if (flushManagedId.isNotBlank()) {
                    val srvOk = SupabaseMessagingManager.incrementServerTraffic(
                        serverId = flushManagedId,
                        downloadBytes = flushDownload,
                        uploadBytes = flushUpload,
                    )
                    if (srvOk && flushGuid.isNotBlank()) {
                        MmkvManager.updateServerRemoteUsage(flushGuid, deltaTotal)
                    }
                    if (!flushIsPublic) {
                        val userOk = SupabaseMessagingManager.incrementUserTraffic(
                            downloadBytes = flushDownload,
                            uploadBytes = flushUpload,
                            serverName = flushServer,
                        )
                        if (userOk) {
                            MmkvManager.setRemoteUsedBytes(MmkvManager.getRemoteUsedBytes() + deltaTotal)
                        }
                    }
                } else {
                    val ok = SupabaseMessagingManager.incrementUserTraffic(
                        downloadBytes = flushDownload,
                        uploadBytes = flushUpload,
                        serverName = flushServer,
                    )
                    if (ok) {
                        MmkvManager.setRemoteUsedBytes(MmkvManager.getRemoteUsedBytes() + deltaTotal)
                    }
                }
            }
        }

        MmkvManager.encodeSettings(AppConfig.PREF_VPN_SHOULD_STAY_CONNECTED, false)
        MmkvManager.setVpnCoreRunning(false)
        val msg = service?.getString(R.string.error_quota_exceeded)
            ?: "İnternet kotanız doldu. VPN durduruldu; kotanız artırılana kadar bağlanamazsınız."
        LogUtil.w(AppConfig.TAG, "StartCore-Manager: User quota exhausted, stopping VPN")
        if (service != null) {
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_FAILURE, msg)
            NotificationHelper.notify(
                channelType = NotificationChannelType.CORE_TEST,
                context = service,
                title = service.getString(R.string.quota_exhausted_badge),
                content = msg,
            )
        }
        CoroutineScope(Dispatchers.Main).launch {
            serviceControl?.get()?.stopService()
        }
    }

    /**
     * Queries and resets all outbound traffic counters in one core call.
     * Go side format: tag,direction,value;tag,direction,value;
     */
    fun queryAllOutboundTrafficStats(): List<OutboundTrafficStat> {
        // The stats manager is gone once the core stops, querying it then reaches into freed state.
        if (!isRunning()) return emptyList()

        val payload = coreController.queryAllOutboundTrafficStats()

        val result = ArrayList<OutboundTrafficStat>()

        payload.split(';').forEach { entry ->
            if (entry.isBlank()) return@forEach

            val parts = entry.split(',', limit = 3)
            if (parts.size != 3) return@forEach

            val value = parts[2].toLongOrNull() ?: return@forEach

            result.add(
                OutboundTrafficStat(
                    tag = parts[0],
                    direction = parts[1],
                    value = value,
                )
            )
        }
//        LogUtil.d(AppConfig.TAG, "Queried outbound traffic stats: $result")
        return result
    }

    /**
     * Measures the connection delay for the current V2Ray configuration.
     * Tests with primary URL first, then falls back to alternative URL if needed.
     * Also fetches remote IP information if the delay test was successful.
     */
    private fun measureV2rayDelay(requestId: String) {
        val service = getService() ?: return
        if (!isRunning() || isReloading) {
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_CANCEL, "", requestId)
            return
        }

        connectionTestScope.coroutineContext.cancelChildren()
        connectionTestScope.launch {
            var time = -1L
            var errorStr = ""

            try {
                time = coreController.measureDelay(SettingsManager.getDelayTestUrl())
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to measure delay", e)
                errorStr = e.message?.substringAfter("\":").orEmpty()
            }
            if (time == -1L) {
                ensureActive()
                try {
                    time = coreController.measureDelay(SettingsManager.getDelayTestUrl(true))
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to measure delay", e)
                    errorStr = e.message?.substringAfter("\":").orEmpty()
                }
            }

            ensureActive()
            val initialResult = ConnectionTestResult(
                delayMillis = time,
                errorMessage = errorStr,
                country = null,
                ipAddress = null,
            )
            withContext(Dispatchers.Main.immediate) {
                if (isRunning()) {
                    MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_RESULT, initialResult, requestId)
                } else {
                    MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_CANCEL, "", requestId)
                    return@withContext
                }
            }

            if (time >= 0) {
                val endpoint = SpeedtestManager.getRemoteIPInfo()
                if (endpoint != null && (endpoint.country != null || endpoint.ipAddress != null)) {
                    ensureActive()
                    val fullResult = ConnectionTestResult(
                        delayMillis = time,
                        errorMessage = errorStr,
                        country = endpoint.country,
                        ipAddress = endpoint.ipAddress,
                    )
                    withContext(Dispatchers.Main.immediate) {
                        if (isRunning()) {
                            MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_RESULT, fullResult, requestId)
                        }
                    }
                }
            }
        }.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_CANCEL, "", requestId)
            }
        }
    }

    /**
     * Gets the current service instance.
     * @return The current service instance, or null if not available.
     */
    private fun getService(): Service? {
        return serviceControl?.get()?.getService()
    }

    /**
     * Core callback handler implementation for handling V2Ray core events.
     * Handles startup, shutdown, socket protection, and status emission.
     */
    private class CoreCallback : CoreCallbackHandler {
        /**
         * Called when V2Ray core starts up.
         * @return 0 for success, any other value for failure.
         */
        override fun startup(): Long {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CoreCallback startup")
            return 0
        }

        /**
         * Called when V2Ray core shuts down.
         * @return 0 for success, any other value for failure.
         */
        override fun shutdown(): Long {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CoreCallback shutdown")
            return 0
        }

        /**
         * Called when V2Ray core emits status information.
         * @param l Status code.
         * @param s Status message.
         * @return Always returns 0.
         */
        override fun onEmitStatus(l: Long, s: String?): Long {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CoreCallback onEmitStatus $s")
            return 0
        }
    }

    /**
     * Process finder implementation for Xray core.
     * Uses ConnectivityManager to find the owning UID of a connection based on network parameters.
     */
    private class XrayProcessFinder(context: Context) : ProcessFinder {
        private val cm: ConnectivityManager? = context.getSystemService(ConnectivityManager::class.java)

        override fun findProcessByConnection(network: String, srcIP: String, srcPort: Long, destIP: String, destPort: Long): Long {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1L
            if (cm == null) return -1L
            val proto = when (network) {
                "tcp" -> OsConstants.IPPROTO_TCP
                "udp" -> OsConstants.IPPROTO_UDP
                else -> return -1L
            }

            if (destIP.isBlank() || destPort == 0L) {
                LogUtil.d(AppConfig.TAG, "ProcessFinder: Find $network connection from $srcIP:$srcPort to :$destPort, (no dest)")
                return -1L
            }

            return try {
                val uid = cm.getConnectionOwnerUid(
                    proto,
                    InetSocketAddress(srcIP, srcPort.toInt()),
                    InetSocketAddress(destIP, destPort.toInt())
                ).toLong()
                LogUtil.d(AppConfig.TAG, "ProcessFinder: Find $network connection from $srcIP:$srcPort to $destIP:$destPort, uid=$uid")
                //LogUtil.d(AppConfig.TAG, "ProcessFinder: Find $network connection from $srcIP:$srcPort to $destIP:$destPort, uid=$uid,${PackageUidResolver.uidToPackageName(uid.toString())}")

                uid
            } catch (_: Exception) {
                -1L
            }
        }
    }

    /**
     * Broadcast receiver for handling messages sent to the service.
     * Handles registration, service control, and screen events.
     */
    private class ReceiveMessageHandler : BroadcastReceiver() {
        /**
         * Handles received broadcast messages.
         * Processes service control messages and screen state changes.
         * @param ctx The context in which the receiver is running.
         * @param intent The intent being received.
         */
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val serviceControl = serviceControl?.get() ?: return
            when (intent?.getIntExtra("key", 0)) {
                AppConfig.MSG_REGISTER_CLIENT -> {
                    if (isRunning()) {
                        MessageHelper.sendMsg2UI(serviceControl.getService(), AppConfig.MSG_STATE_RUNNING, "")
                    } else {
                        MessageHelper.sendMsg2UI(serviceControl.getService(), AppConfig.MSG_STATE_NOT_RUNNING, "")
                    }
                }

                AppConfig.MSG_UNREGISTER_CLIENT -> {
                    // nothing to do
                }

                AppConfig.MSG_STATE_START -> {
                    // nothing to do
                }

                AppConfig.MSG_STATE_STOP -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Stop service")
                    serviceControl.stopService()
                }

                AppConfig.MSG_STATE_RESTART -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Restart service")
                    // The UI and daemon run in separate processes, so acknowledge the active
                    // daemon before stopping it instead of relying on possibly stale UI state.
                    if (isOrderedBroadcast) resultCode = Activity.RESULT_OK

                    val pendingResult = goAsync()
                    CoroutineScope(Dispatchers.Default).launch {
                        try {
                            serviceControl.stopService()
                            delay(500L)
                            LauncherManager.startService(serviceControl.getService())
                        } finally {
                            pendingResult.finish()
                        }
                    }
                }

                AppConfig.MSG_MEASURE_DELAY -> {
                    if (isOrderedBroadcast) resultCode = Activity.RESULT_OK
                    measureV2rayDelay(intent.getStringExtra("content").orEmpty())
                }

                AppConfig.MSG_SYNC_KEEP_ALIVE_LOCKS -> {
                    if (isOrderedBroadcast) resultCode = Activity.RESULT_OK
                    syncSocksKeepAliveLocks(serviceControl.getService())
                }

                AppConfig.MSG_SYNC_VPN_NOTIFICATION -> {
                    val hideIcon = intent.getBooleanExtra(
                        AppConfig.EXTRA_HIDE_VPN_ICON,
                        MmkvManager.decodeSettingsBool(AppConfig.PREF_HIDE_VPN_ICON, false),
                    )
                    MmkvManager.encodeSettings(AppConfig.PREF_HIDE_VPN_ICON, hideIcon)
                    if (isOrderedBroadcast) resultCode = Activity.RESULT_OK
                    if (isRunning()) {
                        NotificationManager.showNotification(currentConfig, hideVpnIconOverride = hideIcon)
                    }
                }
            }
        }
    }
}
