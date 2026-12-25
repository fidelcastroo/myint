package com.myintplus.ui.mobile

import android.content.Context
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.myintplus.AppConfig
import com.myintplus.R
import com.myintplus.dto.AppAnnouncementItem
import com.myintplus.dto.AppMessageItem
import com.myintplus.dto.AppUserItem
import com.myintplus.dto.BatchServerEntry
import com.myintplus.dto.ManagedServerItem
import com.myintplus.dto.MessagingFormatter
import com.myintplus.dto.RenewalRequestItem
import com.myintplus.extension.toQuotaPlanGbString
import com.myintplus.extension.toQuotaUsageString
import com.myintplus.handler.AdminPrivacy
import com.myintplus.handler.QuotaHelper
import com.myintplus.handler.ServerListOrganizer
import com.myintplus.ui.mobile.compose.CircularCountryFlag
import com.myintplus.ui.mobile.compose.CountryFlagSelectorField
import com.myintplus.ui.mobile.compose.IosBlue
import com.myintplus.ui.mobile.compose.IosCardElevatedDark
import com.myintplus.ui.mobile.compose.IosGray
import com.myintplus.ui.mobile.compose.IosGreen
import com.myintplus.ui.mobile.compose.IosOrange
import com.myintplus.ui.mobile.compose.IosRed
import com.myintplus.ui.mobile.compose.IosSeparatorDark
import com.myintplus.ui.mobile.compose.LocalMyintThemeStyle
import kotlin.math.max

internal data class ReplyTarget(
    val userEmail: String,
    val userName: String,
    val defaultTitle: String,
    val renewalRequestId: String? = null,
)

@Composable
internal fun AdminRequestsTab(
    renewals: List<RenewalRequestItem>,
    userMessages: List<AppMessageItem>,
    sentAndAlertMessages: List<AppMessageItem>,
    usersByEmail: Map<String, AppUserItem>,
    onReplyClick: (ReplyTarget) -> Unit,
    onDeleteRenewalClick: (RenewalRequestItem) -> Unit,
    onDeleteMessageClick: (AppMessageItem) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "header_renewals") {
            SectionHeaderText(stringResource(R.string.admin_section_renewals))
        }
        if (renewals.isEmpty()) {
            item(key = "empty_renewals") {
                AdminEmptyHint(stringResource(R.string.admin_empty_renewals))
            }
        } else {
            items(renewals, key = { "ren_${it.id}" }, contentType = { "renewal" }) { req ->
                val normEmail = AdminPrivacy.normalizeEmail(req.userEmail)
                val displayName = AdminPrivacy.resolveRealDisplayName(
                    req.userName.ifBlank { usersByEmail[normEmail]?.displayName },
                    normEmail
                ).ifBlank { normEmail.ifBlank { "Kullanıcı" } }

                val statusColor = when (req.status.lowercase()) {
                    "approved" -> IosGreen
                    "replied" -> IosBlue
                    else -> IosOrange
                }
                val statusLabel = when (req.status.lowercase()) {
                    "approved" -> stringResource(R.string.admin_status_approved)
                    "replied" -> stringResource(R.string.admin_status_replied)
                    else -> stringResource(R.string.admin_status_pending)
                }
                AdminCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = req.serverName.ifBlank { "-" },
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        StatusPill(label = statusLabel, color = statusColor)
                    }
                    Text(
                        text = displayName,
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = req.userEmail,
                        color = IosBlue,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = MessagingFormatter.formatTurkishDateTime(req.createdAtMillis),
                            color = IosGray,
                            fontSize = 11.5.sp,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                onReplyClick(
                                    ReplyTarget(
                                        userEmail = req.userEmail,
                                        userName = displayName,
                                        defaultTitle = "Yenileme Talebi: ${req.serverName}",
                                        renewalRequestId = req.id,
                                    )
                                )
                            },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, IosBlue.copy(alpha = 0.5f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("admin_reply_renewal_${req.id}")
                        ) {
                            Text(
                                text = stringResource(R.string.admin_action_reply),
                                color = IosBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        OutlinedButton(
                            onClick = { onDeleteRenewalClick(req) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, IosRed.copy(alpha = 0.5f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("admin_delete_renewal_${req.id}")
                        ) {
                            Text(
                                text = stringResource(R.string.action_delete),
                                color = IosRed,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        item(key = "header_user_messages") {
            Spacer(modifier = Modifier.height(6.dp))
            SectionHeaderText(stringResource(R.string.admin_section_user_messages))
        }
        if (userMessages.isEmpty()) {
            item(key = "empty_user_messages") {
                AdminEmptyHint(stringResource(R.string.admin_empty_messages))
            }
        } else {
            items(userMessages, key = { "umsg_${it.id}" }, contentType = { "user_message" }) { msg ->
                val normEmail = AdminPrivacy.normalizeEmail(msg.userEmail)
                val displayName = AdminPrivacy.resolveRealDisplayName(
                    msg.userName.ifBlank { usersByEmail[normEmail]?.displayName },
                    normEmail
                ).ifBlank { normEmail.ifBlank { "Kullanıcı" } }

                AdminCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = displayName,
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = msg.userEmail,
                                color = IosBlue,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = MessagingFormatter.formatTurkishDateTime(msg.createdAtMillis),
                            color = IosGray,
                            fontSize = 11.sp
                        )
                    }
                    if (msg.title.isNotBlank()) {
                        Text(
                            text = AdminPrivacy.maskSensitiveText(msg.title),
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = AdminPrivacy.maskSensitiveText(msg.body),
                        color = Color(0xFFE5E5EA),
                        fontSize = 13.5.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                    ) {
                        OutlinedButton(
                            onClick = {
                                onReplyClick(
                                    ReplyTarget(
                                        userEmail = msg.userEmail,
                                        userName = displayName,
                                        defaultTitle = "Yanıt: ${AdminPrivacy.maskSensitiveText(msg.title)}",
                                    )
                                )
                            },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, IosBlue.copy(alpha = 0.5f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("admin_reply_msg_${msg.id}")
                        ) {
                            Text(
                                text = stringResource(R.string.admin_action_reply),
                                color = IosBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        OutlinedButton(
                            onClick = { onDeleteMessageClick(msg) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, IosRed.copy(alpha = 0.5f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("admin_delete_msg_${msg.id}")
                        ) {
                            Text(
                                text = stringResource(R.string.action_delete),
                                color = IosRed,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        item(key = "header_sent_alerts") {
            Spacer(modifier = Modifier.height(6.dp))
            SectionHeaderText(stringResource(R.string.admin_section_sent_and_alerts))
        }
        if (sentAndAlertMessages.isEmpty()) {
            item(key = "empty_sent_alerts") {
                AdminEmptyHint(stringResource(R.string.admin_empty_sent_and_alerts))
            }
        } else {
            items(sentAndAlertMessages, key = { "smsg_${it.id}" }, contentType = { "sent_or_alert" }) { msg ->
                val isExpiryAlert = msg.category.equals("admin_expiry", ignoreCase = true)
                val pillColor = when {
                    isExpiryAlert -> IosRed
                    msg.category.equals("server_update", ignoreCase = true) -> IosGreen
                    else -> IosBlue
                }
                val pillLabel = when {
                    isExpiryAlert -> stringResource(R.string.admin_badge_expiry_alert)
                    msg.category.equals("server_update", ignoreCase = true) -> stringResource(R.string.admin_badge_updated)
                    msg.senderRole.equals("admin", ignoreCase = true) -> stringResource(R.string.admin_status_replied)
                    else -> AdminPrivacy.SENDER_SYSTEM
                }
                val normEmail = AdminPrivacy.normalizeEmail(msg.userEmail)
                val recipientLabel = if (isExpiryAlert) {
                    msg.userName.ifBlank { "Kullanıcı" }
                } else {
                    val name = msg.userName.ifBlank { usersByEmail[normEmail]?.displayName.orEmpty() }
                    if (name.isNotBlank()) "$name ($normEmail)" else normEmail
                }

                AdminCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusPill(label = pillLabel, color = pillColor)
                        Text(
                            text = recipientLabel,
                            color = IosGray,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = MessagingFormatter.formatTurkishDateTime(msg.createdAtMillis),
                            color = IosGray,
                            fontSize = 11.sp
                        )
                    }
                    if (msg.title.isNotBlank()) {
                        Text(
                            text = AdminPrivacy.maskSensitiveText(msg.title),
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = AdminPrivacy.maskSensitiveText(msg.body),
                        color = Color(0xFFE5E5EA),
                        fontSize = 13.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        OutlinedButton(
                            onClick = { onDeleteMessageClick(msg) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, IosRed.copy(alpha = 0.5f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("admin_undo_msg_${msg.id}")
                        ) {
                            Text(
                                text = stringResource(
                                    if (isExpiryAlert) R.string.action_delete else R.string.admin_action_undo
                                ),
                                color = IosRed,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdminMembersTab(
    members: List<AppUserItem>,
    managedServers: List<ManagedServerItem>,
    membersError: String? = null,
    onRetryClick: (() -> Unit)? = null,
    onAssignQuotaClick: (AppUserItem) -> Unit = {},
) {
    val serversByEmail = remember(managedServers) {
        managedServers.groupBy { AdminPrivacy.normalizeEmail(it.targetEmail) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (!membersError.isNullOrBlank()) {
            item(key = "members_error_banner") {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_members_error_card"),
                    shape = RoundedCornerShape(16.dp),
                    color = IosRed.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, IosRed.copy(alpha = 0.6f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.admin_members_error_title),
                            color = IosRed,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = membersError,
                            color = Color(0xFFFFD6D6),
                            fontSize = 12.sp
                        )
                        if (onRetryClick != null) {
                            OutlinedButton(
                                onClick = onRetryClick,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, IosRed.copy(alpha = 0.65f)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 44.dp)
                                    .testTag("admin_members_retry_button")
                            ) {
                                Text(
                                    text = stringResource(R.string.messages_refresh),
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "members_total_card") {
            val themeStyle = LocalMyintThemeStyle.current
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_members_total_card"),
                shape = RoundedCornerShape(18.dp),
                color = if (themeStyle.isThemed) themeStyle.cardBackground else MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.admin_members_total_title),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = members.size.toString(),
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (members.isEmpty()) {
            item(key = "members_empty") {
                AdminEmptyHint(stringResource(R.string.admin_members_empty))
            }
        } else {
            items(members, key = { it.email.ifBlank { it.id } }, contentType = { "member" }) { member ->
                val normEmail = AdminPrivacy.normalizeEmail(member.email)
                val memberManagedServers = serversByEmail[normEmail].orEmpty()
                val assignedServerNames = remember(member.serverNames, memberManagedServers) {
                    val seenLower = mutableSetOf<String>()
                    buildList {
                        (member.serverNames + memberManagedServers.map { it.serverName }).forEach { raw ->
                            val clean = AdminPrivacy.maskSensitiveText(raw).trim()
                            if (clean.isNotEmpty() && seenLower.add(clean.lowercase())) {
                                add(clean)
                            }
                        }
                    }
                }
                val displayName = AdminPrivacy.resolveRealDisplayName(member.displayName, normEmail)
                val showSeparateDisplayName = displayName.isNotBlank() &&
                    !displayName.equals(normEmail, ignoreCase = true)

                AdminCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_member_card_$normEmail"),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = member.email.ifBlank { displayName },
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (showSeparateDisplayName) {
                                Text(
                                    text = displayName,
                                    color = IosBlue,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        StatusPill(
                            label = stringResource(
                                if (member.isRegistered) {
                                    R.string.admin_member_status_registered
                                } else {
                                    R.string.admin_member_status_unregistered
                                }
                            ),
                            color = if (member.isRegistered) IosGreen else IosOrange
                        )
                    }

                    Text(
                        text = stringResource(R.string.admin_member_assigned_servers),
                        color = IosGray,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )

                    if (assignedServerNames.isNotEmpty()) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            assignedServerNames.forEach { srvName ->
                                val matchingServer = memberManagedServers.firstOrNull {
                                    it.serverName.equals(srvName, ignoreCase = true)
                                }
                                val remaining = matchingServer?.let {
                                    MessagingFormatter.formatRemainingDuration(it.expiresAtMillis)
                                }
                                val badgeColor = when {
                                    remaining?.isExpired == true -> IosRed
                                    matchingServer != null -> IosBlue
                                    else -> IosGray
                                }
                                Surface(
                                    shape = RoundedCornerShape(9.dp),
                                    color = IosCardElevatedDark,
                                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = srvName,
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (remaining != null) {
                                            Text(
                                                text = remaining.formattedLabel,
                                                color = if (remaining.isExpired) IosRed else IosGreen,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.admin_member_no_server),
                            color = IosGray,
                            fontSize = 12.5.sp
                        )
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(
                                R.string.admin_member_used_bytes,
                                member.usedBytes.toQuotaUsageString()
                            ),
                            color = Color(0xFFE5E5EA),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (member.bytesDownloaded > 0L || member.bytesUploaded > 0L) {
                            Text(
                                text = stringResource(
                                    R.string.admin_member_rx_tx_usage,
                                    member.bytesDownloaded.toQuotaUsageString(),
                                    member.bytesUploaded.toQuotaUsageString()
                                ),
                                color = IosGray,
                                fontSize = 11.5.sp
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val quotaBytes = member.quotaBytes
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                when {
                                    quotaBytes == -1L -> StatusPill(
                                        label = stringResource(R.string.admin_quota_badge_unlimited),
                                        color = Color(0xFF00D4FF)
                                    )
                                    quotaBytes != null && quotaBytes > 0L -> StatusPill(
                                        label = stringResource(R.string.admin_quota_badge_gb, quotaBytes.toQuotaPlanGbString()),
                                        color = Color(0xFFF59E0B)
                                    )
                                    else -> StatusPill(
                                        label = stringResource(R.string.admin_quota_badge_default),
                                        color = IosGray
                                    )
                                }
                            }
                            Text(
                                text = if (member.lastSeenAtMillis > 0L) {
                                    stringResource(
                                        R.string.admin_member_last_active,
                                        MessagingFormatter.formatTurkishDateTime(member.lastSeenAtMillis)
                                    )
                                } else {
                                    stringResource(R.string.admin_member_never_connected)
                                },
                                color = IosGray,
                                fontSize = 11.5.sp
                            )
                        }

                        OutlinedButton(
                            onClick = { onAssignQuotaClick(member) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.65f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("admin_assign_quota_$normEmail")
                        ) {
                            Text(
                                text = stringResource(R.string.admin_action_assign_quota),
                                color = Color(0xFFF59E0B),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AdminServersTab(
    servers: List<ManagedServerItem>,
    usersByEmail: Map<String, AppUserItem>,
    resendingServerIds: Set<String> = emptySet(),
    onBindClick: (ManagedServerItem) -> Unit,
    onRenameClick: (ManagedServerItem) -> Unit,
    onBulkEditClick: () -> Unit = {},
    onExtendClick: (ManagedServerItem) -> Unit,
    onAssignQuotaClick: (ManagedServerItem) -> Unit = {},
    onResendClick: (ManagedServerItem) -> Unit = {},
    onShowUsersClick: (ManagedServerItem) -> Unit = {},
    onDeleteClick: (ManagedServerItem) -> Unit,
    onResetExpiredClick: (Int) -> Unit,
) {
    val now = System.currentTimeMillis()
    val sortedServers = remember(servers) {
        ServerListOrganizer.sortManagedServers(servers)
    }
    val duplicateBadges = remember(sortedServers) {
        ServerListOrganizer.computeManagedDuplicateBadges(sortedServers)
    }
    val expiredCount = remember(sortedServers, now) {
        sortedServers.count { it.expiresAtMillis in 1L..now }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "reset_expired_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onBulkEditClick,
                    enabled = sortedServers.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        1.dp,
                        if (sortedServers.isNotEmpty()) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f) else IosSeparatorDark
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("admin_bulk_edit_button")
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_edit_24dp),
                        contentDescription = null,
                        tint = if (sortedServers.isNotEmpty()) MaterialTheme.colorScheme.primary else IosGray,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(
                        text = stringResource(R.string.admin_action_bulk_edit),
                        color = if (sortedServers.isNotEmpty()) MaterialTheme.colorScheme.primary else IosGray,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = { onResetExpiredClick(expiredCount) },
                    enabled = expiredCount > 0,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        1.dp,
                        if (expiredCount > 0) IosRed.copy(alpha = 0.65f) else IosSeparatorDark
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("admin_reset_expired_button")
                ) {
                    Text(
                        text = stringResource(R.string.admin_action_reset_expired_count, expiredCount),
                        color = if (expiredCount > 0) IosRed else IosGray,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (sortedServers.isEmpty()) {
            item(key = "empty_servers") {
                AdminEmptyHint(stringResource(R.string.admin_empty_servers))
            }
        } else {
            items(
                sortedServers,
                key = { srv ->
                    srv.id.ifBlank {
                        "${srv.targetEmail}|${srv.isPublic}|${ServerListOrganizer.canonicalUri(srv.vlessUri)}|${srv.sortOrder}"
                    }
                },
                contentType = { "managed_server" }
            ) { server ->
                val dupKey = server.id.ifBlank {
                    "${server.targetEmail}|${server.isPublic}|${ServerListOrganizer.canonicalUri(server.vlessUri)}|${server.sortOrder}"
                }
                val dupNumber = duplicateBadges[dupKey]
                val remaining = MessagingFormatter.formatRemainingDuration(server.expiresAtMillis)
                val isPublicSrv = server.isPublic ||
                    server.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
                val memberName = if (isPublicSrv) {
                    null
                } else {
                    usersByEmail[AdminPrivacy.normalizeEmail(server.targetEmail)]?.displayName
                }
                AdminCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!server.countryCode.isNullOrBlank()) {
                            CircularCountryFlag(
                                countryCode = server.countryCode,
                                size = 30.dp,
                            )
                        }
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = server.serverName,
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f, fill = false),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (dupNumber != null) {
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 22.dp, minHeight = 20.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color(0xFF22252E))
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                        .testTag("admin_server_dup_badge_$dupKey"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = dupNumber.toString(),
                                        color = Color(0xFFD5D8E2),
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        if (isPublicSrv) {
                            StatusPill(
                                label = stringResource(R.string.admin_badge_public),
                                color = IosBlue
                            )
                        }
                        val serverQuotaBadge = QuotaHelper.formatQuotaBadgeSummary(server.quotaBytes, server.quotaLabel)
                        if (serverQuotaBadge != null) {
                            StatusPill(
                                label = serverQuotaBadge,
                                color = if (server.quotaBytes == QuotaHelper.QUOTA_UNLIMITED_VALUE) Color(0xFF38BDF8) else Color(0xFFF59E0B)
                            )
                        }
                        if (QuotaHelper.isUpdatedBadgeVisible(
                                isUpdatedBadge = server.isUpdatedBadge,
                                updatedBadgeAtMillis = server.updatedBadgeAtMillis,
                                remoteUpdatedAtMillis = server.updatedAtMillis,
                            )
                        ) {
                            StatusPill(
                                label = stringResource(R.string.admin_badge_updated),
                                color = IosGreen
                            )
                        }
                        if (remaining != null) {
                            StatusPill(
                                label = remaining.formattedLabel,
                                color = if (remaining.isExpired) IosRed else IosGreen
                            )
                        }
                        val editDesc = stringResource(R.string.admin_action_edit_server)
                        IconButton(
                            onClick = { onRenameClick(server) },
                            modifier = Modifier
                                .size(48.dp)
                                .semantics { contentDescription = editDesc }
                                .testTag("admin_edit_server_${server.id}")
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_edit_24dp),
                                contentDescription = null,
                                tint = IosGray,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Text(
                        text = when {
                            isPublicSrv -> "Tüm Kullanıcılar • Herkese Açık"
                            !memberName.isNullOrBlank() -> "$memberName • ${server.targetEmail}"
                            else -> server.targetEmail
                        },
                        color = if (isPublicSrv) IosBlue else IosGray,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(
                            R.string.admin_server_expires_at,
                            MessagingFormatter.formatTurkishDateTime(server.expiresAtMillis)
                        ),
                        color = IosGray,
                        fontSize = 12.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onBindClick(server) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, IosGreen.copy(alpha = 0.6f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("admin_bind_server_${server.id}")
                        ) {
                            Text(
                                text = stringResource(R.string.admin_action_bind),
                                color = IosGreen,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                        OutlinedButton(
                            onClick = { onExtendClick(server) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, IosBlue.copy(alpha = 0.5f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 44.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.admin_action_extend),
                                color = IosBlue,
                                fontSize = 12.5.sp,
                                maxLines = 1
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onRenameClick(server) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, IosSeparatorDark),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 44.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.admin_action_edit_server),
                                color = Color.White,
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                        OutlinedButton(
                            onClick = { onDeleteClick(server) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, IosRed.copy(alpha = 0.5f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(0.75f)
                                .defaultMinSize(minHeight = 44.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.action_delete),
                                color = IosRed,
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val isResending = resendingServerIds.contains(server.id)
                        OutlinedButton(
                            onClick = { onResendClick(server) },
                            enabled = !isResending,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isResending) IosSeparatorDark else Color(0xFFF59E0B).copy(alpha = 0.65f)
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("admin_resend_server_${server.id}")
                        ) {
                            Text(
                                text = stringResource(
                                    if (isResending) R.string.admin_action_resending
                                    else R.string.admin_action_resend
                                ),
                                color = if (isResending) IosGray else Color(0xFFF59E0B),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                        OutlinedButton(
                            onClick = { onAssignQuotaClick(server) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.7f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("admin_server_quota_${server.id}")
                        ) {
                            Text(
                                text = stringResource(R.string.admin_action_assign_quota),
                                color = Color(0xFF38BDF8),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                        if (isPublicSrv) {
                            OutlinedButton(
                                onClick = { onShowUsersClick(server) },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, Color(0xFF00D4FF).copy(alpha = 0.65f)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("admin_public_users_${server.id}")
                            ) {
                                Text(
                                    text = stringResource(R.string.admin_action_public_users),
                                    color = Color(0xFF00D4FF),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal data class AssignCardDraft(
    val id: Int,
    val rawUri: String = "",
    val customName: String = "",
    val nameManuallyEdited: Boolean = false,
    val countryCode: String? = null,
)

internal fun applyUriInputToDrafts(
    current: List<AssignCardDraft>,
    cardIndex: Int,
    newInput: String,
    nextIdProvider: () -> Int,
): List<AssignCardDraft> {
    if (cardIndex !in current.indices) return current
    val lines = newInput.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val updated = current.toMutableList()
    if (lines.size > 1) {
        val existing = updated[cardIndex]
        val firstLine = lines.first()
        val firstName = if (!existing.nameManuallyEdited) {
            MessagingFormatter.extractFragmentServerName(firstLine).orEmpty()
        } else {
            existing.customName
        }
        updated[cardIndex] = existing.copy(rawUri = firstLine, customName = firstName)
        lines.drop(1).forEachIndexed { offset, line ->
            val autoName = MessagingFormatter.extractFragmentServerName(line).orEmpty()
            updated.add(
                cardIndex + 1 + offset,
                AssignCardDraft(
                    id = nextIdProvider(),
                    rawUri = line,
                    customName = autoName,
                    nameManuallyEdited = false,
                )
            )
        }
    } else {
        val existing = updated[cardIndex]
        val autoName = if (!existing.nameManuallyEdited) {
            MessagingFormatter.extractFragmentServerName(newInput.trim()).orEmpty()
        } else {
            existing.customName
        }
        updated[cardIndex] = existing.copy(rawUri = newInput, customName = autoName)
    }
    return updated
}

@Composable
internal fun AdminAssignServerTab(
    isBusy: Boolean,
    onPickDateTime: (Context, Long, (Long) -> Unit) -> Unit,
    onAssignBatch: (
        targetEmail: String?,
        isPublic: Boolean,
        entries: List<BatchServerEntry>,
        expiresAtMillis: Long,
        onReset: () -> Unit,
    ) -> Unit,
) {
    val context = LocalContext.current
    var isPublicMode by remember { mutableStateOf(false) }
    var targetEmail by remember { mutableStateOf("") }
    var nextCardId by remember { mutableIntStateOf(2) }
    val drafts = remember { mutableStateListOf(AssignCardDraft(id = 1)) }
    var expiresAtMillis by remember {
        mutableLongStateOf(System.currentTimeMillis() + 30L * 24L * 60L * 60L * 1000L)
    }
    var localSubmitting by remember { mutableStateOf(false) }
    LaunchedEffect(isBusy) {
        if (!isBusy) {
            localSubmitting = false
        }
    }

    val hasValidDraft = drafts.any { it.rawUri.isNotBlank() }
    val canSubmit = !isBusy && !localSubmitting && hasValidDraft && (isPublicMode || targetEmail.isNotBlank())

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AdminCard {
            Text(
                text = stringResource(R.string.admin_assign_recipient_mode),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (!isPublicMode) MaterialTheme.colorScheme.primary else Color.Transparent)
                        .clickable { isPublicMode = false }
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                        .testTag("admin_assign_mode_member"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.admin_assign_mode_member),
                        color = if (!isPublicMode) MaterialTheme.colorScheme.onPrimary else IosGray,
                        fontSize = 12.sp,
                        fontWeight = if (!isPublicMode) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (isPublicMode) MaterialTheme.colorScheme.primary else Color.Transparent)
                        .clickable { isPublicMode = true }
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                        .testTag("admin_assign_mode_public"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.admin_assign_mode_public),
                        color = if (isPublicMode) MaterialTheme.colorScheme.onPrimary else IosGray,
                        fontSize = 12.sp,
                        fontWeight = if (isPublicMode) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (!isPublicMode) {
                AdminDarkTextField(
                    value = targetEmail,
                    onValueChange = { targetEmail = it },
                    label = stringResource(R.string.admin_label_target_email),
                    placeholder = "kullanici@gmail.com"
                )
            } else {
                Text(
                    text = stringResource(R.string.admin_assign_public_note),
                    color = IosBlue,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Text(
                text = stringResource(
                    R.string.admin_server_expires_at,
                    MessagingFormatter.formatTurkishDateTime(expiresAtMillis)
                ),
                color = Color.White,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DurationPresetButton("+7 Gün", Modifier.weight(1f)) {
                    expiresAtMillis = System.currentTimeMillis() + 7L * 24L * 60L * 60L * 1000L
                }
                DurationPresetButton("+30 Gün", Modifier.weight(1f)) {
                    expiresAtMillis = System.currentTimeMillis() + 30L * 24L * 60L * 60L * 1000L
                }
                OutlinedButton(
                    onClick = { onPickDateTime(context, expiresAtMillis) { expiresAtMillis = it } },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, IosBlue.copy(alpha = 0.5f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                ) {
                    Text(
                        text = stringResource(R.string.admin_pick_datetime),
                        color = IosBlue,
                        fontSize = 12.sp
                    )
                }
            }
        }

        drafts.forEachIndexed { index, draft ->
            val removeDesc = stringResource(R.string.admin_assign_remove_card)
            AdminCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.admin_assign_server_card_title, index + 1),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (drafts.size > 1) {
                        IconButton(
                            onClick = {
                                if (index in drafts.indices && drafts.size > 1) {
                                    drafts.removeAt(index)
                                }
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .semantics { contentDescription = removeDesc }
                                .testTag("admin_remove_server_card_$index")
                        ) {
                            Text(
                                text = "×",
                                color = IosRed,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                AdminDarkTextField(
                    value = draft.rawUri,
                    onValueChange = { newText ->
                        val nextList = applyUriInputToDrafts(
                            current = drafts.toList(),
                            cardIndex = index,
                            newInput = newText,
                            nextIdProvider = { nextCardId++ },
                        )
                        drafts.clear()
                        drafts.addAll(nextList)
                    },
                    label = stringResource(R.string.admin_assign_link_label),
                    placeholder = stringResource(R.string.admin_assign_link_placeholder),
                    maxLines = 4
                )

                AdminDarkTextField(
                    value = draft.customName,
                    onValueChange = { newName ->
                        if (index in drafts.indices) {
                            drafts[index] = drafts[index].copy(
                                customName = newName,
                                nameManuallyEdited = newName.isNotBlank(),
                            )
                        }
                    },
                    label = stringResource(R.string.admin_assign_name_label),
                    placeholder = stringResource(R.string.admin_assign_name_placeholder)
                )

                CountryFlagSelectorField(
                    selectedCountryCode = draft.countryCode,
                    onCountrySelected = { code ->
                        if (index in drafts.indices) {
                            drafts[index] = drafts[index].copy(countryCode = code)
                        }
                    },
                )
            }
        }

        OutlinedButton(
            onClick = {
                drafts.add(AssignCardDraft(id = nextCardId++))
            },
            enabled = !isBusy,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("admin_add_server_card_button")
        ) {
            Text(
                text = "+ ${stringResource(R.string.admin_assign_add_server_btn)}",
                color = MaterialTheme.colorScheme.primary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Button(
            onClick = {
                if (localSubmitting || isBusy) return@Button
                localSubmitting = true
                val entries = drafts
                    .filter { it.rawUri.isNotBlank() }
                    .mapIndexed { idx, item ->
                        BatchServerEntry(
                            rawUri = item.rawUri.trim(),
                            serverName = item.customName.trim().takeIf { it.isNotEmpty() },
                            sortOrder = idx,
                            countryCode = item.countryCode,
                        )
                    }
                onAssignBatch(
                    targetEmail.takeIf { !isPublicMode },
                    isPublicMode,
                    entries,
                    expiresAtMillis,
                ) {
                    targetEmail = ""
                    drafts.clear()
                    drafts.add(AssignCardDraft(id = nextCardId++))
                }
            },
            enabled = canSubmit,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                disabledContentColor = IosGray,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("admin_assign_server_button")
        ) {
            Text(
                text = stringResource(R.string.admin_assign_batch_submit),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
internal fun AdminAnnouncementTab(
    isBusy: Boolean,
    announcements: List<AppAnnouncementItem>,
    onPublish: (title: String, message: String, isMaintenance: Boolean, targetEmail: String?, onReset: () -> Unit) -> Unit,
    onUndoAnnouncementClick: (AppAnnouncementItem) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var targetEmail by remember { mutableStateOf("") }
    var isMaintenance by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "announce_form") {
            AdminCard {
                Text(
                    text = stringResource(R.string.admin_announce_title),
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )

                AdminDarkTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = stringResource(R.string.admin_label_announcement_title),
                    placeholder = "Planlı Bakım / Duyuru"
                )

                AdminDarkTextField(
                    value = message,
                    onValueChange = { message = it },
                    label = stringResource(R.string.admin_label_announcement_body),
                    placeholder = "Kullanıcılara iletilecek duyuru metni...",
                    maxLines = 5
                )

                AdminDarkTextField(
                    value = targetEmail,
                    onValueChange = { targetEmail = it },
                    label = stringResource(R.string.admin_label_target_email_optional),
                    placeholder = "Boş bırakılırsa tüm kullanıcılar"
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.admin_label_is_maintenance),
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Switch(
                        checked = isMaintenance,
                        onCheckedChange = { isMaintenance = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = IosOrange,
                            uncheckedThumbColor = IosGray,
                            uncheckedTrackColor = IosCardElevatedDark,
                        )
                    )
                }

                Button(
                    onClick = {
                        onPublish(
                            title,
                            message,
                            isMaintenance,
                            targetEmail.takeIf { it.isNotBlank() }
                        ) {
                            title = ""
                            message = ""
                            targetEmail = ""
                            isMaintenance = false
                        }
                    },
                    enabled = !isBusy && title.isNotBlank() && message.isNotBlank(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        disabledContentColor = IosGray,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("admin_publish_announcement_button")
                ) {
                    Text(
                        text = stringResource(R.string.admin_announce_submit),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        if (announcements.isNotEmpty()) {
            item(key = "recent_ann_header") {
                SectionHeaderText(stringResource(R.string.admin_recent_announcements))
            }
            items(announcements, key = { "ann_${it.id}" }, contentType = { "announcement" }) { ann ->
                AdminCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = AdminPrivacy.maskSensitiveText(ann.title),
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = MessagingFormatter.formatTurkishDateTime(ann.createdAtMillis),
                            color = IosGray,
                            fontSize = 11.sp
                        )
                    }
                    Text(
                        text = AdminPrivacy.maskSensitiveText(ann.message),
                        color = Color(0xFFE5E5EA),
                        fontSize = 13.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = ann.targetEmail?.takeIf { it.isNotBlank() } ?: "Tüm kullanıcılar",
                            color = IosGray,
                            fontSize = 11.5.sp,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        OutlinedButton(
                            onClick = { onUndoAnnouncementClick(ann) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, IosRed.copy(alpha = 0.5f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("admin_undo_ann_${ann.id}")
                        ) {
                            Text(
                                text = stringResource(R.string.admin_action_undo),
                                color = IosRed,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AdminBindServerDialog(
    server: ManagedServerItem,
    onPickDateTime: (Context, Long, (Long) -> Unit) -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (newVlessUri: String, newExpiresAtMillis: Long) -> Unit,
) {
    val context = LocalContext.current
    var rawLink by remember(server) { mutableStateOf(server.vlessUri) }
    var expiresAtMillis by remember(server) {
        val base = max(System.currentTimeMillis(), server.expiresAtMillis)
        mutableLongStateOf(
            if (server.expiresAtMillis > System.currentTimeMillis()) base
            else System.currentTimeMillis() + 30L * 24L * 60L * 60L * 1000L
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(R.string.admin_bind_dialog_title),
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            val isPublicSrv = server.isPublic ||
                server.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
            val targetLabel = if (isPublicSrv) {
                stringResource(R.string.admin_badge_public)
            } else {
                server.targetEmail
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(
                        R.string.admin_bind_dialog_subtitle,
                        server.serverName,
                        targetLabel
                    ),
                    color = IosGray,
                    fontSize = 12.5.sp
                )
                AdminDarkTextField(
                    value = rawLink,
                    onValueChange = { rawLink = it },
                    label = stringResource(R.string.admin_label_server_link),
                    placeholder = "vless://...#sunucu_adi",
                    maxLines = 4
                )
                Text(
                    text = stringResource(
                        R.string.admin_server_expires_at,
                        MessagingFormatter.formatTurkishDateTime(expiresAtMillis)
                    ),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DurationPresetButton("+7 Gün", Modifier.weight(1f)) {
                        expiresAtMillis = System.currentTimeMillis() + 7L * 24L * 60L * 60L * 1000L
                    }
                    DurationPresetButton("+30 Gün", Modifier.weight(1f)) {
                        expiresAtMillis = System.currentTimeMillis() + 30L * 24L * 60L * 60L * 1000L
                    }
                    OutlinedButton(
                        onClick = { onPickDateTime(context, expiresAtMillis) { expiresAtMillis = it } },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.admin_pick_datetime),
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 11.5.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSubmit(rawLink, expiresAtMillis) },
                enabled = rawLink.isNotBlank()
            ) {
                Text(stringResource(R.string.admin_bind_submit), color = IosGreen)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_back), color = IosGray)
            }
        }
    )
}

@Composable
internal fun SectionHeaderText(text: String) {
    Text(
        text = text,
        color = IosGray,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(bottom = 2.dp)
    )
}

@Composable
internal fun AdminCard(content: @Composable () -> Unit) {
    val themeStyle = LocalMyintThemeStyle.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = if (themeStyle.isThemed) themeStyle.cardBackground else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, themeStyle.cardBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            content()
        }
    }
}

@Composable
internal fun AdminEmptyHint(text: String) {
    val themeStyle = LocalMyintThemeStyle.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (themeStyle.isThemed) themeStyle.cardBackground else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, themeStyle.cardBorder)
    ) {
        Text(
            text = text,
            color = IosGray,
            fontSize = 13.5.sp,
            modifier = Modifier.padding(16.dp)
        )
    }
}

@Composable
internal fun StatusPill(label: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
internal fun DurationPresetButton(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val themeStyle = LocalMyintThemeStyle.current
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, themeStyle.cardBorder),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        modifier = modifier.defaultMinSize(minHeight = 44.dp)
    ) {
        Text(text = label, color = Color.White, fontSize = 12.sp)
    }
}

@Composable
internal fun AdminDarkTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    maxLines: Int = 1,
) {
    val themeStyle = LocalMyintThemeStyle.current
    val accent = MaterialTheme.colorScheme.primary
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(text = label, fontSize = 12.sp) },
        placeholder = { Text(text = placeholder, color = IosGray, fontSize = 13.sp) },
        singleLine = maxLines == 1,
        maxLines = maxLines,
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
        modifier = Modifier.fillMaxWidth()
    )
}
