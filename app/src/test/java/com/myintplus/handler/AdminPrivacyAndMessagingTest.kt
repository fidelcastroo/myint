package com.myintplus.handler

import com.google.gson.JsonParser
import com.myintplus.AppConfig
import com.myintplus.dto.AppUserItem
import com.myintplus.dto.ManagedServerItem
import com.myintplus.dto.MessagingFormatter
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.enums.EConfigType
import com.myintplus.ui.mobile.AssignCardDraft
import com.myintplus.ui.mobile.applyUriInputToDrafts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AdminPrivacyAndMessagingTest {

    @Test
    fun adminEmailIsNeverExposedInProfilesSenderLabelsOrText() {
        val adminEmail = "egecihangirx@gmail.com"
        assertFalse(AdminPrivacy.maskProfileEmail(adminEmail).contains(adminEmail, ignoreCase = true))
        assertEquals(AdminPrivacy.MASKED_ADMIN_ACCOUNT, AdminPrivacy.maskProfileEmail("  EGECIHANGIRX@gmail.com "))
        assertEquals("user@example.com", AdminPrivacy.maskProfileEmail("user@example.com"))

        assertEquals(AdminPrivacy.SENDER_ADMIN, AdminPrivacy.maskDisplayName("Ege", adminEmail))
        assertEquals(AdminPrivacy.SENDER_ADMIN, AdminPrivacy.maskDisplayName("egecihangirx", "user@example.com"))
        assertEquals("Dilara", AdminPrivacy.maskDisplayName("Dilara", "dilara@example.com"))

        assertEquals(AdminPrivacy.SENDER_ADMIN, AdminPrivacy.sanitizeSenderLabel("admin", adminEmail))
        assertEquals(AdminPrivacy.SENDER_SYSTEM, AdminPrivacy.sanitizeSenderLabel("system", adminEmail))
        assertEquals(AdminPrivacy.SENDER_ADMIN, AdminPrivacy.sanitizeSenderLabel("", adminEmail))

        val leaked = "Bakım bildirimi ($adminEmail) [[myint_link:vless://uuid@1.2.3.4:443#dilara]]"
        val masked = AdminPrivacy.maskSensitiveText(leaked)
        assertFalse(masked.contains(adminEmail, ignoreCase = true))
        assertFalse(masked.contains("myint_link"))
        assertTrue(masked.contains(AdminPrivacy.SENDER_ADMIN))
        assertEquals("vless://uuid@1.2.3.4:443#dilara", AdminPrivacy.extractEmbeddedLink(leaked))
    }

    @Test
    fun adminRpcVerificationIsStrictlyFailClosed() {
        assertFalse(AdminPrivacy.isOwnAdminEmail("other@gmail.com"))
        assertTrue(AdminPrivacy.isOwnAdminEmail("  egecihangirx@gmail.com "))

        assertFalse(AdminPrivacy.isVerifiedAdmin("other@gmail.com", rpcConfirmed = true))
        assertFalse(AdminPrivacy.isVerifiedAdmin("egecihangirx@gmail.com", rpcConfirmed = false))
        assertTrue(AdminPrivacy.isVerifiedAdmin("egecihangirx@gmail.com", rpcConfirmed = true))

        assertTrue(SupabaseMessagingManager.parseAdminRpcResponse("true"))
        assertTrue(SupabaseMessagingManager.parseAdminRpcResponse("{\"check_is_admin\":true}"))
        assertTrue(SupabaseMessagingManager.parseAdminRpcResponse("[{\"is_admin\":true}]"))
        assertFalse(SupabaseMessagingManager.parseAdminRpcResponse("false"))
        assertFalse(SupabaseMessagingManager.parseAdminRpcResponse(""))
        assertFalse(SupabaseMessagingManager.parseAdminRpcResponse("{\"error\":\"denied\"}"))
    }

    @Test
    fun fragmentNameDecodingAndDurationFormattingBehaveCorrectly() {
        assertEquals(
            "dilara",
            MessagingFormatter.extractFragmentServerName("vless://abc@1.2.3.4:443?type=ws#dilara")
        )
        assertEquals(
            "Dilara TR 01",
            MessagingFormatter.extractFragmentServerName("vless://abc@1.2.3.4:443#Dilara%20TR%2001")
        )
        assertNull(MessagingFormatter.extractFragmentServerName("vless://abc@1.2.3.4:443"))

        val now = 1_700_000_000_000L
        val active = MessagingFormatter.formatRemainingDuration(now + 5L * 86_400_000L, now)
        assertNotNull(active)
        assertFalse(active!!.isExpired)
        assertEquals(5L, active.remainingDays)
        assertEquals("5 gün kaldı", active.formattedLabel)

        val expired = MessagingFormatter.formatRemainingDuration(now - 10_000L, now)
        assertNotNull(expired)
        assertTrue(expired!!.isExpired)
        assertEquals("Süresi Doldu", expired.formattedLabel)

        val expiredProfile = ProfileItem(
            configType = EConfigType.VLESS,
            expiresAtMillis = now - 5_000L,
            isManagedServer = true,
        )
        assertTrue(expiredProfile.isExpired(now))
        assertFalse(ProfileItem(configType = EConfigType.VLESS, expiresAtMillis = now + 60_000L).isExpired(now))
    }

    @Test
    fun reconcileManagedProfilesHandlesBindRenameExtendAndDelete() {
        val future = 2_000_000_000_000L
        val localProfiles = mapOf(
            "guid-bound" to ProfileItem(
                configType = EConfigType.VLESS,
                remarks = "OldName",
                managedServerId = "srv-1",
                expiresAtMillis = 1_800_000_000_000L,
                isManagedServer = true,
            ),
            "guid-manual" to ProfileItem(
                configType = EConfigType.VLESS,
                remarks = "dilara",
            ),
            "guid-removed" to ProfileItem(
                configType = EConfigType.VLESS,
                remarks = "RemovedRemote",
                managedServerId = "srv-deleted",
                expiresAtMillis = 1_800_000_000_000L,
                isManagedServer = true,
            ),
            "guid-personal" to ProfileItem(
                configType = EConfigType.VLESS,
                remarks = "MyLocalServer",
            ),
        )

        val remote = listOf(
            ManagedServerItem(
                id = "srv-1",
                targetEmail = "user@gmail.com",
                serverName = "RemoteRenamed",
                expiresAtMillis = future,
            ),
            ManagedServerItem(
                id = "srv-2",
                targetEmail = "user@gmail.com",
                serverName = "dilara",
                expiresAtMillis = future + 86_400_000L,
            ),
        )

        val reconciled = SupabaseMessagingManager.reconcileManagedProfiles(localProfiles, remote)
        assertTrue(reconciled.changed)
        assertEquals(setOf("guid-removed"), reconciled.removedGuids)
        assertEquals("RemoteRenamed", reconciled.updatedProfiles["guid-bound"]?.remarks)
        assertEquals(future, reconciled.updatedProfiles["guid-bound"]?.expiresAtMillis)
        assertEquals("srv-2", reconciled.updatedProfiles["guid-manual"]?.managedServerId)
        assertTrue(reconciled.updatedProfiles["guid-manual"]?.isManagedServer == true)
        assertNull(reconciled.updatedProfiles["guid-personal"])
        assertFalse("guid-personal" in reconciled.removedGuids)
    }

    @Test
    fun reconcileManagedProfilesRebindsLiveUriAndTracksExpiredUnnotifiedServers() {
        val now = 1_750_000_000_000L
        val localProfiles = mapOf(
            "guid-1" to ProfileItem(
                configType = EConfigType.VLESS,
                subscriptionId = "sub-custom",
                addedTime = 123456L,
                remarks = "dilara",
                server = "old.example.com",
                serverPort = "443",
                password = "old-uuid",
                managedServerId = "srv-bind",
                expiresAtMillis = now + 86_400_000L,
                isManagedServer = true,
            ),
        )
        val newUri = "vless://new-uuid@new.example.com:8443?security=tls#dilara"
        val remote = listOf(
            ManagedServerItem(
                id = "srv-bind",
                targetEmail = "user@gmail.com",
                serverName = "dilara",
                vlessUri = newUri,
                expiresAtMillis = now + 10L * 86_400_000L,
                isUpdatedBadge = true,
                updatedAtMillis = now,
            ),
            ManagedServerItem(
                id = "srv-new",
                targetEmail = "user@gmail.com",
                serverName = "yeni",
                vlessUri = "vless://u@1.2.3.4:443#yeni",
                expiresAtMillis = now + 5L * 86_400_000L,
            ),
        )

        val reconciled = SupabaseMessagingManager.reconcileManagedProfiles(
            localProfiles = localProfiles,
            remoteManagedServers = remote,
            parseUri = { uri ->
                if (uri == newUri) {
                    ProfileItem(
                        configType = EConfigType.VLESS,
                        remarks = "dilara",
                        server = "new.example.com",
                        serverPort = "8443",
                        password = "new-uuid",
                    )
                } else {
                    null
                }
            },
        )

        assertTrue(reconciled.changed)
        assertEquals(setOf("guid-1"), reconciled.updatedConnectionGuids)
        val rebound = reconciled.updatedProfiles["guid-1"]
        assertNotNull(rebound)
        assertEquals("new.example.com", rebound!!.server)
        assertEquals("8443", rebound.serverPort)
        assertEquals("new-uuid", rebound.password)
        assertEquals("sub-custom", rebound.subscriptionId)
        assertEquals(123456L, rebound.addedTime)
        assertTrue(rebound.isUpdatedBadge)
        assertEquals(listOf("srv-new"), reconciled.unmatchedRemoteServers.map { it.id })

        val expiryCandidates = listOf(
            ManagedServerItem(id = "exp-1", expiresAtMillis = now - 1_000L, expiryNotified = false),
            ManagedServerItem(id = "exp-already", expiresAtMillis = now - 1_000L, expiryNotified = true),
            ManagedServerItem(id = "active", expiresAtMillis = now + 60_000L, expiryNotified = false),
            ManagedServerItem(id = "no-exp", expiresAtMillis = 0L, expiryNotified = false),
        )
        val unnotified = SupabaseMessagingManager.findExpiredUnnotifiedServers(expiryCandidates, nowMillis = now)
        assertEquals(listOf("exp-1"), unnotified.map { it.id })
    }

    @Test
    fun parseAdminMemberRpcRowsParsesRegisteredAndUnassignedMembersAndUsage() {
        val rawJson = """
            [
              {
                "email": "Dilara@Gmail.com",
                "display_name": "Dilara",
                "is_registered": true,
                "server_names": ["TR-VIP", "DE-VIP"],
                "total_used_bytes": 15728640,
                "last_active_at": "2026-12-12T10:30:00Z"
              },
              {
                "email": "invited@gmail.com",
                "display_name": "invited",
                "is_registered": false,
                "server_names": ["NL-01"],
                "total_used_bytes": 0,
                "last_active_at": null
              }
            ]
        """.trimIndent()

        val parsed = SupabaseMessagingManager.parseAdminMemberRpcRows(
            JsonParser.parseString(rawJson).asJsonArray
        )
        assertEquals(2, parsed.size)

        val dilara = parsed[0]
        assertEquals("dilara@gmail.com", dilara.email)
        assertEquals("Dilara", dilara.displayName)
        assertTrue(dilara.isRegistered)
        assertEquals(listOf("TR-VIP", "DE-VIP"), dilara.serverNames)
        assertEquals(15_728_640L, dilara.usedBytes)
        assertTrue(dilara.lastSeenAtMillis > 0L)

        val invited = parsed[1]
        assertEquals("invited@gmail.com", invited.email)
        assertFalse(invited.isRegistered)
        assertEquals(listOf("NL-01"), invited.serverNames)
        assertEquals(0L, invited.usedBytes)
        assertEquals(0L, invited.lastSeenAtMillis)
    }

    @Test
    fun mergeFallbackMembersCombinesRegisteredUsersAndManagedServerTargets() {
        val appUsers = listOf(
            AppUserItem(
                id = "u-1",
                email = "dilara@gmail.com",
                displayName = "Dilara",
                usedBytes = 5_000_000L,
                activeServerName = "TR-01",
                lastSeenAt = "2026-12-12T08:00:00Z",
                lastSeenAtMillis = 1_797_062_400_000L,
            )
        )
        val managedServers = listOf(
            ManagedServerItem(
                id = "s-1",
                targetEmail = "Dilara@Gmail.com",
                serverName = "DE-02",
            ),
            ManagedServerItem(
                id = "s-2",
                targetEmail = "onlyassigned@gmail.com",
                serverName = "FR-VIP",
            ),
            ManagedServerItem(
                id = "s-3",
                targetEmail = "onlyassigned@gmail.com",
                serverName = "TR-VIP",
            ),
        )

        val merged = SupabaseMessagingManager.mergeFallbackMembers(appUsers, managedServers)
        assertEquals(2, merged.size)

        val registered = merged[0]
        assertEquals("dilara@gmail.com", registered.email)
        assertTrue(registered.isRegistered)
        assertEquals(listOf("DE-02", "TR-01"), registered.serverNames)
        assertEquals(5_000_000L, registered.usedBytes)

        val unassigned = merged[1]
        assertEquals("onlyassigned@gmail.com", unassigned.email)
        assertFalse(unassigned.isRegistered)
        assertEquals(listOf("FR-VIP", "TR-VIP"), unassigned.serverNames)
        assertEquals(0L, unassigned.usedBytes)
    }

    @Test
    fun mergeFallbackMembersExcludesPublicSentinelServers() {
        val managedServers = listOf(
            ManagedServerItem(
                id = "pub-1",
                targetEmail = AppConfig.PUBLIC_SERVER_TARGET_EMAIL,
                serverName = "Public TR",
                isPublic = true,
            ),
            ManagedServerItem(
                id = "priv-1",
                targetEmail = "member@gmail.com",
                serverName = "Member DE",
                isPublic = false,
            ),
        )
        val merged = SupabaseMessagingManager.mergeFallbackMembers(emptyList(), managedServers)
        assertEquals(1, merged.size)
        assertEquals("member@gmail.com", merged[0].email)
    }

    @Test
    fun reconcilePublicProfilesIsolatesPublicGroupAndPreservesPersonalProfiles() {
        val future = 2_100_000_000_000L
        val localProfiles = mapOf(
            "pub-keep" to ProfileItem(
                configType = EConfigType.VLESS,
                subscriptionId = AppConfig.PUBLIC_SERVERS_GROUP_ID,
                remarks = "Old Public",
                managedServerId = "pub-1",
                isManagedServer = true,
                isPublicServer = true,
                expiresAtMillis = future - 10_000L,
            ),
            "pub-stale" to ProfileItem(
                configType = EConfigType.VLESS,
                subscriptionId = AppConfig.PUBLIC_SERVERS_GROUP_ID,
                remarks = "Deleted Public",
                managedServerId = "pub-deleted",
                isManagedServer = true,
                isPublicServer = true,
            ),
            "personal-1" to ProfileItem(
                configType = EConfigType.VLESS,
                subscriptionId = AppConfig.DEFAULT_SUBSCRIPTION_ID,
                remarks = "Personal Node",
                isPublicServer = false,
            ),
        )
        val remotePublic = listOf(
            ManagedServerItem(
                id = "pub-1",
                targetEmail = AppConfig.PUBLIC_SERVER_TARGET_EMAIL,
                serverName = "Public TR Updated",
                expiresAtMillis = future,
                isPublic = true,
            ),
            ManagedServerItem(
                id = "pub-2",
                targetEmail = AppConfig.PUBLIC_SERVER_TARGET_EMAIL,
                serverName = "Public NL",
                vlessUri = "vless://u@1.2.3.4:443#Public%20NL",
                expiresAtMillis = future,
                isPublic = true,
            ),
        )

        val result = SupabaseMessagingManager.reconcilePublicProfiles(localProfiles, remotePublic)
        assertTrue(result.changed)
        assertEquals(setOf("pub-stale"), result.removedGuids)
        assertFalse("personal-1" in result.removedGuids)
        assertEquals("Public TR Updated", result.updatedProfiles["pub-keep"]?.remarks)
        assertTrue(result.updatedProfiles["pub-keep"]?.isPublicServer == true)
        assertEquals(listOf("pub-2"), result.unmatchedRemoteServers.map { it.id })
    }

    @Test
    fun applyUriInputToDraftsSplitsMultiLinePasteAndAutoFillsFragmentNames() {
        var nextId = 2
        val initial = listOf(AssignCardDraft(id = 1))
        val pasted = "vless://a@1.1.1.1:443#TR-Fast\ntrojan://b@2.2.2.2:443#DE%20Pro"
        val updated = applyUriInputToDrafts(initial, 0, pasted) { nextId++ }
        assertEquals(2, updated.size)
        assertEquals("vless://a@1.1.1.1:443#TR-Fast", updated[0].rawUri)
        assertEquals("TR-Fast", updated[0].customName)
        assertEquals("trojan://b@2.2.2.2:443#DE%20Pro", updated[1].rawUri)
        assertEquals("DE Pro", updated[1].customName)

        // Manual custom name should not be overwritten by single-line URI edit
        val withManual = listOf(AssignCardDraft(id = 1, customName = "CustomLabel", nameManuallyEdited = true))
        val edited = applyUriInputToDrafts(withManual, 0, "vless://x@1.1.1.1:443#Ignored") { nextId++ }
        assertEquals("CustomLabel", edited[0].customName)
    }

    @Test
    fun deduplicateManagedServersRemovesDuplicateIdsAndIdenticalTargetUris() {
        val items = listOf(
            ManagedServerItem(
                id = "srv-1",
                targetEmail = " User@Gmail.com ",
                serverName = "Old Copy",
                vlessUri = "vless://u@1.2.3.4:443#TR",
                updatedAtMillis = 100L,
            ),
            ManagedServerItem(
                id = "srv-1",
                targetEmail = "user@gmail.com",
                serverName = "Latest By Id",
                vlessUri = "vless://u@1.2.3.4:443#TR",
                updatedAtMillis = 200L,
            ),
            ManagedServerItem(
                id = "srv-2",
                targetEmail = "USER@gmail.com",
                serverName = "Duplicate Uri Newer",
                vlessUri = "vless://u@1.2.3.4:443#TR",
                updatedAtMillis = 300L,
            ),
            ManagedServerItem(
                id = "pub-1",
                targetEmail = AppConfig.PUBLIC_SERVER_TARGET_EMAIL,
                serverName = "Public Copy 1",
                vlessUri = "vless://p@9.9.9.9:443#Pub",
                isPublic = true,
                updatedAtMillis = 150L,
            ),
            ManagedServerItem(
                id = "pub-2",
                targetEmail = "__public__",
                serverName = "Public Copy 2",
                vlessUri = "vless://p@9.9.9.9:443#Pub",
                isPublic = true,
                updatedAtMillis = 250L,
            ),
        )

        val deduped = SupabaseMessagingManager.deduplicateManagedServers(items)
        assertEquals(2, deduped.size)
        assertEquals("Duplicate Uri Newer", deduped[0].serverName)
        assertEquals("Public Copy 2", deduped[1].serverName)
    }

    @Test
    fun reconcileProfilesRemovesDuplicateLocalProfilesWithSameManagedIdOrIdentity() {
        val future = 2_200_000_000_000L
        val localManaged = mapOf(
            "guid-selected" to ProfileItem(
                configType = EConfigType.VLESS,
                remarks = "TR-1",
                server = "1.2.3.4",
                serverPort = "443",
                password = "uuid",
                managedServerId = "srv-1",
                isManagedServer = true,
                expiresAtMillis = future,
            ),
            "guid-dup-id" to ProfileItem(
                configType = EConfigType.VLESS,
                remarks = "TR-1 Copy",
                server = "1.2.3.4",
                serverPort = "443",
                password = "uuid",
                managedServerId = "srv-1",
                isManagedServer = true,
                expiresAtMillis = future,
            ),
        )
        val remoteManaged = listOf(
            ManagedServerItem(
                id = "srv-1",
                targetEmail = "member@gmail.com",
                serverName = "TR-1",
                vlessUri = "vless://uuid@1.2.3.4:443#TR-1",
                expiresAtMillis = future,
            )
        )
        val managedRes = SupabaseMessagingManager.reconcileManagedProfiles(
            localProfiles = localManaged,
            remoteManagedServers = remoteManaged,
            selectedGuid = "guid-selected",
        )
        assertEquals(setOf("guid-dup-id"), managedRes.removedGuids)

        val localPublic = mapOf(
            "pub-a" to ProfileItem(
                configType = EConfigType.VLESS,
                subscriptionId = AppConfig.PUBLIC_SERVERS_GROUP_ID,
                remarks = "Pub",
                server = "5.5.5.5",
                serverPort = "443",
                password = "pub-u",
                managedServerId = "pub-1",
                isManagedServer = true,
                isPublicServer = true,
                expiresAtMillis = future,
            ),
            "pub-b" to ProfileItem(
                configType = EConfigType.VLESS,
                subscriptionId = AppConfig.PUBLIC_SERVERS_GROUP_ID,
                remarks = "Pub Dup",
                server = "5.5.5.5",
                serverPort = "443",
                password = "pub-u",
                managedServerId = "pub-2",
                isManagedServer = true,
                isPublicServer = true,
                expiresAtMillis = future,
            ),
        )
        val remotePublic = listOf(
            ManagedServerItem(
                id = "pub-1",
                targetEmail = AppConfig.PUBLIC_SERVER_TARGET_EMAIL,
                serverName = "Pub",
                vlessUri = "vless://pub-u@5.5.5.5:443#Pub",
                expiresAtMillis = future,
                isPublic = true,
            ),
            ManagedServerItem(
                id = "pub-2",
                targetEmail = AppConfig.PUBLIC_SERVER_TARGET_EMAIL,
                serverName = "Pub",
                vlessUri = "vless://pub-u@5.5.5.5:443#Pub",
                expiresAtMillis = future,
                isPublic = true,
            ),
        )
        val publicRes = SupabaseMessagingManager.reconcilePublicProfiles(
            localProfiles = localPublic,
            remotePublicServers = remotePublic,
            selectedGuid = "pub-a",
        )
        assertEquals(setOf("pub-b"), publicRes.removedGuids)
    }

    @Test
    fun parseAdminMemberRpcRowsSupportsUserIdRxTxAndMissingIdColumn() {
        val rawJson = """
            [
              {
                "user_id": "auth-uid-99",
                "email": "Member@Example.com",
                "display_name": "Member",
                "is_registered": true,
                "server_names": ["TR-VIP"],
                "bytes_downloaded": 2048,
                "bytes_uploaded": 1024,
                "total_bytes_used": 3072,
                "active_servers_count": 1,
                "last_seen_at": "2026-12-16T01:00:00Z",
                "created_at": "2026-12-10T10:00:00Z"
              }
            ]
        """.trimIndent()
        val parsed = SupabaseMessagingManager.parseAdminMemberRpcRows(
            JsonParser.parseString(rawJson).asJsonArray
        )
        assertEquals(1, parsed.size)
        val item = parsed[0]
        assertEquals("auth-uid-99", item.id)
        assertEquals("member@example.com", item.email)
        assertEquals(2048L, item.bytesDownloaded)
        assertEquals(1024L, item.bytesUploaded)
        assertEquals(3072L, item.usedBytes)
        assertEquals(1L, item.activeServersCount)
        assertEquals("2026-12-10T10:00:00Z", item.createdAt)
    }
}
