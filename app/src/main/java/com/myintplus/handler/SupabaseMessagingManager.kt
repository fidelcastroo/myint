package com.myintplus.handler

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.myintplus.AppConfig
import com.myintplus.dto.AdminDashboardData
import com.myintplus.dto.AppAnnouncementItem
import com.myintplus.dto.AppMessageItem
import com.myintplus.dto.AppUserItem
import com.myintplus.dto.BatchServerEntry
import com.myintplus.dto.ManagedServerItem
import com.myintplus.dto.MessageSyncSummary
import com.myintplus.dto.MessagingFormatter
import com.myintplus.dto.PublicServerUsageUser
import com.myintplus.dto.RenewalRequestItem
import com.myintplus.dto.UnifiedMessageFeedItem
import com.myintplus.dto.UserQuotaStatus
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.helper.MessageNotificationHelper
import com.myintplus.util.JsonUtil
import com.myintplus.util.CountryCatalog
import com.myintplus.util.LogUtil
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.myintplus.util.NetworkClientProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

sealed interface MessagingOpResult {
    data object Success : MessagingOpResult
    data class Error(val message: String) : MessagingOpResult
}

internal data class ManagedReconcileResult(
    val changed: Boolean,
    val updatedProfiles: Map<String, ProfileItem>,
    val removedGuids: Set<String>,
    val updatedConnectionGuids: Set<String> = emptySet(),
    val unmatchedRemoteServers: List<ManagedServerItem> = emptyList(),
)

private data class ManagedApplyResult(
    val changed: Boolean,
    val updatedSelectedConnection: Boolean,
    val removedSelectedServer: Boolean,
)

private data class JsonArrayFetchResult(
    val array: JsonArray? = null,
    val errorMessage: String? = null,
)

object SupabaseMessagingManager {
    private val serverSyncMutex = Mutex()

    suspend fun <T> withServerSyncLock(block: suspend () -> T): T = serverSyncMutex.withLock { block() }
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private const val USER_SYNC_THROTTLE_MS = 25_000L

    @Volatile
    private var lastUserProfileSyncMillis: Long = 0L

    private val httpClient: OkHttpClient
        get() = com.myintplus.util.NetworkClientProvider.sharedClient

    private fun encodeQueryValue(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun activeAuthBearer(): String {
        val token = MmkvManager.getSupabaseAccessToken()
        val expiresAt = MmkvManager.getSupabaseTokenExpiresAtMillis()
        if (!token.isNullOrBlank() && (expiresAt <= 0L || expiresAt > System.currentTimeMillis() + 15_000L)) {
            return token
        }
        return CloudSyncConfig.SUPABASE_ANON_KEY
    }

    private fun Request.Builder.addSupabaseHeaders(
        prefer: String? = null,
        bearer: String = activeAuthBearer(),
    ): Request.Builder {
        addHeader("apikey", CloudSyncConfig.SUPABASE_ANON_KEY)
        addHeader("Authorization", "Bearer $bearer")
        addHeader("Accept", "application/json")
        if (prefer != null) {
            addHeader("Prefer", prefer)
        }
        return this
    }

    fun ensureValidSession(): Boolean {
        if (!CloudSyncConfig.isConfigured()) return false
        val accessToken = MmkvManager.getSupabaseAccessToken()
        val refreshToken = MmkvManager.getSupabaseRefreshToken()
        if (accessToken.isNullOrBlank()) return true
        val expiresAt = MmkvManager.getSupabaseTokenExpiresAtMillis()
        if (expiresAt <= 0L || expiresAt > System.currentTimeMillis() + 60_000L) {
            return true
        }
        if (refreshToken.isNullOrBlank()) {
            MmkvManager.clearSupabaseSession()
            return true
        }
        return refreshSupabaseSession(refreshToken)
    }

    @Synchronized
    private fun refreshSupabaseSession(refreshToken: String): Boolean {
        if (refreshToken.isBlank() || !CloudSyncConfig.isConfigured()) return false
        val currentToken = MmkvManager.getSupabaseAccessToken()
        val currentExpires = MmkvManager.getSupabaseTokenExpiresAtMillis()
        if (!currentToken.isNullOrBlank() && currentExpires > System.currentTimeMillis() + 60_000L) {
            return true
        }
        val url = "${CloudSyncConfig.SUPABASE_URL}/auth/v1/token?grant_type=refresh_token"
        val payload = JsonObject().apply {
            addProperty("refresh_token", refreshToken)
        }
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .addHeader("apikey", CloudSyncConfig.SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer ${CloudSyncConfig.SUPABASE_ANON_KEY}")
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "application/json")
                .build()
            NetworkClientProvider.executeSupabaseResilient(req).use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    if (response.code == 400 || response.code == 401) {
                        MmkvManager.clearSupabaseSession()
                    }
                    LogUtil.w(AppConfig.TAG, "Supabase token refresh HTTP ${response.code}")
                    return@use false
                }
                val obj = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
                    ?: return@use false
                val newAccess = obj.strOrNull("access_token") ?: return@use false
                val newRefresh = obj.strOrNull("refresh_token") ?: refreshToken
                val expiresInSec = obj.longVal("expires_in", 3600L).coerceAtLeast(60L)
                MmkvManager.setSupabaseSession(
                    accessToken = newAccess,
                    refreshToken = newRefresh,
                    expiresAtMillis = System.currentTimeMillis() + expiresInSec * 1000L,
                )
                true
            }
        }.getOrElse { err ->
            LogUtil.w(AppConfig.TAG, "Supabase token refresh failed", err)
            false
        }
    }

    private fun executeWithAuthRetry(buildRequest: (bearer: String) -> Request): okhttp3.Response {
        val initialBearer = activeAuthBearer()
        val response = NetworkClientProvider.executeSupabaseResilient(buildRequest(initialBearer))
        if (response.code != 401 || initialBearer == CloudSyncConfig.SUPABASE_ANON_KEY) {
            return response
        }
        response.close()
        val refreshToken = MmkvManager.getSupabaseRefreshToken()
        val refreshed = if (!refreshToken.isNullOrBlank()) refreshSupabaseSession(refreshToken) else false
        if (!refreshed) {
            MmkvManager.clearSupabaseSession()
        }
        val retryBearer = if (refreshed) activeAuthBearer() else CloudSyncConfig.SUPABASE_ANON_KEY
        return NetworkClientProvider.executeSupabaseResilient(buildRequest(retryBearer))
    }

    internal fun parseAdminRpcResponse(body: String): Boolean {
        val trimmed = body.trim()
        if (trimmed.equals("true", ignoreCase = true)) return true
        if (trimmed.equals("false", ignoreCase = true) || trimmed.isEmpty()) return false
        return runCatching {
            val element = JsonParser.parseString(trimmed)
            extractBooleanFromRpcElement(element)
        }.getOrDefault(false)
    }

    private fun extractBooleanFromRpcElement(element: JsonElement?): Boolean {
        if (element == null || element.isJsonNull) return false
        if (element.isJsonPrimitive) {
            val prim = element.asJsonPrimitive
            return when {
                prim.isBoolean -> prim.asBoolean
                prim.isString -> prim.asString.equals("true", ignoreCase = true)
                else -> false
            }
        }
        if (element.isJsonObject) {
            val obj = element.asJsonObject
            listOf(CloudSyncConfig.RPC_CHECK_IS_ADMIN, "is_admin", "result", "allowed")
                .forEach { key ->
                    if (obj.has(key)) return extractBooleanFromRpcElement(obj.get(key))
                }
        }
        if (element.isJsonArray) {
            val arr = element.asJsonArray
            if (arr.size() > 0) return extractBooleanFromRpcElement(arr[0])
        }
        return false
    }

    private fun resolvedDisplayNameForUser(email: String): String {
        val normalized = AdminPrivacy.normalizeEmail(email)
        if (AdminPrivacy.isOwnAdminEmail(normalized)) {
            return AdminPrivacy.SENDER_ADMIN
        }
        val stored = MmkvManager.getSignedInDisplayName()?.trim().orEmpty()
        val realStored = AdminPrivacy.resolveRealDisplayName(stored, normalized)
            .takeIf { it.isNotEmpty() && !AdminPrivacy.containsAdminEmail(it) }
        return realStored.orEmpty()
    }

    suspend fun verifyIsAdminRpc(email: String?): Boolean = withContext(Dispatchers.IO) {
        val cleanEmail = AdminPrivacy.normalizeEmail(email)
        if (!AdminPrivacy.isOwnAdminEmail(cleanEmail)) {
            if (cleanEmail.isNotEmpty()) {
                MmkvManager.setAdminVerifiedForEmail(cleanEmail, false)
            }
            return@withContext false
        }
        if (!CloudSyncConfig.isConfigured()) {
            return@withContext MmkvManager.isAdminVerifiedForEmail(cleanEmail)
        }

        val url = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_CHECK_IS_ADMIN}"
        val payload = JsonObject().apply {
            addProperty("p_email", cleanEmail)
        }

        return@withContext try {
            executeWithAuthRetry { bearer ->
                Request.Builder()
                    .url(url)
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .addSupabaseHeaders(bearer = bearer)
                    .addHeader("Content-Type", "application/json")
                    .build()
            }.use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val cached = MmkvManager.isAdminVerifiedForEmail(cleanEmail)
                    LogUtil.w(AppConfig.TAG, "check_is_admin RPC HTTP ${response.code}; önbellek korunuyor ($cached)")
                    return@use cached
                }
                val rpcResult = parseAdminRpcResponse(body)
                val verified = AdminPrivacy.isVerifiedAdmin(cleanEmail, rpcResult)
                MmkvManager.setAdminVerifiedForEmail(cleanEmail, verified)
                verified
            }
        } catch (e: Exception) {
            val cached = MmkvManager.isAdminVerifiedForEmail(cleanEmail)
            LogUtil.w(AppConfig.TAG, "check_is_admin RPC zaman aşımı/ağ hatası; önbellek korunuyor ($cached)", e)
            cached
        }
    }

    suspend fun syncUserProfileToCloud(force: Boolean = false) = withContext(Dispatchers.IO) {
        val rawEmail = MmkvManager.getSignedInEmail() ?: return@withContext
        val cleanEmail = AdminPrivacy.normalizeEmail(rawEmail)
        if (cleanEmail.isEmpty() || !CloudSyncConfig.isConfigured()) return@withContext

        val now = System.currentTimeMillis()
        if (!force && (now - lastUserProfileSyncMillis) < USER_SYNC_THROTTLE_MS) {
            return@withContext
        }
        lastUserProfileSyncMillis = now

        runCatching {
            ensureValidSession()
            val checkUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_APP_USERS}" +
                "?email=ilike.${encodeQueryValue(cleanEmail)}&select=email,display_name&limit=1"
            val existingRow = getJsonArray(checkUrl)?.takeIf { it.size() > 0 }?.get(0)?.asJsonObject
            val existingEmail = existingRow?.strOrNull("email")
            val remoteDisplayName = existingRow?.strOrNull("display_name")

            var displayName = resolvedDisplayNameForUser(cleanEmail)
            val realRemoteName = AdminPrivacy.resolveRealDisplayName(remoteDisplayName, cleanEmail)
            if (!AdminPrivacy.isOwnAdminEmail(cleanEmail) &&
                realRemoteName.isNotEmpty() &&
                !AdminPrivacy.containsAdminEmail(realRemoteName) &&
                displayName.isEmpty()
            ) {
                displayName = realRemoteName
                MmkvManager.setSignedInAccount(cleanEmail, realRemoteName)
            }

            val usedBytes = MmkvManager.getEffectiveTotalUsedBytes().coerceAtLeast(0L)
            val activeServerName = MmkvManager.getSelectServer()
                ?.let { MmkvManager.decodeServerConfig(it)?.remarks }
                ?.let(AdminPrivacy::maskSensitiveText)
                ?.trim()
                .orEmpty()

            val payload = JsonObject().apply {
                addProperty("email", cleanEmail)
                addProperty("display_name", displayName)
                addProperty("used_bytes", usedBytes)
                addProperty("total_bytes_used", usedBytes)
                if (activeServerName.isNotEmpty()) {
                    addProperty("active_server_name", activeServerName)
                } else {
                    add("active_server_name", JsonNull.INSTANCE)
                }
                addProperty("last_seen_at", MessagingFormatter.toIsoUtcString(now))
            }

            if (!existingEmail.isNullOrBlank()) {
                val res = patchRows(
                    "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_APP_USERS}" +
                        "?email=eq.${encodeQueryValue(existingEmail)}",
                    payload,
                )
                if (res is MessagingOpResult.Error && res.message.contains("total_bytes_used", ignoreCase = true)) {
                    payload.remove("total_bytes_used")
                    patchRows(
                        "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_APP_USERS}" +
                            "?email=eq.${encodeQueryValue(existingEmail)}",
                        payload,
                    )
                }
            } else {
                val res = postRow(CloudSyncConfig.TABLE_APP_USERS, payload)
                if (res is MessagingOpResult.Error && res.message.contains("total_bytes_used", ignoreCase = true)) {
                    payload.remove("total_bytes_used")
                    postRow(CloudSyncConfig.TABLE_APP_USERS, payload)
                }
            }
        }.onFailure { err ->
            LogUtil.w(AppConfig.TAG, "syncUserProfileToCloud failed", err)
        }
    }

    suspend fun syncAllForUser(
        context: Context,
        postNotifications: Boolean = true,
    ): MessageSyncSummary = withContext(Dispatchers.IO) {
        val rawEmail = MmkvManager.getSignedInEmail() ?: return@withContext MessageSyncSummary()
        val userEmail = AdminPrivacy.normalizeEmail(rawEmail)
        if (userEmail.isEmpty() || !CloudSyncConfig.isConfigured()) {
            return@withContext MessageSyncSummary(unreadCount = MmkvManager.getUnreadMessagesCount())
        }

        ensureValidSession()
        syncUserProfileToCloud(force = true)
        fetchUserQuotaStatus(userEmail)

        val announcements = fetchAnnouncementsForUser(userEmail)
        if (announcements != null) {
            MmkvManager.saveCachedAnnouncementsJson(JsonUtil.toJson(announcements))
        }

        val combinedFetch = fetchUserAndPublicServersWithErrors(userEmail)
        val managedServers = combinedFetch.personalServers
        if (!managedServers.isNullOrEmpty()) {
            val expiredForUser = findExpiredUnnotifiedServers(managedServers)
            if (expiredForUser.isNotEmpty()) {
                notifyAdminForExpiredServers(
                    expiredServers = expiredForUser,
                    displayNameByEmail = mapOf(userEmail to resolvedDisplayNameForUser(userEmail)),
                )
            }
        }

        if (AdminPrivacy.isVerifiedAdmin(userEmail, MmkvManager.isAdminVerifiedForEmail(userEmail))) {
            checkAndNotifyAllExpiredManagedServers()
        }

        val messages = fetchMessagesForUser(userEmail)
        if (messages != null) {
            MmkvManager.saveCachedMessagesJson(JsonUtil.toJson(messages))
        }

        var serversChanged = false
        var updatedSelectedConnection = false
        var removedSelectedServer = false

        val publicServers = combinedFetch.publicServers
        serverSyncMutex.withLock {
            if (!messages.isNullOrEmpty()) {
                if (importAssignedServerLinks(messages, managedServers)) {
                    serversChanged = true
                }
            }
            if (managedServers != null) {
                val applyResult = applyManagedServersToStorage(managedServers)
                if (applyResult.changed) {
                    serversChanged = true
                }
                updatedSelectedConnection = applyResult.updatedSelectedConnection
                removedSelectedServer = applyResult.removedSelectedServer
            }
            if (publicServers != null) {
                val publicResult = applyPublicServersToStorage(publicServers)
                if (publicResult.changed) {
                    serversChanged = true
                }
                if (publicResult.updatedSelectedConnection) {
                    updatedSelectedConnection = true
                }
                if (publicResult.removedSelectedServer) {
                    removedSelectedServer = true
                }
            }
        }

        val currentMessages = messages ?: loadCachedMessages()
        val currentAnnouncements = announcements ?: loadCachedAnnouncements()
        val readMsgIds = MmkvManager.decodeStringSet(AppConfig.PREF_READ_MESSAGE_IDS)
        val readAnnIds = MmkvManager.decodeStringSet(AppConfig.PREF_READ_ANNOUNCEMENT_IDS)
        val isVerifiedAdmin = AdminPrivacy.isVerifiedAdmin(userEmail, MmkvManager.isAdminVerifiedForEmail(userEmail))

        val unreadMessages = currentMessages.filter { msg ->
            !msg.senderRole.equals("user", ignoreCase = true) &&
                (isVerifiedAdmin || !msg.category.equals("admin_expiry", ignoreCase = true)) &&
                !msg.isRead &&
                msg.id.isNotBlank() &&
                msg.id !in readMsgIds
        }
        val unreadAnnouncements = currentAnnouncements.filter { ann ->
            ann.isActive && ann.id.isNotBlank() && ann.id !in readAnnIds
        }

        val unreadCount = unreadMessages.size + unreadAnnouncements.size
        MmkvManager.setUnreadMessagesCount(unreadCount)

        if (postNotifications) {
            dispatchNotificationsForUnread(
                context = context,
                unreadMessages = unreadMessages,
                unreadAnnouncements = unreadAnnouncements,
            )
        }

        MessageSyncSummary(
            unreadCount = unreadCount,
            serversChanged = serversChanged,
            updatedSelectedConnection = updatedSelectedConnection,
            removedSelectedServer = removedSelectedServer,
            announcementsCount = currentAnnouncements.size,
            messagesCount = currentMessages.size,
            syncError = combinedFetch.errorMessage,
        )
    }

    suspend fun syncPublicServersOnly(): MessageSyncSummary = withContext(Dispatchers.IO) {
        if (!CloudSyncConfig.isConfigured()) return@withContext MessageSyncSummary()
        ensureValidSession()
        val combinedFetch = fetchUserAndPublicServersWithErrors(userEmail = null)
        val publicServers = combinedFetch.publicServers
            ?: return@withContext MessageSyncSummary(syncError = combinedFetch.errorMessage)
        val applyResult = serverSyncMutex.withLock { applyPublicServersToStorage(publicServers) }
        MessageSyncSummary(
            serversChanged = applyResult.changed,
            updatedSelectedConnection = applyResult.updatedSelectedConnection,
            removedSelectedServer = applyResult.removedSelectedServer,
            syncError = combinedFetch.errorMessage,
        )
    }

    private fun importAssignedServerLinks(
        messages: List<AppMessageItem>,
        managedServers: List<ManagedServerItem>?,
    ): Boolean {
        val importedIds = MmkvManager.decodeStringSet(AppConfig.PREF_IMPORTED_ASSIGN_MSG_IDS).toMutableSet()
        val remoteList = deduplicateManagedServers(managedServers.orEmpty())
        var anyImported = false

        messages.filter { msg ->
            msg.id.isNotBlank() &&
                msg.id !in importedIds &&
                !msg.senderRole.equals("user", ignoreCase = true) &&
                !msg.category.equals("server_update", ignoreCase = true) &&
                !msg.category.equals("server_bind", ignoreCase = true)
        }.forEach { msg ->
            val embeddedLink = AdminPrivacy.extractEmbeddedLink(msg.body) ?: return@forEach
            val fragmentName = MessagingFormatter.extractFragmentServerName(embeddedLink)
            val matchedManaged = remoteList.firstOrNull { remote ->
                (!fragmentName.isNullOrBlank() && remote.serverName.equals(fragmentName, ignoreCase = true)) ||
                    msg.title.contains(remote.serverName, ignoreCase = true)
            }
            if (managedServers != null && matchedManaged == null) {
                importedIds.add(msg.id)
                return@forEach
            }

            val parsedIncoming = AngConfigManager.parseSingleUri(embeddedLink, AppConfig.DEFAULT_SUBSCRIPTION_ID)
            val existingByIdentity = parsedIncoming?.connectionIdentityOrNull()?.let { id ->
                MmkvManager.decodeServerList(AppConfig.DEFAULT_SUBSCRIPTION_ID).any { guid ->
                    MmkvManager.decodeServerConfig(guid)?.connectionIdentityOrNull() == id
                }
            } ?: false
            if (existingByIdentity ||
                (matchedManaged != null && MmkvManager.decodeAllServerList().any { guid ->
                    MmkvManager.decodeServerConfig(guid)?.managedServerId == matchedManaged.id
                })
            ) {
                importedIds.add(msg.id)
                return@forEach
            }

            val defaultBefore = MmkvManager.decodeServerList(AppConfig.DEFAULT_SUBSCRIPTION_ID).toSet()
            val (count, _) = AngConfigManager.importBatchConfig(
                embeddedLink,
                AppConfig.DEFAULT_SUBSCRIPTION_ID,
                true,
            )
            importedIds.add(msg.id)
            if (count > 0) {
                anyImported = true
                val defaultAfter = MmkvManager.decodeServerList(AppConfig.DEFAULT_SUBSCRIPTION_ID)
                val addedGuids = defaultAfter.filter { it !in defaultBefore }
                addedGuids.forEach { guid ->
                    val profile = MmkvManager.decodeServerConfig(guid) ?: return@forEach
                    val updated = profile.copy(
                        remarks = matchedManaged?.serverName?.let(AdminPrivacy::maskSensitiveText)?.ifBlank { null }
                            ?: fragmentName
                            ?: profile.remarks,
                        managedServerId = matchedManaged?.id ?: profile.managedServerId,
                        countryCode = CountryCatalog.normalizeCode(matchedManaged?.countryCode) ?: profile.countryCode,
                        expiresAtMillis = matchedManaged?.expiresAtMillis?.takeIf { it > 0L } ?: profile.expiresAtMillis,
                        isManagedServer = matchedManaged != null || profile.isManagedServer,
                        isUpdatedBadge = matchedManaged?.isUpdatedBadge ?: false,
                        remoteUpdatedAtMillis = matchedManaged?.updatedAtMillis ?: 0L,
                        updatedBadgeAtMillis = matchedManaged?.updatedBadgeAtMillis ?: 0L,
                        quotaBytes = matchedManaged?.quotaBytes,
                        quotaLabel = matchedManaged?.quotaLabel,
                        serverUsedBytes = matchedManaged?.serverUsedBytes ?: profile.serverUsedBytes,
                    )
                    MmkvManager.updateServerProfileInPlace(guid, updated, triggerBackup = false)
                }
                if (matchedManaged != null) {
                    clearDismissedManagedServerId(matchedManaged.id)
                }
            }
        }

        MmkvManager.encodeStringSet(AppConfig.PREF_IMPORTED_ASSIGN_MSG_IDS, importedIds)
        return anyImported
    }

    fun markManagedServerDismissedLocally(managedServerId: String?) {
        val cleanId = managedServerId?.trim().orEmpty()
        if (cleanId.isEmpty()) return
        val current = MmkvManager.decodeStringSet(AppConfig.PREF_DISMISSED_MANAGED_SERVER_IDS).toMutableSet()
        if (current.add(cleanId)) {
            MmkvManager.encodeStringSet(AppConfig.PREF_DISMISSED_MANAGED_SERVER_IDS, current)
        }
    }

    private fun clearDismissedManagedServerId(managedServerId: String?) {
        val cleanId = managedServerId?.trim().orEmpty()
        if (cleanId.isEmpty()) return
        val current = MmkvManager.decodeStringSet(AppConfig.PREF_DISMISSED_MANAGED_SERVER_IDS).toMutableSet()
        if (current.remove(cleanId)) {
            MmkvManager.encodeStringSet(AppConfig.PREF_DISMISSED_MANAGED_SERVER_IDS, current)
        }
    }

    private fun ProfileItem.connectionIdentityOrNull(): ProfileItem? =
        if (!server.isNullOrBlank()) duplicateIdentity() else null

    internal fun deduplicateManagedServers(items: List<ManagedServerItem>): List<ManagedServerItem> =
        ServerListOrganizer.deduplicateManagedByCanonicalUri(items)

    private fun applyManagedServersToStorage(managedServers: List<ManagedServerItem>): ManagedApplyResult {
        val personalRemote = deduplicateManagedServers(
            managedServers.filter {
                !it.isPublic && !it.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
            }
        )
        val guids = MmkvManager.decodeAllServerList().distinct()
        val profilesByGuid = linkedMapOf<String, ProfileItem>()
        guids.forEach { guid ->
            val profile = MmkvManager.decodeServerConfig(guid) ?: return@forEach
            if (!profile.isPublicServer && profile.subscriptionId != AppConfig.PUBLIC_SERVERS_GROUP_ID) {
                profilesByGuid[guid] = profile
            }
        }

        val selectedBefore = MmkvManager.getSelectServer()
        val reconciled = reconcileManagedProfiles(
            localProfiles = profilesByGuid,
            remoteManagedServers = personalRemote,
            selectedGuid = selectedBefore,
            parseUri = { uri -> AngConfigManager.parseSingleUri(uri, AppConfig.DEFAULT_SUBSCRIPTION_ID) },
        )

        var anyChanged = reconciled.changed
        reconciled.updatedProfiles.forEach { (guid, updated) ->
            MmkvManager.updateServerProfileInPlace(guid, updated, triggerBackup = false)
        }
        reconciled.removedGuids.forEach { guid ->
            MmkvManager.removeServer(guid)
        }

        val remainingIdentities = profilesByGuid
            .filterKeys { it !in reconciled.removedGuids }
            .mapNotNull { (guid, orig) ->
                val effective = reconciled.updatedProfiles[guid] ?: orig
                effective.connectionIdentityOrNull()
            }
            .toMutableSet()

        val dismissedIds = MmkvManager.decodeStringSet(AppConfig.PREF_DISMISSED_MANAGED_SERVER_IDS)
        reconciled.unmatchedRemoteServers.forEach { remote ->
            if (remote.id in dismissedIds && !remote.isUpdatedBadge) return@forEach
            val parsed = AngConfigManager.parseSingleUri(remote.vlessUri, AppConfig.DEFAULT_SUBSCRIPTION_ID)
                ?: return@forEach
            val identity = parsed.connectionIdentityOrNull()
            if (identity != null && !remainingIdentities.add(identity)) {
                return@forEach
            }
            val safeName = AdminPrivacy.maskSensitiveText(remote.serverName).ifBlank { parsed.remarks }
            val newProfile = parsed.copy(
                remarks = safeName,
                managedServerId = remote.id,
                countryCode = CountryCatalog.normalizeCode(remote.countryCode),
                expiresAtMillis = remote.expiresAtMillis.takeIf { it > 0L },
                isManagedServer = true,
                isPublicServer = false,
                isUpdatedBadge = remote.isUpdatedBadge,
                remoteUpdatedAtMillis = remote.updatedAtMillis,
                updatedBadgeAtMillis = remote.updatedBadgeAtMillis,
                quotaBytes = remote.quotaBytes,
                quotaLabel = remote.quotaLabel,
                serverUsedBytes = remote.serverUsedBytes,
            )
            MmkvManager.encodeServerConfig("", newProfile, triggerBackup = false)
            clearDismissedManagedServerId(remote.id)
            anyChanged = true
        }

        val removedSelectedServer = selectedBefore != null && selectedBefore in reconciled.removedGuids
        val updatedSelectedConnection = selectedBefore != null &&
            selectedBefore in reconciled.updatedConnectionGuids &&
            !removedSelectedServer

        return ManagedApplyResult(
            changed = anyChanged,
            updatedSelectedConnection = updatedSelectedConnection,
            removedSelectedServer = removedSelectedServer,
        )
    }

    private fun applyPublicServersToStorage(publicServers: List<ManagedServerItem>): ManagedApplyResult {
        val guids = MmkvManager.decodeServerList(AppConfig.PUBLIC_SERVERS_GROUP_ID).distinct()
        val profilesByGuid = linkedMapOf<String, ProfileItem>()
        guids.forEach { guid ->
            MmkvManager.decodeServerConfig(guid)?.let { profilesByGuid[guid] = it }
        }

        val selectedBefore = MmkvManager.getSelectServer()
        val sortedRemote = deduplicateManagedServers(publicServers).sortedWith(
            compareBy<ManagedServerItem> { it.sortOrder }
                .thenByDescending { it.updatedAtMillis }
        )
        val reconciled = reconcilePublicProfiles(
            localProfiles = profilesByGuid,
            remotePublicServers = sortedRemote,
            selectedGuid = selectedBefore,
            parseUri = { uri -> AngConfigManager.parseSingleUri(uri, AppConfig.PUBLIC_SERVERS_GROUP_ID) },
        )

        var anyChanged = reconciled.changed
        reconciled.updatedProfiles.forEach { (guid, updated) ->
            MmkvManager.updateServerProfileInPlace(guid, updated, triggerBackup = false)
        }
        reconciled.removedGuids.forEach { guid ->
            MmkvManager.removeServer(guid, triggerBackup = false)
        }

        val remainingIdentities = profilesByGuid
            .filterKeys { it !in reconciled.removedGuids }
            .mapNotNull { (guid, orig) ->
                val effective = reconciled.updatedProfiles[guid] ?: orig
                effective.connectionIdentityOrNull()
            }
            .toMutableSet()

        reconciled.unmatchedRemoteServers.forEach { remote ->
            val parsed = AngConfigManager.parseSingleUri(remote.vlessUri, AppConfig.PUBLIC_SERVERS_GROUP_ID)
                ?: return@forEach
            val identity = parsed.connectionIdentityOrNull()
            if (identity != null && !remainingIdentities.add(identity)) {
                return@forEach
            }
            val safeName = AdminPrivacy.maskSensitiveText(remote.serverName).ifBlank { parsed.remarks }
            val newProfile = parsed.copy(
                subscriptionId = AppConfig.PUBLIC_SERVERS_GROUP_ID,
                remarks = safeName,
                managedServerId = remote.id,
                countryCode = CountryCatalog.normalizeCode(remote.countryCode),
                expiresAtMillis = remote.expiresAtMillis.takeIf { it > 0L },
                isManagedServer = true,
                isPublicServer = true,
                isUpdatedBadge = remote.isUpdatedBadge,
                remoteUpdatedAtMillis = remote.updatedAtMillis,
                updatedBadgeAtMillis = remote.updatedBadgeAtMillis,
                quotaBytes = remote.quotaBytes,
                quotaLabel = remote.quotaLabel,
                serverUsedBytes = remote.serverUsedBytes,
            )
            MmkvManager.encodeServerConfig("", newProfile, triggerBackup = false)
            anyChanged = true
        }

        val removedSelectedServer = selectedBefore != null && selectedBefore in reconciled.removedGuids
        val updatedSelectedConnection = selectedBefore != null &&
            selectedBefore in reconciled.updatedConnectionGuids &&
            !removedSelectedServer

        return ManagedApplyResult(
            changed = anyChanged,
            updatedSelectedConnection = updatedSelectedConnection,
            removedSelectedServer = removedSelectedServer,
        )
    }

    internal fun reconcilePublicProfiles(
        localProfiles: Map<String, ProfileItem>,
        remotePublicServers: List<ManagedServerItem>,
        selectedGuid: String? = null,
        parseUri: (String) -> ProfileItem? = { null },
    ): ManagedReconcileResult {
        val publicProfiles = localProfiles.filterValues {
            it.isPublicServer || it.subscriptionId == AppConfig.PUBLIC_SERVERS_GROUP_ID
        }
        val uniqueRemote = deduplicateManagedServers(remotePublicServers)
        val remoteById = uniqueRemote.filter { it.id.isNotBlank() }.associateBy { it.id }
        val remoteByIdentity = linkedMapOf<ProfileItem, ManagedServerItem>()
        uniqueRemote.forEach { remote ->
            val idKey = remote.vlessUri.takeIf { it.isNotBlank() }?.let(parseUri)?.connectionIdentityOrNull()
            if (idKey != null) {
                remoteByIdentity.putIfAbsent(idKey, remote)
            }
        }

        val orderedLocal = publicProfiles.entries.sortedByDescending { it.key == selectedGuid }
        val matchedRemoteIds = mutableSetOf<String>()
        val seenLocalIdentities = mutableSetOf<ProfileItem>()
        val updatedProfiles = linkedMapOf<String, ProfileItem>()
        val removedGuids = linkedSetOf<String>()
        val updatedConnectionGuids = linkedSetOf<String>()

        orderedLocal.forEach { (guid, profile) ->
            val managedId = profile.managedServerId?.takeIf { it.isNotBlank() }
            val byIdRemote = managedId?.let { remoteById[it] }
            val profileIdentity = profile.connectionIdentityOrNull()
            val remote = byIdRemote ?: profileIdentity?.let { remoteByIdentity[it] }

            if (remote == null || !matchedRemoteIds.add(remote.id)) {
                removedGuids.add(guid)
                return@forEach
            }
            val (updated, connectionChanged) = applyRemoteState(
                profile = profile,
                remote = remote,
                parseUri = parseUri,
                isPublic = true,
            )
            val updatedIdentity = updated.connectionIdentityOrNull()
            if (updatedIdentity != null && !seenLocalIdentities.add(updatedIdentity)) {
                removedGuids.add(guid)
                return@forEach
            }
            if (updated != profile) {
                updatedProfiles[guid] = updated
            }
            if (connectionChanged) {
                updatedConnectionGuids.add(guid)
            }
        }

        val unmatched = uniqueRemote.filter { remote ->
            remote.id.isNotBlank() && remote.id !in matchedRemoteIds && remote.vlessUri.isNotBlank()
        }

        return ManagedReconcileResult(
            changed = updatedProfiles.isNotEmpty() || removedGuids.isNotEmpty(),
            updatedProfiles = updatedProfiles,
            removedGuids = removedGuids,
            updatedConnectionGuids = updatedConnectionGuids,
            unmatchedRemoteServers = unmatched,
        )
    }

    internal fun reconcileManagedProfiles(
        localProfiles: Map<String, ProfileItem>,
        remoteManagedServers: List<ManagedServerItem>,
        selectedGuid: String? = null,
        parseUri: (String) -> ProfileItem? = { null },
    ): ManagedReconcileResult {
        val personalProfiles = localProfiles.filterValues {
            !it.isPublicServer && it.subscriptionId != AppConfig.PUBLIC_SERVERS_GROUP_ID
        }
        val personalRemote = deduplicateManagedServers(
            remoteManagedServers.filter {
                !it.isPublic && !it.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
            }
        )
        val remoteById = personalRemote.filter { it.id.isNotBlank() }.associateBy { it.id }
        val remoteByIdentity = linkedMapOf<ProfileItem, ManagedServerItem>()
        personalRemote.forEach { remote ->
            val idKey = remote.vlessUri.takeIf { it.isNotBlank() }?.let(parseUri)?.connectionIdentityOrNull()
            if (idKey != null) {
                remoteByIdentity.putIfAbsent(idKey, remote)
            }
        }

        val orderedLocal = personalProfiles.entries.sortedByDescending { it.key == selectedGuid }
        val matchedRemoteIds = mutableSetOf<String>()
        val seenManagedIdentities = mutableSetOf<Pair<String, ProfileItem>>()
        val updatedProfiles = linkedMapOf<String, ProfileItem>()
        val removedGuids = linkedSetOf<String>()
        val updatedConnectionGuids = linkedSetOf<String>()

        // Pass 1: Sync already-bound managed servers (deduplicate duplicate managedServerId or connection identity).
        orderedLocal.forEach { (guid, profile) ->
            val managedId = profile.managedServerId?.takeIf { it.isNotBlank() } ?: return@forEach
            val remote = remoteById[managedId]
            if (remote == null || !matchedRemoteIds.add(remote.id)) {
                removedGuids.add(guid)
                return@forEach
            }
            val (updated, connectionChanged) = applyRemoteState(profile, remote, parseUri, isPublic = false)
            val updatedConnId = updated.connectionIdentityOrNull()
            if (updatedConnId != null && !seenManagedIdentities.add(updated.subscriptionId to updatedConnId)) {
                removedGuids.add(guid)
                return@forEach
            }
            if (updated != profile) {
                updatedProfiles[guid] = updated
            }
            if (connectionChanged) {
                updatedConnectionGuids.add(guid)
            }
        }

        // Pass 2: Bind local servers matching connection identity or #fragment remarks to unmatched managed server.
        orderedLocal.forEach { (guid, profile) ->
            if (guid in removedGuids || !profile.managedServerId.isNullOrBlank()) return@forEach
            val identityKey = profile.connectionIdentityOrNull()
            val identityMatch = identityKey?.let { remoteByIdentity[it] }
                ?.takeIf { it.id !in matchedRemoteIds }
            val match = identityMatch ?: personalRemote.firstOrNull { remote ->
                remote.id.isNotBlank() &&
                    remote.id !in matchedRemoteIds &&
                    remote.serverName.isNotBlank() &&
                    remote.serverName.equals(profile.remarks.trim(), ignoreCase = true)
            } ?: return@forEach

            matchedRemoteIds.add(match.id)
            val (updated, connectionChanged) = applyRemoteState(profile, match, parseUri, isPublic = false)
            val updatedConnId = updated.connectionIdentityOrNull()
            if (updatedConnId != null && !seenManagedIdentities.add(updated.subscriptionId to updatedConnId)) {
                removedGuids.add(guid)
                return@forEach
            }
            if (updated != profile) {
                updatedProfiles[guid] = updated
            }
            if (connectionChanged) {
                updatedConnectionGuids.add(guid)
            }
        }

        val unmatched = personalRemote.filter { remote ->
            remote.id.isNotBlank() && remote.id !in matchedRemoteIds && remote.vlessUri.isNotBlank()
        }

        return ManagedReconcileResult(
            changed = updatedProfiles.isNotEmpty() || removedGuids.isNotEmpty(),
            updatedProfiles = updatedProfiles,
            removedGuids = removedGuids,
            updatedConnectionGuids = updatedConnectionGuids,
            unmatchedRemoteServers = unmatched,
        )
    }

    private fun applyRemoteState(
        profile: ProfileItem,
        remote: ManagedServerItem,
        parseUri: (String) -> ProfileItem?,
        isPublic: Boolean = false,
    ): Pair<ProfileItem, Boolean> {
        val sanitizedName = AdminPrivacy.maskSensitiveText(remote.serverName)
            .ifBlank { profile.remarks }
        val remoteExpiry = remote.expiresAtMillis.takeIf { it > 0L }
        val targetSubId = if (isPublic) AppConfig.PUBLIC_SERVERS_GROUP_ID else profile.subscriptionId

        val parsedRemote = remote.vlessUri
            .takeIf { it.isNotBlank() }
            ?.let(parseUri)

        if (parsedRemote != null) {
            val connectionChanged = parsedRemote.duplicateIdentity() != profile.duplicateIdentity()
            if (connectionChanged) {
                val rebound = parsedRemote.copy(
                    configVersion = profile.configVersion,
                    subscriptionId = targetSubId,
                    addedTime = profile.addedTime,
                    remarks = sanitizedName,
                    description = parsedRemote.description ?: profile.description,
                    managedServerId = remote.id,
                    countryCode = CountryCatalog.normalizeCode(remote.countryCode),
                    expiresAtMillis = remoteExpiry,
                    isManagedServer = true,
                    isPublicServer = isPublic,
                    isUpdatedBadge = remote.isUpdatedBadge,
                    remoteUpdatedAtMillis = remote.updatedAtMillis,
                    updatedBadgeAtMillis = remote.updatedBadgeAtMillis,
                    quotaBytes = remote.quotaBytes,
                    quotaLabel = remote.quotaLabel,
                    serverUsedBytes = remote.serverUsedBytes,
                )
                return rebound to true
            }
        }

        val updated = profile.copy(
            subscriptionId = targetSubId,
            remarks = sanitizedName,
            managedServerId = remote.id,
            countryCode = CountryCatalog.normalizeCode(remote.countryCode),
            expiresAtMillis = remoteExpiry,
            isManagedServer = true,
            isPublicServer = isPublic,
            isUpdatedBadge = remote.isUpdatedBadge,
            remoteUpdatedAtMillis = remote.updatedAtMillis,
            updatedBadgeAtMillis = remote.updatedBadgeAtMillis,
            quotaBytes = remote.quotaBytes,
            quotaLabel = remote.quotaLabel,
            serverUsedBytes = remote.serverUsedBytes,
        )
        return updated to false
    }

    internal fun findExpiredUnnotifiedServers(
        servers: List<ManagedServerItem>,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<ManagedServerItem> =
        servers.filter { srv ->
            srv.id.isNotBlank() &&
                srv.expiresAtMillis > 0L &&
                srv.expiresAtMillis <= nowMillis &&
                !srv.expiryNotified
        }

    private fun checkAndNotifyAllExpiredManagedServers() {
        val nowIso = MessagingFormatter.toIsoUtcString(System.currentTimeMillis())
        val url = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}" +
            "?or=(expiry_notified.eq.false,expiry_notified.is.null)&expires_at=lte.${encodeQueryValue(nowIso)}" +
            "&select=id,updated_at,target_email,server_name,vless_uri,expires_at,is_updated_badge,expiry_notified"
        val expiredArray = getJsonArray(url) ?: return
        val expired = parseManagedServers(expiredArray).let { findExpiredUnnotifiedServers(it) }
        if (expired.isEmpty()) return

        val users = fetchAllUsers().orEmpty()
        val displayNameByEmail = users.associate {
            AdminPrivacy.normalizeEmail(it.email) to it.displayName
        }
        notifyAdminForExpiredServers(expired, displayNameByEmail)
    }

    private fun notifyAdminForExpiredServers(
        expiredServers: List<ManagedServerItem>,
        displayNameByEmail: Map<String, String> = emptyMap(),
    ) {
        if (expiredServers.isEmpty()) return
        val adminInbox = AdminPrivacy.adminInboxEmail()

        expiredServers.forEach { srv ->
            val claimUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}" +
                "?id=eq.${encodeQueryValue(srv.id)}&or=(expiry_notified.eq.false,expiry_notified.is.null)"
            val claimPayload = JsonObject().apply {
                addProperty("expiry_notified", true)
            }
            val claimed = patchRowsReturningArray(claimUrl, claimPayload)
            if (claimed == null || claimed.size() == 0) {
                return@forEach
            }

            val isPublicSrv = srv.isPublic || srv.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
            val targetEmail = AdminPrivacy.normalizeEmail(srv.targetEmail)
            val memberName = if (isPublicSrv) {
                "Herkese Açık"
            } else {
                displayNameByEmail[targetEmail]?.takeIf { it.isNotBlank() }
                    ?: ""
            }
            val safeServer = AdminPrivacy.maskSensitiveText(srv.serverName).ifBlank { "Sunucu" }
            val expiredDateText = MessagingFormatter.formatTurkishDateTime(srv.expiresAtMillis)
            val bodyText = if (isPublicSrv) {
                "Herkese Açık '$safeServer' sunucusunun süresi doldu (Bitiş: $expiredDateText)."
            } else {
                "$memberName ($targetEmail) kullanıcısının '$safeServer' sunucusunun süresi doldu (Bitiş: $expiredDateText)."
            }

            val notifyPayload = JsonObject().apply {
                addProperty("user_email", adminInbox)
                addProperty("user_name", memberName)
                addProperty("sender_role", "system")
                addProperty("category", "admin_expiry")
                addProperty("title", "Süre Doldu: $safeServer")
                addProperty("body", bodyText)
                addProperty("is_read", false)
            }
            postRow(CloudSyncConfig.TABLE_APP_MESSAGES, notifyPayload)
        }
    }

    private fun dispatchNotificationsForUnread(
        context: Context,
        unreadMessages: List<AppMessageItem>,
        unreadAnnouncements: List<AppAnnouncementItem>,
    ) {
        val notifiedMsgIds = MmkvManager.decodeStringSet(AppConfig.PREF_NOTIFIED_MESSAGE_IDS).toMutableSet()
        val notifiedAnnIds = MmkvManager.decodeStringSet(AppConfig.PREF_NOTIFIED_ANNOUNCEMENT_IDS).toMutableSet()

        val newMessages = unreadMessages.filter { it.id !in notifiedMsgIds }
        val newAnnouncements = unreadAnnouncements.filter { it.id !in notifiedAnnIds }

        val newestMsg = newMessages.maxByOrNull { it.createdAtMillis }
        val newestAnn = newAnnouncements.maxByOrNull { it.createdAtMillis }

        when {
            newestMsg != null && (newestAnn == null || newestMsg.createdAtMillis >= newestAnn.createdAtMillis) -> {
                val sender = AdminPrivacy.sanitizeSenderLabel(newestMsg.senderRole)
                val title = "$sender • ${AdminPrivacy.maskSensitiveText(newestMsg.title).ifBlank { "Yeni Mesaj" }}"
                val body = AdminPrivacy.maskSensitiveText(newestMsg.body)
                MessageNotificationHelper.showIncomingMessageNotification(context, title, body)
            }

            newestAnn != null -> {
                val title = "${AdminPrivacy.SENDER_ADMIN} • ${AdminPrivacy.maskSensitiveText(newestAnn.title).ifBlank { "Duyuru" }}"
                val body = AdminPrivacy.maskSensitiveText(newestAnn.message)
                MessageNotificationHelper.showIncomingMessageNotification(context, title, body)
            }
        }

        if (newMessages.isNotEmpty()) {
            notifiedMsgIds.addAll(newMessages.map { it.id })
            MmkvManager.encodeStringSet(AppConfig.PREF_NOTIFIED_MESSAGE_IDS, notifiedMsgIds)
        }
        if (newAnnouncements.isNotEmpty()) {
            notifiedAnnIds.addAll(newAnnouncements.map { it.id })
            MmkvManager.encodeStringSet(AppConfig.PREF_NOTIFIED_ANNOUNCEMENT_IDS, notifiedAnnIds)
        }
    }

    fun buildUnifiedFeed(userEmail: String?): List<UnifiedMessageFeedItem> {
        val normalizedUser = AdminPrivacy.normalizeEmail(userEmail)
        val isVerifiedAdmin = AdminPrivacy.isVerifiedAdmin(
            normalizedUser,
            MmkvManager.isAdminVerifiedForEmail(normalizedUser),
        )
        val announcements = loadCachedAnnouncements().filter { ann ->
            ann.isActive && (ann.targetEmail.isNullOrBlank() || AdminPrivacy.normalizeEmail(ann.targetEmail) == normalizedUser)
        }
        val messages = loadCachedMessages().filter { msg ->
            (normalizedUser.isEmpty() || AdminPrivacy.normalizeEmail(msg.userEmail) == normalizedUser) &&
                (isVerifiedAdmin || !msg.category.equals("admin_expiry", ignoreCase = true))
        }

        val readMsgIds = MmkvManager.decodeStringSet(AppConfig.PREF_READ_MESSAGE_IDS)
        val readAnnIds = MmkvManager.decodeStringSet(AppConfig.PREF_READ_ANNOUNCEMENT_IDS)

        val annFeed = announcements.map { ann ->
            val cleanTitle = AdminPrivacy.maskSensitiveText(ann.title)
            val isMaintenance = cleanTitle.contains("bakım", ignoreCase = true) ||
                ann.message.contains("bakım", ignoreCase = true)
            UnifiedMessageFeedItem(
                key = "ann_${ann.id}",
                rawId = ann.id,
                isAnnouncement = true,
                senderLabel = AdminPrivacy.SENDER_ADMIN,
                badgeLabel = if (isMaintenance) "Bakım" else "Duyuru",
                title = cleanTitle.ifBlank { "Duyuru" },
                body = AdminPrivacy.maskSensitiveText(ann.message),
                category = if (isMaintenance) "maintenance" else "announcement",
                timestampMillis = ann.createdAtMillis,
                isFromCurrentUser = false,
                isUnread = ann.id.isNotBlank() && ann.id !in readAnnIds,
            )
        }

        val msgFeed = messages.map { msg ->
            val fromUser = msg.senderRole.equals("user", ignoreCase = true)
            val sender = if (fromUser) {
                "Siz"
            } else {
                AdminPrivacy.sanitizeSenderLabel(msg.senderRole)
            }
            val badge = when {
                msg.category.equals("admin_expiry", ignoreCase = true) -> "Süre Dolumu"
                msg.category.equals("renewal", ignoreCase = true) -> "Yenileme"
                msg.category.equals("extension", ignoreCase = true) -> "Süre Uzatma"
                msg.category.equals("server_assign", ignoreCase = true) -> "Sunucu Atama"
                msg.category.equals("server_update", ignoreCase = true) ||
                    msg.category.equals("server_bind", ignoreCase = true) -> "Sunucun Güncellendi"
                msg.category.equals("server_rename", ignoreCase = true) -> "Sunucu Güncelleme"
                msg.category.equals("server_removed", ignoreCase = true) -> "Sunucu Kaldırıldı"
                msg.category.equals("reply", ignoreCase = true) -> "Yanıt"
                msg.category.equals("feedback", ignoreCase = true) -> "Geri Bildirim"
                else -> if (fromUser) "Talep" else "Bildirim"
            }
            UnifiedMessageFeedItem(
                key = "msg_${msg.id}",
                rawId = msg.id,
                isAnnouncement = false,
                senderLabel = sender,
                badgeLabel = badge,
                title = AdminPrivacy.maskSensitiveText(msg.title).ifBlank { badge },
                body = AdminPrivacy.maskSensitiveText(msg.body),
                category = msg.category,
                timestampMillis = msg.createdAtMillis,
                isFromCurrentUser = fromUser,
                isUnread = !fromUser && !msg.isRead && msg.id.isNotBlank() && msg.id !in readMsgIds,
            )
        }

        return (annFeed + msgFeed).sortedByDescending { it.timestampMillis }
    }

    suspend fun markAllAsRead(userEmail: String?) = withContext(Dispatchers.IO) {
        val messages = loadCachedMessages()
        val announcements = loadCachedAnnouncements()

        val readMsgIds = MmkvManager.decodeStringSet(AppConfig.PREF_READ_MESSAGE_IDS).toMutableSet()
        messages.forEach { if (it.id.isNotBlank()) readMsgIds.add(it.id) }
        MmkvManager.encodeStringSet(AppConfig.PREF_READ_MESSAGE_IDS, readMsgIds)

        val readAnnIds = MmkvManager.decodeStringSet(AppConfig.PREF_READ_ANNOUNCEMENT_IDS).toMutableSet()
        announcements.forEach { if (it.id.isNotBlank()) readAnnIds.add(it.id) }
        MmkvManager.encodeStringSet(AppConfig.PREF_READ_ANNOUNCEMENT_IDS, readAnnIds)

        val updatedMessages = messages.map { msg ->
            if (!msg.senderRole.equals("user", ignoreCase = true)) msg.copy(isRead = true) else msg
        }
        MmkvManager.saveCachedMessagesJson(JsonUtil.toJson(updatedMessages))
        MmkvManager.setUnreadMessagesCount(0)

        val normalizedEmail = AdminPrivacy.normalizeEmail(userEmail)
        if (normalizedEmail.isNotEmpty() && CloudSyncConfig.isConfigured()) {
            val encodedEmail = encodeQueryValue(normalizedEmail)
            val url = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_APP_MESSAGES}" +
                "?user_email=ilike.$encodedEmail&is_read=eq.false"
            val bodyJson = JsonObject().apply { addProperty("is_read", true) }
            runCatching {
                executeWithAuthRetry { bearer ->
                    Request.Builder()
                        .url(url)
                        .patch(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                        .addSupabaseHeaders(bearer = bearer)
                        .addHeader("Content-Type", "application/json")
                        .build()
                }.close()
            }
        }
    }

    suspend fun sendFeedbackOrRequest(
        userEmail: String,
        title: String,
        body: String,
        category: String = "feedback",
    ): MessagingOpResult = withContext(Dispatchers.IO) {
        val cleanEmail = AdminPrivacy.normalizeEmail(userEmail)
        val cleanTitle = AdminPrivacy.maskSensitiveText(title).ifBlank { "Geri Bildirim" }
        val cleanBody = AdminPrivacy.maskSensitiveText(body)
        if (cleanEmail.isEmpty() || cleanBody.isBlank()) {
            return@withContext MessagingOpResult.Error("Lütfen mesajınızı yazın")
        }
        if (!CloudSyncConfig.isConfigured()) {
            return@withContext MessagingOpResult.Error("Bulut bağlantısı yapılandırılmadı")
        }

        val userName = resolvedDisplayNameForUser(cleanEmail)
        val payload = JsonObject().apply {
            addProperty("user_email", cleanEmail)
            addProperty("user_name", userName)
            addProperty("sender_role", "user")
            addProperty("title", cleanTitle)
            addProperty("body", cleanBody)
            addProperty("category", category)
            addProperty("is_read", false)
        }
        postRow(CloudSyncConfig.TABLE_APP_MESSAGES, payload)
    }

    suspend fun submitRenewalRequest(
        userEmail: String,
        serverName: String,
    ): MessagingOpResult = withContext(Dispatchers.IO) {
        val cleanEmail = AdminPrivacy.normalizeEmail(userEmail)
        val cleanServer = AdminPrivacy.maskSensitiveText(serverName).ifBlank { "Sunucu" }
        if (cleanEmail.isEmpty()) {
            return@withContext MessagingOpResult.Error("Önce Google hesabınızla giriş yapın")
        }
        if (!CloudSyncConfig.isConfigured()) {
            return@withContext MessagingOpResult.Error("Bulut bağlantısı yapılandırılmadı")
        }

        syncUserProfileToCloud(force = true)
        val userName = resolvedDisplayNameForUser(cleanEmail)

        val requestPayload = JsonObject().apply {
            addProperty("user_email", cleanEmail)
            addProperty("user_name", userName)
            addProperty("server_name", cleanServer)
            addProperty("status", "pending")
        }
        val requestResult = postRow(CloudSyncConfig.TABLE_RENEWAL_REQUESTS, requestPayload)
        if (requestResult is MessagingOpResult.Error) {
            return@withContext requestResult
        }

        val msgPayload = JsonObject().apply {
            addProperty("user_email", cleanEmail)
            addProperty("user_name", userName)
            addProperty("sender_role", "user")
            addProperty("title", "Yenileme Talebi: $cleanServer")
            addProperty("body", "'$cleanServer' sunucusu için süre yenileme talebi gönderildi.")
            addProperty("category", "renewal")
            addProperty("is_read", false)
        }
        postRow(CloudSyncConfig.TABLE_APP_MESSAGES, msgPayload)
    }

    // ---------- Admin Panel Operations ----------

    suspend fun fetchAdminDashboardData(): Result<AdminDashboardData> = withContext(Dispatchers.IO) {
        val email = MmkvManager.getSignedInEmail()
        if (!AdminPrivacy.isVerifiedAdmin(email, MmkvManager.isAdminVerifiedForEmail(email))) {
            return@withContext Result.failure(SecurityException("Yetkisiz erişim"))
        }
        if (!CloudSyncConfig.isConfigured()) {
            return@withContext Result.failure(IllegalStateException("Supabase yapılandırılmadı"))
        }

        return@withContext runCatching {
            checkAndNotifyAllExpiredManagedServers()

            val renewals = getJsonArray(
                "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_RENEWAL_REQUESTS}" +
                    "?select=id,created_at,user_email,user_name,status,server_name&order=created_at.desc"
            )?.let(::parseRenewalRequests).orEmpty()

            val messages = getJsonArray(
                "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_APP_MESSAGES}" +
                    "?select=id,created_at,user_email,user_name,sender_role,title,body,category,is_read&order=created_at.desc&limit=100"
            )?.let(::parseMessages).orEmpty()

            val servers = fetchAdminManagedServers()

            val announcements = getJsonArray(
                "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_APP_ANNOUNCEMENTS}" +
                    "?select=id,created_at,target_email,title,message,is_active&order=created_at.desc&limit=50"
            )?.let(::parseAnnouncements).orEmpty()

            val (members, membersError) = fetchAdminMembers(
                adminEmail = email.orEmpty(),
                fallbackServers = servers,
            )

            AdminDashboardData(
                renewalRequests = renewals,
                messages = messages,
                managedServers = servers,
                announcements = announcements,
                users = members,
                membersError = membersError,
            )
        }
    }

    suspend fun incrementUserTraffic(
        downloadBytes: Long,
        uploadBytes: Long,
        serverName: String,
    ): Boolean = withContext(Dispatchers.IO) {
        val dl = downloadBytes.coerceAtLeast(0L)
        val ul = uploadBytes.coerceAtLeast(0L)
        val total = dl + ul
        if (total <= 0L || !CloudSyncConfig.isConfigured()) return@withContext false
        val cleanEmail = AdminPrivacy.normalizeEmail(MmkvManager.getSignedInEmail())
        if (cleanEmail.isEmpty()) return@withContext false

        ensureValidSession()
        val cleanServer = AdminPrivacy.maskSensitiveText(serverName).trim()
        val url = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_INCREMENT_USER_TRAFFIC}"
        val payload = JsonObject().apply {
            addProperty("p_download_bytes", dl)
            addProperty("p_upload_bytes", ul)
            addProperty("p_email", cleanEmail)
            addProperty("p_server_name", cleanServer)
        }
        var fallbackNeeded = false
        val result = try {
            executeWithAuthRetry { bearer ->
                Request.Builder()
                    .url(url)
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .addSupabaseHeaders(bearer = bearer)
                    .addHeader("Content-Type", "application/json")
                    .build()
            }.use { response ->
                val respBody = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    true
                } else {
                    if (response.code == 404 || respBody.contains("PGRST202", ignoreCase = true)) {
                        fallbackNeeded = true
                    } else {
                        LogUtil.w(
                            AppConfig.TAG,
                            "increment_user_traffic RPC HTTP ${response.code}: ${parseSupabaseError(respBody, response.code)}"
                        )
                    }
                    false
                }
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "increment_user_traffic RPC failed", e)
            false
        }
        if (result) return@withContext true
        if (fallbackNeeded) {
            return@withContext reportMemberUsage(cleanServer, total)
        }
        false
    }

    suspend fun reportMemberUsage(
        serverName: String,
        deltaBytes: Long,
    ): Boolean = withContext(Dispatchers.IO) {
        if (deltaBytes <= 0L || !CloudSyncConfig.isConfigured()) return@withContext false
        val cleanEmail = AdminPrivacy.normalizeEmail(MmkvManager.getSignedInEmail())
        if (cleanEmail.isEmpty()) return@withContext false

        val cleanServer = AdminPrivacy.maskSensitiveText(serverName).trim()
        val url = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_REPORT_MEMBER_USAGE}"
        val payload = JsonObject().apply {
            addProperty("p_server_name", cleanServer)
            addProperty("p_delta_bytes", deltaBytes)
            addProperty("p_email", cleanEmail)
        }
        return@withContext try {
            executeWithAuthRetry { bearer ->
                Request.Builder()
                    .url(url)
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .addSupabaseHeaders(bearer = bearer)
                    .addHeader("Content-Type", "application/json")
                    .build()
            }.use { response ->
                val respBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    LogUtil.w(
                        AppConfig.TAG,
                        "report_member_usage RPC HTTP ${response.code}: ${parseSupabaseError(respBody, response.code)}"
                    )
                    false
                } else {
                    true
                }
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "report_member_usage RPC failed", e)
            false
        }
    }

    internal fun parseAdminMemberRpcRows(array: JsonArray): List<AppUserItem> =
        array.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val o = el.asJsonObject
            val email = AdminPrivacy.normalizeEmail(o.str("email"))
            if (email.isEmpty()) return@mapNotNull null
            val lastActiveRaw = o.str("last_seen_at").ifBlank { o.str("last_active_at") }
            val parsedServerNames = o.get("server_names")
                ?.takeIf { !it.isJsonNull && it.isJsonArray }
                ?.asJsonArray
                ?.mapNotNull { item ->
                    item.takeIf { !it.isJsonNull && it.isJsonPrimitive }
                        ?.asString
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let(AdminPrivacy::maskSensitiveText)
                }
                ?.distinct()
                .orEmpty()
            val displayName = o.str("display_name")
                .let { AdminPrivacy.maskDisplayName(it, email) }
            val dl = o.longVal("bytes_downloaded", 0L).coerceAtLeast(0L)
            val ul = o.longVal("bytes_uploaded", 0L).coerceAtLeast(0L)
            val totalUsed = maxOf(
                o.longVal("total_bytes_used", 0L),
                o.longVal("total_used_bytes", 0L),
                o.longVal("used_bytes", 0L),
                dl + ul,
                0L,
            )
            val quotaBytes = o.nullableQuotaBytes("quota_bytes")

            AppUserItem(
                id = o.str("user_id").ifBlank { o.str("id") }.ifBlank { email },
                email = email,
                displayName = displayName,
                isRegistered = o.bool("is_registered", true),
                serverNames = parsedServerNames,
                usedBytes = totalUsed,
                bytesDownloaded = dl,
                bytesUploaded = ul,
                quotaBytes = quotaBytes,
                activeServersCount = o.longVal("active_servers_count", parsedServerNames.size.toLong()).coerceAtLeast(0L),
                activeServerName = parsedServerNames.firstOrNull().orEmpty(),
                lastSeenAt = lastActiveRaw,
                lastSeenAtMillis = MessagingFormatter.parseTimestampMillis(lastActiveRaw),
                createdAt = o.str("created_at"),
            )
        }

    internal fun mergeFallbackMembers(
        appUsers: List<AppUserItem>,
        managedServers: List<ManagedServerItem>,
    ): List<AppUserItem> {
        val byEmail = linkedMapOf<String, AppUserItem>()

        appUsers.forEach { user ->
            val normEmail = AdminPrivacy.normalizeEmail(user.email)
            if (normEmail.isEmpty()) return@forEach
            val existing = byEmail[normEmail]
            val mergedServers = (existing?.serverNames.orEmpty() + user.serverNames +
                listOfNotNull(user.activeServerName.takeIf { it.isNotBlank() }))
                .map { AdminPrivacy.maskSensitiveText(it).trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            val bestMillis = maxOf(existing?.lastSeenAtMillis ?: 0L, user.lastSeenAtMillis)
            val bestLastSeen = if (user.lastSeenAtMillis >= (existing?.lastSeenAtMillis ?: 0L)) {
                user.lastSeenAt
            } else {
                existing?.lastSeenAt.orEmpty()
            }
            byEmail[normEmail] = AppUserItem(
                id = existing?.id?.ifBlank { null } ?: user.id.ifBlank { normEmail },
                email = normEmail,
                displayName = AdminPrivacy.resolveRealDisplayName(user.displayName, normEmail)
                    .ifBlank { AdminPrivacy.resolveRealDisplayName(existing?.displayName, normEmail) },
                isRegistered = true,
                serverNames = mergedServers,
                usedBytes = maxOf(existing?.usedBytes ?: 0L, user.usedBytes.coerceAtLeast(0L)),
                bytesDownloaded = maxOf(existing?.bytesDownloaded ?: 0L, user.bytesDownloaded.coerceAtLeast(0L)),
                bytesUploaded = maxOf(existing?.bytesUploaded ?: 0L, user.bytesUploaded.coerceAtLeast(0L)),
                quotaBytes = user.quotaBytes ?: existing?.quotaBytes,
                activeServersCount = maxOf(existing?.activeServersCount ?: 0L, user.activeServersCount, mergedServers.size.toLong()),
                activeServerName = user.activeServerName.ifBlank { existing?.activeServerName.orEmpty() },
                lastSeenAt = bestLastSeen,
                lastSeenAtMillis = bestMillis,
                createdAt = user.createdAt.ifBlank { existing?.createdAt.orEmpty() },
            )
        }

        managedServers.forEach { server ->
            if (server.isPublic || server.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)) {
                return@forEach
            }
            val normEmail = AdminPrivacy.normalizeEmail(server.targetEmail)
            if (normEmail.isEmpty()) return@forEach
            val cleanServerName = AdminPrivacy.maskSensitiveText(server.serverName).trim()
            val existing = byEmail[normEmail]
            val mergedServers = (existing?.serverNames.orEmpty() + listOfNotNull(cleanServerName.takeIf { it.isNotEmpty() }))
                .distinct()
                .sortedBy { it.lowercase() }
            if (existing == null) {
                byEmail[normEmail] = AppUserItem(
                    id = normEmail,
                    email = normEmail,
                    displayName = "",
                    isRegistered = false,
                    serverNames = mergedServers,
                    usedBytes = 0L,
                    activeServerName = mergedServers.firstOrNull().orEmpty(),
                    lastSeenAt = "",
                    lastSeenAtMillis = 0L,
                )
            } else {
                byEmail[normEmail] = existing.copy(
                    serverNames = mergedServers,
                    activeServerName = existing.activeServerName.ifBlank { mergedServers.firstOrNull().orEmpty() },
                )
            }
        }

        return byEmail.values.sortedWith(
            compareByDescending<AppUserItem> { it.isRegistered }
                .thenByDescending { it.lastSeenAtMillis }
                .thenBy { it.email }
        )
    }

    private fun fetchAdminMembers(
        adminEmail: String,
        fallbackServers: List<ManagedServerItem>,
    ): Pair<List<AppUserItem>, String?> {
        val cleanAdmin = AdminPrivacy.normalizeEmail(adminEmail)
        val rpcUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_ADMIN_GET_MEMBERS}"
        val rpcPayload = JsonObject().apply {
            if (cleanAdmin.isNotEmpty()) {
                addProperty("p_admin_email", cleanAdmin)
            }
        }

        val rpcResult = postRpcJsonArrayDetailed(rpcUrl, rpcPayload)
        if (rpcResult.array != null) {
            return parseAdminMemberRpcRows(rpcResult.array) to null
        }

        val appUsersResult = fetchAllUsersDetailed()
        val appUsers = appUsersResult.array?.let(::parseUsers).orEmpty()
        val merged = mergeFallbackMembers(appUsers = appUsers, managedServers = fallbackServers)

        val rpcErr = rpcResult.errorMessage?.takeIf { it.isNotBlank() }
        val isRpcMissing = rpcErr != null && (
            rpcErr.contains("HTTP 404", ignoreCase = true) ||
                rpcErr.contains("PGRST202", ignoreCase = true) ||
                rpcErr.contains("Could not find the function", ignoreCase = true)
            )
        val errorParts = buildList {
            if (isRpcMissing) {
                add("Üye listesi RPC eksik (HTTP 404). supabase_v247_update.sql dosyasını Supabase SQL Editor'de çalıştırın.")
            } else if (rpcErr != null) {
                add("admin_get_members RPC: $rpcErr")
            }
            appUsersResult.errorMessage?.takeIf { it.isNotBlank() }?.let {
                add("app_users: $it")
            }
        }
        val combinedError = if (errorParts.isNotEmpty()) {
            errorParts.joinToString(" | ")
        } else {
            null
        }
        return merged to combinedError
    }

    suspend fun fetchUserQuotaStatus(userEmail: String?): UserQuotaStatus? = withContext(Dispatchers.IO) {
        val cleanEmail = AdminPrivacy.normalizeEmail(userEmail ?: MmkvManager.getSignedInEmail())
        if (cleanEmail.isEmpty() || !CloudSyncConfig.isConfigured()) return@withContext null

        ensureValidSession()
        val rpcUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_GET_USER_QUOTA_STATUS}"
        val rpcPayload = JsonObject().apply {
            addProperty("p_email", cleanEmail)
        }
        val rpcRes = postRpcJsonArrayDetailed(rpcUrl, rpcPayload)
        var rowObj = rpcRes.array?.takeIf { it.size() > 0 }?.get(0)?.takeIf { it.isJsonObject }?.asJsonObject

        if (rowObj == null && rpcRes.array == null) {
            val base = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_APP_USERS}"
            val encodedEmail = encodeQueryValue(cleanEmail)
            val restPrimary = getJsonArrayDetailed(
                "$base?email=ilike.$encodedEmail&select=email,used_bytes,total_bytes_used,bytes_downloaded,bytes_uploaded,quota_bytes&limit=1"
            )
            val restArray = restPrimary.array ?: getJsonArrayDetailed(
                "$base?email=ilike.$encodedEmail&select=email,used_bytes,total_bytes_used,bytes_downloaded,bytes_uploaded&limit=1"
            ).array ?: getJsonArrayDetailed(
                "$base?email=ilike.$encodedEmail&select=email,used_bytes&limit=1"
            ).array
            rowObj = restArray?.takeIf { it.size() > 0 }?.get(0)?.takeIf { it.isJsonObject }?.asJsonObject
        }

        val status = rowObj?.let { parseUserQuotaStatus(it, cleanEmail) }
        if (status != null) {
            MmkvManager.setUserQuotaBytes(status.quotaBytes)
            MmkvManager.setRemoteUsedBytes(maxOf(status.totalUsedBytes, MmkvManager.getRemoteUsedBytes()))
        }
        status
    }

    suspend fun adminSetUserQuota(
        targetEmail: String,
        quotaGb: Double?,
    ): MessagingOpResult = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext MessagingOpResult.Error("Yönetici doğrulaması gerekli")
        }
        if (!CloudSyncConfig.isConfigured()) {
            return@withContext MessagingOpResult.Error("Supabase yapılandırılmadı")
        }
        val cleanTarget = AdminPrivacy.normalizeEmail(targetEmail)
        if (cleanTarget.isEmpty() || cleanTarget.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)) {
            return@withContext MessagingOpResult.Error("Geçerli bir üye e-postası girin")
        }
        val isDefaultNull = quotaGb == null || quotaGb == 0.0
        val isUnlimited = quotaGb == -1.0
        if (quotaGb != null && (quotaGb.isNaN() || quotaGb.isInfinite() || (quotaGb < 0.0 && !isUnlimited) || quotaGb > 1_000_000.0)) {
            return@withContext MessagingOpResult.Error("Geçerli bir kota değeri girin")
        }

        val computedBytes: Long? = when {
            isDefaultNull -> null
            isUnlimited -> MmkvManager.QUOTA_UNLIMITED_VALUE
            else -> kotlin.math.round(quotaGb!! * 1073741824.0).toLong().takeIf { it > 0L }
        }

        ensureValidSession()
        val adminEmail = AdminPrivacy.normalizeEmail(MmkvManager.getSignedInEmail())
        val rpcUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_ADMIN_SET_USER_QUOTA}"
        val rpcPayload = JsonObject().apply {
            addProperty("p_admin_email", adminEmail)
            addProperty("p_target_email", cleanTarget)
            when {
                isDefaultNull -> add("p_quota_gb", JsonNull.INSTANCE)
                isUnlimited -> addProperty("p_quota_gb", -1)
                else -> addProperty("p_quota_gb", quotaGb)
            }
        }
        val rpcErr = postRpcScalarOrError(rpcUrl, rpcPayload)
        if (rpcErr == null) {
            if (cleanTarget == AdminPrivacy.normalizeEmail(MmkvManager.getSignedInEmail())) {
                MmkvManager.setUserQuotaBytes(computedBytes)
            }
            return@withContext MessagingOpResult.Success
        }

        val isMissingRpc = rpcErr.contains("404") ||
            rpcErr.contains("PGRST202", ignoreCase = true) ||
            rpcErr.contains("Could not find the function", ignoreCase = true)
        if (!isMissingRpc) {
            return@withContext MessagingOpResult.Error(formatSchemaErrorIfApplicable(rpcErr))
        }

        val base = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_APP_USERS}"
        val existingArray = getJsonArray(
            "$base?email=ilike.${encodeQueryValue(cleanTarget)}&select=email&limit=1"
        )
        val existingEmail = existingArray?.takeIf { it.size() > 0 }?.get(0)?.asJsonObject?.strOrNull("email")
        val payload = JsonObject().apply {
            if (computedBytes != null) {
                addProperty("quota_bytes", computedBytes)
            } else {
                add("quota_bytes", JsonNull.INSTANCE)
            }
        }
        val opResult = if (!existingEmail.isNullOrBlank()) {
            patchRows("$base?email=eq.${encodeQueryValue(existingEmail)}", payload)
        } else {
            payload.addProperty("email", cleanTarget)
            payload.addProperty("display_name", "")
            payload.addProperty("last_seen_at", MessagingFormatter.toIsoUtcString(System.currentTimeMillis()))
            postRow(CloudSyncConfig.TABLE_APP_USERS, payload)
        }
        if (opResult is MessagingOpResult.Success &&
            cleanTarget == AdminPrivacy.normalizeEmail(MmkvManager.getSignedInEmail())
        ) {
            MmkvManager.setUserQuotaBytes(computedBytes)
        }
        opResult
    }

    suspend fun sendAdminReply(
        targetEmail: String,
        title: String,
        body: String,
        renewalRequestId: String? = null,
        targetUserName: String? = null,
    ): MessagingOpResult = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext MessagingOpResult.Error("Yönetici doğrulaması gerekli")
        }
        val cleanTarget = AdminPrivacy.normalizeEmail(targetEmail)
        val cleanTitle = AdminPrivacy.maskSensitiveText(title).ifBlank { "Yönetim Yanıtı" }
        val cleanBody = AdminPrivacy.maskSensitiveText(body)
        if (cleanTarget.isEmpty() || cleanBody.isBlank()) {
            return@withContext MessagingOpResult.Error("Hedef kullanıcı ve mesaj metni gerekli")
        }

        val resolvedTargetName = targetUserName?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""
        val payload = JsonObject().apply {
            addProperty("user_email", cleanTarget)
            addProperty("user_name", resolvedTargetName)
            addProperty("sender_role", "admin")
            addProperty("title", cleanTitle)
            addProperty("body", cleanBody)
            addProperty("category", "reply")
            addProperty("is_read", false)
        }
        val postResult = postRow(CloudSyncConfig.TABLE_APP_MESSAGES, payload)
        if (postResult is MessagingOpResult.Success && !renewalRequestId.isNullOrBlank()) {
            val statusUpdate = JsonObject().apply { addProperty("status", "replied") }
            patchRows(
                "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_RENEWAL_REQUESTS}" +
                    "?id=eq.${encodeQueryValue(renewalRequestId)}",
                statusUpdate,
            )
        }
        postResult
    }

    suspend fun updateManagedServerMeta(
        serverId: String,
        targetEmail: String,
        newName: String,
        countryCode: String?,
    ): MessagingOpResult = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext MessagingOpResult.Error("Yönetici doğrulaması gerekli")
        }
        val cleanNew = AdminPrivacy.maskSensitiveText(newName)
        if (serverId.isBlank() || cleanNew.isBlank()) {
            return@withContext MessagingOpResult.Error("Geçerli bir sunucu adı girin")
        }
        val normCountry = CountryCatalog.normalizeCode(countryCode)
        ensureValidSession()
        val adminEmail = AdminPrivacy.normalizeEmail(MmkvManager.getSignedInEmail())
        val rpcUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_ADMIN_UPDATE_SERVER_META}"
        val rpcBody = JsonObject().apply {
            addProperty("p_server_id", serverId)
            addProperty("p_server_name", cleanNew)
            if (normCountry != null) addProperty("p_country_code", normCountry) else add("p_country_code", JsonNull.INSTANCE)
            if (adminEmail.isNotEmpty()) addProperty("p_admin_email", adminEmail)
        }
        val rpcErr = postRpcScalarOrError(rpcUrl, rpcBody)
        if (rpcErr == null) {
            return@withContext MessagingOpResult.Success
        }
        val isMissingRpc = rpcErr.contains("404") ||
            rpcErr.contains("PGRST202", ignoreCase = true) ||
            rpcErr.contains("Could not find the function", ignoreCase = true)
        if (!isMissingRpc) {
            return@withContext MessagingOpResult.Error(formatSchemaErrorIfApplicable(rpcErr))
        }
        val nowIso = MessagingFormatter.toIsoUtcString(System.currentTimeMillis())
        val updateJson = JsonObject().apply {
            addProperty("server_name", cleanNew)
            if (normCountry != null) addProperty("country_code", normCountry) else add("country_code", JsonNull.INSTANCE)
            addProperty("updated_at", nowIso)
        }
        patchRows(
            "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}" +
                "?id=eq.${encodeQueryValue(serverId)}",
            updateJson,
        )
    }

    suspend fun bulkUpdateUserServers(
        targetEmail: String,
        isPublic: Boolean,
        baseName: String?,
        applyCountry: Boolean,
        countryCode: String?,
        individualUpdates: List<Triple<String, String, String?>> = emptyList(),
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext Result.failure(SecurityException("Yönetici doğrulaması gerekli"))
        }
        if (!CloudSyncConfig.isConfigured()) {
            return@withContext Result.failure(IllegalStateException("Supabase yapılandırılmadı"))
        }
        val cleanTarget = if (isPublic) AppConfig.PUBLIC_SERVER_TARGET_EMAIL else AdminPrivacy.normalizeEmail(targetEmail)
        if (!isPublic && cleanTarget.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Hedef üye e-postası gerekli"))
        }
        ensureValidSession()
        val adminEmail = AdminPrivacy.normalizeEmail(MmkvManager.getSignedInEmail())
        val normCountry = CountryCatalog.normalizeCode(countryCode)
        val cleanBase = baseName?.trim()?.let(AdminPrivacy::maskSensitiveText)?.takeIf { it.isNotEmpty() }
        val updatesArr = JsonArray().apply {
            individualUpdates.forEach { (id, name, cc) ->
                if (id.isNotBlank() && name.isNotBlank()) {
                    add(JsonObject().apply {
                        addProperty("id", id)
                        addProperty("server_name", AdminPrivacy.maskSensitiveText(name))
                        val ncc = CountryCatalog.normalizeCode(cc)
                        if (ncc != null) addProperty("country_code", ncc) else add("country_code", JsonNull.INSTANCE)
                    })
                }
            }
        }
        val rpcUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_ADMIN_BULK_UPDATE_USER_SERVERS}"
        val rpcBody = JsonObject().apply {
            addProperty("p_target_email", cleanTarget)
            addProperty("p_is_public", isPublic)
            if (cleanBase != null) addProperty("p_server_name", cleanBase) else add("p_server_name", JsonNull.INSTANCE)
            addProperty("p_apply_country", applyCountry)
            if (normCountry != null) addProperty("p_country_code", normCountry) else add("p_country_code", JsonNull.INSTANCE)
            add("p_items", updatesArr)
            if (adminEmail.isNotEmpty()) addProperty("p_admin_email", adminEmail)
        }
        val rpcErr = postRpcScalarOrError(rpcUrl, rpcBody)
        if (rpcErr == null) {
            return@withContext Result.success(if (individualUpdates.isNotEmpty()) individualUpdates.size else 1)
        }
        val isMissingRpc = rpcErr.contains("404") ||
            rpcErr.contains("PGRST202", ignoreCase = true) ||
            rpcErr.contains("Could not find the function", ignoreCase = true)
        if (!isMissingRpc) {
            return@withContext Result.failure(IllegalStateException(formatSchemaErrorIfApplicable(rpcErr)))
        }
        var count = 0
        val nowIso = MessagingFormatter.toIsoUtcString(System.currentTimeMillis())
        if (individualUpdates.isNotEmpty()) {
            individualUpdates.forEach { (id, name, cc) ->
                val obj = JsonObject().apply {
                    addProperty("server_name", AdminPrivacy.maskSensitiveText(name))
                    val ncc = CountryCatalog.normalizeCode(cc)
                    if (ncc != null) addProperty("country_code", ncc) else add("country_code", JsonNull.INSTANCE)
                    addProperty("updated_at", nowIso)
                }
                val res = patchRows(
                    "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}?id=eq.${encodeQueryValue(id)}",
                    obj,
                )
                if (res is MessagingOpResult.Success) count++
            }
            return@withContext Result.success(count)
        }
        Result.failure(IllegalStateException("Lütfen supabase_v250_update.sql dosyasını çalıştırın."))
    }

    suspend fun updateUserDisplayName(displayName: String): MessagingOpResult = withContext(Dispatchers.IO) {
        val rawEmail = MmkvManager.getSignedInEmail() ?: return@withContext MessagingOpResult.Error("Giriş yapılmadı")
        val cleanEmail = AdminPrivacy.normalizeEmail(rawEmail)
        val cleanName = AdminPrivacy.resolveRealDisplayName(displayName, cleanEmail)
        if (cleanName.isBlank()) {
            return@withContext MessagingOpResult.Error("Lütfen geçerli bir Ad Soyad girin")
        }
        MmkvManager.setSignedInAccount(cleanEmail, cleanName)
        if (!CloudSyncConfig.isConfigured()) {
            return@withContext MessagingOpResult.Success
        }
        ensureValidSession()
        val rpcUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_UPDATE_USER_DISPLAY_NAME}"
        val body = JsonObject().apply {
            addProperty("p_display_name", cleanName)
            addProperty("p_email", cleanEmail)
        }
        val rpcErr = postRpcScalarOrError(rpcUrl, body)
        if (rpcErr == null) return@withContext MessagingOpResult.Success
        val isMissingRpc = rpcErr.contains("404") ||
            rpcErr.contains("PGRST202", ignoreCase = true) ||
            rpcErr.contains("Could not find the function", ignoreCase = true)
        if (!isMissingRpc) {
            return@withContext MessagingOpResult.Error(formatSchemaErrorIfApplicable(rpcErr))
        }
        val patchBody = JsonObject().apply {
            addProperty("display_name", cleanName)
            addProperty("last_seen_at", MessagingFormatter.toIsoUtcString(System.currentTimeMillis()))
        }
        patchRows(
            "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_APP_USERS}?email=ilike.${encodeQueryValue(cleanEmail)}",
            patchBody,
        )
    }

    suspend fun renameManagedServer(
        serverId: String,
        targetEmail: String,
        oldName: String,
        newName: String,
    ): MessagingOpResult = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext MessagingOpResult.Error("Yönetici doğrulaması gerekli")
        }
        val cleanNew = AdminPrivacy.maskSensitiveText(newName)
        if (serverId.isBlank() || cleanNew.isBlank()) {
            return@withContext MessagingOpResult.Error("Geçerli bir sunucu adı girin")
        }

        val nowIso = MessagingFormatter.toIsoUtcString(System.currentTimeMillis())
        val updateJson = JsonObject().apply {
            addProperty("server_name", cleanNew)
            addProperty("updated_at", nowIso)
        }
        val patchResult = patchRows(
            "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}" +
                "?id=eq.${encodeQueryValue(serverId)}",
            updateJson,
        )
        if (patchResult is MessagingOpResult.Error) return@withContext patchResult

        val isPublicTarget = targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
        val cleanTarget = AdminPrivacy.normalizeEmail(targetEmail)
        if (!isPublicTarget && cleanTarget.isNotEmpty()) {
            val sysMsg = JsonObject().apply {
                addProperty("user_email", cleanTarget)
                addProperty("user_name", "")
                addProperty("sender_role", "system")
                addProperty("title", "Sunucu Adı Güncellendi")
                addProperty("body", "'$oldName' sunucunuzun adı '$cleanNew' olarak güncellendi.")
                addProperty("category", "server_rename")
                addProperty("is_read", false)
            }
            postRow(CloudSyncConfig.TABLE_APP_MESSAGES, sysMsg)
        }
        MessagingOpResult.Success
    }

    suspend fun extendManagedServer(
        serverId: String,
        targetEmail: String,
        serverName: String,
        newExpiresAtMillis: Long,
    ): MessagingOpResult = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext MessagingOpResult.Error("Yönetici doğrulaması gerekli")
        }
        if (serverId.isBlank() || newExpiresAtMillis <= 0L) {
            return@withContext MessagingOpResult.Error("Geçerli bir bitiş tarihi seçin")
        }

        val now = System.currentTimeMillis()
        val nowIso = MessagingFormatter.toIsoUtcString(now)
        val expiresIso = MessagingFormatter.toIsoUtcString(newExpiresAtMillis)
        val updateJson = JsonObject().apply {
            addProperty("expires_at", expiresIso)
            addProperty("expiry_notified", false)
            addProperty("updated_at", nowIso)
        }
        val patchResult = patchRows(
            "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}" +
                "?id=eq.${encodeQueryValue(serverId)}",
            updateJson,
        )
        if (patchResult is MessagingOpResult.Error) return@withContext patchResult

        val isPublicTarget = targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
        val cleanTarget = AdminPrivacy.normalizeEmail(targetEmail)
        val cleanName = AdminPrivacy.maskSensitiveText(serverName).ifBlank { "Sunucu" }
        val formattedDate = MessagingFormatter.formatTurkishDateTime(newExpiresAtMillis)
        if (!isPublicTarget && cleanTarget.isNotEmpty()) {
            val sysMsg = JsonObject().apply {
                addProperty("user_email", cleanTarget)
                addProperty("user_name", "")
                addProperty("sender_role", "system")
                addProperty("title", "Süre Uzatıldı")
                addProperty(
                    "body",
                    "Süre Uzatıldı: '$cleanName' sunucunuzun yeni son tarihi $formattedDate olarak güncellendi.",
                )
                addProperty("category", "extension")
                addProperty("is_read", false)
            }
            postRow(CloudSyncConfig.TABLE_APP_MESSAGES, sysMsg)

            val approvePayload = JsonObject().apply { addProperty("status", "approved") }
            patchRows(
                "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_RENEWAL_REQUESTS}" +
                    "?user_email=eq.${encodeQueryValue(cleanTarget)}" +
                    "&server_name=eq.${encodeQueryValue(cleanName)}&status=eq.pending",
                approvePayload,
            )
        }
        MessagingOpResult.Success
    }

    suspend fun bindManagedServer(
        serverId: String,
        targetEmail: String,
        serverName: String,
        newVlessUri: String,
        newExpiresAtMillis: Long,
    ): MessagingOpResult = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext MessagingOpResult.Error("Yönetici doğrulaması gerekli")
        }
        val cleanUri = newVlessUri.trim()
        if (serverId.isBlank() || cleanUri.isEmpty() || newExpiresAtMillis <= 0L) {
            return@withContext MessagingOpResult.Error("Geçerli sunucu linki ve bitiş tarihi girin")
        }
        if (AngConfigManager.parseSingleUri(cleanUri) == null) {
            return@withContext MessagingOpResult.Error("Sunucu bağlantı linki geçersiz veya desteklenmiyor")
        }

        val nowIso = MessagingFormatter.toIsoUtcString(System.currentTimeMillis())
        val expiresIso = MessagingFormatter.toIsoUtcString(newExpiresAtMillis)
        val updateJson = JsonObject().apply {
            addProperty("vless_uri", cleanUri)
            addProperty("expires_at", expiresIso)
            addProperty("is_updated_badge", true)
            addProperty("expiry_notified", false)
            addProperty("updated_at", nowIso)
        }
        val patchResult = patchRows(
            "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}" +
                "?id=eq.${encodeQueryValue(serverId)}",
            updateJson,
        )
        if (patchResult is MessagingOpResult.Error) return@withContext patchResult

        val isPublicTarget = targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
        val cleanTarget = AdminPrivacy.normalizeEmail(targetEmail)
        val cleanName = AdminPrivacy.maskSensitiveText(serverName).ifBlank { "Sunucu" }
        val formattedDate = MessagingFormatter.formatTurkishDateTime(newExpiresAtMillis)
        if (!isPublicTarget && cleanTarget.isNotEmpty()) {
            val sysMsg = JsonObject().apply {
                addProperty("user_email", cleanTarget)
                addProperty("user_name", "")
                addProperty("sender_role", "system")
                addProperty("category", "server_update")
                addProperty("title", "Sunucun Güncellendi: $cleanName")
                addProperty(
                    "body",
                    "'$cleanName' sunucunuzun bağlantı bilgileri ve süresi güncellendi. Yeni son tarih: $formattedDate.",
                )
                addProperty("is_read", false)
            }
            postRow(CloudSyncConfig.TABLE_APP_MESSAGES, sysMsg)

            val approvePayload = JsonObject().apply { addProperty("status", "approved") }
            patchRows(
                "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_RENEWAL_REQUESTS}" +
                    "?user_email=eq.${encodeQueryValue(cleanTarget)}" +
                    "&server_name=eq.${encodeQueryValue(cleanName)}&status=eq.pending",
                approvePayload,
            )
        }
        MessagingOpResult.Success
    }

    suspend fun deleteManagedServer(
        serverId: String,
        targetEmail: String,
        serverName: String,
    ): MessagingOpResult = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext MessagingOpResult.Error("Yönetici doğrulaması gerekli")
        }
        if (serverId.isBlank()) {
            return@withContext MessagingOpResult.Error("Sunucu kimliği bulunamadı")
        }

        val deleteResult = deleteRows(
            "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}" +
                "?id=eq.${encodeQueryValue(serverId)}"
        )
        if (deleteResult is MessagingOpResult.Error) return@withContext deleteResult

        val isPublicTarget = targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
        val cleanTarget = AdminPrivacy.normalizeEmail(targetEmail)
        val cleanName = AdminPrivacy.maskSensitiveText(serverName).ifBlank { "Sunucu" }
        if (!isPublicTarget && cleanTarget.isNotEmpty()) {
            val sysMsg = JsonObject().apply {
                addProperty("user_email", cleanTarget)
                addProperty("user_name", "")
                addProperty("sender_role", "system")
                addProperty("title", "Sunucu Kaldırıldı")
                addProperty("body", "'$cleanName' sunucunuz yönetici tarafından kaldırıldı.")
                addProperty("category", "server_removed")
                addProperty("is_read", false)
            }
            postRow(CloudSyncConfig.TABLE_APP_MESSAGES, sysMsg)
        }
        MessagingOpResult.Success
    }

    suspend fun resetExpiredManagedServers(): Result<Int> = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext Result.failure(SecurityException("Yönetici doğrulaması gerekli"))
        }
        if (!CloudSyncConfig.isConfigured()) {
            return@withContext Result.failure(IllegalStateException("Supabase yapılandırılmadı"))
        }

        val nowIso = MessagingFormatter.toIsoUtcString(System.currentTimeMillis())
        val queryUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}" +
            "?expires_at=lte.${encodeQueryValue(nowIso)}" +
            "&select=id,updated_at,target_email,server_name,vless_uri,expires_at,is_updated_badge,expiry_notified"
        val expiredServers = getJsonArray(queryUrl)?.let(::parseManagedServers).orEmpty()
        if (expiredServers.isEmpty()) {
            return@withContext Result.success(0)
        }

        val deleteResult = deleteRows(
            "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}" +
                "?expires_at=lte.${encodeQueryValue(nowIso)}"
        )
        if (deleteResult is MessagingOpResult.Error) {
            return@withContext Result.failure(IllegalStateException(deleteResult.message))
        }

        expiredServers.forEach { srv ->
            val isPublicTarget = srv.isPublic || srv.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
            val cleanTarget = AdminPrivacy.normalizeEmail(srv.targetEmail)
            val cleanName = AdminPrivacy.maskSensitiveText(srv.serverName).ifBlank { "Sunucu" }
            if (!isPublicTarget && cleanTarget.isNotEmpty()) {
                val sysMsg = JsonObject().apply {
                    addProperty("user_email", cleanTarget)
                    addProperty("user_name", "")
                    addProperty("sender_role", "system")
                    addProperty("title", "Süresi Dolan Sunucu Kaldırıldı")
                    addProperty("body", "Süresi dolan '$cleanName' sunucunuz yönetici tarafından sıfırlandı.")
                    addProperty("category", "server_removed")
                    addProperty("is_read", false)
                }
                postRow(CloudSyncConfig.TABLE_APP_MESSAGES, sysMsg)
            }
        }
        Result.success(expiredServers.size)
    }

    suspend fun assignManagedServer(
        targetEmail: String,
        rawLink: String,
        customName: String?,
        expiresAtMillis: Long,
        countryCode: String? = null,
    ): MessagingOpResult = withContext(Dispatchers.IO) {
        val result = assignBatchManagedServers(
            targetEmail = targetEmail,
            isPublic = false,
            entries = listOf(
                BatchServerEntry(
                    rawUri = rawLink,
                    serverName = customName,
                    sortOrder = 0,
                    countryCode = CountryCatalog.normalizeCode(countryCode),
                )
            ),
            expiresAtMillis = expiresAtMillis,
        )
        result.fold(
            onSuccess = { MessagingOpResult.Success },
            onFailure = { MessagingOpResult.Error(it.message ?: "Sunucu atanamadı") },
        )
    }

    suspend fun assignBatchManagedServers(
        targetEmail: String?,
        isPublic: Boolean,
        entries: List<BatchServerEntry>,
        expiresAtMillis: Long,
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext Result.failure(SecurityException("Yönetici doğrulaması gerekli"))
        }
        if (!CloudSyncConfig.isConfigured()) {
            return@withContext Result.failure(IllegalStateException("Supabase yapılandırılmadı"))
        }
        val cleanTarget = if (isPublic) {
            AppConfig.PUBLIC_SERVER_TARGET_EMAIL
        } else {
            AdminPrivacy.normalizeEmail(targetEmail)
        }
        if (!isPublic && (cleanTarget.isEmpty() || cleanTarget.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true))) {
            return@withContext Result.failure(IllegalArgumentException("Geçerli bir üye e-postası girin"))
        }
        if (expiresAtMillis <= 0L) {
            return@withContext Result.failure(IllegalArgumentException("Geçerli bir bitiş tarihi seçin"))
        }

        val nonEmpty = entries.mapIndexedNotNull { idx, entry ->
            val cleanUri = entry.rawUri.trim()
            if (cleanUri.isEmpty()) return@mapIndexedNotNull null
            if (AngConfigManager.parseSingleUri(cleanUri) == null) {
                return@withContext Result.failure(
                    IllegalArgumentException("${idx + 1}. sunucu bağlantısı geçersiz veya desteklenmiyor")
                )
            }
            val rawName = entry.serverName?.trim()?.takeIf { it.isNotEmpty() }
                ?: MessagingFormatter.extractFragmentServerName(cleanUri)
                ?: "Sunucu ${idx + 1}"
            val safeName = AdminPrivacy.maskSensitiveText(rawName).ifBlank { "Sunucu ${idx + 1}" }
            BatchServerEntry(
                rawUri = cleanUri,
                serverName = safeName,
                sortOrder = entry.sortOrder,
                countryCode = CountryCatalog.normalizeCode(entry.countryCode),
            )
        }.distinctBy { ServerListOrganizer.canonicalUri(it.rawUri) }
        if (nonEmpty.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("En az bir sunucu bağlantısı girin"))
        }

        ensureValidSession()
        val adminEmail = AdminPrivacy.normalizeEmail(MmkvManager.getSignedInEmail())
        val expiresIso = MessagingFormatter.toIsoUtcString(expiresAtMillis)
        val nowIso = MessagingFormatter.toIsoUtcString(System.currentTimeMillis())

        // 1. Primary path: SECURITY DEFINER RPC admin_batch_upsert_servers (never perform duplicate insert on success)
        val serversJson = JsonArray().apply {
            nonEmpty.forEachIndexed { idx, item ->
                add(JsonObject().apply {
                    addProperty("server_name", item.serverName.orEmpty())
                    addProperty("vless_uri", item.rawUri)
                    addProperty("raw_uri", item.rawUri)
                    addProperty("sort_order", idx)
                    if (!item.countryCode.isNullOrBlank()) {
                        addProperty("country_code", item.countryCode)
                    } else {
                        add("country_code", JsonNull.INSTANCE)
                    }
                })
            }
        }
        val rpcUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_ADMIN_BATCH_UPSERT_SERVERS}"
        val rpcPayload = JsonObject().apply {
            addProperty("p_target_email", cleanTarget)
            addProperty("p_is_public", isPublic)
            addProperty("p_expires_at", expiresIso)
            add("p_servers", serversJson)
            if (adminEmail.isNotEmpty()) {
                addProperty("p_admin_email", adminEmail)
            }
        }
        val rpcAttempt = postRpcScalarOrError(rpcUrl, rpcPayload)
        if (rpcAttempt != null) {
            val isMissingRpc = rpcAttempt.contains("404") ||
                rpcAttempt.contains("PGRST202", ignoreCase = true) ||
                rpcAttempt.contains("Could not find the function", ignoreCase = true)
            if (!isMissingRpc) {
                return@withContext Result.failure(IllegalStateException(formatSchemaErrorIfApplicable(rpcAttempt)))
            }

            // Fallback path only when SQL migration hasn't added admin_batch_upsert_servers yet.
            // Match strictly by URI (never server_name) so distinct servers sharing a name are preserved.
            nonEmpty.forEachIndexed { idx, entry ->
                val serverName = entry.serverName.orEmpty()
                val checkUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}" +
                    "?target_email=ilike.${encodeQueryValue(cleanTarget)}" +
                    "&vless_uri=eq.${encodeQueryValue(entry.rawUri)}" +
                    "&select=id&limit=1"
                val existingId = getJsonArray(checkUrl)
                    ?.takeIf { it.size() > 0 }
                    ?.get(0)?.asJsonObject
                    ?.strOrNull("id")

                val fullPayload = JsonObject().apply {
                    addProperty("target_email", cleanTarget)
                    addProperty("is_public", isPublic)
                    addProperty("server_name", serverName)
                    addProperty("vless_uri", entry.rawUri)
                    addProperty("raw_uri", entry.rawUri)
                    addProperty("expires_at", expiresIso)
                    addProperty("sort_order", idx)
                    if (!entry.countryCode.isNullOrBlank()) {
                        addProperty("country_code", entry.countryCode)
                    } else {
                        add("country_code", JsonNull.INSTANCE)
                    }
                    addProperty("is_updated_badge", false)
                    addProperty("expiry_notified", false)
                    addProperty("updated_at", nowIso)
                }

                var upsertRes = if (!existingId.isNullOrBlank()) {
                    patchRows(
                        "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}" +
                            "?id=eq.${encodeQueryValue(existingId)}",
                        fullPayload,
                    )
                } else {
                    postRow(CloudSyncConfig.TABLE_MANAGED_SERVERS, fullPayload)
                }

                if (upsertRes is MessagingOpResult.Error &&
                    upsertRes.message == COUNTRY_CODE_SCHEMA_ERROR_TR
                ) {
                    return@withContext Result.failure(IllegalStateException(COUNTRY_CODE_SCHEMA_ERROR_TR))
                }

                if (upsertRes is MessagingOpResult.Error &&
                    (upsertRes.message.contains("is_public", ignoreCase = true) ||
                        upsertRes.message.contains("raw_uri", ignoreCase = true) ||
                        upsertRes.message.contains("column", ignoreCase = true))
                ) {
                    val compatPayload = JsonObject().apply {
                        addProperty("target_email", cleanTarget)
                        addProperty("server_name", serverName)
                        addProperty("vless_uri", entry.rawUri)
                        addProperty("expires_at", expiresIso)
                        addProperty("sort_order", idx)
                        addProperty("is_updated_badge", false)
                        addProperty("expiry_notified", false)
                        addProperty("updated_at", nowIso)
                    }
                    upsertRes = if (!existingId.isNullOrBlank()) {
                        patchRows(
                            "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}" +
                                "?id=eq.${encodeQueryValue(existingId)}",
                            compatPayload,
                        )
                    } else {
                        postRow(CloudSyncConfig.TABLE_MANAGED_SERVERS, compatPayload)
                    }
                }

                if (upsertRes is MessagingOpResult.Error) {
                    return@withContext Result.failure(IllegalStateException(upsertRes.message))
                }
            }
        }

        // Send ONE summary in-app notification for member assignments; skip for public servers.
        if (!isPublic) {
            val formattedDate = MessagingFormatter.formatTurkishDateTime(expiresAtMillis)
            val summaryTitle = if (nonEmpty.size == 1) {
                "Yeni Sunucu Atandı: ${nonEmpty.first().serverName}"
            } else {
                "Yeni Sunucular Atandı (${nonEmpty.size})"
            }
            val namesSummary = nonEmpty.joinToString(", ") { "'${it.serverName}'" }
            val visibleBody = if (nonEmpty.size == 1) {
                "$namesSummary sunucusu hesabınıza tanımlandı. Son geçerlilik: $formattedDate."
            } else {
                "${nonEmpty.size} sunucu ($namesSummary) hesabınıza tanımlandı. Son geçerlilik: $formattedDate."
            }
            val sysMsg = JsonObject().apply {
                addProperty("user_email", cleanTarget)
                addProperty("user_name", "")
                addProperty("sender_role", "system")
                addProperty("category", "server_assign")
                addProperty("title", summaryTitle)
                addProperty("body", visibleBody)
                addProperty("is_read", false)
            }
            postRow(CloudSyncConfig.TABLE_APP_MESSAGES, sysMsg)
        }

        Result.success(nonEmpty.size)
    }

    suspend fun publishAnnouncement(
        title: String,
        message: String,
        isMaintenance: Boolean,
        targetEmail: String? = null,
    ): MessagingOpResult = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext MessagingOpResult.Error("Yönetici doğrulaması gerekli")
        }
        val cleanTitle = AdminPrivacy.maskSensitiveText(title)
        val cleanMessage = AdminPrivacy.maskSensitiveText(message)
        if (cleanTitle.isBlank() || cleanMessage.isBlank()) {
            return@withContext MessagingOpResult.Error("Duyuru başlığı ve metni gerekli")
        }

        val finalTitle = if (isMaintenance && !cleanTitle.contains("bakım", ignoreCase = true)) {
            "[Bakım] $cleanTitle"
        } else {
            cleanTitle
        }
        val cleanTarget = AdminPrivacy.normalizeEmail(targetEmail).takeIf { it.isNotEmpty() }

        val payload = JsonObject().apply {
            if (cleanTarget != null) {
                addProperty("target_email", cleanTarget)
            } else {
                add("target_email", JsonNull.INSTANCE)
            }
            addProperty("title", finalTitle)
            addProperty("message", cleanMessage)
            addProperty("is_active", true)
        }
        postRow(CloudSyncConfig.TABLE_APP_ANNOUNCEMENTS, payload)
    }

    suspend fun deleteAnnouncement(announcementId: String): MessagingOpResult = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext MessagingOpResult.Error("Yönetici doğrulaması gerekli")
        }
        if (announcementId.isBlank()) {
            return@withContext MessagingOpResult.Error("Duyuru kimliği bulunamadı")
        }
        deleteRows(
            "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_APP_ANNOUNCEMENTS}" +
                "?id=eq.${encodeQueryValue(announcementId)}"
        )
    }

    suspend fun deleteAppMessage(messageId: String): MessagingOpResult = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext MessagingOpResult.Error("Yönetici doğrulaması gerekli")
        }
        if (messageId.isBlank()) {
            return@withContext MessagingOpResult.Error("Mesaj kimliği bulunamadı")
        }
        deleteRows(
            "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_APP_MESSAGES}" +
                "?id=eq.${encodeQueryValue(messageId)}"
        )
    }

    suspend fun deleteRenewalRequest(requestId: String): MessagingOpResult = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext MessagingOpResult.Error("Yönetici doğrulaması gerekli")
        }
        if (requestId.isBlank()) {
            return@withContext MessagingOpResult.Error("Talep kimliği bulunamadı")
        }
        deleteRows(
            "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_RENEWAL_REQUESTS}" +
                "?id=eq.${encodeQueryValue(requestId)}"
        )
    }

    private val SUPABASE_UUID_REGEX = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    )

    internal fun isValidSupabaseUuid(id: String?): Boolean =
        !id.isNullOrBlank() && SUPABASE_UUID_REGEX.matches(id.trim())

    suspend fun recordPublicServerUsage(
        serverId: String,
        serverName: String? = null,
        userEmail: String? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanServerId = serverId.trim()
        val cleanEmail = AdminPrivacy.normalizeEmail(userEmail ?: MmkvManager.getSignedInEmail())
        if (!isValidSupabaseUuid(cleanServerId) || cleanEmail.isEmpty() || !CloudSyncConfig.isConfigured()) {
            return@withContext false
        }
        runCatching {
            ensureValidSession()
            val url = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_RECORD_PUBLIC_SERVER_USAGE}"
            val payload = JsonObject().apply {
                addProperty("p_server_id", cleanServerId)
                serverName?.trim()?.takeIf { it.isNotEmpty() }?.let { addProperty("p_server_name", it) }
                addProperty("p_user_email", cleanEmail)
            }
            val err = postRpcScalarOrError(url, payload)
            if (err != null) {
                LogUtil.w(AppConfig.TAG, "recordPublicServerUsage failed for $cleanServerId: $err")
                false
            } else {
                true
            }
        }.getOrElse { err ->
            LogUtil.w(AppConfig.TAG, "recordPublicServerUsage exception for $cleanServerId", err)
            false
        }
    }

    suspend fun fetchPublicServerUsers(
        serverId: String,
    ): Pair<List<PublicServerUsageUser>, String?> = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext emptyList<PublicServerUsageUser>() to "Yönetici doğrulaması gerekli"
        }
        val cleanServerId = serverId.trim()
        if (cleanServerId.isEmpty()) {
            return@withContext emptyList<PublicServerUsageUser>() to "Sunucu kimliği bulunamadı"
        }
        if (!CloudSyncConfig.isConfigured()) {
            return@withContext emptyList<PublicServerUsageUser>() to "Supabase yapılandırılmadı"
        }
        ensureValidSession()
        val adminEmail = AdminPrivacy.normalizeEmail(MmkvManager.getSignedInEmail())
        val rpcUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_ADMIN_GET_PUBLIC_SERVER_USERS}"
        val payload = JsonObject().apply {
            if (adminEmail.isNotEmpty()) {
                addProperty("p_admin_email", adminEmail)
            }
            addProperty("p_server_id", cleanServerId)
        }
        val rpcRes = postRpcJsonArrayDetailed(rpcUrl, payload)
        if (rpcRes.array != null) {
            return@withContext parsePublicServerUsers(rpcRes.array) to null
        }
        val err = rpcRes.errorMessage.orEmpty()
        val friendly = if (err.contains("HTTP 404", ignoreCase = true) || err.contains("PGRST202", ignoreCase = true)) {
            "Kullananlar RPC bulunamadı. supabase_v247_update.sql dosyasını Supabase SQL Editor'de çalıştırın."
        } else {
            err.ifBlank { "Kullanan listesi alınamadı." }
        }
        emptyList<PublicServerUsageUser>() to friendly
    }

    suspend fun resendManagedServer(server: ManagedServerItem): MessagingOpResult = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext MessagingOpResult.Error("Yönetici doğrulaması gerekli")
        }
        if (server.id.isBlank()) {
            return@withContext MessagingOpResult.Error("Sunucu kimliği bulunamadı")
        }
        if (!CloudSyncConfig.isConfigured()) {
            return@withContext MessagingOpResult.Error("Supabase yapılandırılmadı")
        }
        ensureValidSession()
        val nowIso = MessagingFormatter.toIsoUtcString(System.currentTimeMillis())
        val isPublicSrv = server.isPublic || server.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
        val patchBody = JsonObject().apply {
            addProperty("updated_at", nowIso)
            addProperty("is_updated_badge", !isPublicSrv)
        }
        val patchUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}" +
            "?id=eq.${encodeQueryValue(server.id)}"
        val patchRes = patchRows(patchUrl, patchBody)
        if (patchRes is MessagingOpResult.Error) {
            return@withContext patchRes
        }
        if (!isPublicSrv) {
            val targetEmail = AdminPrivacy.normalizeEmail(server.targetEmail)
            if (targetEmail.isNotEmpty()) {
                val safeName = AdminPrivacy.maskSensitiveText(server.serverName).ifBlank { "Sunucu" }
                val notifyPayload = JsonObject().apply {
                    addProperty("user_email", targetEmail)
                    addProperty("user_name", "")
                    addProperty("sender_role", "admin")
                    addProperty("category", "server_update")
                    addProperty("title", "Sunucu Yeniden Gönderildi")
                    addProperty("body", "'$safeName' sunucunuz yönetici tarafından yeniden gönderildi ve güncellendi.")
                    addProperty("is_read", false)
                }
                val notifyRes = postRow(CloudSyncConfig.TABLE_APP_MESSAGES, notifyPayload)
                if (notifyRes is MessagingOpResult.Error) {
                    LogUtil.w(AppConfig.TAG, "Resend notification failed for ${server.id}: ${notifyRes.message}")
                }
            }
        }
        MessagingOpResult.Success
    }

    private fun parsePublicServerUsers(array: JsonArray): List<PublicServerUsageUser> =
        array.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val o = el.asJsonObject
            val email = AdminPrivacy.normalizeEmail(o.str("user_email"))
            if (email.isEmpty()) return@mapNotNull null
            val lastAt = o.str("last_connected_at")
            PublicServerUsageUser(
                userEmail = email,
                connectCount = o.longVal("connect_count", 1L).toInt().coerceAtLeast(1),
                lastConnectedAt = lastAt,
                lastConnectedAtMillis = MessagingFormatter.parseTimestampMillis(lastAt),
            )
        }

    private fun requireVerifiedAdmin(): Boolean {
        val email = MmkvManager.getSignedInEmail()
        return AdminPrivacy.isVerifiedAdmin(email, MmkvManager.isAdminVerifiedForEmail(email))
    }

    suspend fun incrementServerTraffic(
        serverId: String,
        downloadBytes: Long,
        uploadBytes: Long,
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanServerId = serverId.trim()
        val dl = downloadBytes.coerceAtLeast(0L)
        val ul = uploadBytes.coerceAtLeast(0L)
        if (cleanServerId.isEmpty() || (dl + ul) <= 0L || !CloudSyncConfig.isConfigured()) {
            return@withContext false
        }
        val cleanEmail = AdminPrivacy.normalizeEmail(MmkvManager.getSignedInEmail())
        if (cleanEmail.isEmpty()) return@withContext false
        ensureValidSession()
        val url = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_INCREMENT_SERVER_TRAFFIC}"
        val payload = JsonObject().apply {
            addProperty("p_server_id", cleanServerId)
            addProperty("p_download_bytes", dl)
            addProperty("p_upload_bytes", ul)
            addProperty("p_email", cleanEmail)
        }
        try {
            executeWithAuthRetry { bearer ->
                Request.Builder()
                    .url(url)
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .addSupabaseHeaders(bearer = bearer)
                    .addHeader("Content-Type", "application/json")
                    .build()
            }.use { response ->
                if (response.isSuccessful) {
                    true
                } else {
                    val respBody = response.body?.string().orEmpty()
                    LogUtil.w(
                        AppConfig.TAG,
                        "increment_server_traffic RPC HTTP ${response.code}: ${parseSupabaseError(respBody, response.code)}"
                    )
                    false
                }
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "increment_server_traffic RPC failed", e)
            false
        }
    }

    suspend fun adminSetServerQuota(
        serverId: String,
        quotaGb: Double?,
        quotaLabel: String? = null,
    ): MessagingOpResult = withContext(Dispatchers.IO) {
        if (!requireVerifiedAdmin()) {
            return@withContext MessagingOpResult.Error("Yönetici doğrulaması gerekli")
        }
        if (!CloudSyncConfig.isConfigured()) {
            return@withContext MessagingOpResult.Error("Supabase yapılandırılmadı")
        }
        val cleanId = serverId.trim()
        if (cleanId.isEmpty()) {
            return@withContext MessagingOpResult.Error("Geçersiz sunucu kimliği")
        }
        val isRemove = quotaGb == null || quotaGb == 0.0
        val isUnlimited = quotaGb == -1.0
        if (quotaGb != null && (quotaGb.isNaN() || quotaGb.isInfinite() || (quotaGb < 0.0 && !isUnlimited) || quotaGb > 1_000_000.0)) {
            return@withContext MessagingOpResult.Error("Geçerli bir kota değeri girin")
        }
        val cleanLabel = quotaLabel?.trim()?.takeIf { it.isNotEmpty() }

        ensureValidSession()
        val adminEmail = AdminPrivacy.normalizeEmail(MmkvManager.getSignedInEmail())
        val rpcUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_ADMIN_SET_SERVER_QUOTA}"
        val rpcPayload = JsonObject().apply {
            addProperty("p_server_id", cleanId)
            when {
                isRemove -> add("p_quota_gb", JsonNull.INSTANCE)
                isUnlimited -> addProperty("p_quota_gb", -1)
                else -> addProperty("p_quota_gb", quotaGb)
            }
            if (isRemove || cleanLabel == null) {
                add("p_quota_label", JsonNull.INSTANCE)
            } else {
                addProperty("p_quota_label", cleanLabel)
            }
            addProperty("p_admin_email", adminEmail)
        }
        val rpcErr = postRpcScalarOrError(rpcUrl, rpcPayload)
        if (rpcErr == null) {
            // Update local stored profile immediately if present
            val computedBytes = QuotaHelper.quotaGbToBytes(quotaGb)
            MmkvManager.decodeAllServerList().forEach { guid ->
                val profile = MmkvManager.decodeServerConfig(guid) ?: return@forEach
                if (profile.managedServerId == cleanId) {
                    MmkvManager.updateServerProfileInPlace(
                        guid,
                        profile.copy(
                            quotaBytes = computedBytes,
                            quotaLabel = if (isRemove) null else cleanLabel,
                        ),
                        triggerBackup = false,
                    )
                }
            }
            return@withContext MessagingOpResult.Success
        }
        val formatted = formatSchemaErrorIfApplicable(rpcErr)
        MessagingOpResult.Error(formatted)
    }

    // ---------- REST Helpers & JSON Parsers ----------

    internal const val COUNTRY_CODE_SCHEMA_ERROR_TR =
        "Veritabanında country_code sütunu eksik. GitHub'daki supabase_v250_update.sql dosyasını Supabase SQL Editor'de çalıştırın."

    internal const val V252_QUOTA_SCHEMA_ERROR_TR =
        "supabase_v252_update.sql dosyasını Supabase SQL Editor'de çalıştırın."

    internal fun formatSchemaErrorIfApplicable(rawMessage: String): String {
        val lower = rawMessage.lowercase(java.util.Locale.ROOT)
        val isSchemaHint = lower.contains("pgrst202") ||
            lower.contains("pgrst204") ||
            lower.contains("42703") ||
            lower.contains("schema cache") ||
            lower.contains("could not find") ||
            lower.contains("does not exist") ||
            lower.contains("column") ||
            lower.contains("function")
        val isV252QuotaMissing = isSchemaHint && (
            lower.contains("admin_set_server_quota") ||
                lower.contains("quota_label") ||
                lower.contains("quota_bytes") ||
                lower.contains("updated_badge_at") ||
                lower.contains("server_user_usage") ||
                lower.contains("increment_server_traffic")
            )
        if (isV252QuotaMissing) return V252_QUOTA_SCHEMA_ERROR_TR
        val isCountryCodeMissing = lower.contains("country_code") && isSchemaHint
        return if (isCountryCodeMissing) COUNTRY_CODE_SCHEMA_ERROR_TR else rawMessage
    }

    private fun parseSupabaseError(respBody: String, code: Int): String {
        val trimmed = respBody.trim()
        if (trimmed.isNotEmpty()) {
            val parsedMsg = runCatching {
                val element = JsonParser.parseString(trimmed)
                if (element.isJsonObject) {
                    val obj = element.asJsonObject
                    listOf("message", "details", "hint", "error", "error_description")
                        .mapNotNull { obj.strOrNull(it) }
                        .firstOrNull()
                } else null
            }.getOrNull()
            if (!parsedMsg.isNullOrBlank()) return formatSchemaErrorIfApplicable(parsedMsg)
            return formatSchemaErrorIfApplicable(trimmed)
        }
        return "HTTP $code"
    }

    private fun fetchAnnouncementsForUser(userEmail: String): List<AppAnnouncementItem>? {
        val url = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_APP_ANNOUNCEMENTS}" +
            "?is_active=eq.true&select=id,created_at,target_email,title,message,is_active&order=created_at.desc"
        val array = getJsonArray(url) ?: return null
        return parseAnnouncements(array).filter { ann ->
            ann.targetEmail.isNullOrBlank() || AdminPrivacy.normalizeEmail(ann.targetEmail) == userEmail
        }
    }

    private fun fetchMessagesForUser(userEmail: String): List<AppMessageItem>? {
        val encoded = encodeQueryValue(AdminPrivacy.normalizeEmail(userEmail))
        val url = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_APP_MESSAGES}" +
            "?user_email=ilike.$encoded&select=id,created_at,user_email,user_name,sender_role,title,body,category,is_read&order=created_at.desc"
        val array = getJsonArray(url) ?: return null
        return parseMessages(array)
    }

    private data class CombinedServersFetch(
        val personalServers: List<ManagedServerItem>? = null,
        val publicServers: List<ManagedServerItem>? = null,
        val errorMessage: String? = null,
    )

    private fun fetchAdminManagedServers(): List<ManagedServerItem> {
        val base = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}"
        val primary = getJsonArrayDetailed(
            "$base?select=id,updated_at,target_email,server_name,vless_uri,raw_uri,expires_at,is_updated_badge,updated_badge_at,expiry_notified,is_public,sort_order,country_code,quota_bytes,quota_label&order=updated_at.desc"
        )
        val array = primary.array ?: getJsonArray(
            "$base?select=id,updated_at,target_email,server_name,vless_uri,raw_uri,expires_at,is_updated_badge,expiry_notified,is_public,sort_order,country_code&order=updated_at.desc"
        ) ?: getJsonArray(
            "$base?select=id,updated_at,target_email,server_name,vless_uri,raw_uri,expires_at,is_updated_badge,expiry_notified,is_public,sort_order&order=updated_at.desc"
        ) ?: getJsonArray(
            "$base?select=id,updated_at,target_email,server_name,vless_uri,expires_at,is_updated_badge,expiry_notified&order=updated_at.desc"
        ) ?: return emptyList()
        return deduplicateManagedServers(parseManagedServers(array))
    }

    private fun fetchUserAndPublicServersWithErrors(userEmail: String?): CombinedServersFetch {
        val cleanEmail = AdminPrivacy.normalizeEmail(userEmail)
        val rpcUrl = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/${CloudSyncConfig.RPC_GET_USER_MANAGED_SERVERS}"
        val rpcPayload = JsonObject().apply {
            if (cleanEmail.isNotEmpty()) {
                addProperty("p_email", cleanEmail)
            }
        }
        val rpcResult = postRpcJsonArrayDetailed(rpcUrl, rpcPayload)
        if (rpcResult.array != null) {
            val all = deduplicateManagedServers(parseManagedServers(rpcResult.array))
            val publicList = all.filter {
                it.isPublic || it.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
            }.map { it.copy(isPublic = true) }
            val personalList = if (cleanEmail.isEmpty()) {
                null
            } else {
                all.filter {
                    !it.isPublic &&
                        !it.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true) &&
                        AdminPrivacy.normalizeEmail(it.targetEmail) == cleanEmail
                }
            }
            return CombinedServersFetch(
                personalServers = personalList,
                publicServers = publicList,
                errorMessage = null,
            )
        }

        val err = rpcResult.errorMessage.orEmpty()
        val isMissingRpc = err.contains("404") ||
            err.contains("PGRST202", ignoreCase = true) ||
            err.contains("Could not find the function", ignoreCase = true)
        if (!isMissingRpc && err.isNotBlank()) {
            // Try direct REST anyway in case RPC was temporarily blocked, but retain error if REST also fails
            val (pubList, pubErr) = fetchPublicServersRestDetailed()
            val (persList, persErr) = if (cleanEmail.isNotEmpty()) {
                fetchManagedServersForUserRestDetailed(cleanEmail)
            } else {
                null to null
            }
            val finalErr = if (pubList == null || (cleanEmail.isNotEmpty() && persList == null)) {
                listOfNotNull(pubErr, persErr, err).firstOrNull()
            } else null
            return CombinedServersFetch(
                personalServers = persList,
                publicServers = pubList,
                errorMessage = finalErr,
            )
        }

        val (pubList, pubErr) = fetchPublicServersRestDetailed()
        val (persList, persErr) = if (cleanEmail.isNotEmpty()) {
            fetchManagedServersForUserRestDetailed(cleanEmail)
        } else {
            null to null
        }
        return CombinedServersFetch(
            personalServers = persList,
            publicServers = pubList,
            errorMessage = persErr ?: pubErr,
        )
    }

    private fun fetchPublicServersRestDetailed(): Pair<List<ManagedServerItem>?, String?> {
        val base = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}"
        val encodedPublic = encodeQueryValue(AppConfig.PUBLIC_SERVER_TARGET_EMAIL)
        val primary = getJsonArrayDetailed(
            "$base?or=(is_public.eq.true,target_email.ilike.$encodedPublic)" +
                "&select=id,updated_at,target_email,server_name,vless_uri,raw_uri,expires_at,is_updated_badge,updated_badge_at,expiry_notified,is_public,sort_order,country_code,quota_bytes,quota_label" +
                "&order=sort_order.asc,updated_at.desc"
        )
        if (primary.array != null) {
            return deduplicateManagedServers(parseManagedServers(primary.array)).map { it.copy(isPublic = true) } to null
        }
        val v251Fallback = getJsonArrayDetailed(
            "$base?or=(is_public.eq.true,target_email.ilike.$encodedPublic)" +
                "&select=id,updated_at,target_email,server_name,vless_uri,raw_uri,expires_at,is_updated_badge,expiry_notified,is_public,sort_order,country_code" +
                "&order=sort_order.asc,updated_at.desc"
        )
        if (v251Fallback.array != null) {
            return deduplicateManagedServers(parseManagedServers(v251Fallback.array)).map { it.copy(isPublic = true) } to null
        }
        val midFallback = getJsonArrayDetailed(
            "$base?or=(is_public.eq.true,target_email.ilike.$encodedPublic)" +
                "&select=id,updated_at,target_email,server_name,vless_uri,raw_uri,expires_at,is_updated_badge,expiry_notified,is_public,sort_order" +
                "&order=sort_order.asc,updated_at.desc"
        )
        if (midFallback.array != null) {
            return deduplicateManagedServers(parseManagedServers(midFallback.array)).map { it.copy(isPublic = true) } to null
        }
        val fallback = getJsonArrayDetailed(
            "$base?target_email=ilike.$encodedPublic" +
                "&select=id,updated_at,target_email,server_name,vless_uri,expires_at,is_updated_badge,expiry_notified" +
                "&order=updated_at.desc"
        )
        if (fallback.array != null) {
            return deduplicateManagedServers(parseManagedServers(fallback.array)).map { it.copy(isPublic = true) } to null
        }
        return null to (fallback.errorMessage ?: primary.errorMessage)
    }

    private fun fetchManagedServersForUserRestDetailed(userEmail: String): Pair<List<ManagedServerItem>?, String?> {
        val encoded = encodeQueryValue(AdminPrivacy.normalizeEmail(userEmail))
        val base = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_MANAGED_SERVERS}"
        val primary = getJsonArrayDetailed(
            "$base?target_email=ilike.$encoded" +
                "&select=id,updated_at,target_email,server_name,vless_uri,raw_uri,expires_at,is_updated_badge,updated_badge_at,expiry_notified,is_public,sort_order,country_code,quota_bytes,quota_label" +
                "&order=updated_at.desc"
        )
        if (primary.array != null) {
            val items = deduplicateManagedServers(parseManagedServers(primary.array)).filter {
                !it.isPublic && !it.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
            }
            return items to null
        }
        val v251Fallback = getJsonArrayDetailed(
            "$base?target_email=ilike.$encoded" +
                "&select=id,updated_at,target_email,server_name,vless_uri,raw_uri,expires_at,is_updated_badge,expiry_notified,is_public,sort_order,country_code" +
                "&order=updated_at.desc"
        )
        if (v251Fallback.array != null) {
            val items = deduplicateManagedServers(parseManagedServers(v251Fallback.array)).filter {
                !it.isPublic && !it.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
            }
            return items to null
        }
        val midFallback = getJsonArrayDetailed(
            "$base?target_email=ilike.$encoded" +
                "&select=id,updated_at,target_email,server_name,vless_uri,raw_uri,expires_at,is_updated_badge,expiry_notified,is_public,sort_order" +
                "&order=updated_at.desc"
        )
        if (midFallback.array != null) {
            val items = deduplicateManagedServers(parseManagedServers(midFallback.array)).filter {
                !it.isPublic && !it.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
            }
            return items to null
        }
        val fallback = getJsonArrayDetailed(
            "$base?target_email=ilike.$encoded" +
                "&select=id,updated_at,target_email,server_name,vless_uri,expires_at,is_updated_badge,expiry_notified" +
                "&order=updated_at.desc"
        )
        if (fallback.array != null) {
            val items = deduplicateManagedServers(parseManagedServers(fallback.array)).filter {
                !it.isPublic && !it.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
            }
            return items to null
        }
        return null to (fallback.errorMessage ?: primary.errorMessage)
    }

    private fun fetchAllUsers(): List<AppUserItem>? =
        fetchAllUsersDetailed().array?.let(::parseUsers)

    private fun fetchAllUsersDetailed(): JsonArrayFetchResult {
        val base = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/${CloudSyncConfig.TABLE_APP_USERS}"
        val primary = getJsonArrayDetailed(
            "$base?select=email,user_id,display_name,used_bytes,total_bytes_used,bytes_downloaded,bytes_uploaded,quota_bytes,active_server_name,last_seen_at,created_at&order=last_seen_at.desc"
        )
        if (primary.array != null) return primary
        val withoutQuota = getJsonArrayDetailed(
            "$base?select=email,user_id,display_name,used_bytes,total_bytes_used,bytes_downloaded,bytes_uploaded,active_server_name,last_seen_at,created_at&order=last_seen_at.desc"
        )
        if (withoutQuota.array != null) return withoutQuota
        return getJsonArrayDetailed(
            "$base?select=email,display_name,used_bytes,active_server_name,last_seen_at&order=last_seen_at.desc"
        )
    }

    private fun getJsonArray(url: String): JsonArray? = getJsonArrayDetailed(url).array

    private fun getJsonArrayDetailed(url: String): JsonArrayFetchResult {
        return try {
            executeWithAuthRetry { bearer ->
                Request.Builder()
                    .url(url)
                    .get()
                    .addSupabaseHeaders(bearer = bearer)
                    .build()
            }.use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val err = parseSupabaseError(body, response.code)
                    LogUtil.w(AppConfig.TAG, "Supabase GET HTTP ${response.code} for $url: $body")
                    return JsonArrayFetchResult(errorMessage = "HTTP ${response.code}: $err")
                }
                val parsed = JsonParser.parseString(body)
                if (parsed.isJsonArray) {
                    JsonArrayFetchResult(array = parsed.asJsonArray)
                } else {
                    JsonArrayFetchResult(errorMessage = "Beklenmeyen JSON yanıtı")
                }
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "Supabase GET failed for $url", e)
            JsonArrayFetchResult(errorMessage = NetworkClientProvider.formatNetworkErrorTr(e))
        }
    }

    private fun postRpcJsonArrayDetailed(url: String, payload: JsonObject): JsonArrayFetchResult {
        return try {
            executeWithAuthRetry { bearer ->
                Request.Builder()
                    .url(url)
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .addSupabaseHeaders(bearer = bearer)
                    .addHeader("Content-Type", "application/json")
                    .build()
            }.use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val err = parseSupabaseError(body, response.code)
                    LogUtil.w(AppConfig.TAG, "Supabase RPC HTTP ${response.code} for $url: $body")
                    return JsonArrayFetchResult(errorMessage = "HTTP ${response.code}: $err")
                }
                val parsed = JsonParser.parseString(body)
                if (parsed.isJsonArray) {
                    JsonArrayFetchResult(array = parsed.asJsonArray)
                } else {
                    JsonArrayFetchResult(errorMessage = "Beklenmeyen RPC yanıtı")
                }
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "Supabase RPC failed for $url", e)
            JsonArrayFetchResult(errorMessage = NetworkClientProvider.formatNetworkErrorTr(e))
        }
    }

    private fun postRpcScalarOrError(url: String, payload: JsonObject): String? {
        return try {
            executeWithAuthRetry { bearer ->
                Request.Builder()
                    .url(url)
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .addSupabaseHeaders(bearer = bearer)
                    .addHeader("Content-Type", "application/json")
                    .build()
            }.use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val err = parseSupabaseError(body, response.code)
                    LogUtil.w(AppConfig.TAG, "Supabase RPC scalar HTTP ${response.code} for $url: $body")
                    return "HTTP ${response.code}: $err"
                }
                null
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "Supabase RPC scalar failed for $url", e)
            NetworkClientProvider.formatNetworkErrorTr(e)
        }
    }

    private fun postRow(table: String, body: JsonObject): MessagingOpResult {
        val url = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/$table"
        return try {
            executeWithAuthRetry { bearer ->
                Request.Builder()
                    .url(url)
                    .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .addSupabaseHeaders(prefer = "return=representation", bearer = bearer)
                    .addHeader("Content-Type", "application/json")
                    .build()
            }.use { response ->
                val respBody = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    MessagingOpResult.Success
                } else {
                    val errorDesc = parseSupabaseError(respBody, response.code)
                    LogUtil.e(AppConfig.TAG, "Supabase POST $table HTTP ${response.code}: $respBody")
                    MessagingOpResult.Error(errorDesc)
                }
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Supabase POST $table failed", e)
            MessagingOpResult.Error(NetworkClientProvider.formatNetworkErrorTr(e))
        }
    }

    private fun patchRows(url: String, body: JsonObject): MessagingOpResult {
        return try {
            executeWithAuthRetry { bearer ->
                Request.Builder()
                    .url(url)
                    .patch(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .addSupabaseHeaders(prefer = "return=representation", bearer = bearer)
                    .addHeader("Content-Type", "application/json")
                    .build()
            }.use { response ->
                val respBody = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    MessagingOpResult.Success
                } else {
                    val errorDesc = parseSupabaseError(respBody, response.code)
                    LogUtil.e(AppConfig.TAG, "Supabase PATCH HTTP ${response.code}: $respBody")
                    MessagingOpResult.Error(errorDesc)
                }
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Supabase PATCH failed", e)
            MessagingOpResult.Error(NetworkClientProvider.formatNetworkErrorTr(e))
        }
    }

    private fun patchRowsReturningArray(url: String, body: JsonObject): JsonArray? {
        return try {
            executeWithAuthRetry { bearer ->
                Request.Builder()
                    .url(url)
                    .patch(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .addSupabaseHeaders(prefer = "return=representation", bearer = bearer)
                    .addHeader("Content-Type", "application/json")
                    .build()
            }.use { response ->
                val respBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    LogUtil.w(AppConfig.TAG, "Supabase PATCH claim HTTP ${response.code}: $respBody")
                    return null
                }
                val parsed = JsonParser.parseString(respBody)
                if (parsed.isJsonArray) parsed.asJsonArray else null
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "Supabase PATCH claim failed", e)
            null
        }
    }

    private fun deleteRows(url: String): MessagingOpResult {
        return try {
            executeWithAuthRetry { bearer ->
                Request.Builder()
                    .url(url)
                    .delete()
                    .addSupabaseHeaders(bearer = bearer)
                    .build()
            }.use { response ->
                val respBody = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    MessagingOpResult.Success
                } else {
                    val errorDesc = parseSupabaseError(respBody, response.code)
                    LogUtil.e(AppConfig.TAG, "Supabase DELETE HTTP ${response.code}: $respBody")
                    MessagingOpResult.Error(errorDesc)
                }
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Supabase DELETE failed", e)
            MessagingOpResult.Error(NetworkClientProvider.formatNetworkErrorTr(e))
        }
    }

    private fun parseAnnouncements(array: JsonArray): List<AppAnnouncementItem> =
        array.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val o = el.asJsonObject
            val createdAt = o.str("created_at")
            AppAnnouncementItem(
                id = o.str("id"),
                createdAt = createdAt,
                createdAtMillis = MessagingFormatter.parseTimestampMillis(createdAt),
                targetEmail = o.strOrNull("target_email"),
                title = o.str("title"),
                message = o.str("message"),
                isActive = o.bool("is_active", true),
            )
        }

    private fun parseMessages(array: JsonArray): List<AppMessageItem> =
        array.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val o = el.asJsonObject
            val createdAt = o.str("created_at")
            AppMessageItem(
                id = o.str("id"),
                createdAt = createdAt,
                createdAtMillis = MessagingFormatter.parseTimestampMillis(createdAt),
                userEmail = o.str("user_email"),
                userName = o.str("user_name"),
                senderRole = o.str("sender_role"),
                title = o.str("title"),
                body = o.str("body"),
                category = o.str("category"),
                isRead = o.bool("is_read", false),
            )
        }

    private fun parseManagedServers(array: JsonArray): List<ManagedServerItem> =
        array.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val o = el.asJsonObject
            val updatedAt = o.str("updated_at")
            val expiresAt = o.str("expires_at")
            val targetEmail = AdminPrivacy.normalizeEmail(o.str("target_email"))
            val isPublic = o.bool("is_public", false) ||
                targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
            val resolvedUri = o.str("raw_uri").ifBlank { o.str("vless_uri") }.trim()
            ManagedServerItem(
                id = o.str("id"),
                updatedAt = updatedAt,
                updatedAtMillis = MessagingFormatter.parseTimestampMillis(updatedAt),
                targetEmail = if (isPublic) AppConfig.PUBLIC_SERVER_TARGET_EMAIL else targetEmail,
                serverName = o.str("server_name"),
                vlessUri = resolvedUri,
                expiresAt = expiresAt,
                expiresAtMillis = MessagingFormatter.parseTimestampMillis(expiresAt),
                isPublic = isPublic,
                sortOrder = o.longVal("sort_order", 0L).toInt(),
                isUpdatedBadge = o.bool("is_updated_badge", false),
                expiryNotified = o.bool("expiry_notified", false),
                countryCode = CountryCatalog.normalizeCode(o.strOrNull("country_code")),
                quotaBytes = o.nullableQuotaBytes("quota_bytes"),
                quotaLabel = o.strOrNull("quota_label"),
                updatedBadgeAt = o.str("updated_badge_at"),
                updatedBadgeAtMillis = MessagingFormatter.parseTimestampMillis(o.str("updated_badge_at")),
                serverUsedBytes = o.longVal("server_used_bytes", 0L).coerceAtLeast(0L),
            )
        }

    private fun parseRenewalRequests(array: JsonArray): List<RenewalRequestItem> =
        array.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val o = el.asJsonObject
            val createdAt = o.str("created_at")
            RenewalRequestItem(
                id = o.str("id"),
                createdAt = createdAt,
                createdAtMillis = MessagingFormatter.parseTimestampMillis(createdAt),
                userEmail = o.str("user_email"),
                userName = o.str("user_name"),
                status = o.str("status").ifBlank { "pending" },
                serverName = o.str("server_name"),
            )
        }

    private fun parseUsers(array: JsonArray): List<AppUserItem> =
        array.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val o = el.asJsonObject
            val email = AdminPrivacy.normalizeEmail(o.str("email"))
            if (email.isEmpty()) return@mapNotNull null
            val lastSeenAt = o.str("last_seen_at")
            val dl = o.longVal("bytes_downloaded", 0L).coerceAtLeast(0L)
            val ul = o.longVal("bytes_uploaded", 0L).coerceAtLeast(0L)
            val totalUsed = maxOf(
                o.longVal("total_bytes_used", 0L),
                o.longVal("used_bytes", 0L),
                dl + ul,
                0L,
            )
            AppUserItem(
                id = o.str("user_id").ifBlank { email },
                email = email,
                displayName = o.str("display_name"),
                usedBytes = totalUsed,
                bytesDownloaded = dl,
                bytesUploaded = ul,
                quotaBytes = o.nullableQuotaBytes("quota_bytes"),
                activeServerName = o.str("active_server_name"),
                lastSeenAt = lastSeenAt,
                lastSeenAtMillis = MessagingFormatter.parseTimestampMillis(lastSeenAt),
                createdAt = o.str("created_at"),
            )
        }

    internal fun parseUserQuotaStatus(o: JsonObject, fallbackEmail: String = ""): UserQuotaStatus {
        val email = AdminPrivacy.normalizeEmail(o.str("email")).ifBlank { fallbackEmail }
        val dl = o.longVal("bytes_downloaded", 0L).coerceAtLeast(0L)
        val ul = o.longVal("bytes_uploaded", 0L).coerceAtLeast(0L)
        val totalUsed = maxOf(
            o.longVal("total_bytes_used", 0L),
            o.longVal("total_used_bytes", 0L),
            o.longVal("used_bytes", 0L),
            dl + ul,
            0L,
        )
        return UserQuotaStatus(
            email = email,
            quotaBytes = o.nullableQuotaBytes("quota_bytes"),
            totalUsedBytes = totalUsed,
            bytesDownloaded = dl,
            bytesUploaded = ul,
        )
    }

    private fun loadCachedMessages(): List<AppMessageItem> {
        val json = MmkvManager.getCachedMessagesJson() ?: return emptyList()
        return JsonUtil.fromJsonSafe(json, Array<AppMessageItem>::class.java)?.toList() ?: emptyList()
    }

    private fun loadCachedAnnouncements(): List<AppAnnouncementItem> {
        val json = MmkvManager.getCachedAnnouncementsJson() ?: return emptyList()
        return JsonUtil.fromJsonSafe(json, Array<AppAnnouncementItem>::class.java)?.toList() ?: emptyList()
    }

    private fun JsonObject.str(key: String): String =
        get(key)?.takeIf { !it.isJsonNull }?.asString.orEmpty()

    private fun JsonObject.strOrNull(key: String): String? =
        get(key)?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }

    private fun JsonObject.bool(key: String, default: Boolean): Boolean =
        get(key)?.takeIf { !it.isJsonNull }?.asBoolean ?: default

    private fun JsonObject.longVal(key: String, default: Long): Long =
        get(key)?.takeIf { !it.isJsonNull }?.runCatching { asLong }?.getOrNull() ?: default

    /**
     * Strictly separates NULL/0/missing -> null (default view),
     * -1 -> -1L (explicitly unlimited), and >0 -> byte quota.
     */
    private fun JsonObject.nullableQuotaBytes(key: String): Long? {
        if (!has(key)) return null
        val elem = get(key) ?: return null
        if (elem.isJsonNull) return null
        val parsed = elem.runCatching { asLong }.getOrNull() ?: return null
        return when {
            parsed == MmkvManager.QUOTA_UNLIMITED_VALUE -> MmkvManager.QUOTA_UNLIMITED_VALUE
            parsed > 0L -> parsed
            else -> null
        }
    }
}
