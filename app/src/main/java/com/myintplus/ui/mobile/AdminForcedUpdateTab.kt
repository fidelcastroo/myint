package com.myintplus.ui.mobile

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.myintplus.BuildConfig
import com.myintplus.R
import com.myintplus.dto.AppUserItem
import com.myintplus.extension.toast
import com.myintplus.extension.toastError
import com.myintplus.handler.AdminPrivacy
import com.myintplus.ui.mobile.compose.IosGray
import com.myintplus.ui.mobile.compose.IosRed
import com.myintplus.ui.mobile.compose.IosSeparatorDark
import com.myintplus.ui.mobile.compose.LocalMyintThemeStyle
import com.myintplus.update.AppUpdateManager
import com.myintplus.update.AppUpdateUtils
import com.myintplus.update.DigestParseResult
import com.myintplus.update.ForcedUpdateExemption
import com.myintplus.update.ForcedUpdateRpcResult
import com.myintplus.update.ForcedUpdateRule
import com.myintplus.update.SupabaseForcedUpdateApi
import com.myintplus.update.UpdateReleaseInfo
import kotlinx.coroutines.launch

private const val GITHUB_RELEASES_LATEST_WEB_URL =
    "https://github.com/fidelcastroo/myint/releases/latest"

private val AmberAccent = Color(0xFFF5B841)
private val AmberContainer = Color(0xFF231B0B)
private val InfoBlue = Color(0xFF60A5FA)
private val InfoContainer = Color(0xFF0E1A2B)
private val AdminMessageCardBg = Color(0xFF09111E)
private val AdminMessagePreviewBg = Color(0xFF0F2039)
private val AdminMessageBorder = Color(0xFF1D4E89)
private val AdminMessageLabelBlue = Color(0xFF4CA3FF)
private val BrandBlue = Color(0xFF2F6BFF)
private val BrandPurple = Color(0xFF7B3EFF)
private val SurfaceCardDark = Color(0xFF101218)

private data class ValidatedDraftForm(
    val versionName: String,
    val versionCode: Int,
    val apkUrl: String,
    val apkSizeBytes: Long?,
    val sha256Digest: String?,
    val changelog: String?,
    val adminMessageTitle: String?,
    val adminMessage: String?,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdminForcedUpdateTab(
    signedInEmail: String,
    members: List<AppUserItem>,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val themeStyle = LocalMyintThemeStyle.current

    var versionName by remember { mutableStateOf("") }
    var versionCodeText by remember { mutableStateOf("") }
    var apkUrl by remember { mutableStateOf("") }
    var apkSizeText by remember { mutableStateOf("") }
    var sha256Text by remember { mutableStateOf("") }

    var adminMessageTitle by remember { mutableStateOf("") }
    var adminMessageText by remember { mutableStateOf("") }

    // Dynamic unlimited feature boxes; never auto-filled from GitHub release notes.
    val featureBoxes = remember { mutableStateListOf("") }

    var githubWarning by remember { mutableStateOf<String?>(null) }
    var githubDraftVersionCode by remember { mutableStateOf<Int?>(null) }
    var githubBlockedByState by remember { mutableStateOf(false) }
    var isFetchingGitHub by remember { mutableStateOf(false) }
    var githubFetchError by remember { mutableStateOf<String?>(null) }

    var targetEmailsInput by remember { mutableStateOf("") }
    var selectedMemberEmails by remember { mutableStateOf(setOf<String>()) }
    var sendUsersInfo by remember { mutableStateOf<String?>(null) }

    var exemptEmailsInput by remember { mutableStateOf("") }
    var selectedExemptMembers by remember { mutableStateOf(setOf<String>()) }
    var exemptFutureVersions by remember { mutableStateOf(false) }
    var exemptError by remember { mutableStateOf<String?>(null) }

    var isSubmitting by remember { mutableStateOf(false) }
    var isLoadingRules by remember { mutableStateOf(false) }
    var isLoadingExemptions by remember { mutableStateOf(false) }
    var activeRules by remember { mutableStateOf<List<ForcedUpdateRule>>(emptyList()) }
    var activeExemptions by remember { mutableStateOf<List<ForcedUpdateExemption>>(emptyList()) }
    var missingSchemaBanner by remember { mutableStateOf<String?>(null) }
    var rulesError by remember { mutableStateOf<String?>(null) }
    var exemptionsError by remember { mutableStateOf<String?>(null) }
    var formError by remember { mutableStateOf<String?>(null) }

    var pendingAllConfirm by remember { mutableStateOf<ValidatedDraftForm?>(null) }
    var pendingRevokeRule by remember { mutableStateOf<ForcedUpdateRule?>(null) }
    var pendingRevokeAllConfirm by remember { mutableStateOf(false) }
    var pendingRemoveExemption by remember { mutableStateOf<ForcedUpdateExemption?>(null) }

    // Admin account is always excluded from targeting and quick selection.
    val selectableMembers = remember(members) {
        members
            .filter { it.email.isNotBlank() && !AdminPrivacy.isOwnAdminEmail(it.email) }
            .distinctBy { AppUpdateUtils.normalizeEmail(it.email) }
            .sortedBy { AppUpdateUtils.normalizeEmail(it.email) }
    }

    fun loadActiveRules() {
        if (isLoadingRules) return
        scope.launch {
            isLoadingRules = true
            rulesError = null
            when (val res = SupabaseForcedUpdateApi.adminGetRules(signedInEmail)) {
                is ForcedUpdateRpcResult.Success -> {
                    missingSchemaBanner = null
                    activeRules = res.data.filter { it.isActive }
                }
                is ForcedUpdateRpcResult.MissingSchema -> {
                    missingSchemaBanner = res.message
                    activeRules = emptyList()
                }
                is ForcedUpdateRpcResult.Error -> {
                    rulesError = res.message
                }
            }
            isLoadingRules = false
        }
    }

    fun loadActiveExemptions() {
        if (isLoadingExemptions) return
        scope.launch {
            isLoadingExemptions = true
            exemptionsError = null
            when (val res = SupabaseForcedUpdateApi.adminGetExemptions(signedInEmail)) {
                is ForcedUpdateRpcResult.Success -> {
                    activeExemptions = res.data.filter { it.isActive }
                }
                is ForcedUpdateRpcResult.MissingSchema -> {
                    missingSchemaBanner = res.message
                    activeExemptions = emptyList()
                }
                is ForcedUpdateRpcResult.Error -> {
                    exemptionsError = res.message
                }
            }
            isLoadingExemptions = false
        }
    }

    fun refreshAllLists() {
        loadActiveRules()
        loadActiveExemptions()
    }

    fun refreshFromGitHub() {
        if (isFetchingGitHub) return
        scope.launch {
            isFetchingGitHub = true
            githubFetchError = null
            githubWarning = null
            val result = AppUpdateManager.fetchLatestGitHubReleaseForAdmin()
            result.onSuccess { draft ->
                if (draft.tagName.isNotBlank()) versionName = draft.tagName
                githubDraftVersionCode = draft.versionCode?.takeIf { it > 0 }
                if (draft.versionCode != null && draft.versionCode > 0) {
                    versionCodeText = draft.versionCode.toString()
                }
                if (draft.apkUrl.isNotBlank()) apkUrl = draft.apkUrl
                apkSizeText = if (draft.apkSizeBytes > 0L) draft.apkSizeBytes.toString() else ""
                sha256Text = draft.sha256Digest.orEmpty()
                // Do NOT auto-fill featureBoxes from GitHub release notes.
                githubWarning = draft.warningMessage
                githubBlockedByState = !draft.canSend
            }.onFailure { err ->
                githubFetchError = err.message ?: context.getString(R.string.admin_fu_github_read_failed)
            }
            isFetchingGitHub = false
        }
    }

    fun openGitHubReleases() {
        val intent = Intent(Intent.ACTION_VIEW, GITHUB_RELEASES_LATEST_WEB_URL.toUri())
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            context.toastError(R.string.admin_fu_open_github_failed)
        }
    }

    LaunchedEffect(Unit) {
        refreshFromGitHub()
        refreshAllLists()
    }

    fun validateDraftForm(): ValidatedDraftForm? {
        formError = null
        val cleanVersion = versionName.trim()
        if (cleanVersion.isEmpty()) {
            formError = context.getString(R.string.admin_fu_invalid_version_name)
            return null
        }
        val code = versionCodeText.trim().toIntOrNull()
        if (code == null || code <= 0) {
            formError = context.getString(R.string.admin_fu_invalid_version_code)
            return null
        }
        val cleanUrl = apkUrl.trim()
        if (!AppUpdateUtils.isAllowedGitHubHttpsUrl(cleanUrl)) {
            formError = context.getString(R.string.admin_fu_invalid_apk_url)
            return null
        }
        val parsedDigest = sha256Text.trim().takeIf { it.isNotEmpty() }?.let { raw ->
            when (val res = AppUpdateUtils.parseDigestSha256(raw)) {
                DigestParseResult.None -> null
                is DigestParseResult.ValidSha256 -> "sha256:${res.hexLower}"
                is DigestParseResult.Invalid -> {
                    formError = context.getString(R.string.admin_fu_invalid_sha256)
                    return null
                }
            }
        }
        val sizeBytes = apkSizeText.trim().toLongOrNull()?.takeIf { it > 0L }
        val changelog = AppUpdateUtils.joinChangelogBoxes(featureBoxes.toList())
        return ValidatedDraftForm(
            versionName = cleanVersion,
            versionCode = code,
            apkUrl = cleanUrl,
            apkSizeBytes = sizeBytes,
            sha256Digest = parsedDigest,
            changelog = changelog,
            adminMessageTitle = AppUpdateUtils.normalizeAdminMessageTitle(adminMessageTitle),
            adminMessage = AppUpdateUtils.normalizeAdminMessage(adminMessageText),
        )
    }

    val sendControlsEnabled = !isSubmitting && !githubBlockedByState && !isFetchingGitHub

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!missingSchemaBanner.isNullOrBlank()) {
            item(key = "missing_schema_banner") {
                WarningBannerCard(
                    title = stringResource(R.string.admin_fu_missing_schema_title),
                    body = stringResource(R.string.admin_fu_missing_schema_body),
                    accentColor = AmberAccent,
                )
            }
        }

        item(key = "admin_exempt_info_card") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = InfoContainer,
                border = BorderStroke(1.dp, InfoBlue.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.admin_fu_admin_always_exempt_note),
                        color = Color(0xFFDBEAFE),
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                    )
                    OutlinedButton(
                        onClick = { openGitHubReleases() },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, InfoBlue.copy(alpha = 0.65f)),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("admin_fu_open_github_releases_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.admin_fu_open_github_releases),
                            color = InfoBlue,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        if (!githubWarning.isNullOrBlank()) {
            item(key = "github_warning_banner") {
                WarningBannerCard(
                    title = stringResource(R.string.update_mandatory_badge),
                    body = githubWarning.orEmpty(),
                    accentColor = IosRed,
                )
            }
        }

        if (!githubFetchError.isNullOrBlank()) {
            item(key = "github_fetch_error") {
                WarningBannerCard(
                    title = stringResource(R.string.admin_fu_card_release_title),
                    body = githubFetchError.orEmpty(),
                    accentColor = AmberAccent,
                )
            }
        }

        item(key = "release_draft_card") {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SurfaceCardDark,
                border = BorderStroke(1.dp, themeStyle.cardBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.admin_fu_card_release_title),
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = { refreshFromGitHub() },
                            enabled = !isFetchingGitHub && !isSubmitting,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, themeStyle.cardBorder),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("admin_fu_refresh_github_button"),
                        ) {
                            if (isFetchingGitHub) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                Icon(
                                    painter = painterResource(R.drawable.ic_refresh_24dp),
                                    contentDescription = stringResource(R.string.admin_fu_refresh_github),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.admin_fu_refresh_github),
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    if (isFetchingGitHub) {
                        Text(
                            text = stringResource(R.string.admin_fu_loading_github),
                            color = IosGray,
                            fontSize = 12.sp,
                        )
                    }

                    Text(
                        text = stringResource(
                            R.string.admin_fu_installed_version_info,
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE,
                        ),
                        color = InfoBlue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.testTag("admin_fu_installed_version_info"),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ForcedUpdateTextField(
                            value = versionName,
                            onValueChange = { versionName = it },
                            label = stringResource(R.string.admin_fu_version_name_label),
                            placeholder = "v2.4.8",
                            modifier = Modifier
                                .weight(1f)
                                .testTag("admin_fu_version_name_input"),
                        )
                        ForcedUpdateTextField(
                            value = versionCodeText,
                            onValueChange = { raw -> versionCodeText = raw.filter { it.isDigit() } },
                            label = stringResource(R.string.admin_fu_version_code_label),
                            placeholder = "248",
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("admin_fu_version_code_input"),
                        )
                    }

                    val enteredCode = versionCodeText.trim().toIntOrNull()
                    val versionWarnings = AppUpdateUtils.evaluateAdminVersionWarnings(
                        installedVersionName = BuildConfig.VERSION_NAME,
                        installedVersionCode = BuildConfig.VERSION_CODE,
                        enteredTagName = versionName,
                        enteredMinVersionCode = enteredCode,
                        githubDraftVersionCode = githubDraftVersionCode,
                    )
                    if (versionWarnings.sameTagAsInstalled) {
                        Text(
                            text = stringResource(R.string.admin_fu_warn_same_tag, versionName.trim()),
                            color = AmberAccent,
                            fontSize = 12.sp,
                        )
                    }
                    if (versionWarnings.codeNotNewerThanInstalled && enteredCode != null) {
                        Text(
                            text = stringResource(
                                R.string.admin_fu_warn_code_not_newer,
                                enteredCode,
                                BuildConfig.VERSION_CODE,
                            ),
                            color = AmberAccent,
                            fontSize = 12.sp,
                        )
                    }
                    if (versionWarnings.codeMismatchWithGitHub && enteredCode != null && githubDraftVersionCode != null) {
                        Text(
                            text = stringResource(
                                R.string.admin_fu_warn_code_mismatch_github,
                                enteredCode,
                                githubDraftVersionCode ?: 0,
                            ),
                            color = AmberAccent,
                            fontSize = 12.sp,
                        )
                    }

                    AdminMessageEditorCard(
                        title = adminMessageTitle,
                        onTitleChange = { adminMessageTitle = it },
                        body = adminMessageText,
                        onBodyChange = { updated ->
                            adminMessageText = updated.take(AppUpdateUtils.ADMIN_MESSAGE_MAX_LENGTH)
                        },
                        enabled = !isSubmitting,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.admin_fu_features_section_title),
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        TextButton(
                            onClick = {
                                featureBoxes.clear()
                                featureBoxes.add("")
                            },
                            enabled = !isSubmitting,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("admin_fu_clear_features_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.admin_fu_clear_features),
                                color = IosGray,
                                fontSize = 12.sp,
                            )
                        }
                    }

                    featureBoxes.forEachIndexed { idx, value ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ForcedUpdateTextField(
                                value = value,
                                onValueChange = { updated -> featureBoxes[idx] = updated },
                                label = stringResource(R.string.admin_fu_feature_box_label, idx + 1),
                                placeholder = stringResource(R.string.admin_fu_feature_box_placeholder),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("admin_fu_feature_box_$idx"),
                            )
                            IconButton(
                                onClick = {
                                    if (featureBoxes.size > 1) {
                                        featureBoxes.removeAt(idx)
                                    } else {
                                        featureBoxes[0] = ""
                                    }
                                },
                                enabled = !isSubmitting,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("admin_fu_remove_feature_$idx"),
                            ) {
                                Text(
                                    text = "×",
                                    color = IosRed,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = { featureBoxes.add("") },
                        enabled = !isSubmitting,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, BrandBlue.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("admin_fu_add_feature_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.admin_fu_add_feature_box),
                            color = Color(0xFF7CA6FF),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = IosSeparatorDark)

                    ForcedUpdateTextField(
                        value = apkUrl,
                        onValueChange = { apkUrl = it },
                        label = stringResource(R.string.admin_fu_apk_url_label),
                        placeholder = "https://github.com/fidelcastroo/myint/releases/download/...",
                        maxLines = 2,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_fu_apk_url_input"),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ForcedUpdateTextField(
                            value = apkSizeText,
                            onValueChange = { raw -> apkSizeText = raw.filter { it.isDigit() } },
                            label = stringResource(R.string.admin_fu_size_label),
                            placeholder = "97271322",
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier
                                .weight(0.9f)
                                .testTag("admin_fu_apk_size_input"),
                        )
                        ForcedUpdateTextField(
                            value = sha256Text,
                            onValueChange = { sha256Text = it },
                            label = stringResource(R.string.admin_fu_sha256_label),
                            placeholder = "sha256:...",
                            modifier = Modifier
                                .weight(1.3f)
                                .testTag("admin_fu_sha256_input"),
                        )
                    }

                    if (!formError.isNullOrBlank()) {
                        Text(
                            text = formError.orEmpty(),
                            color = IosRed,
                            fontSize = 12.5.sp,
                        )
                    }
                }
            }
        }

        item(key = "send_all_card") {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SurfaceCardDark,
                border = BorderStroke(1.dp, themeStyle.cardBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.admin_fu_mode_all_title),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )

                    Text(
                        text = stringResource(R.string.admin_fu_admin_always_exempt_short),
                        color = IosGray,
                        fontSize = 12.sp,
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (sendControlsEnabled) {
                                    Brush.horizontalGradient(listOf(BrandBlue, BrandPurple))
                                } else {
                                    Brush.horizontalGradient(listOf(Color(0xFF2B2E38), Color(0xFF2B2E38)))
                                }
                            )
                            .clickable(enabled = sendControlsEnabled) {
                                val validated = validateDraftForm() ?: return@clickable
                                pendingAllConfirm = validated
                            }
                            .testTag("admin_fu_send_all_button"),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = Color.White,
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.admin_fu_send_all_btn),
                                color = if (sendControlsEnabled) Color.White else IosGray,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }

        item(key = "send_users_card") {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SurfaceCardDark,
                border = BorderStroke(1.dp, themeStyle.cardBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.admin_fu_mode_users_title),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )

                    ForcedUpdateTextField(
                        value = targetEmailsInput,
                        onValueChange = { targetEmailsInput = it },
                        label = stringResource(R.string.admin_fu_emails_label),
                        placeholder = stringResource(R.string.admin_fu_emails_placeholder),
                        maxLines = 3,
                        keyboardType = KeyboardType.Email,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_fu_target_emails_input"),
                    )

                    if (selectableMembers.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.admin_fu_quick_members_label),
                            color = IosGray,
                            fontSize = 12.sp,
                        )
                        MemberMultiSelectFlow(
                            members = selectableMembers,
                            selectedEmails = selectedMemberEmails,
                            enabled = !isSubmitting,
                            tagPrefix = "admin_fu_member_chip_",
                            onToggle = { normEmail ->
                                selectedMemberEmails = if (normEmail in selectedMemberEmails) {
                                    selectedMemberEmails - normEmail
                                } else {
                                    selectedMemberEmails + normEmail
                                }
                            },
                        )
                    }

                    if (!sendUsersInfo.isNullOrBlank()) {
                        Text(
                            text = sendUsersInfo.orEmpty(),
                            color = AmberAccent,
                            fontSize = 12.5.sp,
                        )
                    }

                    Button(
                        onClick = {
                            sendUsersInfo = null
                            val validated = validateDraftForm() ?: return@Button
                            val parsedTyped = AppUpdateUtils.parseAndValidateEmailList(targetEmailsInput)
                            if (parsedTyped.invalidTokens.isNotEmpty()) {
                                val msg = context.getString(
                                    R.string.admin_fu_invalid_emails,
                                    parsedTyped.invalidTokens.joinToString(", "),
                                )
                                formError = msg
                                context.toastError(msg)
                                return@Button
                            }
                            val (allowed, skippedAdmins) = AppUpdateUtils.partitionAdminAndTargetEmails(
                                emails = parsedTyped.validEmails + selectedMemberEmails,
                                isAdminEmail = AdminPrivacy::isOwnAdminEmail,
                            )
                            if (skippedAdmins.isNotEmpty()) {
                                val adminMsg = context.getString(R.string.admin_fu_admin_email_skipped)
                                sendUsersInfo = adminMsg
                                context.toast(adminMsg)
                            }
                            if (allowed.isEmpty()) {
                                if (skippedAdmins.isEmpty()) {
                                    val msg = context.getString(R.string.admin_fu_no_valid_emails)
                                    formError = msg
                                    context.toastError(msg)
                                }
                                return@Button
                            }
                            scope.launch {
                                isSubmitting = true
                                when (
                                    val res = SupabaseForcedUpdateApi.adminSendToUsers(
                                        adminEmail = signedInEmail,
                                        targetEmails = allowed,
                                        minVersionCode = validated.versionCode,
                                        targetVersionName = validated.versionName,
                                        apkUrl = validated.apkUrl,
                                        apkSizeBytes = validated.apkSizeBytes,
                                        sha256Digest = validated.sha256Digest,
                                        changelog = validated.changelog,
                                        adminMessageTitle = validated.adminMessageTitle,
                                        adminMessage = validated.adminMessage,
                                    )
                                ) {
                                    is ForcedUpdateRpcResult.Success -> {
                                        missingSchemaBanner = null
                                        targetEmailsInput = ""
                                        selectedMemberEmails = emptySet()
                                        context.toast(context.getString(R.string.admin_fu_success_users, res.data))
                                        refreshAllLists()
                                    }
                                    is ForcedUpdateRpcResult.MissingSchema -> {
                                        missingSchemaBanner = res.message
                                        context.toastError(res.message)
                                    }
                                    is ForcedUpdateRpcResult.Error -> {
                                        context.toastError(res.message)
                                    }
                                }
                                isSubmitting = false
                            }
                        },
                        enabled = sendControlsEnabled,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BrandPurple,
                            disabledContainerColor = Color(0xFF2B2E38),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("admin_fu_send_users_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.admin_fu_send_users_btn),
                            color = if (sendControlsEnabled) Color.White else IosGray,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        item(key = "active_rules_header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.admin_fu_active_rules_title),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    TextButton(
                        onClick = { refreshAllLists() },
                        enabled = !isLoadingRules && !isLoadingExemptions,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("admin_fu_reload_rules_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.messages_refresh),
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.5.sp,
                        )
                    }
                }

                if (activeRules.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { pendingRevokeAllConfirm = true },
                        enabled = !isSubmitting,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, IosRed.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("admin_fu_revoke_all_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.admin_fu_revoke_all_btn),
                            color = IosRed,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        if (isLoadingRules) {
            item(key = "active_rules_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        } else if (!rulesError.isNullOrBlank()) {
            item(key = "active_rules_error") {
                Text(
                    text = rulesError.orEmpty(),
                    color = IosRed,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
        } else if (activeRules.isEmpty()) {
            item(key = "active_rules_empty") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SurfaceCardDark,
                    border = BorderStroke(1.dp, themeStyle.cardBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.admin_fu_active_rules_empty),
                        color = IosGray,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else {
            items(activeRules, key = { "rule_${it.id}" }) { rule ->
                val targetLabel = if (rule.targetScope == UpdateReleaseInfo.SCOPE_ALL) {
                    stringResource(R.string.admin_fu_scope_all_excl_admin)
                } else {
                    AdminPrivacy.maskProfileEmail(rule.targetEmail).ifBlank { "-" }
                }
                val featureLines = remember(rule.changelog) {
                    AppUpdateUtils.parseChangelog(rule.changelog)
                }
                val featureSummary = if (featureLines.isEmpty()) {
                    stringResource(R.string.admin_fu_no_features_note)
                } else {
                    val preview = featureLines.first()
                    stringResource(R.string.admin_fu_features_preview_format, featureLines.size, preview)
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SurfaceCardDark,
                    border = BorderStroke(1.dp, themeStyle.cardBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = targetLabel,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${rule.targetVersionName} (code ${rule.minVersionCode})",
                                    color = Color(0xFF7CA6FF),
                                    fontSize = 12.5.sp,
                                )
                                Text(
                                    text = featureSummary,
                                    color = IosGray,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (AppUpdateUtils.hasAdminMessage(rule.adminMessageTitle, rule.adminMessage)) {
                                    val msgPreview = listOfNotNull(
                                        rule.adminMessageTitle?.takeIf { it.isNotBlank() },
                                        rule.adminMessage?.takeIf { it.isNotBlank() },
                                    ).joinToString(" — ")
                                    Text(
                                        text = stringResource(R.string.admin_fu_message_rule_preview, msgPreview),
                                        color = AdminMessageLabelBlue,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            TextButton(
                                onClick = { pendingRevokeRule = rule },
                                enabled = !isSubmitting,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("admin_fu_revoke_${rule.id}"),
                            ) {
                                Text(
                                    text = stringResource(R.string.admin_fu_revoke_btn),
                                    color = IosRed,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        if (!rule.updatedAt.isNullOrBlank()) {
                            HorizontalDivider(thickness = 0.5.dp, color = IosSeparatorDark)
                            Text(
                                text = rule.updatedAt.replace('T', ' ').substringBefore('.').substringBefore('+'),
                                color = IosGray,
                                fontSize = 11.5.sp,
                            )
                        }
                    }
                }
            }
        }

        // Cancel / exempt specific users card
        item(key = "cancel_users_card") {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SurfaceCardDark,
                border = BorderStroke(1.dp, themeStyle.cardBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.admin_fu_cancel_users_title),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )

                    ForcedUpdateTextField(
                        value = exemptEmailsInput,
                        onValueChange = { exemptEmailsInput = it },
                        label = stringResource(R.string.admin_fu_emails_label),
                        placeholder = stringResource(R.string.admin_fu_emails_placeholder),
                        maxLines = 3,
                        keyboardType = KeyboardType.Email,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_fu_exempt_emails_input"),
                    )

                    if (selectableMembers.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.admin_fu_quick_members_label),
                            color = IosGray,
                            fontSize = 12.sp,
                        )
                        MemberMultiSelectFlow(
                            members = selectableMembers,
                            selectedEmails = selectedExemptMembers,
                            enabled = !isSubmitting,
                            tagPrefix = "admin_fu_exempt_member_chip_",
                            onToggle = { normEmail ->
                                selectedExemptMembers = if (normEmail in selectedExemptMembers) {
                                    selectedExemptMembers - normEmail
                                } else {
                                    selectedExemptMembers + normEmail
                                }
                            },
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable(enabled = !isSubmitting) {
                                exemptFutureVersions = !exemptFutureVersions
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.admin_fu_exempt_future_versions),
                            color = Color(0xFFE5E5EA),
                            fontSize = 13.5.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = exemptFutureVersions,
                            onCheckedChange = { exemptFutureVersions = it },
                            enabled = !isSubmitting,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = AmberAccent,
                            ),
                            modifier = Modifier.testTag("admin_fu_exempt_future_switch"),
                        )
                    }

                    if (!exemptError.isNullOrBlank()) {
                        Text(
                            text = exemptError.orEmpty(),
                            color = IosRed,
                            fontSize = 12.5.sp,
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            exemptError = null
                            val parsedTyped = AppUpdateUtils.parseAndValidateEmailList(exemptEmailsInput)
                            if (parsedTyped.invalidTokens.isNotEmpty()) {
                                val msg = context.getString(
                                    R.string.admin_fu_invalid_emails,
                                    parsedTyped.invalidTokens.joinToString(", "),
                                )
                                exemptError = msg
                                context.toastError(msg)
                                return@OutlinedButton
                            }
                            val (allowed, skippedAdmins) = AppUpdateUtils.partitionAdminAndTargetEmails(
                                emails = parsedTyped.validEmails + selectedExemptMembers,
                                isAdminEmail = AdminPrivacy::isOwnAdminEmail,
                            )
                            if (skippedAdmins.isNotEmpty()) {
                                val adminMsg = context.getString(R.string.admin_fu_admin_email_skipped)
                                context.toast(adminMsg)
                            }
                            if (allowed.isEmpty()) {
                                if (skippedAdmins.isEmpty()) {
                                    val msg = context.getString(R.string.admin_fu_no_valid_emails)
                                    exemptError = msg
                                    context.toastError(msg)
                                }
                                return@OutlinedButton
                            }
                            scope.launch {
                                isSubmitting = true
                                when (
                                    val res = SupabaseForcedUpdateApi.adminCancelForUsers(
                                        adminEmail = signedInEmail,
                                        targetEmails = allowed,
                                        exemptFutureVersions = exemptFutureVersions,
                                    )
                                ) {
                                    is ForcedUpdateRpcResult.Success -> {
                                        missingSchemaBanner = null
                                        exemptEmailsInput = ""
                                        selectedExemptMembers = emptySet()
                                        context.toast(context.getString(R.string.admin_fu_cancel_users_success, res.data))
                                        refreshAllLists()
                                    }
                                    is ForcedUpdateRpcResult.MissingSchema -> {
                                        missingSchemaBanner = res.message
                                        context.toastError(res.message)
                                    }
                                    is ForcedUpdateRpcResult.Error -> {
                                        context.toastError(res.message)
                                    }
                                }
                                isSubmitting = false
                            }
                        },
                        enabled = !isSubmitting,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("admin_fu_cancel_users_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.admin_fu_cancel_users_btn),
                            color = AmberAccent,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        item(key = "active_exemptions_header") {
            Text(
                text = stringResource(R.string.admin_fu_active_exemptions_title),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 6.dp),
            )
        }

        if (isLoadingExemptions) {
            item(key = "active_exemptions_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = AmberAccent,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        } else if (!exemptionsError.isNullOrBlank()) {
            item(key = "active_exemptions_error") {
                Text(
                    text = exemptionsError.orEmpty(),
                    color = IosRed,
                    fontSize = 13.sp,
                )
            }
        } else if (activeExemptions.isEmpty()) {
            item(key = "active_exemptions_empty") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SurfaceCardDark,
                    border = BorderStroke(1.dp, themeStyle.cardBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.admin_fu_active_exemptions_empty),
                        color = IosGray,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else {
            items(activeExemptions, key = { "exemption_${it.id}" }) { exemption ->
                val maskedEmail = AdminPrivacy.maskProfileEmail(exemption.targetEmail).ifBlank { "-" }
                val scopeLabel = if (exemption.exemptUpToVersionCode == null) {
                    stringResource(R.string.admin_fu_exemption_scope_all)
                } else {
                    stringResource(R.string.admin_fu_exemption_scope_upto, exemption.exemptUpToVersionCode)
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SurfaceCardDark,
                    border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = maskedEmail,
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = scopeLabel,
                                color = AmberAccent,
                                fontSize = 12.sp,
                            )
                            if (!exemption.updatedAt.isNullOrBlank()) {
                                Text(
                                    text = exemption.updatedAt.replace('T', ' ').substringBefore('.').substringBefore('+'),
                                    color = IosGray,
                                    fontSize = 11.5.sp,
                                )
                            }
                        }
                        TextButton(
                            onClick = { pendingRemoveExemption = exemption },
                            enabled = !isSubmitting,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("admin_fu_remove_exemption_${exemption.id}"),
                        ) {
                            Text(
                                text = stringResource(R.string.admin_fu_remove_exemption_btn),
                                color = IosRed,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }

    pendingAllConfirm?.let { validated ->
        AlertDialog(
            onDismissRequest = { pendingAllConfirm = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Text(
                    text = stringResource(R.string.admin_fu_send_all_confirm_title),
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Text(
                    text = stringResource(
                        R.string.admin_fu_send_all_confirm_body,
                        validated.versionCode,
                        stringResource(R.string.admin_fu_exclude_admins_on),
                    ),
                    color = Color(0xFFE5E5EA),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingAllConfirm = null
                        if (isSubmitting) return@TextButton
                        scope.launch {
                            isSubmitting = true
                            when (
                                val res = SupabaseForcedUpdateApi.adminSendToAll(
                                    adminEmail = signedInEmail,
                                    minVersionCode = validated.versionCode,
                                    targetVersionName = validated.versionName,
                                    apkUrl = validated.apkUrl,
                                    apkSizeBytes = validated.apkSizeBytes,
                                    sha256Digest = validated.sha256Digest,
                                    changelog = validated.changelog,
                                    excludeAdmins = true,
                                    adminMessageTitle = validated.adminMessageTitle,
                                    adminMessage = validated.adminMessage,
                                )
                            ) {
                                is ForcedUpdateRpcResult.Success -> {
                                    missingSchemaBanner = null
                                    context.toast(R.string.admin_fu_success_all)
                                    refreshAllLists()
                                }
                                is ForcedUpdateRpcResult.MissingSchema -> {
                                    missingSchemaBanner = res.message
                                    context.toastError(res.message)
                                }
                                is ForcedUpdateRpcResult.Error -> {
                                    context.toastError(res.message)
                                }
                            }
                            isSubmitting = false
                        }
                    },
                    modifier = Modifier.testTag("admin_fu_confirm_send_all_button"),
                ) {
                    Text(stringResource(R.string.action_continue), color = BrandBlue)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingAllConfirm = null }) {
                    Text(stringResource(R.string.action_back), color = IosGray)
                }
            },
        )
    }

    pendingRevokeRule?.let { rule ->
        val label = if (rule.targetScope == UpdateReleaseInfo.SCOPE_ALL) {
            stringResource(R.string.admin_fu_scope_all)
        } else {
            AdminPrivacy.maskProfileEmail(rule.targetEmail).ifBlank { "-" }
        }
        AlertDialog(
            onDismissRequest = { pendingRevokeRule = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Text(
                    text = stringResource(R.string.admin_fu_revoke_confirm_title),
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.admin_fu_revoke_confirm_body, label),
                    color = Color(0xFFE5E5EA),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRevokeRule = null
                        if (isSubmitting) return@TextButton
                        scope.launch {
                            isSubmitting = true
                            when (val res = SupabaseForcedUpdateApi.adminRevokeRule(signedInEmail, rule.id)) {
                                is ForcedUpdateRpcResult.Success -> {
                                    missingSchemaBanner = null
                                    context.toast(R.string.admin_fu_revoke_success)
                                    refreshAllLists()
                                }
                                is ForcedUpdateRpcResult.MissingSchema -> {
                                    missingSchemaBanner = res.message
                                    context.toastError(res.message)
                                }
                                is ForcedUpdateRpcResult.Error -> {
                                    context.toastError(res.message)
                                }
                            }
                            isSubmitting = false
                        }
                    },
                    modifier = Modifier.testTag("admin_fu_confirm_revoke_button"),
                ) {
                    Text(stringResource(R.string.admin_fu_revoke_btn), color = IosRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRevokeRule = null }) {
                    Text(stringResource(R.string.action_back), color = IosGray)
                }
            },
        )
    }

    if (pendingRevokeAllConfirm) {
        AlertDialog(
            onDismissRequest = { pendingRevokeAllConfirm = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Text(
                    text = stringResource(R.string.admin_fu_revoke_all_confirm_title),
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.admin_fu_revoke_all_confirm_body),
                    color = Color(0xFFE5E5EA),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRevokeAllConfirm = false
                        if (isSubmitting) return@TextButton
                        scope.launch {
                            isSubmitting = true
                            when (val res = SupabaseForcedUpdateApi.adminRevokeAllRules(signedInEmail)) {
                                is ForcedUpdateRpcResult.Success -> {
                                    missingSchemaBanner = null
                                    context.toast(context.getString(R.string.admin_fu_revoke_all_success, res.data))
                                    refreshAllLists()
                                }
                                is ForcedUpdateRpcResult.MissingSchema -> {
                                    missingSchemaBanner = res.message
                                    context.toastError(res.message)
                                }
                                is ForcedUpdateRpcResult.Error -> {
                                    context.toastError(res.message)
                                }
                            }
                            isSubmitting = false
                        }
                    },
                    modifier = Modifier.testTag("admin_fu_confirm_revoke_all_button"),
                ) {
                    Text(stringResource(R.string.admin_fu_revoke_all_btn), color = IosRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRevokeAllConfirm = false }) {
                    Text(stringResource(R.string.action_back), color = IosGray)
                }
            },
        )
    }

    pendingRemoveExemption?.let { exemption ->
        val maskedEmail = AdminPrivacy.maskProfileEmail(exemption.targetEmail).ifBlank { "-" }
        AlertDialog(
            onDismissRequest = { pendingRemoveExemption = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Text(
                    text = stringResource(R.string.admin_fu_remove_exemption_confirm_title),
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.admin_fu_remove_exemption_confirm_body, maskedEmail),
                    color = Color(0xFFE5E5EA),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRemoveExemption = null
                        if (isSubmitting) return@TextButton
                        scope.launch {
                            isSubmitting = true
                            when (
                                val res = SupabaseForcedUpdateApi.adminRemoveExemption(
                                    adminEmail = signedInEmail,
                                    targetEmail = exemption.targetEmail,
                                )
                            ) {
                                is ForcedUpdateRpcResult.Success -> {
                                    missingSchemaBanner = null
                                    context.toast(R.string.admin_fu_remove_exemption_success)
                                    refreshAllLists()
                                }
                                is ForcedUpdateRpcResult.MissingSchema -> {
                                    missingSchemaBanner = res.message
                                    context.toastError(res.message)
                                }
                                is ForcedUpdateRpcResult.Error -> {
                                    context.toastError(res.message)
                                }
                            }
                            isSubmitting = false
                        }
                    },
                    modifier = Modifier.testTag("admin_fu_confirm_remove_exemption_button"),
                ) {
                    Text(stringResource(R.string.admin_fu_remove_exemption_btn), color = IosRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoveExemption = null }) {
                    Text(stringResource(R.string.action_back), color = IosGray)
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemberMultiSelectFlow(
    members: List<AppUserItem>,
    selectedEmails: Set<String>,
    enabled: Boolean,
    tagPrefix: String,
    onToggle: (String) -> Unit,
) {
    val themeStyle = LocalMyintThemeStyle.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        members.forEach { member ->
            val normEmail = AppUpdateUtils.normalizeEmail(member.email)
            val selected = normEmail in selectedEmails
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (selected) BrandBlue.copy(alpha = 0.25f) else Color(0xFF171A22),
                border = BorderStroke(
                    1.dp,
                    if (selected) BrandBlue else themeStyle.cardBorder,
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable(enabled = enabled) { onToggle(normEmail) }
                    .testTag("$tagPrefix$normEmail"),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = normEmail,
                        color = if (selected) Color.White else Color(0xFFD1D5DB),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun WarningBannerCard(
    title: String,
    body: String,
    accentColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (accentColor == AmberAccent) AmberContainer else Color(0xFF231014),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                color = accentColor,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = body,
                color = Color(0xFFF3F4F6),
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
        }
    }
}

@Composable
private fun ForcedUpdateTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val themeStyle = LocalMyintThemeStyle.current
    val accent = MaterialTheme.colorScheme.primary
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(text = label, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        placeholder = { Text(text = placeholder, color = IosGray, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = maxLines == 1,
        maxLines = maxLines,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedBorderColor = accent,
            unfocusedBorderColor = themeStyle.cardBorder,
            focusedLabelColor = accent,
            unfocusedLabelColor = IosGray,
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White,
            cursorColor = accent,
        ),
        modifier = modifier,
    )
}


@Composable
private fun AdminMessageEditorCard(
    title: String,
    onTitleChange: (String) -> Unit,
    body: String,
    onBodyChange: (String) -> Unit,
    enabled: Boolean,
) {
    val cleanTitle = title.trim()
    val cleanBody = body.trim()
    val showPreview = cleanTitle.isNotEmpty() || cleanBody.isNotEmpty()
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = Color(0xFF141820),
        unfocusedContainerColor = Color(0xFF141820),
        disabledContainerColor = Color(0xFF141820),
        focusedBorderColor = AdminMessageLabelBlue,
        unfocusedBorderColor = Color.Transparent,
        disabledBorderColor = Color.Transparent,
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        disabledTextColor = IosGray,
        cursorColor = AdminMessageLabelBlue,
    )

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = AdminMessageCardBg,
        border = BorderStroke(1.dp, AdminMessageBorder.copy(alpha = 0.85f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_fu_message_card"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.admin_fu_message_card_title),
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.admin_fu_message_card_subtitle),
                    color = IosGray,
                    fontSize = 12.sp,
                )
            }

            OutlinedTextField(
                value = title,
                onValueChange = onTitleChange,
                enabled = enabled,
                singleLine = true,
                placeholder = {
                    Text(
                        text = stringResource(R.string.admin_fu_message_title_hint),
                        color = Color(0xFF8E95A5),
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                shape = RoundedCornerShape(12.dp),
                colors = fieldColors,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_fu_message_title_input"),
            )

            OutlinedTextField(
                value = body,
                onValueChange = onBodyChange,
                enabled = enabled,
                singleLine = false,
                minLines = 3,
                maxLines = 5,
                placeholder = {
                    Text(
                        text = stringResource(R.string.admin_fu_message_body_hint),
                        color = Color(0xFF8E95A5),
                        fontSize = 13.5.sp,
                    )
                },
                shape = RoundedCornerShape(12.dp),
                colors = fieldColors,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_fu_message_body_input"),
            )

            Box(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "${body.length} / ${AppUpdateUtils.ADMIN_MESSAGE_MAX_LENGTH}",
                    color = IosGray,
                    fontSize = 11.5.sp,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .testTag("admin_fu_message_counter"),
                )
            }

            if (showPreview) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.admin_fu_message_preview_label),
                        color = IosGray,
                        fontSize = 12.sp,
                    )
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = AdminMessagePreviewBg,
                        border = BorderStroke(1.dp, AdminMessageBorder.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_fu_message_preview_card"),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.admin_fu_message_badge_uppercase),
                                color = AdminMessageLabelBlue,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.6.sp,
                            )
                            if (cleanTitle.isNotEmpty()) {
                                Text(
                                    text = cleanTitle,
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            if (cleanBody.isNotEmpty()) {
                                Text(
                                    text = cleanBody,
                                    color = Color(0xFFDCE6F7),
                                    fontSize = 13.5.sp,
                                    lineHeight = 19.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
