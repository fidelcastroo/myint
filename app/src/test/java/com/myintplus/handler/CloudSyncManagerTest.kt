package com.myintplus.handler

import com.myintplus.dto.entities.ProfileItem
import com.myintplus.dto.entities.ServerAffiliationInfo
import com.myintplus.dto.entities.SubscriptionItem
import com.myintplus.enums.EConfigType
import com.myintplus.util.JsonUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CloudSyncManagerTest {

    @Test
    fun `computeUserIdSha256 normalizes case and whitespace`() {
        val raw = CloudSyncManager.computeUserIdSha256("  User.Name@Gmail.COM ")
        val canonical = CloudSyncManager.computeUserIdSha256("user.name@gmail.com")
        val other = CloudSyncManager.computeUserIdSha256("other@gmail.com")

        assertEquals(64, canonical.length)
        assertEquals(canonical, raw)
        assertNotEquals(canonical, other)
    }

    @Test
    fun `shouldBlockBackupUpload prevents empty local overwrite before cloud restore completes`() {
        assertTrue(CloudSyncManager.shouldBlockBackupUpload(isRestoringOrPending = true, isSnapshotEmpty = false, isUserRestoreVerified = true))
        assertTrue(CloudSyncManager.shouldBlockBackupUpload(isRestoringOrPending = false, isSnapshotEmpty = true, isUserRestoreVerified = false))
        assertFalse(CloudSyncManager.shouldBlockBackupUpload(isRestoringOrPending = false, isSnapshotEmpty = true, isUserRestoreVerified = true))
        assertFalse(CloudSyncManager.shouldBlockBackupUpload(isRestoringOrPending = false, isSnapshotEmpty = false, isUserRestoreVerified = false))

        CloudSyncManager.beginSignInRestore()
        assertTrue(CloudSyncManager.isCurrentlyRestoring())
        CloudSyncManager.endSignInRestore()
        assertFalse(CloudSyncManager.isCurrentlyRestoring())
    }

    @Test
    fun `CloudBackupPayload JSON roundtrip preserves profiles subscriptions and usedBytes`() {
        val profile = ProfileItem.create(EConfigType.VLESS).apply {
            remarks = "Frankfurt 01"
            server = "de.example.com"
            serverPort = "443"
            password = "uuid-1"
            subscriptionId = "sub-1"
        }
        val subscription = SubscriptionItem(
            remarks = "MyInt Sub",
            url = "https://example.com/sub",
        )
        val payload = CloudBackupPayload(
            version = 1,
            updatedAt = 1700000000000L,
            selectedServerGuid = "guid-1",
            subscriptionIds = listOf("sub-1"),
            subscriptions = mapOf("sub-1" to subscription),
            serverLists = mapOf("sub-1" to listOf("guid-1")),
            profiles = mapOf("guid-1" to profile),
            affiliations = mapOf("guid-1" to ServerAffiliationInfo(testDelayMillis = 42L, usedBytes = 512L * 1024L * 1024L)),
            settings = CloudSettingsSnapshot(
                strings = mapOf("pref_mode" to "VPN"),
                booleans = mapOf("pref_hotspot_enabled" to true),
                stringSets = mapOf("pref_per_app_proxy_set" to listOf("com.android.chrome")),
            ),
        )

        val json = JsonUtil.toJson(payload)
        val decoded = JsonUtil.fromJsonSafe(json, CloudBackupPayload::class.java)

        assertEquals("guid-1", decoded?.selectedServerGuid)
        assertEquals("Frankfurt 01", decoded?.profiles?.get("guid-1")?.remarks)
        assertEquals("https://example.com/sub", decoded?.subscriptions?.get("sub-1")?.url)
        assertEquals(512L * 1024L * 1024L, decoded?.affiliations?.get("guid-1")?.usedBytes)
        assertEquals(true, decoded?.settings?.booleans?.get("pref_hotspot_enabled"))
    }

    @Test
    fun `cloud sync config exposes v246 backup rpc and table constants`() {
        assertEquals("user_cloud_backups", CloudSyncConfig.TABLE_USER_CLOUD_BACKUPS)
        assertEquals("upsert_cloud_backup", CloudSyncConfig.RPC_UPSERT_CLOUD_BACKUP)
        assertEquals("get_cloud_backup", CloudSyncConfig.RPC_GET_CLOUD_BACKUP)
        assertEquals("increment_user_traffic", CloudSyncConfig.RPC_INCREMENT_USER_TRAFFIC)

        val managed = ProfileItem.create(EConfigType.VLESS).apply {
            isManagedServer = true
            isPublicServer = true
        }
        assertTrue(managed.isManagedServer)
        assertTrue(managed.isPublicServer)
    }
}
