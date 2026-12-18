package com.myintplus.enums

import androidx.annotation.StringRes
import com.myintplus.R

/**
 * Enum defining different notification channels.
 * Each channel has a unique channelId, notificationId, and display name.
 */
enum class NotificationChannelType(
    val channelId: String,
    @StringRes val channelNameRes: Int,
    val notificationId: Int
) {
    SUBSCRIPTION_UPDATE(
        channelId = "subscription_update_channel",
        channelNameRes = R.string.notification_channel_subscription_updates,
        notificationId = 13
    ),
    CORE_TEST(
        channelId = "core_test_channel",
        channelNameRes = R.string.notification_channel_connection_checks,
        notificationId = 12
    ),
    IN_APP_MESSAGES(
        channelId = "in_app_messages_channel",
        channelNameRes = R.string.notification_channel_messages,
        notificationId = 14
    )
}
