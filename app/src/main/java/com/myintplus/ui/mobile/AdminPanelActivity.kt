package com.myintplus.ui.mobile

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Surface
import androidx.compose.ui.text.input.KeyboardType
import com.myintplus.AppConfig
import com.myintplus.R
import com.myintplus.dto.AppUserItem
import com.myintplus.dto.ManagedServerItem
import com.myintplus.dto.MessagingFormatter
import com.myintplus.dto.PublicServerUsageUser
import com.myintplus.extension.toast
import com.myintplus.extension.toastError
import com.myintplus.handler.AdminPrivacy
import com.myintplus.handler.ServerListOrganizer
import com.myintplus.ui.mobile.compose.CircularCountryFlag
import com.myintplus.ui.mobile.compose.CountryFlagSelectorField
import com.myintplus.handler.MmkvManager
import com.myintplus.ui.mobile.base.BaseComponentActivity
import com.myintplus.ui.mobile.compose.IosBackHeader
import com.myintplus.ui.mobile.compose.IosGray
import com.myintplus.ui.mobile.compose.IosRed
import com.myintplus.ui.mobile.compose.IosSeparatorDark
import com.myintplus.ui.mobile.compose.LocalMyintThemeStyle
import com.myintplus.vm.AdminPanelEvent
import com.myintplus.vm.AdminViewModel
import java.util.Calendar
import java.util.Locale
import kotlin.math.max

private enum class AdminTab(val labelRes: Int) {
    Requests(R.string.admin_tab_requests),
    Members(R.string.admin_tab_members),
    Servers(R.string.admin_tab_servers),
    Assign(R.string.admin_tab_assign),
    Announce(R.string.admin_tab_announce),
    ForcedUpdate(R.string.admin_tab_forced_update),
}

class AdminPanelActivity : BaseComponentActivity() {

    private val adminViewModel: AdminViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        val email = MmkvManager.getSignedInEmail()
        if (!AdminPrivacy.isVerifiedAdmin(email, MmkvManager.isAdminVerifiedForEmail(email))) {
            super.onCreate(savedInstanceState)
            toastError(R.string.error_admin_unauthorized)
            finish()
            return
        }
        super.onCreate(savedInstanceState)
    }

    @Composable
    override fun ScreenContent() {
        val context = LocalContext.current
        val signedInEmail = remember { MmkvManager.getSignedInEmail().orEmpty() }

        var selectedTabIndex by remember { mutableIntStateOf(0) }
        val dashboard by adminViewModel.dashboard.collectAsStateWithLifecycle()
        val isLoading by adminViewModel.isLoading.collectAsStateWithLifecycle()
        val resendingServerIds by adminViewModel.resendingServerIds.collectAsStateWithLifecycle()
        val publicServerUsers by adminViewModel.publicServerUsers.collectAsStateWithLifecycle()
        val publicServerUsersLoading by adminViewModel.publicServerUsersLoading.collectAsStateWithLifecycle()
        val publicServerUsersError by adminViewModel.publicServerUsersError.collectAsStateWithLifecycle()

        var replyTarget by remember { mutableStateOf<ReplyTarget?>(null) }
        var bindTarget by remember { mutableStateOf<ManagedServerItem?>(null) }
        var renameTarget by remember { mutableStateOf<ManagedServerItem?>(null) }
        var deleteTarget by remember { mutableStateOf<ManagedServerItem?>(null) }
        var quotaTarget by remember { mutableStateOf<AppUserItem?>(null) }
        var serverQuotaTarget by remember { mutableStateOf<ManagedServerItem?>(null) }
        var usersTarget by remember { mutableStateOf<ManagedServerItem?>(null) }
        var resetExpiredConfirmCount by remember { mutableStateOf<Int?>(null) }
        var showBulkEditDialog by remember { mutableStateOf(false) }

        val usersByEmail = remember(dashboard.users) {
            dashboard.users.associateBy { AdminPrivacy.normalizeEmail(it.email) }
        }

        LaunchedEffect(Unit) {
            adminViewModel.events.collect { event ->
                when (event) {
                    AdminPanelEvent.Unauthorized -> {
                        context.toastError(R.string.error_admin_unauthorized)
                        finish()
                    }
                    is AdminPanelEvent.ToastRes -> {
                        val arg = event.arg
                        if (arg != null) {
                            context.toast(context.getString(event.resId, arg))
                        } else {
                            context.toast(event.resId)
                        }
                    }
                    is AdminPanelEvent.ErrorText -> context.toastError(event.message)
                }
            }
        }

        LaunchedEffect(signedInEmail) {
            adminViewModel.loadDashboard(signedInEmail)
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .navigationBarsPadding()
        ) {
            IosBackHeader(
                title = stringResource(R.string.title_admin_panel),
                onBackClick = { finish() },
                actions = {
                    IconButton(
                        onClick = { adminViewModel.loadDashboard(signedInEmail) },
                        enabled = !isLoading,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("admin_refresh_button")
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh_24dp),
                            contentDescription = stringResource(R.string.messages_refresh),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            )

            AdminTabSelector(
                selectedIndex = selectedTabIndex,
                onSelect = { selectedTabIndex = it }
            )

            if (isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when (AdminTab.entries[selectedTabIndex]) {
                    AdminTab.Requests -> AdminRequestsTab(
                        renewals = dashboard.renewalRequests,
                        userMessages = dashboard.messages.filter {
                            it.senderRole.equals("user", ignoreCase = true)
                        },
                        sentAndAlertMessages = dashboard.messages.filter {
                            !it.senderRole.equals("user", ignoreCase = true)
                        },
                        usersByEmail = usersByEmail,
                        onReplyClick = { target -> replyTarget = target },
                        onDeleteRenewalClick = { req ->
                            adminViewModel.deleteRenewalRequest(signedInEmail, req)
                        },
                        onDeleteMessageClick = { msg ->
                            adminViewModel.deleteAppMessage(signedInEmail, msg)
                        },
                    )

                    AdminTab.Members -> AdminMembersTab(
                        members = dashboard.users,
                        managedServers = dashboard.managedServers,
                        membersError = dashboard.membersError,
                        onRetryClick = { adminViewModel.loadDashboard(signedInEmail) },
                        onAssignQuotaClick = { quotaTarget = it },
                    )

                    AdminTab.Servers -> AdminServersTab(
                        servers = dashboard.managedServers,
                        usersByEmail = usersByEmail,
                        resendingServerIds = resendingServerIds,
                        onBindClick = { bindTarget = it },
                        onRenameClick = { renameTarget = it },
                        onBulkEditClick = { showBulkEditDialog = true },
                        onExtendClick = { server ->
                            val baseMillis = max(
                                System.currentTimeMillis(),
                                server.expiresAtMillis
                            ) + 30L * 24L * 60L * 60L * 1000L
                            pickDateTime(context, baseMillis) { pickedMillis ->
                                adminViewModel.extendManagedServer(signedInEmail, server, pickedMillis)
                            }
                        },
                        onAssignQuotaClick = { serverQuotaTarget = it },
                        onResendClick = { server ->
                            adminViewModel.resendManagedServer(signedInEmail, server)
                        },
                        onShowUsersClick = { server ->
                            usersTarget = server
                            adminViewModel.loadPublicServerUsers(server.id)
                        },
                        onDeleteClick = { deleteTarget = it },
                        onResetExpiredClick = { expiredCount ->
                            if (expiredCount <= 0) {
                                context.toast(R.string.admin_reset_expired_none)
                            } else {
                                resetExpiredConfirmCount = expiredCount
                            }
                        },
                    )

                    AdminTab.Assign -> AdminAssignServerTab(
                        isBusy = isLoading,
                        onPickDateTime = ::pickDateTime,
                        onAssignBatch = { targetEmail, isPublic, entries, expiresAtMillis, onReset ->
                            adminViewModel.assignBatchManagedServers(
                                signedInEmail = signedInEmail,
                                targetEmail = targetEmail,
                                isPublic = isPublic,
                                entries = entries,
                                expiresAtMillis = expiresAtMillis,
                                onReset = onReset,
                            )
                        }
                    )

                    AdminTab.Announce -> AdminAnnouncementTab(
                        isBusy = isLoading,
                        announcements = dashboard.announcements,
                        onPublish = { title, message, isMaintenance, targetEmail, onReset ->
                            adminViewModel.publishAnnouncement(
                                signedInEmail = signedInEmail,
                                title = title,
                                message = message,
                                isMaintenance = isMaintenance,
                                targetEmail = targetEmail,
                                onReset = onReset,
                            )
                        },
                        onUndoAnnouncementClick = { ann ->
                            adminViewModel.deleteAnnouncement(signedInEmail, ann)
                        }
                    )

                    AdminTab.ForcedUpdate -> AdminForcedUpdateTab(
                        signedInEmail = signedInEmail,
                        members = dashboard.users,
                    )
                }
            }
        }

        replyTarget?.let { target ->
            AdminReplyDialog(
                target = target,
                onDismiss = { replyTarget = null },
                onSend = { title, body ->
                    adminViewModel.sendAdminReply(
                        signedInEmail = signedInEmail,
                        targetEmail = target.userEmail,
                        title = title,
                        body = body,
                        renewalRequestId = target.renewalRequestId,
                        targetUserName = target.userName,
                        onSuccess = { replyTarget = null },
                    )
                }
            )
        }

        bindTarget?.let { server ->
            AdminBindServerDialog(
                server = server,
                onPickDateTime = ::pickDateTime,
                onDismiss = { bindTarget = null },
                onSubmit = { newUri, newExpiresAtMillis ->
                    adminViewModel.bindManagedServer(
                        signedInEmail = signedInEmail,
                        server = server,
                        newUri = newUri,
                        newExpiresAtMillis = newExpiresAtMillis,
                        onSuccess = { bindTarget = null },
                    )
                }
            )
        }

        renameTarget?.let { server ->
            AdminRenameServerDialog(
                server = server,
                onDismiss = { renameTarget = null },
                onSave = { newName, newCountryCode ->
                    adminViewModel.updateManagedServerMeta(
                        signedInEmail = signedInEmail,
                        server = server,
                        newName = newName,
                        countryCode = newCountryCode,
                        onSuccess = { renameTarget = null },
                    )
                }
            )
        }

        if (showBulkEditDialog) {
            AdminBulkEditServersDialog(
                servers = dashboard.managedServers,
                usersByEmail = usersByEmail,
                onDismiss = { showBulkEditDialog = false },
                onSave = { targetEmail, isPublic, baseName, applyCountry, countryCode, individualUpdates ->
                    adminViewModel.bulkUpdateUserServers(
                        signedInEmail = signedInEmail,
                        targetEmail = targetEmail,
                        isPublic = isPublic,
                        baseName = baseName,
                        applyCountry = applyCountry,
                        countryCode = countryCode,
                        individualUpdates = individualUpdates,
                        onSuccess = { showBulkEditDialog = false },
                    )
                }
            )
        }

        quotaTarget?.let { member ->
            AdminMemberQuotaDialog(
                member = member,
                onDismiss = { quotaTarget = null },
                onSave = { quotaGb ->
                    adminViewModel.setUserQuota(
                        signedInEmail = signedInEmail,
                        targetEmail = member.email,
                        quotaGb = quotaGb,
                        onSuccess = { quotaTarget = null },
                    )
                }
            )
        }

        serverQuotaTarget?.let { srv ->
            AdminServerQuotaDialog(
                server = srv,
                onDismiss = { serverQuotaTarget = null },
                onSave = { quotaGb, quotaLabel ->
                    adminViewModel.setServerQuota(
                        signedInEmail = signedInEmail,
                        serverId = srv.id,
                        quotaGb = quotaGb,
                        quotaLabel = quotaLabel,
                        onSuccess = { serverQuotaTarget = null },
                    )
                }
            )
        }

        usersTarget?.let { server ->
            AdminPublicServerUsersDialog(
                server = server,
                users = publicServerUsers,
                isLoading = publicServerUsersLoading,
                errorMessage = publicServerUsersError,
                onRetry = { adminViewModel.loadPublicServerUsers(server.id) },
                onDismiss = {
                    usersTarget = null
                    adminViewModel.clearPublicServerUsers()
                },
            )
        }

        deleteTarget?.let { server ->
            AlertDialog(
                onDismissRequest = { deleteTarget = null },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                title = {
                    Text(
                        text = stringResource(R.string.admin_delete_server_title),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                text = {
                    val isPublicSrv = server.isPublic ||
                        server.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
                    Text(
                        text = if (isPublicSrv) {
                            stringResource(R.string.admin_delete_public_confirm, server.serverName)
                        } else {
                            stringResource(
                                R.string.admin_delete_server_confirm,
                                server.serverName,
                                server.targetEmail
                            )
                        },
                        color = Color(0xFFE5E5EA)
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val deleting = server
                            deleteTarget = null
                            adminViewModel.deleteManagedServer(signedInEmail, deleting)
                        }
                    ) {
                        Text(stringResource(R.string.action_delete), color = IosRed)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { deleteTarget = null }) {
                        Text(stringResource(R.string.action_back), color = IosGray)
                    }
                }
            )
        }

        resetExpiredConfirmCount?.let { count ->
            AlertDialog(
                onDismissRequest = { resetExpiredConfirmCount = null },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                title = {
                    Text(
                        text = stringResource(R.string.admin_reset_expired_title),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                text = {
                    Text(
                        text = stringResource(R.string.admin_reset_expired_confirm, count),
                        color = Color(0xFFE5E5EA)
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            resetExpiredConfirmCount = null
                            adminViewModel.resetExpiredManagedServers(signedInEmail)
                        }
                    ) {
                        Text(stringResource(R.string.admin_action_reset_expired), color = IosRed)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { resetExpiredConfirmCount = null }) {
                        Text(stringResource(R.string.action_back), color = IosGray)
                    }
                }
            )
        }
    }
}

@Composable
private fun AdminTabSelector(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val themeStyle = LocalMyintThemeStyle.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(themeStyle.tabBarBackground)
            .horizontalScroll(rememberScrollState())
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        AdminTab.entries.forEachIndexed { index, tab ->
            val selected = selectedIndex == index
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = 40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .testTag("admin_tab_${tab.name.lowercase()}"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(tab.labelRes),
                    color = if (selected) MaterialTheme.colorScheme.onPrimary else IosGray,
                    fontSize = 12.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun AdminReplyDialog(
    target: ReplyTarget,
    onDismiss: () -> Unit,
    onSend: (title: String, body: String) -> Unit,
) {
    var title by remember(target) { mutableStateOf(target.defaultTitle) }
    var body by remember(target) { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(
                    R.string.admin_reply_dialog_title,
                    "${target.userName} (${target.userEmail})"
                ),
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AdminDarkTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = stringResource(R.string.admin_label_reply_title),
                    placeholder = "Yönetim Yanıtı"
                )
                AdminDarkTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = stringResource(R.string.admin_label_reply_body),
                    placeholder = "Mesajınızı yazın...",
                    maxLines = 4
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSend(title, body) },
                enabled = body.isNotBlank()
            ) {
                Text(stringResource(R.string.messages_send), color = MaterialTheme.colorScheme.primary)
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
private fun AdminRenameServerDialog(
    server: ManagedServerItem,
    onDismiss: () -> Unit,
    onSave: (String, String?) -> Unit,
) {
    var name by remember(server) { mutableStateOf(server.serverName) }
    var countryCode by remember(server) { mutableStateOf(server.countryCode) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(R.string.admin_edit_server_title),
                color = Color.White,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AdminDarkTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = stringResource(R.string.admin_label_server_name),
                    placeholder = server.serverName
                )
                CountryFlagSelectorField(
                    selectedCountryCode = countryCode,
                    onCountrySelected = { countryCode = it },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name.trim(), countryCode) },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("admin_edit_server_save_button")
            ) {
                Text(stringResource(R.string.admin_action_save), color = MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_back), color = IosGray)
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdminBulkEditServersDialog(
    servers: List<ManagedServerItem>,
    usersByEmail: Map<String, AppUserItem>,
    onDismiss: () -> Unit,
    onSave: (
        targetEmail: String,
        isPublic: Boolean,
        baseName: String?,
        applyCountry: Boolean,
        countryCode: String?,
        individualUpdates: List<Triple<String, String, String?>>,
    ) -> Unit,
) {
    val groups = remember(servers) {
        val grouped = servers.groupBy { srv ->
            if (srv.isPublic || srv.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)) {
                AppConfig.PUBLIC_SERVER_TARGET_EMAIL
            } else {
                AdminPrivacy.normalizeEmail(srv.targetEmail)
            }
        }
        grouped.keys.sortedWith(compareBy<String> {
            if (it == AppConfig.PUBLIC_SERVER_TARGET_EMAIL) 0 else 1
        }.thenBy { it })
    }
    var selectedGroup by remember(groups) { mutableStateOf(groups.firstOrNull().orEmpty()) }
    val groupServers = remember(servers, selectedGroup) {
        ServerListOrganizer.sortManagedServers(
            servers.filter { srv ->
                val isPub = srv.isPublic || srv.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
                if (selectedGroup == AppConfig.PUBLIC_SERVER_TARGET_EMAIL) isPub
                else !isPub && AdminPrivacy.normalizeEmail(srv.targetEmail) == selectedGroup
            }
        )
    }
    var sharedBaseName by remember(selectedGroup) { mutableStateOf("") }
    var applyCountry by remember(selectedGroup) { mutableStateOf(false) }
    var selectedCountryCode by remember(selectedGroup) { mutableStateOf<String?>(null) }
    var perRowNames by remember(selectedGroup, groupServers) {
        mutableStateOf(groupServers.associate { it.id to it.serverName })
    }
    val isPublicGroup = selectedGroup == AppConfig.PUBLIC_SERVER_TARGET_EMAIL

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(R.string.admin_bulk_edit_title),
                color = Color.White,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.admin_bulk_edit_group_label),
                    color = IosGray,
                    fontSize = 12.sp
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    groups.forEach { groupKey ->
                        val isPub = groupKey == AppConfig.PUBLIC_SERVER_TARGET_EMAIL
                        val label = if (isPub) {
                            stringResource(R.string.admin_badge_public)
                        } else {
                            val name = AdminPrivacy.resolveRealDisplayName(
                                usersByEmail[groupKey]?.displayName,
                                groupKey
                            )
                            name.ifBlank { groupKey }
                        }
                        val selected = selectedGroup == groupKey
                        Surface(
                            onClick = { selectedGroup = groupKey },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.06f),
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else IosSeparatorDark
                            ),
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(
                                text = label,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.White,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                AdminDarkTextField(
                    value = sharedBaseName,
                    onValueChange = { sharedBaseName = it },
                    label = stringResource(R.string.admin_bulk_edit_base_name_label),
                    placeholder = stringResource(R.string.admin_bulk_edit_base_name_hint)
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable { applyCountry = !applyCountry }
                ) {
                    Checkbox(
                        checked = applyCountry,
                        onCheckedChange = { applyCountry = it }
                    )
                    Text(
                        text = stringResource(R.string.admin_bulk_edit_apply_flag),
                        color = Color.White,
                        fontSize = 13.sp
                    )
                }

                if (applyCountry) {
                    CountryFlagSelectorField(
                        selectedCountryCode = selectedCountryCode,
                        onCountrySelected = { selectedCountryCode = it },
                    )
                }

                if (sharedBaseName.isBlank() && groupServers.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.admin_bulk_edit_per_row_hint),
                        color = IosGray,
                        fontSize = 11.5.sp
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(groupServers, key = { it.id }) { srv ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (!srv.countryCode.isNullOrBlank()) {
                                    CircularCountryFlag(countryCode = srv.countryCode, size = 24.dp)
                                }
                                OutlinedTextField(
                                    value = perRowNames[srv.id] ?: srv.serverName,
                                    onValueChange = { next ->
                                        perRowNames = perRowNames.toMutableMap().apply { put(srv.id, next) }
                                    },
                                    singleLine = true,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = Color.White,
                                        unfocusedTextColor = Color.White,
                                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                                        unfocusedBorderColor = IosSeparatorDark,
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val baseClean = sharedBaseName.trim().takeIf { it.isNotEmpty() }
            val individualUpdates = if (baseClean == null) {
                groupServers.mapNotNull { srv ->
                    val edited = (perRowNames[srv.id] ?: srv.serverName).trim()
                    val nameChanged = edited.isNotEmpty() && edited != srv.serverName
                    val flagChanged = applyCountry && selectedCountryCode != srv.countryCode
                    if (nameChanged || flagChanged) {
                        Triple(
                            srv.id,
                            edited.ifEmpty { srv.serverName },
                            if (applyCountry) selectedCountryCode else srv.countryCode
                        )
                    } else null
                }
            } else {
                emptyList()
            }
            val canSave = groupServers.isNotEmpty() && (baseClean != null || applyCountry || individualUpdates.isNotEmpty())
            TextButton(
                enabled = canSave,
                onClick = {
                    onSave(
                        selectedGroup,
                        isPublicGroup,
                        baseClean,
                        applyCountry,
                        selectedCountryCode,
                        individualUpdates,
                    )
                },
                modifier = Modifier.testTag("admin_bulk_edit_save_button")
            ) {
                Text(stringResource(R.string.admin_action_save), color = MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_back), color = IosGray)
            }
        }
    )
}

private enum class AdminQuotaSelection {
    DEFAULT,
    UNLIMITED,
    CUSTOM,
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdminMemberQuotaDialog(
    member: AppUserItem,
    onDismiss: () -> Unit,
    onSave: (Double?) -> Unit,
) {
    val context = LocalContext.current
    val initialGbText = remember(member.quotaBytes) {
        val q = member.quotaBytes?.takeIf { it > 0L }
        if (q == null) {
            ""
        } else {
            val gb = q / (1024.0 * 1024.0 * 1024.0)
            val rounded = kotlin.math.round(gb)
            if (kotlin.math.abs(gb - rounded) < 0.05) {
                rounded.toLong().toString()
            } else {
                String.format(Locale.US, "%.1f", gb)
            }
        }
    }
    var customGbText by remember(member) { mutableStateOf(initialGbText) }
    var selectedMode by remember(member) {
        mutableStateOf(
            when {
                member.quotaBytes == -1L -> AdminQuotaSelection.UNLIMITED
                member.quotaBytes != null && member.quotaBytes > 0L -> AdminQuotaSelection.CUSTOM
                else -> AdminQuotaSelection.DEFAULT
            }
        )
    }
    var validationError by remember(member) { mutableStateOf<String?>(null) }
    val presetValues = remember { listOf(10, 25, 50, 100) }
    val amberAccent = Color(0xFFF59E0B)
    val cyanAccent = Color(0xFF00D4FF)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(R.string.admin_quota_dialog_title),
                color = Color.White,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.admin_quota_dialog_subtitle, member.email),
                    color = Color(0xFFD6CEB8),
                    fontSize = 13.sp
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val isDefaultSelected = selectedMode == AdminQuotaSelection.DEFAULT
                    Surface(
                        onClick = {
                            selectedMode = AdminQuotaSelection.DEFAULT
                            customGbText = ""
                            validationError = null
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isDefaultSelected) Color.White.copy(alpha = 0.14f) else Color(0xFF232329),
                        border = BorderStroke(
                            1.dp,
                            if (isDefaultSelected) Color(0xFFA1A1AA) else IosSeparatorDark
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("admin_quota_chip_default")
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.admin_quota_chip_default),
                                color = if (isDefaultSelected) Color.White else Color(0xFFD4D4D8),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    val isUnlimitedSelected = selectedMode == AdminQuotaSelection.UNLIMITED
                    Surface(
                        onClick = {
                            selectedMode = AdminQuotaSelection.UNLIMITED
                            customGbText = ""
                            validationError = null
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isUnlimitedSelected) cyanAccent.copy(alpha = 0.22f) else Color(0xFF232329),
                        border = BorderStroke(
                            1.dp,
                            if (isUnlimitedSelected) cyanAccent else IosSeparatorDark
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("admin_quota_chip_unlimited")
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.admin_quota_badge_unlimited),
                                color = if (isUnlimitedSelected) cyanAccent else Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    presetValues.forEach { preset ->
                        val isPresetSelected = selectedMode == AdminQuotaSelection.CUSTOM &&
                            customGbText.trim().replace(',', '.').toDoubleOrNull() == preset.toDouble()
                        Surface(
                            onClick = {
                                selectedMode = AdminQuotaSelection.CUSTOM
                                customGbText = preset.toString()
                                validationError = null
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isPresetSelected) amberAccent.copy(alpha = 0.22f) else Color(0xFF232329),
                            border = BorderStroke(
                                1.dp,
                                if (isPresetSelected) amberAccent else IosSeparatorDark
                            ),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("admin_quota_chip_$preset")
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "$preset GB",
                                    color = if (isPresetSelected) amberAccent else Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = customGbText,
                    onValueChange = { next ->
                        customGbText = next
                        validationError = null
                        selectedMode = if (next.isBlank()) {
                            AdminQuotaSelection.DEFAULT
                        } else {
                            AdminQuotaSelection.CUSTOM
                        }
                    },
                    label = {
                        Text(
                            text = stringResource(R.string.admin_quota_custom_label),
                            color = IosGray,
                            fontSize = 12.sp
                        )
                    },
                    placeholder = {
                        Text(
                            text = stringResource(R.string.admin_quota_custom_placeholder),
                            color = IosGray.copy(alpha = 0.6f),
                            fontSize = 13.sp
                        )
                    },
                    supportingText = {
                        Text(
                            text = validationError ?: stringResource(R.string.admin_quota_zero_hint),
                            color = if (validationError != null) IosRed else IosGray,
                            fontSize = 11.5.sp
                        )
                    },
                    isError = validationError != null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = amberAccent,
                        unfocusedBorderColor = IosSeparatorDark,
                        errorBorderColor = IosRed,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = amberAccent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_quota_custom_input")
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    when (selectedMode) {
                        AdminQuotaSelection.DEFAULT -> onSave(null)
                        AdminQuotaSelection.UNLIMITED -> onSave(-1.0)
                        AdminQuotaSelection.CUSTOM -> {
                            val normalized = customGbText.trim().replace(',', '.')
                            if (normalized.isEmpty()) {
                                onSave(null)
                                return@TextButton
                            }
                            val parsedGb = normalized.toDoubleOrNull()
                            when {
                                parsedGb == null || parsedGb.isNaN() || parsedGb.isInfinite() || parsedGb < 0.0 -> {
                                    val msg = context.getString(R.string.admin_quota_invalid_input)
                                    validationError = msg
                                    context.toastError(R.string.admin_quota_invalid_input)
                                }
                                parsedGb == 0.0 -> onSave(null)
                                parsedGb > 1_000_000.0 -> {
                                    val msg = context.getString(R.string.admin_quota_invalid_input)
                                    validationError = msg
                                    context.toastError(R.string.admin_quota_invalid_input)
                                }
                                else -> onSave(parsedGb)
                            }
                        }
                    }
                },
                modifier = Modifier.testTag("admin_quota_save_button")
            ) {
                Text(stringResource(R.string.admin_action_save), color = amberAccent)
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
private fun AdminPublicServerUsersDialog(
    server: ManagedServerItem,
    users: List<PublicServerUsageUser>,
    isLoading: Boolean,
    errorMessage: String?,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(R.string.admin_public_users_title, server.serverName),
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            color = Color(0xFF00D4FF),
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }
                !errorMessage.isNullOrBlank() -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = errorMessage,
                            color = IosRed,
                            fontSize = 13.sp,
                        )
                        TextButton(onClick = onRetry) {
                            Text(
                                text = stringResource(R.string.messages_refresh),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                users.isEmpty() -> {
                    Text(
                        text = stringResource(R.string.admin_public_users_empty),
                        color = IosGray,
                        fontSize = 13.sp,
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 60.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(users, key = { it.userEmail }) { item ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = item.userEmail,
                                    color = Color.White,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(
                                        R.string.admin_public_users_row_meta,
                                        item.connectCount,
                                        MessagingFormatter.formatTurkishDateTime(item.lastConnectedAtMillis),
                                    ),
                                    color = IosGray,
                                    fontSize = 12.sp,
                                )
                            }
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = IosSeparatorDark,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_back), color = Color(0xFF00D4FF))
            }
        }
    )
}

private fun pickDateTime(
    context: Context,
    initialMillis: Long,
    onPicked: (Long) -> Unit,
) {
    val calendar = Calendar.getInstance().apply {
        timeInMillis = if (initialMillis > 0L) initialMillis else System.currentTimeMillis()
    }
    DatePickerDialog(
        context,
        { _, year, month, dayOfMonth ->
            TimePickerDialog(
                context,
                { _, hourOfDay, minute ->
                    val chosen = Calendar.getInstance().apply {
                        set(year, month, dayOfMonth, hourOfDay, minute, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                    onPicked(chosen.timeInMillis)
                },
                calendar.get(Calendar.HOUR_OF_DAY),
                calendar.get(Calendar.MINUTE),
                true,
            ).show()
        },
        calendar.get(Calendar.YEAR),
        calendar.get(Calendar.MONTH),
        calendar.get(Calendar.DAY_OF_MONTH),
    ).show()
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdminServerQuotaDialog(
    server: ManagedServerItem,
    onDismiss: () -> Unit,
    onSave: (Double?, String?) -> Unit,
) {
    val context = LocalContext.current
    val initialGbText = remember(server.quotaBytes) {
        val q = server.quotaBytes?.takeIf { it > 0L }
        if (q == null) {
            ""
        } else {
            val gb = q / (1024.0 * 1024.0 * 1024.0)
            val rounded = kotlin.math.round(gb)
            if (kotlin.math.abs(gb - rounded) < 0.05) {
                rounded.toLong().toString()
            } else {
                String.format(Locale.US, "%.1f", gb)
            }
        }
    }
    var customGbText by remember(server) { mutableStateOf(initialGbText) }
    var periodLabel by remember(server) { mutableStateOf(server.quotaLabel.orEmpty()) }
    var selectedMode by remember(server) {
        mutableStateOf(
            when {
                server.quotaBytes == -1L -> AdminQuotaSelection.UNLIMITED
                server.quotaBytes != null && server.quotaBytes > 0L -> AdminQuotaSelection.CUSTOM
                else -> AdminQuotaSelection.DEFAULT
            }
        )
    }
    var validationError by remember(server) { mutableStateOf<String?>(null) }
    val gbPresets = remember { listOf(5, 10, 25, 50, 100) }
    val labelPresets = remember { listOf("GÜNLÜK", "HAFTALIK", "AYLIK") }
    val amberAccent = Color(0xFFF59E0B)
    val cyanAccent = Color(0xFF38BDF8)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(R.string.admin_server_quota_dialog_title),
                color = Color.White,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = server.serverName,
                    color = Color(0xFFD6CEB8),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val isRemoveSelected = selectedMode == AdminQuotaSelection.DEFAULT
                    Surface(
                        onClick = {
                            selectedMode = AdminQuotaSelection.DEFAULT
                            customGbText = ""
                            periodLabel = ""
                            validationError = null
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isRemoveSelected) Color.White.copy(alpha = 0.14f) else Color(0xFF232329),
                        border = BorderStroke(
                            1.dp,
                            if (isRemoveSelected) Color(0xFFA1A1AA) else IosSeparatorDark
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("admin_server_quota_chip_none")
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.admin_server_quota_chip_none),
                                color = if (isRemoveSelected) Color.White else Color(0xFFD4D4D8),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    val isUnlimitedSelected = selectedMode == AdminQuotaSelection.UNLIMITED
                    Surface(
                        onClick = {
                            selectedMode = AdminQuotaSelection.UNLIMITED
                            customGbText = ""
                            validationError = null
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isUnlimitedSelected) cyanAccent.copy(alpha = 0.22f) else Color(0xFF232329),
                        border = BorderStroke(
                            1.dp,
                            if (isUnlimitedSelected) cyanAccent else IosSeparatorDark
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("admin_server_quota_chip_unlimited")
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.admin_quota_badge_unlimited),
                                color = if (isUnlimitedSelected) cyanAccent else Color.White,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    gbPresets.forEach { preset ->
                        val isPresetSelected = selectedMode == AdminQuotaSelection.CUSTOM &&
                            customGbText.trim().replace(',', '.').toDoubleOrNull() == preset.toDouble()
                        Surface(
                            onClick = {
                                selectedMode = AdminQuotaSelection.CUSTOM
                                customGbText = preset.toString()
                                validationError = null
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isPresetSelected) amberAccent.copy(alpha = 0.22f) else Color(0xFF232329),
                            border = BorderStroke(
                                1.dp,
                                if (isPresetSelected) amberAccent else IosSeparatorDark
                            ),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("admin_server_quota_chip_$preset")
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "$preset GB",
                                    color = if (isPresetSelected) amberAccent else Color.White,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = customGbText,
                    onValueChange = { next ->
                        customGbText = next
                        validationError = null
                        selectedMode = if (next.isBlank()) {
                            AdminQuotaSelection.DEFAULT
                        } else {
                            AdminQuotaSelection.CUSTOM
                        }
                    },
                    label = {
                        Text(
                            text = stringResource(R.string.admin_quota_custom_label),
                            color = IosGray,
                            fontSize = 12.sp
                        )
                    },
                    placeholder = {
                        Text(
                            text = stringResource(R.string.admin_quota_custom_placeholder),
                            color = IosGray.copy(alpha = 0.6f),
                            fontSize = 13.sp
                        )
                    },
                    supportingText = if (validationError != null) {
                        {
                            Text(
                                text = validationError.orEmpty(),
                                color = IosRed,
                                fontSize = 11.5.sp
                            )
                        }
                    } else null,
                    isError = validationError != null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = amberAccent,
                        unfocusedBorderColor = IosSeparatorDark,
                        errorBorderColor = IosRed,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = amberAccent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_server_quota_custom_input")
                )

                if (selectedMode == AdminQuotaSelection.CUSTOM) {
                    Text(
                        text = stringResource(R.string.admin_server_quota_label_title),
                        color = IosGray,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        labelPresets.forEach { presetLabel ->
                            val isSelected = periodLabel.trim().equals(presetLabel, ignoreCase = true)
                            Surface(
                                onClick = {
                                    periodLabel = if (isSelected) "" else presetLabel
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) cyanAccent.copy(alpha = 0.22f) else Color(0xFF232329),
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) cyanAccent else IosSeparatorDark
                                ),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("admin_server_quota_label_$presetLabel")
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = presetLabel,
                                        color = if (isSelected) cyanAccent else Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = periodLabel,
                        onValueChange = { periodLabel = it },
                        label = {
                            Text(
                                text = stringResource(R.string.admin_server_quota_label_hint),
                                color = IosGray,
                                fontSize = 12.sp
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = cyanAccent,
                            unfocusedBorderColor = IosSeparatorDark,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            cursorColor = cyanAccent,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_server_quota_label_input")
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    when (selectedMode) {
                        AdminQuotaSelection.DEFAULT -> onSave(null, null)
                        AdminQuotaSelection.UNLIMITED -> onSave(-1.0, null)
                        AdminQuotaSelection.CUSTOM -> {
                            val normalized = customGbText.trim().replace(',', '.')
                            if (normalized.isEmpty()) {
                                onSave(null, null)
                                return@TextButton
                            }
                            val parsedGb = normalized.toDoubleOrNull()
                            if (parsedGb == null || parsedGb.isNaN() || parsedGb.isInfinite() || parsedGb <= 0.0) {
                                val msg = context.getString(R.string.admin_quota_invalid_input)
                                validationError = msg
                                context.toastError(R.string.admin_quota_invalid_input)
                            } else {
                                onSave(parsedGb, periodLabel.trim().takeIf { it.isNotEmpty() })
                            }
                        }
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("admin_server_quota_save_button")
            ) {
                Text(
                    text = stringResource(R.string.action_save),
                    color = cyanAccent,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = IosGray
                )
            }
        }
    )
}
