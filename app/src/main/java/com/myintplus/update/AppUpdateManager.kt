package com.myintplus.update

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.myintplus.AppConfig
import com.myintplus.BuildConfig
import com.myintplus.R
import com.myintplus.core.LauncherManager
import com.myintplus.handler.AdminPrivacy
import com.myintplus.handler.MmkvManager
import com.myintplus.util.LogUtil
import com.tencent.mmkv.MMKV
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

/**
 * Admin-controlled mandatory updater backed by Supabase RPC rules, with multi-process MMKV lock,
 * hop-by-hop HTTPS redirect validation, APK integrity verification, and safe install flow.
 *
 * NOTE: GitHub releases/latest is only used by the Admin Panel for auto-fill and by the client
 * as a one-shot same-tag URL/digest refresh when a download returns 403/404/410 or SHA-256 mismatch.
 * No GitHub token is embedded in the APK; if the repo becomes private, GitHub returns 404.
 */
object AppUpdateManager {

    const val ACTION_STOP_FOR_MANDATORY_UPDATE = "com.myintplus.action.STOP_FOR_MANDATORY_UPDATE"

    private const val MMAP_ID = "APP_UPDATE"
    private const val UPDATES_DIR_NAME = "updates"
    private const val PART_FILE_NAME = "myint-update.apk.part"
    private const val FINAL_FILE_NAME = "myint-update.apk"

    private const val LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/fidelcastroo/myint/releases/latest"

    private const val CHECK_COOLDOWN_MS = 10L * 1000L
    const val FOREGROUND_POLL_INTERVAL_MS = 20L * 1000L
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_REDIRECT_HOPS = 5
    private const val SPACE_SAFETY_MARGIN_BYTES = 8L * 1024L * 1024L

    private const val KEY_LOCKED = "locked"
    private const val KEY_LOCKED_SCOPE = "locked_scope"
    private const val KEY_LOCKED_TARGET_EMAIL = "locked_target_email"
    private const val KEY_LOCKED_RULE_ID = "locked_rule_id"
    private const val KEY_TAG_NAME = "tag_name"
    private const val KEY_DISPLAY_VERSION = "display_version"
    private const val KEY_REQUIRED_VERSION_CODE = "required_version_code"
    private const val KEY_CHANGELOG_JSON = "changelog_json"
    private const val KEY_ASSET_NAME = "asset_name"
    private const val KEY_DOWNLOAD_URL = "download_url"
    private const val KEY_ASSET_SIZE_BYTES = "asset_size_bytes"
    private const val KEY_EXPECTED_SHA256 = "expected_sha256"
    private const val KEY_LAST_CHECK_AT = "last_check_at"

    private const val KEY_PENDING_APK_PATH = "pending_apk_path"
    private const val KEY_PENDING_APK_VERSION_CODE = "pending_apk_version_code"
    private const val KEY_PENDING_APK_SHA256 = "pending_apk_sha256"
    private const val KEY_PENDING_AUTO_INSTALL = "pending_auto_install"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _uiState = MutableStateFlow<UpdateUiState>(UpdateUiState.Hidden)
    val uiState: StateFlow<UpdateUiState> = _uiState.asStateFlow()

    private val checkMutex = Mutex()

    @Volatile
    private var checkJob: Job? = null

    @Volatile
    private var downloadJob: Job? = null

    private fun storage(): MMKV = MMKV.mmkvWithID(MMAP_ID, MMKV.MULTI_PROCESS_MODE)

    private fun updatesDir(context: Context): File = File(context.cacheDir, UPDATES_DIR_NAME)

    private fun hasActiveFlowState(): Boolean {
        return when (_uiState.value) {
            is UpdateUiState.Downloading,
            is UpdateUiState.Installing,
            is UpdateUiState.AwaitingInstallPermission -> true
            else -> false
        }
    }

    private fun isVerifiedAdminSession(email: String? = MmkvManager.getSignedInEmail()): Boolean {
        val clean = AppUpdateUtils.normalizeEmail(email)
        if (clean.isEmpty()) return false
        return AdminPrivacy.isVerifiedAdmin(clean, MmkvManager.isAdminVerifiedForEmail(clean))
    }

    /**
     * Multi-process safe check used by UI, LauncherManager, services, and toggle receivers.
     * Returns false and clears stale locks when signed out, verified admin, updated, or mismatched user-scoped lock.
     */
    fun isMandatoryUpdateLocked(): Boolean {
        val mmkv = runCatching { storage() }.getOrNull() ?: return false
        val signedInEmail = AppUpdateUtils.normalizeEmail(MmkvManager.getSignedInEmail())
        when (AppUpdateUtils.decideUpdateCheck(signedInEmail, isVerifiedAdminSession(signedInEmail))) {
            UpdateCheckDecision.CLEAR_SIGNED_OUT,
            UpdateCheckDecision.CLEAR_ADMIN -> {
                if (mmkv.decodeBool(KEY_LOCKED, false)) {
                    clearLockAndPending(mmkv, deleteFiles = false)
                }
                return false
            }
            UpdateCheckDecision.CHECK_REMOTE -> Unit
        }
        if (!mmkv.decodeBool(KEY_LOCKED, false)) return false

        val lockedScope = mmkv.decodeString(KEY_LOCKED_SCOPE, UpdateReleaseInfo.SCOPE_ALL).orEmpty()
        val lockedTargetEmail = AppUpdateUtils.normalizeEmail(mmkv.decodeString(KEY_LOCKED_TARGET_EMAIL, ""))
        if (lockedScope.equals(UpdateReleaseInfo.SCOPE_USER, ignoreCase = true) &&
            lockedTargetEmail.isNotEmpty() &&
            lockedTargetEmail != signedInEmail
        ) {
            clearLockAndPending(mmkv, deleteFiles = false)
            return false
        }

        val lockedCode = mmkv.decodeInt(KEY_REQUIRED_VERSION_CODE, -1)
        val stillRequired = AppUpdateUtils.shouldLockForVersion(lockedCode, BuildConfig.VERSION_CODE)
        if (!stillRequired) {
            clearLockAndPending(mmkv, deleteFiles = false)
            return false
        }
        return true
    }

    /**
     * Clears any cached mandatory update lock immediately when signed out so login/account picker
     * and admin recovery are always accessible.
     */
    fun clearLockForSignedOut(context: Context) {
        checkJob?.cancel()
        downloadJob?.cancel()
        val mmkv = runCatching { storage() }.getOrNull()
        if (mmkv != null) {
            clearLockAndPending(mmkv, deleteFiles = true)
            mmkv.encode(KEY_LAST_CHECK_AT, 0L)
            mmkv.sync()
        }
        cleanupDownloadedApksAfterUpdate(context)
        _uiState.value = UpdateUiState.Hidden
    }

    /**
     * Clears any cached mandatory update lock immediately when an account is verified as admin.
     */
    fun clearLockForVerifiedAdmin(context: Context) {
        checkJob?.cancel()
        downloadJob?.cancel()
        val mmkv = runCatching { storage() }.getOrNull()
        if (mmkv != null) {
            clearLockAndPending(mmkv, deleteFiles = false)
            mmkv.encode(KEY_LAST_CHECK_AT, 0L)
            mmkv.sync()
        }
        cleanupDownloadedApksAfterUpdate(context)
        _uiState.value = UpdateUiState.Hidden
    }

    fun restoreCachedLockState(context: Context) {
        val signedInEmail = AppUpdateUtils.normalizeEmail(MmkvManager.getSignedInEmail())
        when (AppUpdateUtils.decideUpdateCheck(signedInEmail, isVerifiedAdminSession(signedInEmail))) {
            UpdateCheckDecision.CLEAR_SIGNED_OUT -> {
                clearLockForSignedOut(context)
                return
            }
            UpdateCheckDecision.CLEAR_ADMIN -> {
                clearLockForVerifiedAdmin(context)
                return
            }
            UpdateCheckDecision.CHECK_REMOTE -> Unit
        }
        if (hasActiveFlowState()) return
        val mmkv = runCatching { storage() }.getOrNull() ?: return
        if (!isMandatoryUpdateLocked()) {
            cleanupDownloadedApksAfterUpdate(context)
            _uiState.value = UpdateUiState.Hidden
            return
        }
        val info = readCachedReleaseInfo(mmkv) ?: run {
            clearLockAndPending(mmkv, deleteFiles = false)
            _uiState.value = UpdateUiState.Hidden
            return
        }
        val hasPending = hasUsablePendingApk(context, mmkv, info.expectedSha256Hex)
        _uiState.value = UpdateUiState.Required(info, hasVerifiedPendingApk = hasPending)
    }

    /**
     * Clears all mandatory update locks on sign-out so the login screen is always accessible
     * and admins can always sign in to recover. Never queries Supabase while signed out.
     */
    fun onUserSignedOut(context: Context) {
        clearLockForSignedOut(context.applicationContext)
    }

    fun checkForUpdates(context: Context, userEmail: String? = null, force: Boolean = false) {
        val appContext = context.applicationContext
        val resolvedEmail = AppUpdateUtils.normalizeEmail(userEmail ?: MmkvManager.getSignedInEmail())
        when (AppUpdateUtils.decideUpdateCheck(resolvedEmail, isVerifiedAdminSession(resolvedEmail))) {
            UpdateCheckDecision.CLEAR_SIGNED_OUT -> {
                clearLockForSignedOut(appContext)
                return
            }
            UpdateCheckDecision.CLEAR_ADMIN -> {
                clearLockForVerifiedAdmin(appContext)
                return
            }
            UpdateCheckDecision.CHECK_REMOTE -> Unit
        }
        restoreCachedLockState(appContext)
        if (hasActiveFlowState()) return
        if (!force && checkJob?.isActive == true) return

        val mmkv = runCatching { storage() }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        val lastCheck = mmkv.decodeLong(KEY_LAST_CHECK_AT, 0L)
        if (AppUpdateUtils.shouldSkipCheckForCooldown(force, lastCheck, now, CHECK_COOLDOWN_MS)) {
            return
        }

        if (force) {
            checkJob?.cancel()
        }
        checkJob = scope.launch {
            try {
                performSupabaseRuleCheck(appContext, mmkv, resolvedEmail)
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "AppUpdateManager: rule check failed (${e.javaClass.simpleName})")
            }
        }
    }

    private suspend fun performSupabaseRuleCheck(
        appContext: Context,
        mmkv: MMKV,
        checkedEmail: String,
    ) = checkMutex.withLock {
        val preCheckEmail = AppUpdateUtils.normalizeEmail(MmkvManager.getSignedInEmail())
        when (AppUpdateUtils.decideUpdateCheck(preCheckEmail, isVerifiedAdminSession(preCheckEmail))) {
            UpdateCheckDecision.CLEAR_SIGNED_OUT -> {
                clearLockForSignedOut(appContext)
                return@withLock
            }
            UpdateCheckDecision.CLEAR_ADMIN -> {
                clearLockForVerifiedAdmin(appContext)
                return@withLock
            }
            UpdateCheckDecision.CHECK_REMOTE -> Unit
        }
        if (preCheckEmail != checkedEmail) {
            return@withLock
        }
        if (hasActiveFlowState()) return@withLock

        when (val result = SupabaseForcedUpdateApi.getPendingForcedUpdate(checkedEmail)) {
            is ForcedUpdateRpcResult.Success -> {
                val postCheckEmail = AppUpdateUtils.normalizeEmail(MmkvManager.getSignedInEmail())
                when (AppUpdateUtils.decideUpdateCheck(postCheckEmail, isVerifiedAdminSession(postCheckEmail))) {
                    UpdateCheckDecision.CLEAR_SIGNED_OUT -> {
                        clearLockForSignedOut(appContext)
                        return@withLock
                    }
                    UpdateCheckDecision.CLEAR_ADMIN -> {
                        clearLockForVerifiedAdmin(appContext)
                        return@withLock
                    }
                    UpdateCheckDecision.CHECK_REMOTE -> Unit
                }
                if (postCheckEmail != checkedEmail) {
                    // Stale response for a previous account; never touch the current session's lock state.
                    return@withLock
                }

                mmkv.encode(KEY_LAST_CHECK_AT, System.currentTimeMillis())
                mmkv.sync()
                val rule = result.data
                if (rule == null) {
                    // Live HTTP 200 with no active rule (including exemptions/revocations) clears any lock.
                    clearLockAndPending(mmkv, deleteFiles = false)
                    if (!hasActiveFlowState()) {
                        _uiState.value = UpdateUiState.Hidden
                    }
                    return@withLock
                }
                val info = AppUpdateUtils.ruleToReleaseInfo(rule)
                if (info == null || !AppUpdateUtils.shouldLockForVersion(rule.minVersionCode, BuildConfig.VERSION_CODE)) {
                    clearLockAndPending(mmkv, deleteFiles = false)
                    if (!hasActiveFlowState()) {
                        _uiState.value = UpdateUiState.Hidden
                    }
                    return@withLock
                }
                saveCachedReleaseInfo(mmkv, info)
                stopActiveVpnOnLock(appContext)
                if (!hasActiveFlowState()) {
                    val hasPending = hasUsablePendingApk(appContext, mmkv, info.expectedSha256Hex)
                    _uiState.value = UpdateUiState.Required(info, hasVerifiedPendingApk = hasPending)
                }
            }

            is ForcedUpdateRpcResult.MissingSchema -> {
                val postCheckEmail = AppUpdateUtils.normalizeEmail(MmkvManager.getSignedInEmail())
                if (postCheckEmail == checkedEmail) {
                    mmkv.encode(KEY_LAST_CHECK_AT, System.currentTimeMillis())
                    mmkv.sync()
                    LogUtil.w(AppConfig.TAG, "AppUpdateManager: ${result.message}")
                    restoreCachedLockState(appContext)
                }
            }

            is ForcedUpdateRpcResult.Error -> {
                val postCheckEmail = AppUpdateUtils.normalizeEmail(MmkvManager.getSignedInEmail())
                if (postCheckEmail == checkedEmail) {
                    LogUtil.w(AppConfig.TAG, "AppUpdateManager: rule check error: ${result.message}")
                    restoreCachedLockState(appContext)
                }
            }
        }
    }

    /**
     * Fetches the latest GitHub Release metadata (without a token) for the Admin Panel draft form.
     */
    suspend fun fetchLatestGitHubReleaseForAdmin(): Result<AdminGitHubReleaseDraft> =
        withContext(Dispatchers.IO) {
            val conn = try {
                (URI.create(LATEST_RELEASE_API_URL).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "Myint-Android/${BuildConfig.VERSION_NAME}")
                }
            } catch (e: Exception) {
                return@withContext Result.failure(IOException("GitHub bağlantısı kurulamadı.", e))
            }

            try {
                val code = conn.responseCode
                if (code != HttpURLConnection.HTTP_OK) {
                    return@withContext Result.failure(
                        IOException("GitHub API HTTP $code yanıtı döndürdü.")
                    )
                }
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val draft = AppUpdateUtils.parseAdminGitHubReleaseDraft(
                    jsonText = body,
                    supportedAbis = Build.SUPPORTED_ABIS?.toList().orEmpty(),
                )
                Result.success(draft)
            } catch (e: Exception) {
                Result.failure(IOException("GitHub sürüm bilgisi okunamadı.", e))
            } finally {
                conn.disconnect()
            }
        }

    /**
     * One-shot refresh against GitHub releases/latest for the SAME tag when a download URL returns
     * 403/404/410 or SHA-256 verification mismatches. Never locks on its own.
     */
    private fun refreshAssetFromGitHubForTag(
        mmkv: MMKV,
        currentInfo: UpdateReleaseInfo,
    ): UpdateReleaseInfo? {
        val conn = runCatching {
            (URI.create(LATEST_RELEASE_API_URL).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Myint-Android/${BuildConfig.VERSION_NAME}")
            }
        }.getOrNull() ?: return null

        return try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(body)
            if (root.optBoolean("draft", false) || root.optBoolean("prerelease", false)) {
                return null
            }
            val latestTag = root.optString("tag_name", "").trim()
            if (!AppUpdateUtils.formatDisplayVersion(latestTag)
                    .equals(AppUpdateUtils.formatDisplayVersion(currentInfo.tagName), ignoreCase = true)
            ) {
                return null
            }
            val assetsJson = root.optJSONArray("assets") ?: JSONArray()
            val assets = mutableListOf<ReleaseAsset>()
            for (i in 0 until assetsJson.length()) {
                val item = assetsJson.optJSONObject(i) ?: continue
                val name = item.optString("name", "").trim()
                val url = item.optString("browser_download_url", "").trim()
                val size = if (item.isNull("size")) 0L else item.optLong("size", 0L).coerceAtLeast(0L)
                val digest = if (item.isNull("digest")) null else item.optString("digest", "").trim()
                if (name.isNotEmpty() && url.isNotEmpty()) {
                    assets += ReleaseAsset(name, url, size, digest)
                }
            }
            val best = AppUpdateUtils.selectBestApkAsset(
                assets = assets,
                tagName = latestTag,
                supportedAbis = Build.SUPPORTED_ABIS?.toList().orEmpty(),
            ) ?: return null
            val newSha = when (val parsed = AppUpdateUtils.parseDigestSha256(best.digest)) {
                DigestParseResult.None -> null
                is DigestParseResult.ValidSha256 -> parsed.hexLower
                is DigestParseResult.Invalid -> return null
            }
            // Preserve Supabase changelog (including empty list) — never overwrite with GitHub body.
            val updated = currentInfo.copy(
                assetName = best.name,
                downloadUrl = best.downloadUrl,
                assetSizeBytes = best.sizeBytes,
                expectedSha256Hex = newSha,
            )
            saveCachedReleaseInfo(mmkv, updated)
            updated
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "AppUpdateManager: same-tag GitHub refresh failed", e)
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun stopActiveVpnOnLock(context: Context) {
        try {
            LauncherManager.stopService(context)
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "AppUpdateManager: failed to send stop broadcast on lock", e)
        }
        val appContext = context.applicationContext
        val serviceClasses = listOf(
            "com.myintplus.service.CoreVpnService",
            "com.myintplus.service.CoreProxyOnlyService",
            "com.myintplus.service.CoreRootService",
        )
        serviceClasses.forEach { className ->
            runCatching {
                val clazz = Class.forName(className)
                val stopIntent = Intent(appContext, clazz).apply {
                    action = ACTION_STOP_FOR_MANDATORY_UPDATE
                }
                appContext.startService(stopIntent)
            }
        }
    }

    fun startDownloadOrInstall(activity: Activity) {
        val appContext = activity.applicationContext
        val mmkv = runCatching { storage() }.getOrNull() ?: return
        val info = currentReleaseInfo() ?: readCachedReleaseInfo(mmkv) ?: return

        if (downloadJob?.isActive == true) return

        // If we already have a verified APK matching this update, go straight to install.
        val pendingFile = getVerifiedPendingApkFile(appContext, mmkv, info.expectedSha256Hex)
        if (pendingFile != null) {
            proceedToPermissionOrInstall(activity, info, pendingFile)
            return
        }

        downloadJob = scope.launch {
            downloadAndVerifyApk(appContext, activity, mmkv, info, refreshedOnce = false)
        }
    }

    private fun downloadAndVerifyApk(
        appContext: Context,
        activity: Activity,
        mmkv: MMKV,
        initialInfo: UpdateReleaseInfo,
        refreshedOnce: Boolean,
    ) {
        var info = initialInfo
        _uiState.value = UpdateUiState.Downloading(
            info = info,
            progressPercent = null,
            downloadedBytes = 0L,
            totalBytes = info.assetSizeBytes,
        )

        val dir = updatesDir(appContext)
        if (!dir.exists() && !dir.mkdirs()) {
            _uiState.value = UpdateUiState.Error(info, appContext.getString(R.string.update_error_storage))
            return
        }
        val partFile = File(dir, PART_FILE_NAME)
        val finalFile = File(dir, FINAL_FILE_NAME)
        // Clean previous partial or outdated APK before starting a new download.
        partFile.delete()
        finalFile.delete()
        clearPendingApkMetadata(mmkv)

        var connection: HttpURLConnection? = null
        try {
            val openResult = openDownloadConnectionWithRedirects(info.downloadUrl)
            if (openResult.httpCode in setOf(403, 404, 410) && !refreshedOnce) {
                openResult.connection?.disconnect()
                val refreshed = refreshAssetFromGitHubForTag(mmkv, info)
                if (refreshed != null) {
                    downloadAndVerifyApk(appContext, activity, mmkv, refreshed, refreshedOnce = true)
                    return
                }
            }

            val conn = openResult.connection
            if (conn == null || openResult.httpCode != HttpURLConnection.HTTP_OK) {
                conn?.disconnect()
                val message = if (openResult.httpCode == -1) {
                    appContext.getString(R.string.update_error_unsafe_url)
                } else {
                    appContext.getString(R.string.update_error_network_hint)
                }
                _uiState.value = UpdateUiState.Error(info, message)
                return
            }
            connection = conn

            val headerLength = conn.contentLengthLong
            val expectedBytes = if (headerLength > 0L) headerLength else info.assetSizeBytes
            if (expectedBytes > 0L && appContext.cacheDir.usableSpace < expectedBytes + SPACE_SAFETY_MARGIN_BYTES) {
                _uiState.value = UpdateUiState.Error(info, appContext.getString(R.string.update_error_no_space))
                return
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var lastEmitAt = 0L
            val buffer = ByteArray(64 * 1024)

            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmitAt >= 120L || (headerLength > 0L && downloaded >= headerLength)) {
                            lastEmitAt = now
                            val percent = if (headerLength > 0L) {
                                ((downloaded * 100L) / headerLength).toInt().coerceIn(0, 100)
                            } else {
                                null
                            }
                            _uiState.value = UpdateUiState.Downloading(
                                info = info,
                                progressPercent = percent,
                                downloadedBytes = downloaded,
                                totalBytes = if (headerLength > 0L) headerLength else info.assetSizeBytes,
                            )
                        }
                    }
                    output.flush()
                }
            }

            if (downloaded <= 0L || !partFile.isFile || partFile.length() == 0L) {
                partFile.delete()
                _uiState.value = UpdateUiState.Error(info, appContext.getString(R.string.update_error_network_hint))
                return
            }

            val actualSha256 = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
            val expectedSha256 = info.expectedSha256Hex
            if (!expectedSha256.isNullOrBlank() && !actualSha256.equals(expectedSha256, ignoreCase = true)) {
                partFile.delete()
                if (!refreshedOnce) {
                    val refreshed = refreshAssetFromGitHubForTag(mmkv, info)
                    if (refreshed != null) {
                        downloadAndVerifyApk(appContext, activity, mmkv, refreshed, refreshedOnce = true)
                        return
                    }
                }
                _uiState.value = UpdateUiState.Error(info, appContext.getString(R.string.update_error_integrity))
                return
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            val verifyResult = verifyDownloadedApk(appContext, finalFile)
            if (verifyResult is ApkVerificationResult.Failed) {
                finalFile.delete()
                _uiState.value = UpdateUiState.Error(info, verifyResult.message)
                return
            }

            val verifiedCode = (verifyResult as ApkVerificationResult.Verified).versionCode
            mmkv.encode(KEY_PENDING_APK_PATH, finalFile.absolutePath)
            mmkv.encode(KEY_PENDING_APK_VERSION_CODE, verifiedCode)
            mmkv.encode(KEY_PENDING_APK_SHA256, actualSha256)

            activity.runOnUiThread {
                proceedToPermissionOrInstall(activity, info, finalFile)
            }
        } catch (e: IOException) {
            partFile.delete()
            val msg = if (isOutOfSpaceException(e)) {
                appContext.getString(R.string.update_error_no_space)
            } else {
                appContext.getString(R.string.update_error_network_hint)
            }
            LogUtil.w(AppConfig.TAG, "AppUpdateManager: download IOException", e)
            _uiState.value = UpdateUiState.Error(info, msg)
        } catch (e: Exception) {
            partFile.delete()
            LogUtil.w(AppConfig.TAG, "AppUpdateManager: download failed", e)
            _uiState.value = UpdateUiState.Error(info, appContext.getString(R.string.update_error_network_hint))
        } finally {
            connection?.disconnect()
        }
    }

    private data class RedirectOpenResult(
        val httpCode: Int,
        val connection: HttpURLConnection?,
    )

    private fun openDownloadConnectionWithRedirects(initialUrl: String): RedirectOpenResult {
        var currentUrl = initialUrl
        var hops = 0
        while (hops <= MAX_REDIRECT_HOPS) {
            if (!AppUpdateUtils.isAllowedGitHubHttpsUrl(currentUrl)) {
                return RedirectOpenResult(-1, null)
            }
            val conn = (URI.create(currentUrl).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "Myint-Android/${BuildConfig.VERSION_NAME}")
                setRequestProperty("Accept-Encoding", "identity")
                // Never forward Accept: application/vnd.github+json to CDN redirects.
                if (AppUpdateUtils.isGitHubApiHost(currentUrl)) {
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                val nextUrl = AppUpdateUtils.resolveRedirectUrl(currentUrl, location)
                    ?: return RedirectOpenResult(-1, null)
                currentUrl = nextUrl
                hops++
                continue
            }
            return RedirectOpenResult(code, conn)
        }
        return RedirectOpenResult(-1, null)
    }

    private sealed interface ApkVerificationResult {
        data class Verified(val versionCode: Long) : ApkVerificationResult
        data class Failed(val message: String) : ApkVerificationResult
    }

    private fun verifyDownloadedApk(context: Context, apkFile: File): ApkVerificationResult {
        val pm = context.packageManager
        val archiveInfo = readPackageArchiveInfo(pm, apkFile.absolutePath)
            ?: return ApkVerificationResult.Failed(context.getString(R.string.update_error_invalid_apk))

        if (archiveInfo.packageName != context.packageName) {
            return ApkVerificationResult.Failed(context.getString(R.string.update_error_integrity))
        }

        val archiveVersionCode = extractLongVersionCode(archiveInfo)
        val installedVersionCode = BuildConfig.VERSION_CODE.toLong()
        if (archiveVersionCode <= installedVersionCode) {
            return ApkVerificationResult.Failed(context.getString(R.string.update_error_not_newer))
        }

        val installedHashes = readSigningCertSha256(
            readInstalledPackageInfo(pm, context.packageName)
        )
        val archiveHashes = readSigningCertSha256(archiveInfo)
        if (installedHashes.isEmpty() || archiveHashes.isEmpty() || installedHashes.intersect(archiveHashes).isEmpty()) {
            return ApkVerificationResult.Failed(context.getString(R.string.update_error_signature_mismatch))
        }

        return ApkVerificationResult.Verified(archiveVersionCode)
    }

    private fun readInstalledPackageInfo(pm: PackageManager, pkgName: String): PackageInfo? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkgName, PackageManager.PackageInfoFlags.of(flags.toLong()))
                } else {
                    pm.getPackageInfo(pkgName, flags)
                }
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkgName, PackageManager.GET_SIGNATURES)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readPackageArchiveInfo(pm: PackageManager, archivePath: String): PackageInfo? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageArchiveInfo(archivePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
                } else {
                    pm.getPackageArchiveInfo(archivePath, flags)
                }
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(archivePath, PackageManager.GET_SIGNATURES)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractLongVersionCode(info: PackageInfo): Long {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    }

    private fun readSigningCertSha256(info: PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val signatures: Array<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            if (signingInfo != null) {
                if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners ?: emptyArray()
                } else {
                    signingInfo.signingCertificateHistory ?: emptyArray()
                }
            } else {
                @Suppress("DEPRECATION")
                info.signatures ?: emptyArray()
            }
        } else {
            @Suppress("DEPRECATION")
            info.signatures ?: emptyArray()
        }

        return signatures.mapTo(mutableSetOf()) { sig ->
            MessageDigest.getInstance("SHA-256")
                .digest(sig.toByteArray())
                .joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
        }
    }

    private fun proceedToPermissionOrInstall(
        context: Context,
        info: UpdateReleaseInfo,
        apkFile: File,
    ) {
        val mmkv = runCatching { storage() }.getOrNull()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            mmkv?.encode(KEY_PENDING_AUTO_INSTALL, true)
            _uiState.value = UpdateUiState.AwaitingInstallPermission(info)
            launchUnknownSourcesSettings(context)
            return
        }

        mmkv?.encode(KEY_PENDING_AUTO_INSTALL, false)
        _uiState.value = UpdateUiState.Installing(info)
        launchApkInstaller(context, info, apkFile)
    }

    private fun launchUnknownSourcesSettings(context: Context) {
        val pkgUri = "package:${context.packageName}".toUri()
        val primary = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkgUri).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(primary)
        } catch (_: ActivityNotFoundException) {
            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri).apply {
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(fallback)
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "AppUpdateManager: failed to open settings for install permission", e)
            }
        }
    }

    private fun launchApkInstaller(
        context: Context,
        info: UpdateReleaseInfo,
        apkFile: File,
    ) {
        val uri = try {
            FileProvider.getUriForFile(context, "${context.packageName}.cache", apkFile)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "AppUpdateManager: FileProvider URI failed", e)
            _uiState.value = UpdateUiState.Error(
                info = info,
                message = context.getString(R.string.update_error_install_launch),
                canRetryInstallOnly = true,
            )
            return
        }

        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(installIntent)
        } catch (_: ActivityNotFoundException) {
            _uiState.value = UpdateUiState.Error(
                info = info,
                message = context.getString(R.string.update_error_install_launch),
                canRetryInstallOnly = true,
            )
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "AppUpdateManager: installer launch failed", e)
            _uiState.value = UpdateUiState.Error(
                info = info,
                message = context.getString(R.string.update_error_install_launch),
                canRetryInstallOnly = true,
            )
        }
    }

    /**
     * Handles return from the unknown-sources permission screen or system installer cancel.
     * Uses a one-shot MMKV flag so process death does not require re-downloading and cancel never loops.
     */
    fun onActivityResumed(activity: Activity) {
        val appContext = activity.applicationContext
        val signedInEmail = AppUpdateUtils.normalizeEmail(MmkvManager.getSignedInEmail())
        when (AppUpdateUtils.decideUpdateCheck(signedInEmail, isVerifiedAdminSession(signedInEmail))) {
            UpdateCheckDecision.CLEAR_SIGNED_OUT -> {
                clearLockForSignedOut(appContext)
                return
            }
            UpdateCheckDecision.CLEAR_ADMIN -> {
                clearLockForVerifiedAdmin(appContext)
                return
            }
            UpdateCheckDecision.CHECK_REMOTE -> Unit
        }
        val mmkv = runCatching { storage() }.getOrNull() ?: return
        if (!isMandatoryUpdateLocked()) {
            cleanupDownloadedApksAfterUpdate(appContext)
            _uiState.value = UpdateUiState.Hidden
            return
        }

        val info = currentReleaseInfo() ?: readCachedReleaseInfo(mmkv) ?: return
        val shouldAutoInstall = mmkv.decodeBool(KEY_PENDING_AUTO_INSTALL, false)
        val canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            appContext.packageManager.canRequestPackageInstalls()

        if (shouldAutoInstall && canInstall) {
            // Consume one-shot flag BEFORE launching installer to avoid infinite loops on cancel.
            mmkv.encode(KEY_PENDING_AUTO_INSTALL, false)
            val apkFile = getVerifiedPendingApkFile(appContext, mmkv, info.expectedSha256Hex)
            if (apkFile != null) {
                _uiState.value = UpdateUiState.Installing(info)
                launchApkInstaller(activity, info, apkFile)
                return
            }
        }

        when (_uiState.value) {
            is UpdateUiState.Installing -> {
                // User cancelled or exited system installer; return to clickable state without looping.
                val hasPending = hasUsablePendingApk(appContext, mmkv, info.expectedSha256Hex)
                _uiState.value = UpdateUiState.Required(info, hasVerifiedPendingApk = hasPending)
            }

            is UpdateUiState.AwaitingInstallPermission -> {
                if (!canInstall) {
                    mmkv.encode(KEY_PENDING_AUTO_INSTALL, false)
                    _uiState.value = UpdateUiState.Error(
                        info = info,
                        message = appContext.getString(R.string.update_error_permission_denied),
                        canRetryInstallOnly = hasUsablePendingApk(appContext, mmkv, info.expectedSha256Hex),
                    )
                }
            }

            else -> Unit
        }
    }

    private fun hasUsablePendingApk(
        context: Context,
        mmkv: MMKV,
        expectedSha256: String?,
    ): Boolean = getVerifiedPendingApkFile(context, mmkv, expectedSha256) != null

    private fun getVerifiedPendingApkFile(
        context: Context,
        mmkv: MMKV,
        expectedSha256: String?,
    ): File? {
        val path = mmkv.decodeString(KEY_PENDING_APK_PATH, "").orEmpty()
        if (path.isBlank()) return null
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) return null
        val savedSha = mmkv.decodeString(KEY_PENDING_APK_SHA256, "").orEmpty()
        if (!expectedSha256.isNullOrBlank() && !savedSha.equals(expectedSha256, ignoreCase = true)) {
            return null
        }
        val savedVersionCode = mmkv.decodeLong(KEY_PENDING_APK_VERSION_CODE, -1L)
        if (savedVersionCode <= BuildConfig.VERSION_CODE.toLong()) {
            return null
        }
        return file
    }

    private fun cleanupDownloadedApksAfterUpdate(context: Context) {
        val dir = updatesDir(context)
        if (!dir.exists()) return
        runCatching {
            dir.listFiles()?.forEach { it.delete() }
        }
    }

    private fun isOutOfSpaceException(e: IOException): Boolean {
        val msg = e.message?.lowercase(Locale.ROOT).orEmpty()
        return msg.contains("enospc") || msg.contains("no space left")
    }

    private fun currentReleaseInfo(): UpdateReleaseInfo? {
        return when (val state = _uiState.value) {
            is UpdateUiState.Required -> state.info
            is UpdateUiState.Downloading -> state.info
            is UpdateUiState.Installing -> state.info
            is UpdateUiState.AwaitingInstallPermission -> state.info
            is UpdateUiState.Error -> state.info
            UpdateUiState.Hidden -> null
        }
    }

    private fun saveCachedReleaseInfo(mmkv: MMKV, info: UpdateReleaseInfo) {
        mmkv.encode(KEY_LOCKED, true)
        mmkv.encode(KEY_LOCKED_SCOPE, info.targetScope)
        if (!info.targetEmail.isNullOrBlank()) {
            mmkv.encode(KEY_LOCKED_TARGET_EMAIL, AppUpdateUtils.normalizeEmail(info.targetEmail))
        } else {
            mmkv.removeValueForKey(KEY_LOCKED_TARGET_EMAIL)
        }
        if (info.ruleId != null && info.ruleId > 0L) {
            mmkv.encode(KEY_LOCKED_RULE_ID, info.ruleId)
        } else {
            mmkv.removeValueForKey(KEY_LOCKED_RULE_ID)
        }
        mmkv.encode(KEY_TAG_NAME, info.tagName)
        mmkv.encode(KEY_DISPLAY_VERSION, info.displayVersion)
        mmkv.encode(KEY_REQUIRED_VERSION_CODE, info.requiredVersionCode ?: -1)
        val array = JSONArray()
        info.changelogBullets.forEach { array.put(it) }
        mmkv.encode(KEY_CHANGELOG_JSON, array.toString())
        mmkv.encode(KEY_ASSET_NAME, info.assetName)
        mmkv.encode(KEY_DOWNLOAD_URL, info.downloadUrl)
        mmkv.encode(KEY_ASSET_SIZE_BYTES, info.assetSizeBytes)
        mmkv.encode(KEY_EXPECTED_SHA256, info.expectedSha256Hex.orEmpty())
        mmkv.sync()
    }

    private fun readCachedReleaseInfo(mmkv: MMKV): UpdateReleaseInfo? {
        val tagName = mmkv.decodeString(KEY_TAG_NAME, "").orEmpty()
        val downloadUrl = mmkv.decodeString(KEY_DOWNLOAD_URL, "").orEmpty()
        if (tagName.isBlank() || !AppUpdateUtils.isAllowedGitHubHttpsUrl(downloadUrl)) return null
        val bullets = mutableListOf<String>()
        val rawBullets = mmkv.decodeString(KEY_CHANGELOG_JSON, "[]").orEmpty()
        runCatching {
            val arr = JSONArray(rawBullets)
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "").trim()
                if (item.isNotEmpty()) bullets += item
            }
        }
        val lockedScope = mmkv.decodeString(KEY_LOCKED_SCOPE, UpdateReleaseInfo.SCOPE_ALL)
            ?.takeIf { it == UpdateReleaseInfo.SCOPE_ALL || it == UpdateReleaseInfo.SCOPE_USER }
            ?: UpdateReleaseInfo.SCOPE_ALL
        return UpdateReleaseInfo(
            tagName = tagName,
            displayVersion = mmkv.decodeString(KEY_DISPLAY_VERSION, "")
                ?.takeIf { it.isNotBlank() } ?: AppUpdateUtils.formatDisplayVersion(tagName),
            requiredVersionCode = mmkv.decodeInt(KEY_REQUIRED_VERSION_CODE, -1).takeIf { it > 0 },
            changelogBullets = bullets,
            assetName = mmkv.decodeString(KEY_ASSET_NAME, "").orEmpty(),
            downloadUrl = downloadUrl,
            assetSizeBytes = mmkv.decodeLong(KEY_ASSET_SIZE_BYTES, 0L).coerceAtLeast(0L),
            expectedSha256Hex = mmkv.decodeString(KEY_EXPECTED_SHA256, "")
                ?.takeIf { it.isNotBlank() },
            targetScope = lockedScope,
            targetEmail = mmkv.decodeString(KEY_LOCKED_TARGET_EMAIL, "")
                ?.takeIf { it.isNotBlank() },
            ruleId = mmkv.decodeLong(KEY_LOCKED_RULE_ID, -1L).takeIf { it > 0L },
        )
    }

    private fun clearPendingApkMetadata(mmkv: MMKV) {
        mmkv.removeValueForKey(KEY_PENDING_APK_PATH)
        mmkv.removeValueForKey(KEY_PENDING_APK_VERSION_CODE)
        mmkv.removeValueForKey(KEY_PENDING_APK_SHA256)
        mmkv.removeValueForKey(KEY_PENDING_AUTO_INSTALL)
    }

    private fun clearLockAndPending(mmkv: MMKV, deleteFiles: Boolean) {
        mmkv.encode(KEY_LOCKED, false)
        mmkv.removeValueForKey(KEY_LOCKED_SCOPE)
        mmkv.removeValueForKey(KEY_LOCKED_TARGET_EMAIL)
        mmkv.removeValueForKey(KEY_LOCKED_RULE_ID)
        mmkv.removeValueForKey(KEY_TAG_NAME)
        mmkv.removeValueForKey(KEY_DISPLAY_VERSION)
        mmkv.removeValueForKey(KEY_REQUIRED_VERSION_CODE)
        mmkv.removeValueForKey(KEY_CHANGELOG_JSON)
        mmkv.removeValueForKey(KEY_ASSET_NAME)
        mmkv.removeValueForKey(KEY_DOWNLOAD_URL)
        mmkv.removeValueForKey(KEY_ASSET_SIZE_BYTES)
        mmkv.removeValueForKey(KEY_EXPECTED_SHA256)
        if (deleteFiles) {
            mmkv.decodeString(KEY_PENDING_APK_PATH, "")?.takeIf { it.isNotBlank() }?.let {
                runCatching { File(it).delete() }
            }
        }
        clearPendingApkMetadata(mmkv)
        mmkv.sync()
    }
}
