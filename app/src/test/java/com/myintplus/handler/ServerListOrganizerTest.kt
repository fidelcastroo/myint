package com.myintplus.handler

import com.myintplus.dto.ManagedServerItem
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.dto.entities.ServersCache
import com.myintplus.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ServerListOrganizerTest {

    private fun server(
        guid: String,
        remarks: String,
        countryCode: String? = null,
        managedId: String? = null,
        server: String = "example.com",
        port: String = "443",
        addedTime: Long = 0L,
    ): ServersCache {
        val profile = ProfileItem.create(EConfigType.VLESS).apply {
            this.remarks = remarks
            this.countryCode = countryCode
            this.managedServerId = managedId
            this.server = server
            this.serverPort = port
            this.addedTime = addedTime
        }
        return ServersCache(guid = guid, profile = profile)
    }

    @Test
    fun threeSameNameTurkeyServersWithDifferentUris_keepAllAndBadgeConsecutively() {
        val list = listOf(
            server("tr_c", "ornek", "TR", managedId = "id-3", server = "3.3.3.3", addedTime = 30L),
            server("tr_a", "ornek", "TR", managedId = "id-1", server = "1.1.1.1", addedTime = 10L),
            server("tr_b", "ornek", "TR", managedId = "id-2", server = "2.2.2.2", addedTime = 20L),
        )
        val sorted = ServerListOrganizer.sortServers(list)
        val badges = ServerListOrganizer.computeDuplicateBadges(sorted)
        assertEquals(listOf("tr_a", "tr_b", "tr_c"), sorted.map { it.guid })
        assertNull(badges["tr_a"])
        assertEquals(2, badges["tr_b"])
        assertEquals(3, badges["tr_c"])
    }

    @Test
    fun mixedCountriesAndFlagless_ordersTurkeyFirstThenTurkishNameThenFlaglessWithAdjacentGroups() {
        val list = listOf(
            server("nf2", "yedek", null, addedTime = 2L),
            server("nl1", "hollanda", "NL", addedTime = 1L),
            server("de_b2", "berlin", "DE", addedTime = 2L),
            server("tr_z", "zeytin", "TR", addedTime = 1L),
            server("de_a1", "almanya", "DE", addedTime = 1L),
            server("tr_a2", "ankara", "TR", addedTime = 2L),
            server("nf1", "yedek", null, addedTime = 1L),
            server("de_b1", "berlin", "DE", addedTime = 1L),
            server("tr_a1", "ankara [2]", "TR", addedTime = 1L),
            server("de_a2", "almanya", "DE", addedTime = 2L),
        )
        val sorted = ServerListOrganizer.sortServers(list)
        assertEquals(
            listOf("tr_a1", "tr_a2", "tr_z", "de_a1", "de_a2", "de_b1", "de_b2", "nl1", "nf1", "nf2"),
            sorted.map { it.guid }
        )
        val badges = ServerListOrganizer.computeDuplicateBadges(sorted)
        assertNull(badges["tr_a1"])
        assertEquals(2, badges["tr_a2"])
        assertNull(badges["tr_z"])
        assertNull(badges["de_a1"])
        assertEquals(2, badges["de_a2"])
        assertNull(badges["de_b1"])
        assertEquals(2, badges["de_b2"])
        assertNull(badges["nl1"])
        assertNull(badges["nf1"])
        assertEquals(2, badges["nf2"])
    }

    @Test
    fun managedServers_sortDeterministicallyAndComputeDuplicateBadges() {
        val items = listOf(
            ManagedServerItem(id = "m3", targetEmail = "test@example.com", serverName = "ornek", vlessUri = "vless://u3@3.3.3.3:443#ornek", countryCode = "TR", sortOrder = 2, updatedAtMillis = 300L),
            ManagedServerItem(id = "m1", targetEmail = "test@example.com", serverName = "ornek", vlessUri = "vless://u1@1.1.1.1:443#ornek", countryCode = "TR", sortOrder = 0, updatedAtMillis = 100L),
            ManagedServerItem(id = "m2", targetEmail = "test@example.com", serverName = "ornek", vlessUri = "vless://u2@2.2.2.2:443#ornek", countryCode = "TR", sortOrder = 1, updatedAtMillis = 200L),
            ManagedServerItem(id = "m4", targetEmail = "test@example.com", serverName = "tekli", vlessUri = "vless://u4@4.4.4.4:443#tekli", countryCode = "DE", sortOrder = 0, updatedAtMillis = 100L),
        )
        val sorted = ServerListOrganizer.sortManagedServers(items)
        val badges = ServerListOrganizer.computeManagedDuplicateBadges(sorted)
        assertEquals(listOf("m1", "m2", "m3", "m4"), sorted.map { it.id })
        assertNull(badges["m1"])
        assertEquals(2, badges["m2"])
        assertEquals(3, badges["m3"])
        assertNull(badges["m4"])
    }

    @Test
    fun deduplicateManagedByCanonicalUri_removesOnlyTrueDuplicates_preservesSameNameDifferentUri() {
        val items = listOf(
            ManagedServerItem(
                id = "1",
                targetEmail = "user@example.com",
                serverName = "ornek",
                vlessUri = "vless://uuid-a@1.1.1.1:443?type=ws#ornek",
                updatedAtMillis = 100L,
            ),
            ManagedServerItem(
                id = "2",
                targetEmail = "user@example.com",
                serverName = "ornek",
                vlessUri = "vless://uuid-a@1.1.1.1:443?type=ws#renamed-fragment",
                updatedAtMillis = 200L,
            ),
            ManagedServerItem(
                id = "3",
                targetEmail = "user@example.com",
                serverName = "ornek",
                vlessUri = "vless://uuid-b@2.2.2.2:443?type=ws#ornek2",
                updatedAtMillis = 150L,
            ),
        )
        val deduped = ServerListOrganizer.deduplicateManagedByCanonicalUri(items)
        assertEquals(2, deduped.size)
        assertTrue(deduped.any { it.id == "2" })
        assertTrue(deduped.any { it.id == "3" })
        assertFalse(deduped.any { it.id == "1" })
    }

    @Test
    fun favoriteKey_matchesByManagedId() {
        val srv = server("g1", "ornek", "TR", managedId = "srv-uuid-1").profile
        val key = ServerListOrganizer.favoriteKey(srv)
        assertEquals("mid:srv-uuid-1", key)
        assertTrue(ServerListOrganizer.isFavorite(srv, setOf("mid:srv-uuid-1")))
        assertFalse(ServerListOrganizer.isFavorite(srv, setOf("mid:other")))
    }
}
