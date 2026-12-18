package com.myintplus.helper

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.myintplus.AppConfig
import com.myintplus.R
import com.myintplus.enums.NotificationChannelType
import com.myintplus.handler.AdminPrivacy
import com.myintplus.ui.mobile.main.MainActivity
import com.myintplus.util.LogUtil

object MessageNotificationHelper {

    fun showIncomingMessageNotification(
        context: Context,
        title: String,
        body: String,
        notificationId: Int = NotificationChannelType.IN_APP_MESSAGES.notificationId,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                return
            }
        }

        val safeTitle = AdminPrivacy.maskSensitiveText(title)
            .ifBlank { context.getString(R.string.messages_title) }
        val safeBody = AdminPrivacy.maskSensitiveText(body)

        try {
            NotificationHelper.ensureNotificationChannel(
                context = context,
                channelId = NotificationChannelType.IN_APP_MESSAGES.channelId,
                channelNameRes = NotificationChannelType.IN_APP_MESSAGES.channelNameRes,
                importance = NotificationManager.IMPORTANCE_DEFAULT,
            )

            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(AppConfig.EXTRA_OPEN_MESSAGES, true)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                notificationId,
                launchIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

            val channelId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannelType.IN_APP_MESSAGES.channelId
            } else {
                ""
            }

            val notification = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_stat_name)
                .setContentTitle(safeTitle)
                .setContentText(safeBody)
                .setStyle(NotificationCompat.BigTextStyle().bigText(safeBody))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(notificationId, notification)
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "MessageNotificationHelper: failed to post notification", e)
        }
    }
}
