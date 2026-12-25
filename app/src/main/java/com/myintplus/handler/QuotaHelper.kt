package com.myintplus.handler

import com.myintplus.dto.entities.ProfileItem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

data class EffectiveQuotaState(
    val quotaBytes: Long? = null,
    val usedBytes: Long = 0L,
    val quotaLabel: String? = null,
    val expiresAtMillis: Long? = null,
    val isPublic: Boolean = false,
) {
    val isUnlimited: Boolean get() = quotaBytes == QUOTA_UNLIMITED_VALUE
    val isLimited: Boolean get() = quotaBytes != null && quotaBytes > 0L

    val remainingBytes: Long?
        get() = if (quotaBytes != null && quotaBytes > 0L) {
            (quotaBytes - usedBytes.coerceAtLeast(0L)).coerceAtLeast(0L)
        } else {
            null
        }

    val remainingRatio: Float
        get() {
            val total = quotaBytes ?: return 0f
            if (total <= 0L) return 0f
            val remaining = (total - usedBytes.coerceAtLeast(0L)).coerceAtLeast(0L)
            return (remaining.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
        }

    val isExhausted: Boolean
        get() = remainingBytes?.let { it <= 0L } ?: false

    companion object {
        const val QUOTA_UNLIMITED_VALUE = -1L
    }
}

object QuotaHelper {
    const val QUOTA_UNLIMITED_VALUE: Long = -1L
    const val UPDATED_BADGE_TTL_MS: Long = 24L * 60L * 60L * 1000L

    private val TURKISH_LOCALE: Locale = Locale.forLanguageTag("tr-TR")
    private val QUOTA_DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMMM yyyy HH:mm", TURKISH_LOCALE)
    private const val ONE_KB = 1024.0
    private const val ONE_MB = 1024.0 * 1024.0
    private const val ONE_GB = 1024.0 * 1024.0 * 1024.0

    /**
     * Resolves the effective quota for the currently selected server.
     *
     * Rules (strict per-server independence):
     * - Public server (`isPublicServer` or `subscriptionId == public_servers`):
     *   Uses ONLY `selectedProfile.quotaBytes` and `serverUsedBytes`. Never inherits
     *   `app_users.quota_bytes` or global personal usage.
     * - Personal server (`!isPublic`):
     *   If `selectedProfile.quotaBytes != null`, uses the server's own quota + usage.
     *   If `selectedProfile.quotaBytes == null`, falls back to `userQuotaBytes` + `userEffectiveUsedBytes`.
     * - No selected profile: falls back to `userQuotaBytes` + `userEffectiveUsedBytes`.
     */
    fun resolveEffectiveQuota(
        selectedProfile: ProfileItem?,
        serverLocalUsedBytes: Long,
        userQuotaBytes: Long?,
        userEffectiveUsedBytes: Long,
        isPublicGroup: Boolean = false,
    ): EffectiveQuotaState {
        val safeLocalServerUsed = serverLocalUsedBytes.coerceAtLeast(0L)
        val safeUserUsed = userEffectiveUsedBytes.coerceAtLeast(0L)
        if (selectedProfile == null) {
            return EffectiveQuotaState(
                quotaBytes = normalizeQuotaBytes(userQuotaBytes),
                usedBytes = safeUserUsed,
                quotaLabel = null,
                expiresAtMillis = null,
                isPublic = false,
            )
        }
        val isPublic = selectedProfile.isPublicServer || isPublicGroup
        val srvQuota = normalizeQuotaBytes(selectedProfile.quotaBytes)
        val srvUsed = maxOf(selectedProfile.serverUsedBytes.coerceAtLeast(0L), safeLocalServerUsed)
        val expiry = selectedProfile.expiresAtMillis?.takeIf { it > 0L }
        val cleanLabel = selectedProfile.quotaLabel?.trim()?.takeIf { it.isNotEmpty() }

        return if (isPublic) {
            EffectiveQuotaState(
                quotaBytes = srvQuota,
                usedBytes = srvUsed,
                quotaLabel = cleanLabel,
                expiresAtMillis = expiry,
                isPublic = true,
            )
        } else if (srvQuota != null) {
            EffectiveQuotaState(
                quotaBytes = srvQuota,
                usedBytes = srvUsed,
                quotaLabel = cleanLabel,
                expiresAtMillis = expiry,
                isPublic = false,
            )
        } else {
            EffectiveQuotaState(
                quotaBytes = normalizeQuotaBytes(userQuotaBytes),
                usedBytes = safeUserUsed,
                quotaLabel = cleanLabel,
                expiresAtMillis = expiry,
                isPublic = false,
            )
        }
    }

    fun normalizeQuotaBytes(raw: Long?): Long? = when {
        raw == QUOTA_UNLIMITED_VALUE -> QUOTA_UNLIMITED_VALUE
        raw != null && raw > 0L -> raw
        else -> null
    }

    /**
     * Badge stays visible ONLY while `isUpdatedBadge == true` AND strictly less than
     * 24 hours have elapsed since `updatedBadgeAtMillis` (or fallback `remoteUpdatedAtMillis`).
     */
    fun isUpdatedBadgeVisible(
        isUpdatedBadge: Boolean,
        updatedBadgeAtMillis: Long,
        remoteUpdatedAtMillis: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!isUpdatedBadge) return false
        val ts = if (updatedBadgeAtMillis > 0L) updatedBadgeAtMillis else remoteUpdatedAtMillis
        if (ts <= 0L) return false
        val elapsed = nowMillis - ts
        return elapsed < UPDATED_BADGE_TTL_MS
    }

    fun formatQuotaTitle(quotaBytes: Long, quotaLabel: String?): String {
        if (quotaBytes == QUOTA_UNLIMITED_VALUE) return "SINIRSIZ DATA"
        val totalText = formatPlanTotal(quotaBytes)
        val cleanLabel = quotaLabel?.trim()?.uppercase(TURKISH_LOCALE).orEmpty()
        return if (cleanLabel.isNotEmpty()) "$cleanLabel $totalText" else "$totalText KOTA"
    }

    /**
     * Formats a byte count using dot decimal notation matching the reference cards:
     * - 0 -> "0 KB"
     * - < 1 MB -> "512 KB"
     * - < 1 GB -> "624 MB" (or "12.4 MB" when fractional)
     * - >= 1 GB -> "99.57 GB" / "1.85 GB"
     */
    fun formatUsageAmount(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        if (safe == 0L) return "0 KB"
        return when {
            safe < ONE_MB.toLong() -> {
                val kb = (safe / ONE_KB).coerceAtLeast(1.0)
                "${round(kb).toLong()} KB"
            }
            safe < ONE_GB.toLong() -> {
                val mb = safe / ONE_MB
                val rounded = round(mb)
                if (abs(mb - rounded) < 0.05) {
                    "${rounded.toLong()} MB"
                } else {
                    String.format(Locale.US, "%.1f MB", mb)
                }
            }
            else -> {
                val gb = safe / ONE_GB
                val rounded = round(gb)
                if (abs(gb - rounded) < 0.005) {
                    "${rounded.toLong()} GB"
                } else {
                    String.format(Locale.US, "%.2f GB", gb)
                }
            }
        }
    }

    /**
     * Formats the remaining quota inside the donut ring:
     * - 0 -> "0 GB"
     * - < 1 MB -> "512 KB"
     * - < 1 GB -> "624 MB"
     * - >= 1 GB -> "3.15 GB" (or "5 GB" if whole)
     */
    fun formatRemainingAmount(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        if (safe == 0L) return "0 GB"
        if (safe < ONE_GB.toLong()) return formatUsageAmount(safe)
        val gb = safe / ONE_GB
        val rounded = round(gb)
        return if (abs(gb - rounded) < 0.005) {
            "${rounded.toLong()} GB"
        } else {
            String.format(Locale.US, "%.2f GB", gb)
        }
    }

    /**
     * Formats the total quota amount (e.g. "5 GB", "10.5 GB").
     */
    fun formatPlanTotal(quotaBytes: Long): String {
        if (quotaBytes == QUOTA_UNLIMITED_VALUE) return "Sınırsız"
        val safe = quotaBytes.coerceAtLeast(0L)
        val gb = safe / ONE_GB
        val rounded = round(gb)
        return if (abs(gb - rounded) < 0.05) {
            "${rounded.toLong()} GB"
        } else {
            String.format(Locale.US, "%.1f GB", gb)
        }
    }

    fun formatQuotaBadgeSummary(quotaBytes: Long?, quotaLabel: String?): String? {
        val normalized = normalizeQuotaBytes(quotaBytes) ?: return null
        if (normalized == QUOTA_UNLIMITED_VALUE) return "Sınırsız"
        val total = formatPlanTotal(normalized)
        val cleanLabel = quotaLabel?.trim()?.uppercase(TURKISH_LOCALE).orEmpty()
        return if (cleanLabel.isNotEmpty()) "$cleanLabel $total" else total
    }

    fun formatQuotaExpiryDate(expiresAtMillis: Long?): String {
        val ts = expiresAtMillis ?: return "Süresiz"
        if (ts <= 0L) return "Süresiz"
        val zdt = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault())
        return QUOTA_DATE_FORMATTER.format(zdt)
    }

    fun quotaGbToBytes(quotaGb: Double?): Long? = when {
        quotaGb == null || quotaGb == 0.0 -> null
        quotaGb == -1.0 -> QUOTA_UNLIMITED_VALUE
        quotaGb > 0.0 -> round(quotaGb * ONE_GB).toLong().takeIf { it > 0L }
        else -> null
    }
}
