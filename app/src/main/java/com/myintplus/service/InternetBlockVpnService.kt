package com.myintplus.service

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentCallbacks2
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.core.app.NotificationCompat
import com.myintplus.AppConfig
import com.myintplus.R
import com.myintplus.handler.MmkvManager
import com.myintplus.helper.NotificationHelper
import com.myintplus.ui.mobile.InternetBlockerActivity
import com.myintplus.util.AppIconFetcher
import com.myintplus.util.LogUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.IOException

class InternetBlockVpnService : VpnService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tunInterface: ParcelFileDescriptor? = null
    private var drainJob: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopBlockerService()
            return START_NOT_STICKY
        }

        val requested = intent?.getStringArrayListExtra(EXTRA_BLOCKED_PACKAGES)
            ?: MmkvManager.getInternetBlockerPackages()
        val blockedPackages = sanitizeBlockedPackages(requested, packageName)

        if (blockedPackages.isEmpty()) {
            LogUtil.w(AppConfig.TAG, "InternetBlockVpnService: Refusing start with 0 selected apps")
            showBlockerForegroundNotification(0)
            stopBlockerService()
            return START_NOT_STICKY
        }

        showBlockerForegroundNotification(blockedPackages.size)

        if (prepare(this) != null) {
            LogUtil.w(AppConfig.TAG, "InternetBlockVpnService: VPN permission not granted")
            stopBlockerService()
            return START_NOT_STICKY
        }

        teardownTunnel()

        val established = try {
            val builder = Builder()
                .setSession(getString(R.string.title_internet_blocker))
                .setMtu(1500)
                .addAddress("198.18.0.2", 30)
                .addRoute("0.0.0.0", 0)
                .addAddress("fd00::2", 126)
                .addRoute("::", 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }
            var addedCount = 0
            blockedPackages.forEach { pkg ->
                runCatching {
                    builder.addAllowedApplication(pkg)
                    addedCount++
                }.onFailure {
                    LogUtil.w(AppConfig.TAG, "InternetBlockVpnService: Could not add package $pkg: ${it.message}")
                }
            }
            if (addedCount <= 0) {
                null
            } else {
                builder.establish()
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "InternetBlockVpnService: Failed to establish TUN", e)
            null
        }

        if (established == null) {
            stopBlockerService()
            return START_NOT_STICKY
        }

        tunInterface = established
        MmkvManager.setInternetBlockerRunning(true)
        showBlockerForegroundNotification(blockedPackages.size)
        broadcastState(true)

        drainJob = serviceScope.launch {
            drainTunPackets(established)
        }
        LogUtil.i(AppConfig.TAG, "InternetBlockVpnService: Blocking ${blockedPackages.size} apps")
        return START_STICKY
    }

    private suspend fun drainTunPackets(tun: ParcelFileDescriptor) {
        val buffer = ByteArray(4_096)
        val fd = tun.fileDescriptor
        val nonBlocking = runCatching {
            val currentFlags = Os.fcntlInt(fd, OsConstants.F_GETFL, 0)
            Os.fcntlInt(fd, OsConstants.F_SETFL, currentFlags or OsConstants.O_NONBLOCK)
            true
        }.getOrDefault(false)

        try {
            if (nonBlocking) {
                while (serviceScope.isActive) {
                    val read = try {
                        Os.read(fd, buffer, 0, buffer.size)
                    } catch (e: ErrnoException) {
                        if (e.errno == OsConstants.EAGAIN) {
                            delay(IDLE_POLL_DELAY_MS)
                            continue
                        }
                        if (e.errno == OsConstants.EINTR) continue
                        throw e
                    }
                    if (read < 0) break
                    if (read == 0) {
                        delay(IDLE_POLL_DELAY_MS)
                    }
                }
            } else {
                FileInputStream(fd).use { input ->
                    while (serviceScope.isActive) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) delay(IDLE_POLL_DELAY_MS)
                    }
                }
            }
        } catch (_: IOException) {
            // Expected when TUN interface is closed during service stop.
        } catch (_: ErrnoException) {
            // Expected when TUN file descriptor is closed during service stop.
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "InternetBlockVpnService: TUN drain ended: ${e.message}")
        }
    }

    private fun showBlockerForegroundNotification(appCount: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationHelper.ensureNotificationChannel(
                context = this,
                channelId = CHANNEL_ID,
                channelNameRes = R.string.title_internet_blocker,
                importance = NotificationManager.IMPORTANCE_LOW,
            )
        }

        val pendingFlags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val openIntent = Intent(this, InternetBlockerActivity::class.java)
        val contentPendingIntent = PendingIntent.getActivity(this, 10, openIntent, pendingFlags)

        val stopIntent = Intent(this, InternetBlockVpnService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(this, 11, stopIntent, pendingFlags)

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_airplane_block_24dp)
            .setContentTitle(getString(R.string.blocker_notification_title))
            .setContentText(getString(R.string.blocker_notification_text, appCount))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentPendingIntent)
            .addAction(
                R.drawable.ic_stop_24dp,
                getString(R.string.blocker_stop_action),
                stopPendingIntent,
            )
            .build()

        startForeground(NOTIFICATION_ID, notification)
    }

    private fun teardownTunnel() {
        drainJob?.cancel()
        drainJob = null
        runCatching { tunInterface?.close() }
        tunInterface = null
    }

    private fun stopBlockerService() {
        teardownTunnel()
        MmkvManager.setInternetBlockerRunning(false)
        broadcastState(false)
        runCatching { stopForeground(Service.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun broadcastState(running: Boolean) {
        sendBroadcast(
            Intent(ACTION_STATE_CHANGED)
                .setPackage(packageName)
                .putExtra(EXTRA_IS_RUNNING, running)
        )
    }

    override fun onRevoke() {
        stopBlockerService()
        super.onRevoke()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            runCatching { AppIconFetcher.clearCache() }
        }
    }

    override fun onDestroy() {
        teardownTunnel()
        MmkvManager.setInternetBlockerRunning(false)
        broadcastState(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = AppConfig.ACTION_STOP_INTERNET_BLOCKER
        const val ACTION_STATE_CHANGED = "${AppConfig.ANG_PACKAGE}.action.INTERNET_BLOCKER_STATE"
        const val EXTRA_BLOCKED_PACKAGES = "extra_blocked_packages"
        const val EXTRA_IS_RUNNING = "extra_is_running"

        private const val CHANNEL_ID = "myint_internet_blocker_ch"
        private const val NOTIFICATION_ID = 2471
        private const val IDLE_POLL_DELAY_MS = 150L

        fun sanitizeBlockedPackages(packages: Collection<String>, selfPackage: String): List<String> =
            packages.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != selfPackage }
                .distinct()
                .toList()

        fun shouldAllowBlockerStart(packages: Collection<String>, selfPackage: String): Boolean =
            sanitizeBlockedPackages(packages, selfPackage).isNotEmpty()
    }
}
