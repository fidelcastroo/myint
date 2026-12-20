package com.myintplus.handler

import com.myintplus.AppConfig
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.dto.entities.RulesetItem
import com.myintplus.dto.entities.ServerAffiliationInfo
import com.myintplus.dto.entities.SubscriptionItem
import com.myintplus.util.JsonUtil
import com.myintplus.util.LogUtil
import com.myintplus.util.NetworkClientProvider
import android.content.Context
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class CloudSettingsSnapshot(
    val strings: Map<String, String> = emptyMap(),
    val booleans: Map<String, Boolean> = emptyMap(),
    val stringSets: Map<String, List<String>> = emptyMap(),
)

data class CloudBackupPayload(
    val version: Int = 2,
    val updatedAt: Long = 0L,
    val selectedServerGuid: String? = null,
    val subscriptionIds: List<String> = emptyList(),
    val subscriptions: Map<String, SubscriptionItem> = emptyMap(),
    val serverLists: Map<String, List<String>> = emptyMap(),
    val profiles: Map<String, ProfileItem> = emptyMap(),
    val rawConfigs: Map<String, String> = emptyMap(),
    val affiliations: Map<String, ServerAffiliationInfo> = emptyMap(),
    val routingRulesets: List<RulesetItem>? = null,
    val settings: CloudSettingsSnapshot = CloudSettingsSnapshot(),
)

sealed interface CloudSyncResult {
    data class Restored(val serverCount: Int) : CloudSyncResult
    data object NoRemoteBackup : CloudSyncResult
    data object SkippedUnconfigured : CloudSyncResult
    data class Error(val message: String) : CloudSyncResult
}

/**
 * Cloud backup & cross-device restore manager.
 * @author Rıdvan Bişi
 */
object CloudSyncManager {
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private val isRestoring = AtomicBoolean(false)

    @Volatile
    private var isSignInRestoreInProgress = false

    @Volatile
    private var pendingBackupJob: Job? = null

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    fun computeUserIdSha256(email: String): String {
        val normalized = email.trim().lowercase(Locale.ROOT)
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
    }

    fun isCurrentlyRestoring(): Boolean = isRestoring.get() || isSignInRestoreInProgress

    fun beginSignInRestore() {
        isSignInRestoreInProgress = true
        MmkvManager.setCloudInitialRestoreCompleted(false)
        pendingBackupJob?.cancel()
        pendingBackupJob = null
    }

    fun endSignInRestore() {
        isSignInRestoreInProgress = false
    }

    internal fun shouldBlockBackupUpload(
        isRestoringOrPending: Boolean,
        isSnapshotEmpty: Boolean,
        isUserRestoreVerified: Boolean,
        isInitialRestoreCompleted: Boolean = true,
    ): Boolean {
        return isRestoringOrPending ||
            !isInitialRestoreCompleted ||
            (isSnapshotEmpty && !isUserRestoreVerified)
    }

    fun signOut() {
        pendingBackupJob?.cancel()
        pendingBackupJob = null
        isSignInRestoreInProgress = false
        MmkvManager.clearSignedInAccount()
        MmkvManager.encodeSettings(AppConfig.PREF_VPN_SHOULD_STAY_CONNECTED, false)
    }

    suspend fun flushBackupBeforeLogout(): Boolean = flushBackupBeforeSignOut()

    suspend fun flushBackupBeforeSignOut(): Boolean = withContext(Dispatchers.IO) {
        pendingBackupJob?.cancel()
        pendingBackupJob = null
        MmkvManager.syncServerAffStorage()
        withTimeoutOrNull(8000L) {
            backupToCloudNow(showToast = false)
        } ?: false
    }

    fun scheduleAutoBackup(delayMs: Long = 2200L) {
        if (isCurrentlyRestoring()) return
        if (!MmkvManager.isSignedIn()) return
        if (!CloudSyncConfig.isConfigured()) return

        pendingBackupJob?.cancel()
        pendingBackupJob = syncScope.launch {
            delay(delayMs)
            backupToCloudNow(showToast = false)
        }
    }

    fun triggerImmediateBackup() {
        scheduleAutoBackup(delayMs = 120L)
    }

    suspend fun restoreFromCloud(context: Context, email: String): CloudSyncResult = withContext(Dispatchers.IO) {
        if (!CloudSyncConfig.isConfigured()) {
            LogUtil.i(AppConfig.TAG, "CloudSync: Supabase not configured, continuing with local data")
            return@withContext CloudSyncResult.SkippedUnconfigured
        }

        val cleanEmail = AdminPrivacy.normalizeEmail(email)
        if (cleanEmail.isEmpty()) {
            return@withContext CloudSyncResult.NoRemoteBackup
        }
        val userHash = computeUserIdSha256(cleanEmail)
        SupabaseMessagingManager.ensureValidSession()

        pendingBackupJob?.cancel()
        pendingBackupJob = null
        isRestoring.set(true)
        try {
            syncMutex.withLock {
                try {
                    val fetchResult = fetchRemoteBackupRow(cleanEmail, userHash)
                    if (fetchResult.errorMessage != null) {
                        return@withLock CloudSyncResult.Error(fetchResult.errorMessage)
                    }
                    val payloadElement = fetchResult.payloadElement
                    val payload = parsePayloadElement(payloadElement)
                    if (payload == null) {
                        MmkvManager.setVerifiedCloudUserId(userHash)
                        MmkvManager.setCloudRestoredEmail(cleanEmail)
                        MmkvManager.setCloudInitialRestoreCompleted(true)
                        val localSnapshot = MmkvManager.exportCloudBackupSnapshot()
                        if (localSnapshot.profiles.isNotEmpty() || localSnapshot.subscriptions.isNotEmpty()) {
                            uploadSnapshotLocked(cleanEmail, userHash, localSnapshot)
                        }
                        return@withLock CloudSyncResult.NoRemoteBackup
                    }

                    SupabaseMessagingManager.withServerSyncLock {
                        MmkvManager.restoreCloudBackupSnapshot(payload)
                    }
                    MmkvManager.refreshFavoriteServerKeys()
                    SettingsManager.initApp(context.applicationContext)
                    AppIconManager.syncFromCloud(context.applicationContext)
                    com.myintplus.ui.mobile.compose.ThemeEngine.syncFromCloud()
                    MmkvManager.setVerifiedCloudUserId(userHash)
                    MmkvManager.setCloudRestoredEmail(cleanEmail)
                    MmkvManager.setCloudInitialRestoreCompleted(true)
                    MmkvManager.setLastCloudSyncMillis(System.currentTimeMillis())

                    CloudSyncResult.Restored(payload.profiles.size)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "CloudSync: Failed to restore backup", e)
                    CloudSyncResult.Error(e.message ?: e.javaClass.simpleName)
                }
            }
        } finally {
            isRestoring.set(false)
        }
    }

    suspend fun backupToCloudNow(showToast: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        if (isCurrentlyRestoring()) return@withContext false
        val rawEmail = MmkvManager.getSignedInEmail() ?: return@withContext false
        val cleanEmail = AdminPrivacy.normalizeEmail(rawEmail)
        if (cleanEmail.isEmpty() || !CloudSyncConfig.isConfigured()) return@withContext false

        val userHash = computeUserIdSha256(cleanEmail)
        SupabaseMessagingManager.ensureValidSession()
        return@withContext syncMutex.withLock {
            val snapshot = MmkvManager.exportCloudBackupSnapshot()
            val isSnapshotEmpty = snapshot.profiles.isEmpty() && snapshot.subscriptions.isEmpty()
            val isVerified = MmkvManager.getVerifiedCloudUserId() == userHash
            val isRestoreCompleted = MmkvManager.isCloudInitialRestoreCompleted() || isVerified
            if (shouldBlockBackupUpload(
                    isRestoringOrPending = isCurrentlyRestoring(),
                    isSnapshotEmpty = isSnapshotEmpty,
                    isUserRestoreVerified = isVerified,
                    isInitialRestoreCompleted = isRestoreCompleted,
                )
            ) {
                LogUtil.w(AppConfig.TAG, "CloudSync: Skipped backup upload (restoring=$isSignInRestoreInProgress/${isRestoring.get()}, empty=$isSnapshotEmpty, verified=$isVerified, restoreCompleted=$isRestoreCompleted)")
                return@withLock false
            }
            val uploaded = uploadSnapshotLocked(cleanEmail, userHash, snapshot)
            if (uploaded && !isSnapshotEmpty) {
                MmkvManager.setVerifiedCloudUserId(userHash)
            }
            uploaded
        }
    }

    private data class RemoteBackupFetch(
        val payloadElement: JsonElement? = null,
        val errorMessage: String? = null,
    )

    private fun activeAuthBearer(): String {
        return MmkvManager.getSupabaseAccessToken() ?: CloudSyncConfig.SUPABASE_ANON_KEY
    }

    private fun fetchRemoteBackupRow(cleanEmail: String, userHash: String): RemoteBackupFetch {
        // 1. Primary path: SECURITY DEFINER RPC reading user_cloud_backups + user_backups
        val rpcUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_GET_CLOUD_BACKUP}"
        val rpcBody = JsonObject().apply {
            addProperty("p_user_email", cleanEmail)
            addProperty("p_user_hash", userHash)
        }
        val rpcReq = Request.Builder()
            .url(rpcUrl)
            .post(rpcBody.toString().toRequestBody(JSON_MEDIA_TYPE))
            .addHeader("apikey", CloudSyncConfig.SUPABASE_ANON_KEY)
            .addHeader("Authorization", "Bearer ${activeAuthBearer()}")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .build()

        var rpcMissing = false
        try {
            NetworkClientProvider.executeSupabaseResilient(rpcReq).use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val el = runCatching { JsonParser.parseString(body) }.getOrNull()
                    if (el != null && el.isJsonArray) {
                        val arr = el.asJsonArray
                        if (arr.size() == 0) return RemoteBackupFetch(payloadElement = null)
                        val row = arr[0].asJsonObject
                        val payload = row.get("backup_payload") ?: row.get("payload")
                        return RemoteBackupFetch(payloadElement = payload)
                    }
                } else if (response.code == 404 || body.contains("PGRST202", ignoreCase = true)) {
                    rpcMissing = true
                } else {
                    LogUtil.w(AppConfig.TAG, "CloudSync get_cloud_backup RPC HTTP ${response.code}: $body")
                    return RemoteBackupFetch(errorMessage = "HTTP ${response.code}")
                }
            }
        } catch (e: Exception) {
            if (!rpcMissing) {
                return RemoteBackupFetch(errorMessage = e.message ?: e.javaClass.simpleName)
            }
        }

        // 2. Fallback path: direct REST on user_backups for unmigrated projects
        val legacyUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_USER_BACKUPS}" +
            "?user_id=eq.$userHash&select=payload,updated_at&limit=1"
        val legacyReq = Request.Builder()
            .url(legacyUrl)
            .get()
            .addHeader("apikey", CloudSyncConfig.SUPABASE_ANON_KEY)
            .addHeader("Authorization", "Bearer ${activeAuthBearer()}")
            .addHeader("Accept", "application/json")
            .build()
        NetworkClientProvider.executeSupabaseResilient(legacyReq).use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                LogUtil.e(AppConfig.TAG, "CloudSync: Legacy restore HTTP ${response.code}: $body")
                return RemoteBackupFetch(errorMessage = "HTTP ${response.code}")
            }
            val parsed = JsonParser.parseString(body)
            if (!parsed.isJsonArray || parsed.asJsonArray.size() == 0) {
                return RemoteBackupFetch(payloadElement = null)
            }
            val row = parsed.asJsonArray[0].asJsonObject
            return RemoteBackupFetch(payloadElement = row.get("payload"))
        }
    }

    private fun uploadSnapshotLocked(
        cleanEmail: String,
        userHash: String,
        snapshot: CloudBackupPayload,
    ): Boolean {
        return try {
            val payloadTree = JsonParser.parseString(JsonUtil.toJson(snapshot))

            // 1. Primary path: SECURITY DEFINER RPC upsert_cloud_backup (syncs user_cloud_backups & user_backups)
            val rpcUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_UPSERT_CLOUD_BACKUP}"
            val rpcEnvelope = JsonObject().apply {
                addProperty("p_user_email", cleanEmail)
                add("p_backup_payload", payloadTree)
                addProperty("p_user_hash", userHash)
            }
            val rpcRequest = Request.Builder()
                .url(rpcUrl)
                .post(rpcEnvelope.toString().toRequestBody(JSON_MEDIA_TYPE))
                .addHeader("apikey", CloudSyncConfig.SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer ${activeAuthBearer()}")
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "application/json")
                .build()

            var responseCode: Int
            var responseBodyText: String
            var isSuccess: Boolean
            var fallbackToLegacy = false

            NetworkClientProvider.executeSupabaseResilient(rpcRequest).use { response ->
                responseCode = response.code
                responseBodyText = response.body?.string().orEmpty()
                isSuccess = response.isSuccessful
                if (!isSuccess && (responseCode == 404 || responseBodyText.contains("PGRST202", ignoreCase = true))) {
                    fallbackToLegacy = true
                }
            }

            if (fallbackToLegacy) {
                val envelope = JsonObject().apply {
                    addProperty("user_id", userHash)
                    add("payload", payloadTree)
                    addProperty("updated_at", Instant.now().toString())
                }
                val legacyUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_USER_BACKUPS}?on_conflict=user_id"
                val legacyReq = Request.Builder()
                    .url(legacyUrl)
                    .post(envelope.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .addHeader("apikey", CloudSyncConfig.SUPABASE_ANON_KEY)
                    .addHeader("Authorization", "Bearer ${activeAuthBearer()}")
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Prefer", "resolution=merge-duplicates,return=representation")
                    .build()
                NetworkClientProvider.executeSupabaseResilient(legacyReq).use { response ->
                    responseCode = response.code
                    responseBodyText = response.body?.string().orEmpty()
                    isSuccess = response.isSuccessful
                }
            }

            if (!isSuccess) {
                LogUtil.e(AppConfig.TAG, "CloudSync: Backup HTTP $responseCode: $responseBodyText")
                return false
            }

            isRestoring.set(true)
            try {
                MmkvManager.setLastCloudSyncMillis(System.currentTimeMillis())
            } finally {
                isRestoring.set(false)
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "CloudSync: Failed to upload backup", e)
            false
        }
    }

    internal fun parsePayloadElement(element: JsonElement?): CloudBackupPayload? {
        if (element == null || element.isJsonNull) return null
        val jsonText = when {
            element.isJsonObject -> element.toString()
            element.isJsonPrimitive && element.asJsonPrimitive.isString -> element.asString
            else -> return null
        }
        return JsonUtil.fromJsonSafe(jsonText, CloudBackupPayload::class.java)
    }
}
