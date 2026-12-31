package com.myintplus.update

data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val digest: String?,
)

data class UpdateReleaseInfo(
    val tagName: String,
    val displayVersion: String,
    val requiredVersionCode: Int?,
    val changelogBullets: List<String>,
    val assetName: String,
    val downloadUrl: String,
    val assetSizeBytes: Long,
    val expectedSha256Hex: String?,
    val targetScope: String = SCOPE_ALL,
    val targetEmail: String? = null,
    val ruleId: Long? = null,
    val adminMessageTitle: String? = null,
    val adminMessage: String? = null,
) {
    companion object {
        const val SCOPE_ALL = "all"
        const val SCOPE_USER = "user"
    }
}

data class ForcedUpdateRule(
    val id: Long,
    val targetScope: String,
    val targetEmail: String?,
    val minVersionCode: Int,
    val targetVersionName: String,
    val apkUrl: String,
    val apkSizeBytes: Long?,
    val sha256Digest: String?,
    val changelog: String?,
    val excludeAdmins: Boolean,
    val isActive: Boolean,
    val createdBy: String?,
    val updatedAt: String?,
    val adminMessageTitle: String? = null,
    val adminMessage: String? = null,
)

data class ForcedUpdateExemption(
    val id: Long,
    val targetEmail: String,
    val exemptUpToVersionCode: Int?,
    val isActive: Boolean,
    val createdBy: String?,
    val updatedAt: String?,
)

data class AdminGitHubReleaseDraft(
    val tagName: String,
    val versionName: String,
    val versionCode: Int?,
    val apkName: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val sha256Digest: String?,
    val changelogBullets: List<String>,
    val warningMessage: String? = null,
    val canSend: Boolean = true,
)

sealed interface DigestParseResult {
    data object None : DigestParseResult
    data class ValidSha256(val hexLower: String) : DigestParseResult
    data class Invalid(val reason: String) : DigestParseResult
}

sealed interface ReleaseEvaluation {
    data class MandatoryUpdate(val info: UpdateReleaseInfo) : ReleaseEvaluation
    data object UpToDate : ReleaseEvaluation
    data object IgnoredPrereleaseOrDraft : ReleaseEvaluation
    data object NoValidApkAsset : ReleaseEvaluation
    data class InvalidDigest(val reason: String) : ReleaseEvaluation
}

sealed interface UpdateUiState {
    data object Hidden : UpdateUiState

    data class Required(
        val info: UpdateReleaseInfo,
        val hasVerifiedPendingApk: Boolean = false,
    ) : UpdateUiState

    data class Downloading(
        val info: UpdateReleaseInfo,
        val progressPercent: Int?,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : UpdateUiState

    data class Installing(
        val info: UpdateReleaseInfo,
    ) : UpdateUiState

    data class AwaitingInstallPermission(
        val info: UpdateReleaseInfo,
    ) : UpdateUiState

    data class Error(
        val info: UpdateReleaseInfo,
        val message: String,
        val canRetryInstallOnly: Boolean = false,
    ) : UpdateUiState
}
