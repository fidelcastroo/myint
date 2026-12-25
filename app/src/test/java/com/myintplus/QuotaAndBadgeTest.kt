package com.myintplus

import com.myintplus.enums.EConfigType
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.handler.QuotaHelper
import com.myintplus.handler.SupabaseMessagingManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.ZoneId

class QuotaAndBadgeTest {

    private val gb = 1024L * 1024L * 1024L
    private val mb = 1024L * 1024L

    @Test
    fun `unlimited quota card formats match reference design`() {
        assertEquals("SINIRSIZ DATA", QuotaHelper.formatQuotaTitle(-1L, "HAFTALIK"))
        assertEquals("Sınırsız", QuotaHelper.formatPlanTotal(-1L))
        assertEquals("0 KB", QuotaHelper.formatUsageAmount(0L))
        assertEquals("624 MB", QuotaHelper.formatUsageAmount(624L * mb))
        assertEquals("99.57 GB", QuotaHelper.formatUsageAmount((99.57 * gb).toLong()))
        assertEquals("Süresiz", QuotaHelper.formatQuotaExpiryDate(null))
        assertEquals("Süresiz", QuotaHelper.formatQuotaExpiryDate(0L))
    }

    @Test
    fun `limited quota card formats and ratios match reference design`() {
        val fiveGb = 5L * gb
        val used = (1.85 * gb).toLong()
        assertEquals("HAFTALIK 5 GB", QuotaHelper.formatQuotaTitle(fiveGb, "haftalık"))
        assertEquals("5 GB KOTA", QuotaHelper.formatQuotaTitle(fiveGb, null))
        assertEquals("5 GB KOTA", QuotaHelper.formatQuotaTitle(fiveGb, "   "))
        assertEquals("1.85 GB", QuotaHelper.formatUsageAmount(used))
        assertEquals("5 GB", QuotaHelper.formatPlanTotal(fiveGb))
        assertEquals("3.15 GB", QuotaHelper.formatRemainingAmount(fiveGb - used))
        assertEquals("0 GB", QuotaHelper.formatRemainingAmount(0L))

        val dec29 = LocalDateTime.of(2026, 12, 29, 21, 16)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        assertEquals("29 Aralık 2026 21:16", QuotaHelper.formatQuotaExpiryDate(dec29))
    }

    @Test
    fun `public server quota is strictly independent from personal user quota`() {
        val publicServerWithQuota = ProfileItem(
            configType = EConfigType.VLESS,
            isPublicServer = true,
            quotaBytes = 5L * gb,
            quotaLabel = "HAFTALIK",
            serverUsedBytes = (1.5 * gb).toLong(),
        )
        val stateLimited = QuotaHelper.resolveEffectiveQuota(
            selectedProfile = publicServerWithQuota,
            serverLocalUsedBytes = (2.0 * gb).toLong(),
            userQuotaBytes = -1L,
            userEffectiveUsedBytes = 99L * gb,
        )
        assertEquals(5L * gb, stateLimited.quotaBytes)
        assertEquals((2.0 * gb).toLong(), stateLimited.usedBytes)
        assertEquals("HAFTALIK", stateLimited.quotaLabel)
        assertTrue(stateLimited.isPublic)
        assertEquals(3L * gb, stateLimited.remainingBytes)
        assertFalse(stateLimited.isExhausted)

        val publicServerNoQuota = ProfileItem(
            configType = EConfigType.VLESS,
            isPublicServer = true,
            quotaBytes = null,
            serverUsedBytes = 250L * mb,
        )
        val stateUnset = QuotaHelper.resolveEffectiveQuota(
            selectedProfile = publicServerNoQuota,
            serverLocalUsedBytes = 100L * mb,
            userQuotaBytes = 10L * gb,
            userEffectiveUsedBytes = 50L * gb,
        )
        assertNull(stateUnset.quotaBytes)
        assertEquals(250L * mb, stateUnset.usedBytes)
        assertFalse(stateUnset.isExhausted)
    }

    @Test
    fun `personal server uses own quota if set and falls back to user quota otherwise`() {
        val personalWithOwnQuota = ProfileItem(
            configType = EConfigType.VLESS,
            isPublicServer = false,
            quotaBytes = 2L * gb,
            quotaLabel = "AYLIK",
            serverUsedBytes = 2L * gb,
        )
        val ownState = QuotaHelper.resolveEffectiveQuota(
            selectedProfile = personalWithOwnQuota,
            serverLocalUsedBytes = 0L,
            userQuotaBytes = -1L,
            userEffectiveUsedBytes = 500L * mb,
        )
        assertEquals(2L * gb, ownState.quotaBytes)
        assertEquals(0L, ownState.remainingBytes)
        assertTrue(ownState.isExhausted)

        val personalFallback = ProfileItem(
            configType = EConfigType.VLESS,
            isPublicServer = false,
            quotaBytes = null,
            serverUsedBytes = 10L * mb,
        )
        val fallbackState = QuotaHelper.resolveEffectiveQuota(
            selectedProfile = personalFallback,
            serverLocalUsedBytes = 10L * mb,
            userQuotaBytes = 10L * gb,
            userEffectiveUsedBytes = 3L * gb,
        )
        assertEquals(10L * gb, fallbackState.quotaBytes)
        assertEquals(3L * gb, fallbackState.usedBytes)
        assertEquals(7L * gb, fallbackState.remainingBytes)
    }

    @Test
    fun `updated badge silently expires after exactly 24 hours and refreshes on re-update`() {
        val now = 1_800_000_000_000L
        val ttl = QuotaHelper.UPDATED_BADGE_TTL_MS

        assertTrue(
            QuotaHelper.isUpdatedBadgeVisible(
                isUpdatedBadge = true,
                updatedBadgeAtMillis = now - (ttl - 60_000L),
                remoteUpdatedAtMillis = 0L,
                nowMillis = now,
            )
        )
        assertFalse(
            QuotaHelper.isUpdatedBadgeVisible(
                isUpdatedBadge = true,
                updatedBadgeAtMillis = now - ttl,
                remoteUpdatedAtMillis = 0L,
                nowMillis = now,
            )
        )
        assertFalse(
            QuotaHelper.isUpdatedBadgeVisible(
                isUpdatedBadge = true,
                updatedBadgeAtMillis = now - (ttl + 5_000L),
                remoteUpdatedAtMillis = now,
                nowMillis = now,
            )
        )
        assertFalse(
            QuotaHelper.isUpdatedBadgeVisible(
                isUpdatedBadge = false,
                updatedBadgeAtMillis = now,
                remoteUpdatedAtMillis = now,
                nowMillis = now,
            )
        )
        // Re-updating refreshes timestamp -> visible again
        assertTrue(
            QuotaHelper.isUpdatedBadgeVisible(
                isUpdatedBadge = true,
                updatedBadgeAtMillis = now - 1_000L,
                remoteUpdatedAtMillis = now - (ttl * 3),
                nowMillis = now,
            )
        )
    }

    @Test
    fun `v252 missing schema errors map to clear turkish sql migration message`() {
        assertEquals(
            SupabaseMessagingManager.V252_QUOTA_SCHEMA_ERROR_TR,
            SupabaseMessagingManager.formatSchemaErrorIfApplicable(
                "Could not find the function public.admin_set_server_quota in the schema cache (PGRST202)"
            )
        )
        assertEquals(
            SupabaseMessagingManager.V252_QUOTA_SCHEMA_ERROR_TR,
            SupabaseMessagingManager.formatSchemaErrorIfApplicable(
                "Could not find the 'quota_label' column of 'managed_servers' in the schema cache (PGRST204)"
            )
        )
        assertEquals(
            SupabaseMessagingManager.COUNTRY_CODE_SCHEMA_ERROR_TR,
            SupabaseMessagingManager.formatSchemaErrorIfApplicable(
                "Could not find the 'country_code' column of 'managed_servers' in the schema cache (PGRST204)"
            )
        )
    }
}
