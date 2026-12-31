package com.myintplus.update

import com.myintplus.AppConfig
import com.myintplus.handler.AdminPrivacy
import com.myintplus.handler.CloudSyncConfig
import com.myintplus.handler.MmkvManager
import com.myintplus.util.LogUtil
import com.myintplus.util.NetworkClientProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

sealed interface ForcedUpdateRpcResult<out T> {
    data class Success<T>(val data: T) : ForcedUpdateRpcResult<T>
    data class MissingSchema(val message: String) : ForcedUpdateRpcResult<Nothing>
    data class Error(val message: String) : ForcedUpdateRpcResult<Nothing>
}

object SupabaseForcedUpdateApi {

    const val V253_SCHEMA_ERROR_TR =
        "supabase_v253_update.sql dosyasını Supabase SQL Editor'de çalıştırın."

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private fun buildRequest(rpcName: String, body: JSONObject): Request {
        val anonKey = CloudSyncConfig.SUPABASE_ANON_KEY
        val url = "${CloudSyncConfig.SUPABASE_URL}/rest/v1/rpc/$rpcName"
        return Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .addHeader("apikey", anonKey)
            .addHeader("Authorization", "Bearer $anonKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .build()
    }

    private fun isMissingRpcError(code: Int, rawBody: String): Boolean {
        return code == 404 ||
            rawBody.contains("PGRST202", ignoreCase = true) ||
            rawBody.contains("PGRST204", ignoreCase = true) ||
            rawBody.contains("PGRST205", ignoreCase = true) ||
            rawBody.contains("42703", ignoreCase = true) ||
            rawBody.contains("Could not find the function", ignoreCase = true) ||
            rawBody.contains("does not exist", ignoreCase = true)
    }

    private fun isAdminMessageSchemaMissing(code: Int, rawBody: String): Boolean {
        return code == 404 ||
            rawBody.contains("PGRST202", ignoreCase = true) ||
            rawBody.contains("PGRST204", ignoreCase = true) ||
            rawBody.contains("42703", ignoreCase = true) ||
            rawBody.contains("admin_message", ignoreCase = true) ||
            rawBody.contains("p_admin_message", ignoreCase = true)
    }

    private fun parseFriendlyError(code: Int, rawBody: String): String {
        val msg = runCatching {
            val obj = JSONObject(rawBody)
            obj.optString("message").ifBlank { obj.optString("hint") }
        }.getOrNull().orEmpty()
        return msg.ifBlank { "HTTP $code hatası" }
    }

    suspend fun getPendingForcedUpdate(userEmail: String?): ForcedUpdateRpcResult<ForcedUpdateRule?> =
        withContext(Dispatchers.IO) {
            if (!CloudSyncConfig.isConfigured()) {
                return@withContext ForcedUpdateRpcResult.Error("Supabase yapılandırılmadı")
            }
            val cleanEmail = AppUpdateUtils.normalizeEmail(userEmail)
            if (cleanEmail.isEmpty()) {
                return@withContext ForcedUpdateRpcResult.Success(null)
            }
            val payload = JSONObject().apply {
                put("p_user_email", cleanEmail)
            }
            try {
                NetworkClientProvider.executeSupabaseResilient(
                    buildRequest(CloudSyncConfig.RPC_GET_PENDING_FORCED_UPDATE, payload)
                ).use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            return@use if (isMissingRpcError(resp.code, body)) {
                                ForcedUpdateRpcResult.MissingSchema(
                                    "Zorunlu güncelleme tablosu/RPC bulunamadı (supabase_v247_update.sql)."
                                )
                            } else {
                                ForcedUpdateRpcResult.Error(parseFriendlyError(resp.code, body))
                            }
                        }
                        val rules = AppUpdateUtils.parseForcedUpdateRulesArrayJson(body)
                        ForcedUpdateRpcResult.Success(rules.firstOrNull())
                    }
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "get_pending_forced_update failed", e)
                ForcedUpdateRpcResult.Error(NetworkClientProvider.formatNetworkErrorTr(e))
            }
        }

    suspend fun adminGetRules(adminEmail: String): ForcedUpdateRpcResult<List<ForcedUpdateRule>> =
        withContext(Dispatchers.IO) {
            val cleanAdmin = AppUpdateUtils.normalizeEmail(adminEmail)
            if (!AdminPrivacy.isVerifiedAdmin(cleanAdmin, MmkvManager.isAdminVerifiedForEmail(cleanAdmin))) {
                return@withContext ForcedUpdateRpcResult.Error("Yönetici doğrulaması gerekli")
            }
            if (!CloudSyncConfig.isConfigured()) {
                return@withContext ForcedUpdateRpcResult.Error("Supabase yapılandırılmadı")
            }
            val payload = JSONObject().apply {
                put("p_admin_email", cleanAdmin)
            }
            try {
                NetworkClientProvider.executeSupabaseResilient(
                    buildRequest(CloudSyncConfig.RPC_ADMIN_GET_FORCED_UPDATE_RULES, payload)
                ).use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            return@use if (isMissingRpcError(resp.code, body)) {
                                ForcedUpdateRpcResult.MissingSchema(
                                    "Yeni zorunlu güncelleme tabloları/RPC'leri eksik. Supabase SQL Editor'de güncel supabase_v247_update.sql dosyasını çalıştırın."
                                )
                            } else {
                                ForcedUpdateRpcResult.Error(parseFriendlyError(resp.code, body))
                            }
                        }
                        ForcedUpdateRpcResult.Success(AppUpdateUtils.parseForcedUpdateRulesArrayJson(body))
                    }
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "admin_get_forced_update_rules failed", e)
                ForcedUpdateRpcResult.Error(NetworkClientProvider.formatNetworkErrorTr(e))
            }
        }

    suspend fun adminSendToAll(
        adminEmail: String,
        minVersionCode: Int,
        targetVersionName: String,
        apkUrl: String,
        apkSizeBytes: Long?,
        sha256Digest: String?,
        changelog: String?,
        @Suppress("UNUSED_PARAMETER") excludeAdmins: Boolean = true,
        adminMessageTitle: String? = null,
        adminMessage: String? = null,
    ): ForcedUpdateRpcResult<Long> = withContext(Dispatchers.IO) {
        val cleanAdmin = AppUpdateUtils.normalizeEmail(adminEmail)
        if (!AdminPrivacy.isVerifiedAdmin(cleanAdmin, MmkvManager.isAdminVerifiedForEmail(cleanAdmin))) {
            return@withContext ForcedUpdateRpcResult.Error("Yönetici doğrulaması gerekli")
        }
        if (!AppUpdateUtils.isAllowedGitHubHttpsUrl(apkUrl)) {
            return@withContext ForcedUpdateRpcResult.Error("APK bağlantısı yalnızca izinli https:// GitHub alan adlarını kabul eder.")
        }
        val cleanMsgTitle = AppUpdateUtils.normalizeAdminMessageTitle(adminMessageTitle)
        val cleanMsgBody = AppUpdateUtils.normalizeAdminMessage(adminMessage)
        val hasMessage = AppUpdateUtils.hasAdminMessage(cleanMsgTitle, cleanMsgBody)

        fun buildPayload(includeAdminMessage: Boolean): JSONObject = JSONObject().apply {
            put("p_admin_email", cleanAdmin)
            put("p_min_version_code", minVersionCode)
            put("p_target_version_name", targetVersionName.trim())
            put("p_apk_url", apkUrl.trim())
            if (apkSizeBytes != null && apkSizeBytes > 0L) put("p_apk_size_bytes", apkSizeBytes) else put("p_apk_size_bytes", JSONObject.NULL)
            put("p_sha256_digest", sha256Digest?.trim()?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            put("p_changelog", changelog?.trim()?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            // Admins are always exempt on both client and server.
            put("p_exclude_admins", true)
            if (includeAdminMessage) {
                put("p_admin_message_title", cleanMsgTitle ?: JSONObject.NULL)
                put("p_admin_message", cleanMsgBody ?: JSONObject.NULL)
            }
        }

        try {
            val firstResp = NetworkClientProvider.executeSupabaseResilient(
                buildRequest(CloudSyncConfig.RPC_ADMIN_SEND_FORCED_UPDATE_ALL, buildPayload(includeAdminMessage = true))
            ).use { resp -> Triple(resp.isSuccessful, resp.code, resp.body?.string().orEmpty()) }
            if (firstResp.first) {
                val id = firstResp.third.trim().removeSurrounding("\"").toLongOrNull() ?: 1L
                return@withContext ForcedUpdateRpcResult.Success(id)
            }
            if (isAdminMessageSchemaMissing(firstResp.second, firstResp.third)) {
                if (hasMessage) {
                    return@withContext ForcedUpdateRpcResult.MissingSchema(V253_SCHEMA_ERROR_TR)
                }
                return@withContext NetworkClientProvider.executeSupabaseResilient(
                    buildRequest(CloudSyncConfig.RPC_ADMIN_SEND_FORCED_UPDATE_ALL, buildPayload(includeAdminMessage = false))
                ).use { legacyResp ->
                    val legacyBody = legacyResp.body?.string().orEmpty()
                    if (!legacyResp.isSuccessful) {
                        return@use if (isMissingRpcError(legacyResp.code, legacyBody)) {
                            ForcedUpdateRpcResult.MissingSchema(V253_SCHEMA_ERROR_TR)
                        } else {
                            ForcedUpdateRpcResult.Error(parseFriendlyError(legacyResp.code, legacyBody))
                        }
                    }
                    val id = legacyBody.trim().removeSurrounding("\"").toLongOrNull() ?: 1L
                    ForcedUpdateRpcResult.Success(id)
                }
            }
            if (isMissingRpcError(firstResp.second, firstResp.third)) {
                ForcedUpdateRpcResult.MissingSchema(V253_SCHEMA_ERROR_TR)
            } else {
                ForcedUpdateRpcResult.Error(parseFriendlyError(firstResp.second, firstResp.third))
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "admin_send_forced_update_all failed", e)
            ForcedUpdateRpcResult.Error(NetworkClientProvider.formatNetworkErrorTr(e))
        }
    }

    suspend fun adminSendToUsers(
        adminEmail: String,
        targetEmails: List<String>,
        minVersionCode: Int,
        targetVersionName: String,
        apkUrl: String,
        apkSizeBytes: Long?,
        sha256Digest: String?,
        changelog: String?,
        adminMessageTitle: String? = null,
        adminMessage: String? = null,
    ): ForcedUpdateRpcResult<Int> = withContext(Dispatchers.IO) {
        val cleanAdmin = AppUpdateUtils.normalizeEmail(adminEmail)
        if (!AdminPrivacy.isVerifiedAdmin(cleanAdmin, MmkvManager.isAdminVerifiedForEmail(cleanAdmin))) {
            return@withContext ForcedUpdateRpcResult.Error("Yönetici doğrulaması gerekli")
        }
        if (!AppUpdateUtils.isAllowedGitHubHttpsUrl(apkUrl)) {
            return@withContext ForcedUpdateRpcResult.Error("APK bağlantısı yalnızca izinli https:// GitHub alan adlarını kabul eder.")
        }
        val (allowedEmails, _) = AppUpdateUtils.partitionAdminAndTargetEmails(
            emails = targetEmails,
            isAdminEmail = AdminPrivacy::isOwnAdminEmail,
        )
        if (allowedEmails.isEmpty()) {
            return@withContext ForcedUpdateRpcResult.Error("En az bir geçerli kullanıcı e-posta adresi girin.")
        }
        val emailsJson = JSONArray().apply { allowedEmails.forEach { put(it) } }
        val cleanMsgTitle = AppUpdateUtils.normalizeAdminMessageTitle(adminMessageTitle)
        val cleanMsgBody = AppUpdateUtils.normalizeAdminMessage(adminMessage)
        val hasMessage = AppUpdateUtils.hasAdminMessage(cleanMsgTitle, cleanMsgBody)

        fun buildPayload(includeAdminMessage: Boolean): JSONObject = JSONObject().apply {
            put("p_admin_email", cleanAdmin)
            put("p_target_emails", emailsJson)
            put("p_min_version_code", minVersionCode)
            put("p_target_version_name", targetVersionName.trim())
            put("p_apk_url", apkUrl.trim())
            if (apkSizeBytes != null && apkSizeBytes > 0L) put("p_apk_size_bytes", apkSizeBytes) else put("p_apk_size_bytes", JSONObject.NULL)
            put("p_sha256_digest", sha256Digest?.trim()?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            put("p_changelog", changelog?.trim()?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            if (includeAdminMessage) {
                put("p_admin_message_title", cleanMsgTitle ?: JSONObject.NULL)
                put("p_admin_message", cleanMsgBody ?: JSONObject.NULL)
            }
        }

        try {
            val firstResp = NetworkClientProvider.executeSupabaseResilient(
                buildRequest(CloudSyncConfig.RPC_ADMIN_SEND_FORCED_UPDATE_USERS, buildPayload(includeAdminMessage = true))
            ).use { resp -> Triple(resp.isSuccessful, resp.code, resp.body?.string().orEmpty()) }
            if (firstResp.first) {
                val count = firstResp.third.trim().removeSurrounding("\"").toIntOrNull() ?: allowedEmails.size
                return@withContext ForcedUpdateRpcResult.Success(count)
            }
            if (isAdminMessageSchemaMissing(firstResp.second, firstResp.third)) {
                if (hasMessage) {
                    return@withContext ForcedUpdateRpcResult.MissingSchema(V253_SCHEMA_ERROR_TR)
                }
                return@withContext NetworkClientProvider.executeSupabaseResilient(
                    buildRequest(CloudSyncConfig.RPC_ADMIN_SEND_FORCED_UPDATE_USERS, buildPayload(includeAdminMessage = false))
                ).use { legacyResp ->
                    val legacyBody = legacyResp.body?.string().orEmpty()
                    if (!legacyResp.isSuccessful) {
                        return@use if (isMissingRpcError(legacyResp.code, legacyBody)) {
                            ForcedUpdateRpcResult.MissingSchema(V253_SCHEMA_ERROR_TR)
                        } else {
                            ForcedUpdateRpcResult.Error(parseFriendlyError(legacyResp.code, legacyBody))
                        }
                    }
                    val count = legacyBody.trim().removeSurrounding("\"").toIntOrNull() ?: allowedEmails.size
                    ForcedUpdateRpcResult.Success(count)
                }
            }
            if (isMissingRpcError(firstResp.second, firstResp.third)) {
                ForcedUpdateRpcResult.MissingSchema(V253_SCHEMA_ERROR_TR)
            } else {
                ForcedUpdateRpcResult.Error(parseFriendlyError(firstResp.second, firstResp.third))
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "admin_send_forced_update_users failed", e)
            ForcedUpdateRpcResult.Error(NetworkClientProvider.formatNetworkErrorTr(e))
        }
    }

    suspend fun adminRevokeRule(adminEmail: String, ruleId: Long): ForcedUpdateRpcResult<Boolean> =
        withContext(Dispatchers.IO) {
            val cleanAdmin = AppUpdateUtils.normalizeEmail(adminEmail)
            if (!AdminPrivacy.isVerifiedAdmin(cleanAdmin, MmkvManager.isAdminVerifiedForEmail(cleanAdmin))) {
                return@withContext ForcedUpdateRpcResult.Error("Yönetici doğrulaması gerekli")
            }
            val payload = JSONObject().apply {
                put("p_admin_email", cleanAdmin)
                put("p_rule_id", ruleId)
            }
            try {
                NetworkClientProvider.executeSupabaseResilient(
                    buildRequest(CloudSyncConfig.RPC_ADMIN_REVOKE_FORCED_UPDATE, payload)
                ).use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            return@use if (isMissingRpcError(resp.code, body)) {
                                ForcedUpdateRpcResult.MissingSchema(
                                    "Supabase SQL güncellemesi eksik: güncel supabase_v247_update.sql dosyasını çalıştırın."
                                )
                            } else {
                                ForcedUpdateRpcResult.Error(parseFriendlyError(resp.code, body))
                            }
                        }
                        ForcedUpdateRpcResult.Success(body.trim().equals("true", ignoreCase = true))
                    }
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "admin_revoke_forced_update failed", e)
                ForcedUpdateRpcResult.Error(NetworkClientProvider.formatNetworkErrorTr(e))
            }
        }

    suspend fun adminRevokeAllRules(adminEmail: String): ForcedUpdateRpcResult<Int> =
        withContext(Dispatchers.IO) {
            val cleanAdmin = AppUpdateUtils.normalizeEmail(adminEmail)
            if (!AdminPrivacy.isVerifiedAdmin(cleanAdmin, MmkvManager.isAdminVerifiedForEmail(cleanAdmin))) {
                return@withContext ForcedUpdateRpcResult.Error("Yönetici doğrulaması gerekli")
            }
            val payload = JSONObject().apply {
                put("p_admin_email", cleanAdmin)
            }
            try {
                NetworkClientProvider.executeSupabaseResilient(
                    buildRequest(CloudSyncConfig.RPC_ADMIN_REVOKE_ALL_FORCED_UPDATES, payload)
                ).use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@use if (isMissingRpcError(resp.code, body)) {
                            ForcedUpdateRpcResult.MissingSchema(
                                "Supabase SQL güncellemesi eksik: güncel supabase_v247_update.sql dosyasını çalıştırın."
                            )
                        } else {
                            ForcedUpdateRpcResult.Error(parseFriendlyError(resp.code, body))
                        }
                    }
                    val count = body.trim().removeSurrounding("\"").toIntOrNull() ?: 0
                    ForcedUpdateRpcResult.Success(count)
                }
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "admin_revoke_all_forced_updates failed", e)
                ForcedUpdateRpcResult.Error(NetworkClientProvider.formatNetworkErrorTr(e))
            }
        }

    suspend fun adminCancelForUsers(
        adminEmail: String,
        targetEmails: List<String>,
        exemptFutureVersions: Boolean,
    ): ForcedUpdateRpcResult<Int> = withContext(Dispatchers.IO) {
        val cleanAdmin = AppUpdateUtils.normalizeEmail(adminEmail)
        if (!AdminPrivacy.isVerifiedAdmin(cleanAdmin, MmkvManager.isAdminVerifiedForEmail(cleanAdmin))) {
            return@withContext ForcedUpdateRpcResult.Error("Yönetici doğrulaması gerekli")
        }
        val (allowedEmails, _) = AppUpdateUtils.partitionAdminAndTargetEmails(
            emails = targetEmails,
            isAdminEmail = AdminPrivacy::isOwnAdminEmail,
        )
        if (allowedEmails.isEmpty()) {
            return@withContext ForcedUpdateRpcResult.Error("En az bir geçerli kullanıcı e-posta adresi girin.")
        }
        val emailsJson = JSONArray().apply { allowedEmails.forEach { put(it) } }
        val payload = JSONObject().apply {
            put("p_admin_email", cleanAdmin)
            put("p_target_emails", emailsJson)
            put("p_exempt_future_versions", exemptFutureVersions)
        }
        try {
            NetworkClientProvider.executeSupabaseResilient(
                buildRequest(CloudSyncConfig.RPC_ADMIN_CANCEL_FORCED_UPDATE_FOR_USERS, payload)
            ).use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@use if (isMissingRpcError(resp.code, body)) {
                        ForcedUpdateRpcResult.MissingSchema(
                            "Supabase SQL güncellemesi eksik: güncel supabase_v247_update.sql dosyasını çalıştırın."
                        )
                    } else {
                        ForcedUpdateRpcResult.Error(parseFriendlyError(resp.code, body))
                    }
                }
                val count = body.trim().removeSurrounding("\"").toIntOrNull() ?: allowedEmails.size
                ForcedUpdateRpcResult.Success(count)
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "admin_cancel_forced_update_for_users failed", e)
            ForcedUpdateRpcResult.Error(NetworkClientProvider.formatNetworkErrorTr(e))
        }
    }

    suspend fun adminGetExemptions(adminEmail: String): ForcedUpdateRpcResult<List<ForcedUpdateExemption>> =
        withContext(Dispatchers.IO) {
            val cleanAdmin = AppUpdateUtils.normalizeEmail(adminEmail)
            if (!AdminPrivacy.isVerifiedAdmin(cleanAdmin, MmkvManager.isAdminVerifiedForEmail(cleanAdmin))) {
                return@withContext ForcedUpdateRpcResult.Error("Yönetici doğrulaması gerekli")
            }
            val payload = JSONObject().apply {
                put("p_admin_email", cleanAdmin)
            }
            try {
                NetworkClientProvider.executeSupabaseResilient(
                    buildRequest(CloudSyncConfig.RPC_ADMIN_GET_FORCED_UPDATE_EXEMPTIONS, payload)
                ).use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@use if (isMissingRpcError(resp.code, body)) {
                            ForcedUpdateRpcResult.MissingSchema(
                                "Supabase SQL güncellemesi eksik: güncel supabase_v247_update.sql dosyasını çalıştırın."
                            )
                        } else {
                            ForcedUpdateRpcResult.Error(parseFriendlyError(resp.code, body))
                        }
                    }
                    ForcedUpdateRpcResult.Success(AppUpdateUtils.parseForcedUpdateExemptionsArrayJson(body))
                }
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "admin_get_forced_update_exemptions failed", e)
                ForcedUpdateRpcResult.Error(NetworkClientProvider.formatNetworkErrorTr(e))
            }
        }

    suspend fun adminRemoveExemption(adminEmail: String, targetEmail: String): ForcedUpdateRpcResult<Boolean> =
        withContext(Dispatchers.IO) {
            val cleanAdmin = AppUpdateUtils.normalizeEmail(adminEmail)
            if (!AdminPrivacy.isVerifiedAdmin(cleanAdmin, MmkvManager.isAdminVerifiedForEmail(cleanAdmin))) {
                return@withContext ForcedUpdateRpcResult.Error("Yönetici doğrulaması gerekli")
            }
            val cleanTarget = AppUpdateUtils.normalizeEmail(targetEmail)
            if (!AppUpdateUtils.isValidEmailAddress(cleanTarget)) {
                return@withContext ForcedUpdateRpcResult.Error("Geçersiz hedef e-posta adresi.")
            }
            val payload = JSONObject().apply {
                put("p_admin_email", cleanAdmin)
                put("p_target_email", cleanTarget)
            }
            try {
                NetworkClientProvider.executeSupabaseResilient(
                    buildRequest(CloudSyncConfig.RPC_ADMIN_REMOVE_FORCED_UPDATE_EXEMPTION, payload)
                ).use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@use if (isMissingRpcError(resp.code, body)) {
                            ForcedUpdateRpcResult.MissingSchema(
                                "Supabase SQL güncellemesi eksik: güncel supabase_v247_update.sql dosyasını çalıştırın."
                            )
                        } else {
                            ForcedUpdateRpcResult.Error(parseFriendlyError(resp.code, body))
                        }
                    }
                    ForcedUpdateRpcResult.Success(body.trim().equals("true", ignoreCase = true))
                }
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "admin_remove_forced_update_exemption failed", e)
                ForcedUpdateRpcResult.Error(NetworkClientProvider.formatNetworkErrorTr(e))
            }
        }
}
