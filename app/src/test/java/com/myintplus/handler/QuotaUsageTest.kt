package com.myintplus.handler

import com.myintplus.dto.UserQuotaStatus
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.enums.EConfigType
import com.myintplus.extension.toQuotaCompactString
import com.myintplus.extension.toQuotaPlanGbString
import com.myintplus.extension.toQuotaUsageString
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QuotaUsageTest {

    @Test
    fun `toQuotaUsageString formats zero, KB, MB, and GB values cleanly`() {
        assertEquals("0 KB", 0L.toQuotaUsageString())
        assertEquals("0 KB", (-100L).toQuotaUsageString())
        assertEquals("1 KB", 512L.toQuotaUsageString())
        assertEquals("512 KB", (512L * 1024L).toQuotaUsageString())
        assertEquals("2,5 MB", (5L * 1024L * 1024L / 2L).toQuotaUsageString())
        assertEquals("1,50 GB", (3L * 1024L * 1024L * 1024L / 2L).toQuotaUsageString())
    }

    @Test
    fun `toQuotaCompactString and toQuotaPlanGbString format assigned GB plans cleanly`() {
        val gb = 1024L * 1024L * 1024L
        assertEquals("0 GB", 0L.toQuotaCompactString())
        assertEquals("0 GB", (-500L).toQuotaCompactString())
        assertEquals("37,6 GB", (37.6 * gb).toLong().toQuotaCompactString())
        assertEquals("50 GB", (50L * gb).toQuotaPlanGbString())
        assertEquals("15,5 GB", (15.5 * gb).toLong().toQuotaPlanGbString())

        val status = UserQuotaStatus(quotaBytes = 50L * gb, totalUsedBytes = 55L * gb)
        val nonNegativeRemaining = (status.quotaBytes!! - status.totalUsedBytes).coerceAtLeast(0L)
        assertEquals(0L, nonNegativeRemaining)
        assertTrue(status.quotaBytes > 0L)

        val unlimited = UserQuotaStatus(quotaBytes = null, totalUsedBytes = 2L * gb)
        assertNull(unlimited.quotaBytes)
        assertFalse(unlimited.totalUsedBytes < 0L)
    }

    @Test
    fun `findMatchedUsedBytes carries over server quota across subscription sync`() {
        val oldNode = ProfileItem.create(EConfigType.VLESS).apply {
            remarks = "Germany 1"
            server = "de1.example.com"
            serverPort = "443"
            password = "uuid-de1"
        }
        val otherNode = ProfileItem.create(EConfigType.VLESS).apply {
            remarks = "Netherlands 1"
            server = "nl1.example.com"
            serverPort = "443"
            password = "uuid-nl1"
        }

        val replacedEntries = listOf(
            oldNode to 250_000_000L,
            otherNode to 10_000_000L,
        )

        val syncedSameNode = ProfileItem.create(EConfigType.VLESS).apply {
            remarks = "Germany 1"
            server = "de1.example.com"
            serverPort = "443"
            password = "uuid-de1"
        }
        val syncedRenamedSameEndpoint = ProfileItem.create(EConfigType.VLESS).apply {
            remarks = "Germany Fast"
            server = "DE1.EXAMPLE.COM"
            serverPort = "443"
            password = "uuid-de1"
        }
        val brandNewNode = ProfileItem.create(EConfigType.VLESS).apply {
            remarks = "Finland 1"
            server = "fi1.example.com"
            serverPort = "443"
            password = "uuid-fi1"
        }

        assertEquals(250_000_000L, ProfileReplacement.findMatchedUsedBytes(syncedSameNode, replacedEntries))
        assertEquals(250_000_000L, ProfileReplacement.findMatchedUsedBytes(syncedRenamedSameEndpoint, replacedEntries))
        assertEquals(0L, ProfileReplacement.findMatchedUsedBytes(brandNewNode, replacedEntries))
    }
}
