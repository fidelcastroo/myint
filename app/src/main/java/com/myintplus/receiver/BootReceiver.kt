package com.myintplus.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.UserManager
import com.myintplus.AppConfig
import com.myintplus.core.LauncherManager
import com.myintplus.handler.AutoReconnectController
import com.myintplus.handler.MessageSyncWorker
import com.myintplus.handler.MmkvManager
import com.myintplus.handler.SettingsManager
import com.myintplus.util.LogUtil

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val action = intent?.action ?: return
        if (context == null) return
        LogUtil.i(AppConfig.TAG, "BootReceiver received: $action")
        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // Continue
            }
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> {
                val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
                if (userManager != null && !userManager.isUserUnlocked) {
                    LogUtil.w(AppConfig.TAG, "BootReceiver: User is locked, skipping auto start")
                    return
                }
            }
            else -> {
                LogUtil.w(AppConfig.TAG, "BootReceiver: Unhandled action: $action")
                return
            }
        }

        if (action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == Intent.ACTION_BOOT_COMPLETED
        ) {
            com.myintplus.handler.SeasonalLauncherIconSync.syncNow(context)
            com.myintplus.handler.SeasonalLauncherIconSync.scheduleNextBoundary(context)
        }

        MessageSyncWorker.schedule(context)

        // New v2.5.0 Auto-Reconnect flow (strictly respects manual disconnect, login, quota, update lock)
        if (AutoReconnectController.isEnabled()) {
            AutoReconnectController.triggerAfterBoot(context)
            return
        }

        val shouldAutoStart = MmkvManager.decodeStartOnBoot() ||
            MmkvManager.decodeSettingsBool(AppConfig.PREF_VPN_SHOULD_STAY_CONNECTED, false)
        if (!shouldAutoStart) {
            LogUtil.i(AppConfig.TAG, "BootReceiver: Auto-start disabled and no active session to restore")
            return
        }
        if (AutoReconnectController.isUserManuallyDisconnected()) {
            LogUtil.i(AppConfig.TAG, "BootReceiver: User manually disconnected, skipping auto start")
            return
        }
        if (MmkvManager.getSelectServer().isNullOrEmpty()) {
            LogUtil.w(AppConfig.TAG, "BootReceiver: No server selected")
            return
        }
        if (SettingsManager.isVpnMode() && VpnService.prepare(context) != null) {
            LogUtil.w(AppConfig.TAG, "BootReceiver: VPN permission not granted, skipping auto start")
            return
        }
        try {
            LogUtil.i(AppConfig.TAG, "BootReceiver: Starting V2Ray service")
            LauncherManager.startService(context)
        } catch (e: SecurityException) {
            LogUtil.w(AppConfig.TAG, "BootReceiver: SecurityException starting service", e)
        } catch (e: RuntimeException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e.javaClass.name == "android.app.ForegroundServiceStartNotAllowedException"
            ) {
                LogUtil.w(AppConfig.TAG, "BootReceiver: ForegroundServiceStartNotAllowedException", e)
            } else {
                LogUtil.w(AppConfig.TAG, "BootReceiver: Failed to start service", e)
            }
        }
    }
}
