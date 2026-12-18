package com.myintplus.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.UserManager
import com.myintplus.AppConfig
import com.myintplus.core.LauncherManager
import com.myintplus.handler.MmkvManager
import com.myintplus.handler.SettingsManager
import com.myintplus.util.LogUtil

class BootReceiver : BroadcastReceiver() {
    /**
     * This method is called when the BroadcastReceiver is receiving an Intent broadcast.
     * It handles BOOT_COMPLETED, LOCKED_BOOT_COMPLETED, and MY_PACKAGE_REPLACED.
     * If the conditions are met, it starts the V2Ray service.
     *
     * @param context The Context in which the receiver is running.
     * @param intent The Intent being received.
     */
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

        val shouldAutoStart = MmkvManager.decodeStartOnBoot() ||
            MmkvManager.decodeSettingsBool(AppConfig.PREF_VPN_SHOULD_STAY_CONNECTED, false)
        if (!shouldAutoStart) {
            LogUtil.i(AppConfig.TAG, "BootReceiver: Auto-start disabled and no active session to restore")
            com.myintplus.handler.MessageSyncWorker.schedule(context)
            return
        }

        if (MmkvManager.getSelectServer().isNullOrEmpty()) {
            LogUtil.w(AppConfig.TAG, "BootReceiver: No server selected")
            com.myintplus.handler.MessageSyncWorker.schedule(context)
            return
        }

        if (SettingsManager.isVpnMode() && VpnService.prepare(context) != null) {
            LogUtil.w(AppConfig.TAG, "BootReceiver: VPN permission not granted, skipping auto start")
            com.myintplus.handler.MessageSyncWorker.schedule(context)
            return
        }

        LogUtil.i(AppConfig.TAG, "BootReceiver: Starting V2Ray service")
        LauncherManager.startService(context)
        com.myintplus.handler.MessageSyncWorker.schedule(context)
    }
}
