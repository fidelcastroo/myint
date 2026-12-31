package com.myintplus.update

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.util.Locale

data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: String? = null,
) : Comparable<SemanticVersion> {
    override fun compareTo(other: SemanticVersion): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        if (preRelease == other.preRelease) return 0
        if (preRelease.isNullOrEmpty()) return 1
        if (other.preRelease.isNullOrEmpty()) return -1

        val leftParts = preRelease.split(".")
        val rightParts = other.preRelease.split(".")
        val count = minOf(leftParts.size, rightParts.size)
        for (i in 0 until count) {
            val l = leftParts[i]
            val r = rightParts[i]
            if (l == r) continue
            val lNum = l.toLongOrNull()
            val rNum = r.toLongOrNull()
            return when {
                lNum != null && rNum != null -> lNum.compareTo(rNum)
                lNum != null -> -1
                rNum != null -> 1
                else -> l.compareTo(r)
            }
        }
        return leftParts.size.compareTo(rightParts.size)
    }
}

data class ParsedEmailList(
    val validEmails: List<String>,
    val invalidTokens: List<String>,
)

enum class UpdateCheckDecision {
    CLEAR_SIGNED_OUT,
    CLEAR_ADMIN,
    CHECK_REMOTE,
}

data class AdminVersionWarnings(
    val sameTagAsInstalled: Boolean,
    val codeNotNewerThanInstalled: Boolean,
    val codeMismatchWithGitHub: Boolean,
)

object AppUpdateUtils {

    private val SEMVER_REGEX = Regex("""^[vV]?(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$""")
    private val EMAIL_REGEX = Regex("""^[^@\s]+@[^@\s]+\.[^@\s]+$""")
    private val EMAIL_SPLIT_REGEX = Regex("""[\s,;]+""")

    // Tolerates Markdown bold/underscores such as "**versionCode:** 248" or "version_code = 248".
    private val VERSION_CODE_REGEX = Regex(
        """(?i)(?:^|[\s*`_])version_?code[\s*`_]*[:=][\s*`_]*(\d+)"""
    )

    private val ALLOWED_EXACT_HOSTS = setOf(
        "github.com",
        "api.github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "raw.githubusercontent.com",
    )

    private val BULLET_PREFIX_REGEX = Regex("""^\s*(?:[-*•]|\d+[.)])\s+""")
    private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]+)]\([^)]+\)""")
    private val INLINE_MARKDOWN_REGEX = Regex("""(\*\*|__|`)""")

    fun normalizeEmail(raw: String?): String = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()

    fun isValidEmailAddress(raw: String?): Boolean {
        val norm = normalizeEmail(raw)
        return norm.isNotEmpty() && EMAIL_REGEX.matches(norm)
    }

    fun parseAndValidateEmailList(rawInput: String?): ParsedEmailList {
        if (rawInput.isNullOrBlank()) return ParsedEmailList(emptyList(), emptyList())
        val valid = LinkedHashSet<String>()
        val invalid = LinkedHashSet<String>()
        rawInput.split(EMAIL_SPLIT_REGEX)
            .map { normalizeEmail(it) }
            .filter { it.isNotEmpty() }
            .forEach { token ->
                if (EMAIL_REGEX.matches(token)) valid += token else invalid += token
            }
        return ParsedEmailList(valid.toList(), invalid.toList())
    }

    /**
     * Always clears any cached mandatory update lock on sign-out so the login screen
     * and admin recovery are never blocked when no account is signed in.
     */
    fun shouldClearLockOnSignOut(@Suppress("UNUSED_PARAMETER") lockedScope: String?): Boolean = true

    fun decideUpdateCheck(userEmail: String?, isVerifiedAdmin: Boolean): UpdateCheckDecision {
        val clean = normalizeEmail(userEmail)
        if (clean.isEmpty()) return UpdateCheckDecision.CLEAR_SIGNED_OUT
        if (isVerifiedAdmin) return UpdateCheckDecision.CLEAR_ADMIN
        return UpdateCheckDecision.CHECK_REMOTE
    }

    fun shouldLockForVersion(requiredVersionCode: Int, currentVersionCode: Int): Boolean {
        return requiredVersionCode > 0 && currentVersionCode < requiredVersionCode
    }

    fun shouldKeepLockOnAppReopen(
        userEmail: String?,
        isVerifiedAdmin: Boolean,
        lockedVersionCode: Int,
        currentVersionCode: Int,
    ): Boolean {
        if (decideUpdateCheck(userEmail, isVerifiedAdmin) != UpdateCheckDecision.CHECK_REMOTE) {
            return false
        }
        return shouldLockForVersion(lockedVersionCode, currentVersionCode)
    }

    fun shouldSkipCheckForCooldown(
        force: Boolean,
        lastCheckAtMs: Long,
        nowMs: Long,
        cooldownMs: Long,
    ): Boolean {
        if (force) return false
        return lastCheckAtMs > 0L && (nowMs - lastCheckAtMs) in 0 until cooldownMs
    }

    fun shouldShowVersionCodesInCard(
        currentVersionName: String,
        targetVersionName: String,
    ): Boolean {
        val cur = formatDisplayVersion(currentVersionName)
        val target = formatDisplayVersion(targetVersionName)
        return cur.isNotEmpty() && cur.equals(target, ignoreCase = true)
    }

    fun formatVersionWithCode(versionName: String, versionCode: Int?): String {
        val clean = formatDisplayVersion(versionName)
        return if (versionCode != null && versionCode > 0) "$clean ($versionCode)" else clean
    }

    fun evaluateAdminVersionWarnings(
        installedVersionName: String,
        installedVersionCode: Int,
        enteredTagName: String,
        enteredMinVersionCode: Int?,
        githubDraftVersionCode: Int?,
    ): AdminVersionWarnings {
        val cleanEntered = formatDisplayVersion(enteredTagName)
        val cleanInstalled = formatDisplayVersion(installedVersionName)
        val sameTag = cleanEntered.isNotEmpty() &&
            cleanEntered.equals(cleanInstalled, ignoreCase = true)
        val codeNotNewer = enteredMinVersionCode != null &&
            enteredMinVersionCode > 0 &&
            enteredMinVersionCode <= installedVersionCode
        val codeMismatch = enteredMinVersionCode != null &&
            enteredMinVersionCode > 0 &&
            githubDraftVersionCode != null &&
            githubDraftVersionCode > 0 &&
            enteredMinVersionCode != githubDraftVersionCode
        return AdminVersionWarnings(
            sameTagAsInstalled = sameTag,
            codeNotNewerThanInstalled = codeNotNewer,
            codeMismatchWithGitHub = codeMismatch,
        )
    }

    fun parseSemanticVersion(raw: String?): SemanticVersion? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val match = SEMVER_REGEX.matchEntire(trimmed) ?: return null
        val major = match.groupValues[1].toIntOrNull() ?: return null
        val minor = match.groupValues[2].toIntOrNull() ?: return null
        val patch = match.groupValues[3].toIntOrNull() ?: return null
        val pre = match.groupValues[4].takeIf { it.isNotBlank() }
        return SemanticVersion(major, minor, patch, pre)
    }

    fun formatDisplayVersion(tagName: String): String {
        val trimmed = tagName.trim()
        return if (trimmed.startsWith("v", ignoreCase = true) && trimmed.length > 1 && trimmed[1].isDigit()) {
            trimmed.substring(1)
        } else {
            trimmed
        }
    }

    fun parseVersionCodeFromBody(body: String?): Int? {
        if (body.isNullOrBlank()) return null
        var lastMatch: Int? = null
        body.lineSequence().forEach { line ->
            val match = VERSION_CODE_REGEX.find(line) ?: return@forEach
            val parsed = match.groupValues[1].toIntOrNull()
            if (parsed != null && parsed > 0) {
                lastMatch = parsed
            }
        }
        return lastMatch
    }

    fun parseChangelogBullets(body: String?, maxItems: Int = 3): List<String> {
        if (body.isNullOrBlank() || maxItems <= 0) return emptyList()
        val bullets = mutableListOf<String>()
        for (rawLine in body.lineSequence()) {
            if (bullets.size >= maxItems) break
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (VERSION_CODE_REGEX.containsMatchIn(line)) continue
            val cleaned = line
                .replaceFirst(BULLET_PREFIX_REGEX, "")
                .let { MARKDOWN_LINK_REGEX.replace(it, "$1") }
                .let { INLINE_MARKDOWN_REGEX.replace(it, "") }
                .trim()
            val hasBullet = BULLET_PREFIX_REGEX.containsMatchIn(line)
            if (hasBullet && cleaned.isNotEmpty() && bullets.none { it.equals(cleaned, ignoreCase = true) }) {
                bullets += cleaned
            }
        }
        if (bullets.isEmpty()) {
            for (rawLine in body.lineSequence()) {
                if (bullets.size >= maxItems) break
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                if (VERSION_CODE_REGEX.containsMatchIn(line)) continue
                val cleaned = INLINE_MARKDOWN_REGEX.replace(MARKDOWN_LINK_REGEX.replace(line, "$1"), "").trim()
                if (cleaned.isNotEmpty() && bullets.none { it.equals(cleaned, ignoreCase = true) }) {
                    bullets += cleaned
                }
            }
        }
        return bullets
    }

    fun partitionAdminAndTargetEmails(
        emails: List<String>,
        isAdminEmail: (String) -> Boolean,
    ): Pair<List<String>, List<String>> {
        val allowed = LinkedHashSet<String>()
        val skippedAdmins = LinkedHashSet<String>()
        emails.map(::normalizeEmail)
            .filter(::isValidEmailAddress)
            .forEach { email ->
                if (isAdminEmail(email)) {
                    skippedAdmins += email
                } else {
                    allowed += email
                }
            }
        return allowed.toList() to skippedAdmins.toList()
    }

    fun isRuleCoveredByExemption(
        minVersionCode: Int,
        exemption: ForcedUpdateExemption?,
    ): Boolean {
        if (exemption == null || !exemption.isActive) return false
        val cap = exemption.exemptUpToVersionCode ?: return true
        return minVersionCode <= cap
    }

    /**
     * Parses admin-supplied changelog lines without capping count and without fallback items.
     * Returns an empty list for null, empty, or whitespace-only inputs.
     */
    const val ADMIN_MESSAGE_MAX_LENGTH: Int = 300

    fun normalizeAdminMessage(raw: String?): String? {
        val cleaned = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (cleaned.length > ADMIN_MESSAGE_MAX_LENGTH) {
            cleaned.substring(0, ADMIN_MESSAGE_MAX_LENGTH).trimEnd()
        } else {
            cleaned
        }
    }

    fun normalizeAdminMessageTitle(raw: String?): String? =
        raw?.trim()?.takeIf { it.isNotEmpty() }

    fun hasAdminMessage(title: String?, body: String?): Boolean =
        !title.isNullOrBlank() || !body.isNullOrBlank()

    fun parseChangelog(rawChangelog: String?): List<String> {
        if (rawChangelog.isNullOrBlank()) return emptyList()
        return rawChangelog.lineSequence()
            .map { line ->
                line.trim()
                    .replaceFirst(BULLET_PREFIX_REGEX, "")
                    .trim()
            }
            .filter { it.isNotEmpty() }
            .toList()
    }

    /**
     * Joins dynamic admin feature input boxes into a newline-separated changelog string.
     * Blank boxes are skipped; returns null when all boxes are empty.
     */
    fun joinChangelogBoxes(boxes: List<String>): String? {
        val cleaned = boxes.map { it.trim() }.filter { it.isNotEmpty() }
        return if (cleaned.isEmpty()) null else cleaned.joinToString("\n")
    }

    fun formatChangelogForStorage(bullets: List<String>): String? = joinChangelogBoxes(bullets)

    fun parseDigestSha256(rawDigest: String?): DigestParseResult {
        val trimmed = rawDigest?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) {
            return DigestParseResult.None
        }
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx <= 0) {
            return if (trimmed.length == 64 && trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                DigestParseResult.ValidSha256(trimmed.lowercase(Locale.ROOT))
            } else {
                DigestParseResult.Invalid("Bilinmeyen digest bicimi")
            }
        }
        val algo = trimmed.substring(0, colonIdx).lowercase(Locale.ROOT)
        val value = trimmed.substring(colonIdx + 1).trim().lowercase(Locale.ROOT)
        if (algo != "sha256") {
            return DigestParseResult.Invalid("Desteklenmeyen ozet algoritmasi: $algo")
        }
        if (value.length != 64 || !value.all { it in '0'..'9' || it in 'a'..'f' }) {
            return DigestParseResult.Invalid("Gecersiz SHA-256 ozet degeri")
        }
        return DigestParseResult.ValidSha256(value)
    }

    fun isAllowedGitHubHttpsUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (!uri.rawUserInfo.isNullOrEmpty()) return false
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        if (host in ALLOWED_EXACT_HOSTS) return true
        return host.endsWith(".githubusercontent.com") || host.endsWith(".github.com")
    }

    fun isGitHubApiHost(url: String?): Boolean {
        val uri = runCatching { URI(url?.trim().orEmpty()) }.getOrNull() ?: return false
        return uri.host?.lowercase(Locale.ROOT) == "api.github.com"
    }

    fun resolveRedirectUrl(currentUrl: String, locationHeader: String?): String? {
        if (locationHeader.isNullOrBlank()) return null
        val resolved = runCatching {
            URI(currentUrl).resolve(locationHeader.trim()).toString()
        }.getOrNull() ?: return null
        return resolved.takeIf { isAllowedGitHubHttpsUrl(it) }
    }

    fun selectBestApkAsset(
        assets: List<ReleaseAsset>,
        tagName: String,
        supportedAbis: List<String>,
    ): ReleaseAsset? {
        val candidates = assets.filter { asset ->
            val lowerName = asset.name.lowercase(Locale.ROOT)
            val pathPart = asset.downloadUrl.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
            isAllowedGitHubHttpsUrl(asset.downloadUrl) &&
                (lowerName.endsWith(".apk") || pathPart.endsWith(".apk")) &&
                !lowerName.contains("androidtest") &&
                !lowerName.contains("unsigned")
        }
        if (candidates.isEmpty()) return null

        val normalizedTag = tagName.trim().lowercase(Locale.ROOT)
        candidates.firstOrNull { it.name.lowercase(Locale.ROOT) == "myint-$normalizedTag-debug.apk" }
            ?.let { return it }
        candidates.firstOrNull { it.name.lowercase(Locale.ROOT) == "myint-$normalizedTag.apk" }
            ?.let { return it }

        for (abi in supportedAbis) {
            val lowerAbi = abi.lowercase(Locale.ROOT)
            candidates.firstOrNull { it.name.lowercase(Locale.ROOT).contains(lowerAbi) }
                ?.let { return it }
        }

        val knownAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        candidates.firstOrNull { asset ->
            val n = asset.name.lowercase(Locale.ROOT)
            n.contains("debug") && knownAbis.none { n.contains(it) }
        }?.let { return it }

        return candidates.minByOrNull { it.name.lowercase(Locale.ROOT) }
    }

    fun isUpdateRequired(
        requiredVersionCode: Int?,
        latestTagName: String,
        currentVersionCode: Int,
        currentVersionName: String,
    ): Boolean {
        if (requiredVersionCode != null && requiredVersionCode > 0) {
            return requiredVersionCode > currentVersionCode
        }
        val latestSemver = parseSemanticVersion(latestTagName) ?: return false
        val currentSemver = parseSemanticVersion(currentVersionName) ?: return false
        return latestSemver > currentSemver
    }

    fun ruleToReleaseInfo(rule: ForcedUpdateRule): UpdateReleaseInfo? {
        if (!rule.isActive || rule.minVersionCode <= 0) return null
        if (!isAllowedGitHubHttpsUrl(rule.apkUrl)) return null
        val digestHex = when (val parsed = parseDigestSha256(rule.sha256Digest)) {
            DigestParseResult.None -> null
            is DigestParseResult.ValidSha256 -> parsed.hexLower
            is DigestParseResult.Invalid -> return null
        }
        val cleanVersion = formatDisplayVersion(rule.targetVersionName)
        val tagName = if (cleanVersion.startsWith("v", ignoreCase = true)) cleanVersion else "v$cleanVersion"
        val assetName = rule.apkUrl.substringBefore('?').substringAfterLast('/').ifBlank {
            "myint-$tagName-debug.apk"
        }
        return UpdateReleaseInfo(
            tagName = tagName,
            displayVersion = cleanVersion,
            requiredVersionCode = rule.minVersionCode,
            changelogBullets = parseChangelog(rule.changelog),
            assetName = assetName,
            downloadUrl = rule.apkUrl.trim(),
            assetSizeBytes = (rule.apkSizeBytes ?: 0L).coerceAtLeast(0L),
            expectedSha256Hex = digestHex,
            targetScope = if (rule.targetScope == UpdateReleaseInfo.SCOPE_USER) {
                UpdateReleaseInfo.SCOPE_USER
            } else {
                UpdateReleaseInfo.SCOPE_ALL
            },
            targetEmail = rule.targetEmail?.let(::normalizeEmail)?.takeIf { it.isNotEmpty() },
            ruleId = rule.id,
            adminMessageTitle = normalizeAdminMessageTitle(rule.adminMessageTitle),
            adminMessage = normalizeAdminMessage(rule.adminMessage),
        )
    }

    private fun JsonObject.optStringOrEmpty(key: String): String {
        val el = get(key) ?: return ""
        return if (el.isJsonNull || !el.isJsonPrimitive) "" else el.asString.orEmpty()
    }

    private fun JsonObject.optStringOrNull(key: String): String? {
        val el = get(key) ?: return null
        if (el.isJsonNull || !el.isJsonPrimitive) return null
        return el.asString?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.optBooleanOrDefault(key: String, defaultValue: Boolean): Boolean {
        val el = get(key) ?: return defaultValue
        return if (el.isJsonNull || !el.isJsonPrimitive) defaultValue else runCatching { el.asBoolean }.getOrDefault(defaultValue)
    }

    private fun JsonObject.optIntOrDefault(key: String, defaultValue: Int): Int {
        val el = get(key) ?: return defaultValue
        return if (el.isJsonNull || !el.isJsonPrimitive) defaultValue else runCatching { el.asInt }.getOrDefault(defaultValue)
    }

    private fun JsonObject.optLongOrDefault(key: String, defaultValue: Long): Long {
        val el = get(key) ?: return defaultValue
        return if (el.isJsonNull || !el.isJsonPrimitive) defaultValue else runCatching { el.asLong }.getOrDefault(defaultValue)
    }

    fun parseForcedUpdateRulesArrayJson(jsonText: String): List<ForcedUpdateRule> {
        val root = runCatching { JsonParser.parseString(jsonText.ifBlank { "[]" }) }.getOrNull() ?: return emptyList()
        val arr = if (root.isJsonArray) root.asJsonArray else return emptyList()
        val out = mutableListOf<ForcedUpdateRule>()
        for (element in arr) {
            if (!element.isJsonObject) continue
            val obj = element.asJsonObject
            val id = obj.optLongOrDefault("id", -1L)
            val scope = obj.optStringOrEmpty("target_scope").trim().lowercase(Locale.ROOT)
            val minVersionCode = obj.optIntOrDefault("min_version_code", -1)
            val targetVersionName = obj.optStringOrEmpty("target_version_name").trim()
            val apkUrl = obj.optStringOrEmpty("apk_url").trim()
            if (id <= 0L || (scope != "all" && scope != "user") || minVersionCode <= 0 || targetVersionName.isEmpty() || apkUrl.isEmpty()) {
                continue
            }
            out += ForcedUpdateRule(
                id = id,
                targetScope = scope,
                targetEmail = obj.optStringOrNull("target_email")?.let(::normalizeEmail)?.takeIf { it.isNotEmpty() },
                minVersionCode = minVersionCode,
                targetVersionName = targetVersionName,
                apkUrl = apkUrl,
                apkSizeBytes = obj.optLongOrDefault("apk_size_bytes", 0L).takeIf { it > 0L },
                sha256Digest = obj.optStringOrNull("sha256_digest"),
                changelog = obj.optStringOrNull("changelog"),
                excludeAdmins = obj.optBooleanOrDefault("exclude_admins", false),
                isActive = obj.optBooleanOrDefault("is_active", true),
                createdBy = obj.optStringOrNull("created_by"),
                updatedAt = obj.optStringOrNull("updated_at"),
                adminMessageTitle = normalizeAdminMessageTitle(obj.optStringOrNull("admin_message_title")),
                adminMessage = normalizeAdminMessage(obj.optStringOrNull("admin_message")),
            )
        }
        return out
    }

    fun parseForcedUpdateExemptionsArrayJson(jsonText: String): List<ForcedUpdateExemption> {
        val root = runCatching { JsonParser.parseString(jsonText.ifBlank { "[]" }) }.getOrNull() ?: return emptyList()
        val arr = if (root.isJsonArray) root.asJsonArray else return emptyList()
        val out = mutableListOf<ForcedUpdateExemption>()
        for (element in arr) {
            if (!element.isJsonObject) continue
            val obj = element.asJsonObject
            val id = obj.optLongOrDefault("id", -1L)
            val targetEmail = obj.optStringOrNull("target_email")?.let(::normalizeEmail).orEmpty()
            if (id <= 0L || targetEmail.isEmpty()) continue
            val capRaw = obj.get("exempt_up_to_version_code")
            val cap = if (capRaw == null || capRaw.isJsonNull || !capRaw.isJsonPrimitive) {
                null
            } else {
                runCatching { capRaw.asInt }.getOrNull()?.takeIf { it > 0 }
            }
            out += ForcedUpdateExemption(
                id = id,
                targetEmail = targetEmail,
                exemptUpToVersionCode = cap,
                isActive = obj.optBooleanOrDefault("is_active", true),
                createdBy = obj.optStringOrNull("created_by"),
                updatedAt = obj.optStringOrNull("updated_at"),
            )
        }
        return out
    }

    private fun parseReleaseAssets(assetsJson: JsonArray?): List<ReleaseAsset> {
        if (assetsJson == null) return emptyList()
        val assets = mutableListOf<ReleaseAsset>()
        for (element in assetsJson) {
            if (!element.isJsonObject) continue
            val item = element.asJsonObject
            val name = item.optStringOrEmpty("name").trim()
            val url = item.optStringOrEmpty("browser_download_url").trim()
            val size = item.optLongOrDefault("size", 0L).coerceAtLeast(0L)
            val digest = item.optStringOrNull("digest")
            if (name.isNotEmpty() && url.isNotEmpty()) {
                assets += ReleaseAsset(name, url, size, digest)
            }
        }
        return assets
    }

    fun parseAdminGitHubReleaseDraft(
        jsonText: String,
        supportedAbis: List<String>,
    ): AdminGitHubReleaseDraft {
        val root = JsonParser.parseString(jsonText).asJsonObject
        val isDraft = root.optBooleanOrDefault("draft", false)
        val isPrerelease = root.optBooleanOrDefault("prerelease", false)
        val tagName = root.optStringOrEmpty("tag_name").trim()
        val body = root.optStringOrEmpty("body")
        val parsedCode = parseVersionCodeFromBody(body)
        // Admin Panel feature boxes are never auto-filled from GitHub release notes.
        val bullets = emptyList<String>()

        val assetsJson = root.get("assets")?.takeIf { it.isJsonArray }?.asJsonArray
        val selected = selectBestApkAsset(parseReleaseAssets(assetsJson), tagName, supportedAbis)

        val warning = when {
            isDraft -> "Son sürüm taslak (draft) durumunda olduğu için gönderilemez."
            isPrerelease -> "Son sürüm ön-sürüm (prerelease) olarak işaretli olduğu için gönderilemez."
            selected == null -> "Bu Release içinde geçerli HTTPS .apk dosyası bulunamadı."
            else -> null
        }

        val cleanDigest = selected?.digest?.let { raw ->
            when (val res = parseDigestSha256(raw)) {
                DigestParseResult.None -> null
                is DigestParseResult.ValidSha256 -> "sha256:${res.hexLower}"
                is DigestParseResult.Invalid -> raw
            }
        }

        return AdminGitHubReleaseDraft(
            tagName = tagName,
            versionName = formatDisplayVersion(tagName),
            versionCode = parsedCode,
            apkName = selected?.name.orEmpty(),
            apkUrl = selected?.downloadUrl.orEmpty(),
            apkSizeBytes = selected?.sizeBytes ?: 0L,
            sha256Digest = cleanDigest,
            changelogBullets = bullets,
            warningMessage = warning,
            canSend = warning == null,
        )
    }

    fun evaluateLatestReleaseJson(
        jsonText: String,
        currentVersionCode: Int,
        currentVersionName: String,
        supportedAbis: List<String>,
    ): ReleaseEvaluation {
        val root = JsonParser.parseString(jsonText).asJsonObject
        if (root.optBooleanOrDefault("draft", false) || root.optBooleanOrDefault("prerelease", false)) {
            return ReleaseEvaluation.IgnoredPrereleaseOrDraft
        }
        val tagName = root.optStringOrEmpty("tag_name").trim()
        if (tagName.isEmpty()) return ReleaseEvaluation.UpToDate
        val body = root.optStringOrEmpty("body")
        val requiredVersionCode = parseVersionCodeFromBody(body)
        val assetsJson = root.get("assets")?.takeIf { it.isJsonArray }?.asJsonArray
        val selectedAsset = selectBestApkAsset(parseReleaseAssets(assetsJson), tagName, supportedAbis)
            ?: return ReleaseEvaluation.NoValidApkAsset
        val expectedSha256 = when (val digestResult = parseDigestSha256(selectedAsset.digest)) {
            DigestParseResult.None -> null
            is DigestParseResult.ValidSha256 -> digestResult.hexLower
            is DigestParseResult.Invalid -> return ReleaseEvaluation.InvalidDigest(digestResult.reason)
        }
        if (!isUpdateRequired(requiredVersionCode, tagName, currentVersionCode, currentVersionName)) {
            return ReleaseEvaluation.UpToDate
        }
        return ReleaseEvaluation.MandatoryUpdate(
            UpdateReleaseInfo(
                tagName = tagName,
                displayVersion = formatDisplayVersion(tagName),
                requiredVersionCode = requiredVersionCode,
                changelogBullets = parseChangelogBullets(body, maxItems = 3),
                assetName = selectedAsset.name,
                downloadUrl = selectedAsset.downloadUrl,
                assetSizeBytes = selectedAsset.sizeBytes,
                expectedSha256Hex = expectedSha256,
            )
        )
    }
}
