package com.myintplus.handler

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import com.myintplus.AppConfig
import com.myintplus.R
import com.myintplus.core.CoreServiceManager
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.helper.NotificationHelper
import com.myintplus.ui.mobile.main.MainActivity
import com.myintplus.util.LogUtil

object NotificationManager {
    private const val NOTIFICATION_ID = 1
    private const val NOTIFICATION_PENDING_INTENT_CONTENT = 0

    private var mBuilder: NotificationCompat.Builder? = null

    /**
     * Registers the minimal silent foreground notification required by Android OS
     * without displaying persistent server metadata or speed tickers.
     */
    fun showNotification(
        currentConfig: ProfileItem? = null,
        hideVpnIconOverride: Boolean? = null,
    ) {
        val service = getService() ?: return
        val hideIcon = hideVpnIconOverride
            ?: MmkvManager.decodeSettingsBool(AppConfig.PREF_HIDE_VPN_ICON, false)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val startMainIntent = Intent(service, MainActivity::class.java)
        val contentPendingIntent = PendingIntent.getActivity(
            service,
            NOTIFICATION_PENDING_INTENT_CONTENT,
            startMainIntent,
            flags
        )

        val channelId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            createNotificationChannel(hideIcon = hideIcon)
        } else {
            ""
        }

        val builder = NotificationCompat.Builder(service, channelId)
            .setSmallIcon(if (hideIcon) R.drawable.ic_stat_transparent else R.drawable.ic_stat_name)
            .setContentTitle(if (hideIcon) "" else service.getString(R.string.app_name))
            .setContentText("")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setCategory(if (hideIcon) NotificationCompat.CATEGORY_STATUS else NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setSilent(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPendingIntent)

        mBuilder = builder
        try {
            service.startForeground(NOTIFICATION_ID, builder.build())
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "NotificationManager: startForeground failed", e)
        }
    }

    /**
     * Fulfills or refreshes the foreground-service contract before a start command returns early.
     */
    fun ensureForeground() {
        val service = getService() ?: return
        val notification = mBuilder?.build()
        if (notification == null) {
            showNotification(null)
        } else {
            try {
                service.startForeground(NOTIFICATION_ID, notification)
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "NotificationManager: ensureForeground failed", e)
            }
        }
    }

    /**
     * Cancels the foreground notification cleanly.
     */
    fun cancelNotification() {
        val service = getService() ?: run {
            mBuilder = null
            return
        }
        try {
            service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "NotificationManager: stopForeground failed", e)
        }
        mBuilder = null
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun createNotificationChannel(hideIcon: Boolean = false): String {
        val channelId = if (hideIcon) AppConfig.MYINT_VPN_HIDDEN_CHANNEL_ID else AppConfig.MYINT_VPN_CHANNEL_ID
        val channelNameRes = if (hideIcon) {
            R.string.notification_channel_service_hidden
        } else {
            R.string.notification_channel_service
        }
        val service = getService() ?: return channelId
        try {
            NotificationHelper.ensureNotificationChannel(
                context = service,
                channelId = channelId,
                channelNameRes = channelNameRes,
                importance = NotificationManager.IMPORTANCE_MIN,
            ) {
                setSound(null, null)
                enableLights(false)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "NotificationManager: createNotificationChannel failed", e)
        }
        return channelId
    }

    private fun getService(): Service? {
        return CoreServiceManager.serviceControl?.get()?.getService()
    }
}
