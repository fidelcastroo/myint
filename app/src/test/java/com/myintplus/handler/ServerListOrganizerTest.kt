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
    ): ServersCache {
        val profile = ProfileItem.create(EConfigType.VLESS).apply {
            this.remarks = remarks
            this.countryCode = countryCode
            this.managedServerId = managedId
            this.server = server
            this.serverPort = port
        }
        return ServersCache(guid = guid, profile = profile)
    }

    @Test
    fun sortServers_putsTurkeyFirst_thenOtherCountries_thenNoFlagLast() {
        val list = listOf(
            server("g_none", "noflag"),
            server("g_de2", "almanya", "DE"),
            server("g_us", "amerika", "US"),
            server("g_tr2", "pınar", "TR"),
            server("g_de1", "almanya", "DE"),
            server("g_tr1", "pınar", "TR"),
            server("g_tr3", "pınar", "TR"),
        )
        val sorted = ServerListOrganizer.sortServers(list)
        assertEquals("TR", sorted[0].profile.countryCode)
        assertEquals("TR", sorted[1].profile.countryCode)
        assertEquals("TR", sorted[2].profile.countryCode)
        assertEquals("DE", sorted[3].profile.countryCode)
        assertEquals("DE", sorted[4].profile.countryCode)
        assertEquals("US", sorted[5].profile.countryCode)
        assertNull(sorted[6].profile.countryCode)
    }

    @Test
    fun computeDuplicateBadges_onlyNumbersSecondAndLaterDuplicates() {
        val list = listOf(
            server("tr1", "pınar", "TR"),
            server("tr2", "pınar", "TR"),
            server("tr3", "pınar", "TR"),
            server("de1", "almanya", "DE"),
            server("de2", "almanya", "DE"),
            server("nl1", "hollanda", "NL"),
        )
        val badges = ServerListOrganizer.computeDuplicateBadges(list)
        assertNull(badges["tr1"])
        assertEquals(2, badges["tr2"])
        assertEquals(3, badges["tr3"])
        assertNull(badges["de1"])
        assertEquals(2, badges["de2"])
        assertNull(badges["nl1"])
    }

    @Test
    fun deduplicateManagedByCanonicalUri_removesOnlyTrueDuplicates_preservesSameNameDifferentUri() {
        val items = listOf(
            ManagedServerItem(
                id = "1",
                targetEmail = "user@example.com",
                serverName = "pınar",
                vlessUri = "vless://uuid-a@1.1.1.1:443?type=ws#pinar",
                updatedAtMillis = 100L,
            ),
            ManagedServerItem(
                id = "2",
                targetEmail = "user@example.com",
                serverName = "pınar",
                vlessUri = "vless://uuid-a@1.1.1.1:443?type=ws#renamed-fragment",
                updatedAtMillis = 200L,
            ),
            ManagedServerItem(
                id = "3",
                targetEmail = "user@example.com",
                serverName = "pınar",
                vlessUri = "vless://uuid-b@2.2.2.2:443?type=ws#pinar2",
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
        val srv = server("g1", "pınar", "TR", managedId = "srv-uuid-1").profile
        val key = ServerListOrganizer.favoriteKey(srv)
        assertEquals("mid:srv-uuid-1", key)
        assertTrue(ServerListOrganizer.isFavorite(srv, setOf("mid:srv-uuid-1")))
        assertFalse(ServerListOrganizer.isFavorite(srv, setOf("mid:other")))
    }
}
