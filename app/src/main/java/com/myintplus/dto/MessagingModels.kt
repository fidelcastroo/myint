package com.myintplus.dto

import com.myintplus.handler.AdminPrivacy
import com.myintplus.util.Utils
import java.net.URI
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class AppAnnouncementItem(
    val id: String = "",
    val createdAt: String = "",
    val createdAtMillis: Long = 0L,
    val targetEmail: String? = null,
    val title: String = "",
    val message: String = "",
    val isActive: Boolean = true,
)

data class AppMessageItem(
    val id: String = "",
    val createdAt: String = "",
    val createdAtMillis: Long = 0L,
    val userEmail: String = "",
    val userName: String = "",
    val senderRole: String = "",
    val title: String = "",
    val body: String = "",
    val category: String = "",
    val isRead: Boolean = false,
)

data class ManagedServerItem(
    val id: String = "",
    val updatedAt: String = "",
    val updatedAtMillis: Long = 0L,
    val targetEmail: String = "",
    val serverName: String = "",
    val vlessUri: String = "",
    val expiresAt: String = "",
    val expiresAtMillis: Long = 0L,
    val isPublic: Boolean = false,
    val sortOrder: Int = 0,
    val isUpdatedBadge: Boolean = false,
    val expiryNotified: Boolean = false,
    val countryCode: String? = null,
    val quotaBytes: Long? = null,
    val quotaLabel: String? = null,
    val updatedBadgeAt: String = "",
    val updatedBadgeAtMillis: Long = 0L,
    val serverUsedBytes: Long = 0L,
)

data class BatchServerEntry(
    val rawUri: String,
    val serverName: String? = null,
    val sortOrder: Int = 0,
    val countryCode: String? = null,
)

data class RenewalRequestItem(
    val id: String = "",
    val createdAt: String = "",
    val createdAtMillis: Long = 0L,
    val userEmail: String = "",
    val userName: String = "",
    val status: String = "pending",
    val serverName: String = "",
)

data class AppUserItem(
    val id: String = "",
    val email: String = "",
    val displayName: String = "",
    val isRegistered: Boolean = true,
    val serverNames: List<String> = emptyList(),
    val usedBytes: Long = 0L,
    val bytesDownloaded: Long = 0L,
    val bytesUploaded: Long = 0L,
    val quotaBytes: Long? = null,
    val activeServersCount: Long = 0L,
    val activeServerName: String = "",
    val lastSeenAt: String = "",
    val lastSeenAtMillis: Long = 0L,
    val createdAt: String = "",
)

data class UserQuotaStatus(
    val email: String = "",
    val quotaBytes: Long? = null,
    val totalUsedBytes: Long = 0L,
    val bytesDownloaded: Long = 0L,
    val bytesUploaded: Long = 0L,
)

data class PublicServerUsageUser(
    val userEmail: String = "",
    val connectCount: Int = 0,
    val lastConnectedAt: String = "",
    val lastConnectedAtMillis: Long = 0L,
)

data class UnifiedMessageFeedItem(
    val key: String,
    val rawId: String,
    val isAnnouncement: Boolean,
    val senderLabel: String,
    val badgeLabel: String,
    val title: String,
    val body: String,
    val category: String,
    val timestampMillis: Long,
    val isFromCurrentUser: Boolean,
    val isUnread: Boolean,
)

data class RemainingDurationInfo(
    val isExpired: Boolean,
    val remainingDays: Long,
    val formattedLabel: String,
)

data class AdminDashboardData(
    val renewalRequests: List<RenewalRequestItem> = emptyList(),
    val messages: List<AppMessageItem> = emptyList(),
    val managedServers: List<ManagedServerItem> = emptyList(),
    val announcements: List<AppAnnouncementItem> = emptyList(),
    val users: List<AppUserItem> = emptyList(),
    val membersError: String? = null,
)

data class MessageSyncSummary(
    val unreadCount: Int = 0,
    val serversChanged: Boolean = false,
    val updatedSelectedConnection: Boolean = false,
    val removedSelectedServer: Boolean = false,
    val announcementsCount: Int = 0,
    val messagesCount: Int = 0,
    val syncError: String? = null,
)

object MessagingFormatter {
    private val TURKISH_LOCALE = Locale.forLanguageTag("tr-TR")
    private val DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", TURKISH_LOCALE)
    private val DATE_FORMATTER = DateTimeFormatter.ofPattern("dd.MM.yyyy", TURKISH_LOCALE)

    fun parseTimestampMillis(raw: String?): Long {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return 0L
        trimmed.toLongOrNull()?.let { numeric ->
            return if (numeric in 1L..9_999_999_999L) numeric * 1000L else numeric
        }
        runCatching { return Instant.parse(trimmed).toEpochMilli() }
        runCatching { return OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }
        runCatching {
            val ldt = LocalDateTime.parse(trimmed)
            return ldt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }
        return 0L
    }

    private val ISO_UTC_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).withZone(ZoneId.of("UTC"))

    fun toIsoUtcString(millis: Long): String = ISO_UTC_FORMATTER.format(Instant.ofEpochMilli(millis))

    fun formatTurkishDateTime(millis: Long): String {
        if (millis <= 0L) return "-"
        val zdt = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        return DATE_TIME_FORMATTER.format(zdt)
    }

    fun formatTurkishDate(millis: Long): String {
        if (millis <= 0L) return "-"
        val zdt = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        return DATE_FORMATTER.format(zdt)
    }

    fun formatRemainingDuration(
        expiresAtMillis: Long?,
        nowMillis: Long = System.currentTimeMillis(),
    ): RemainingDurationInfo? {
        if (expiresAtMillis == null || expiresAtMillis <= 0L) return null
        val diff = expiresAtMillis - nowMillis
        if (diff <= 0L) {
            return RemainingDurationInfo(
                isExpired = true,
                remainingDays = 0L,
                formattedLabel = "Süresi Doldu",
            )
        }
        val dayMs = 24L * 60L * 60L * 1000L
        val hourMs = 60L * 60L * 1000L
        val days = diff / dayMs
        val hours = (diff % dayMs) / hourMs
        val label = when {
            days >= 1L -> "${days} gün kaldı"
            hours >= 1L -> "${hours} saat kaldı"
            else -> "< 1 saat kaldı"
        }
        return RemainingDurationInfo(
            isExpired = false,
            remainingDays = days,
            formattedLabel = label,
        )
    }

    fun extractFragmentServerName(rawLink: String?): String? {
        val trimmed = rawLink?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val hashIndex = trimmed.lastIndexOf('#')
        if (hashIndex in 0 until trimmed.lastIndex) {
            val fragment = trimmed.substring(hashIndex + 1).trim()
            if (fragment.isNotEmpty()) {
                val decoded = Utils.decodeURIComponent(fragment).trim()
                if (decoded.isNotEmpty()) return AdminPrivacy.maskSensitiveText(decoded)
            }
        }
        return runCatching {
            val uri = URI(Utils.fixIllegalUrl(trimmed))
            val decoded = Utils.decodeURIComponent(uri.fragment.orEmpty()).trim()
            decoded.takeIf { it.isNotEmpty() }?.let(AdminPrivacy::maskSensitiveText)
        }.getOrNull()
    }
}
