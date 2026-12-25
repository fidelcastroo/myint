package com.myintplus.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.myintplus.R
import com.myintplus.dto.AdminDashboardData
import com.myintplus.dto.AppAnnouncementItem
import com.myintplus.dto.AppMessageItem
import com.myintplus.dto.BatchServerEntry
import com.myintplus.dto.ManagedServerItem
import com.myintplus.dto.PublicServerUsageUser
import com.myintplus.dto.RenewalRequestItem
import com.myintplus.handler.AdminPrivacy
import com.myintplus.handler.MessagingOpResult
import com.myintplus.handler.SettingsChangeManager
import com.myintplus.handler.SupabaseMessagingManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

sealed interface AdminPanelEvent {
    data object Unauthorized : AdminPanelEvent
    data class ToastRes(val resId: Int, val arg: Int? = null) : AdminPanelEvent
    data class ErrorText(val message: String) : AdminPanelEvent
}

class AdminViewModel : ViewModel() {

    private val _dashboard = MutableStateFlow(AdminDashboardData())
    val dashboard: StateFlow<AdminDashboardData> = _dashboard.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _events = MutableSharedFlow<AdminPanelEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<AdminPanelEvent> = _events.asSharedFlow()

    private val _resendingServerIds = MutableStateFlow<Set<String>>(emptySet())
    val resendingServerIds: StateFlow<Set<String>> = _resendingServerIds.asStateFlow()

    private val _publicServerUsers = MutableStateFlow<List<PublicServerUsageUser>>(emptyList())
    val publicServerUsers: StateFlow<List<PublicServerUsageUser>> = _publicServerUsers.asStateFlow()

    private val _publicServerUsersLoading = MutableStateFlow(false)
    val publicServerUsersLoading: StateFlow<Boolean> = _publicServerUsersLoading.asStateFlow()

    private val _publicServerUsersError = MutableStateFlow<String?>(null)
    val publicServerUsersError: StateFlow<String?> = _publicServerUsersError.asStateFlow()

    private val assignSubmitLock = AtomicBoolean(false)

    fun loadDashboard(signedInEmail: String) {
        viewModelScope.launch {
            loadDashboardInternal(signedInEmail)
        }
    }

    private suspend fun loadDashboardInternal(signedInEmail: String) {
        _isLoading.value = true
        try {
            val verified = SupabaseMessagingManager.verifyIsAdminRpc(signedInEmail)
            if (!AdminPrivacy.isVerifiedAdmin(signedInEmail, verified)) {
                _events.emit(AdminPanelEvent.Unauthorized)
                return
            }
            SupabaseMessagingManager.fetchAdminDashboardData()
                .onSuccess { data ->
                    _dashboard.value = data
                }
                .onFailure { err ->
                    _events.emit(AdminPanelEvent.ErrorText(err.message ?: "Yükleme hatası"))
                }
        } finally {
            _isLoading.value = false
        }
    }

    fun deleteRenewalRequest(signedInEmail: String, req: RenewalRequestItem) {
        runAdminOp(signedInEmail, successRes = R.string.admin_delete_done) {
            SupabaseMessagingManager.deleteRenewalRequest(req.id)
        }
    }

    fun deleteAppMessage(signedInEmail: String, msg: AppMessageItem) {
        val toastRes = if (msg.senderRole.equals("user", ignoreCase = true) ||
            msg.category.equals("admin_expiry", ignoreCase = true)
        ) {
            R.string.admin_delete_done
        } else {
            R.string.admin_undo_done
        }
        runAdminOp(signedInEmail, successRes = toastRes) {
            SupabaseMessagingManager.deleteAppMessage(msg.id)
        }
    }

    fun sendAdminReply(
        signedInEmail: String,
        targetEmail: String,
        title: String,
        body: String,
        renewalRequestId: String?,
        targetUserName: String?,
        onSuccess: () -> Unit,
    ) {
        runAdminOp(
            signedInEmail = signedInEmail,
            successRes = R.string.admin_reply_sent,
            onSuccess = onSuccess,
        ) {
            SupabaseMessagingManager.sendAdminReply(
                targetEmail = targetEmail,
                title = title,
                body = body,
                renewalRequestId = renewalRequestId,
                targetUserName = targetUserName,
            )
        }
    }

    fun bindManagedServer(
        signedInEmail: String,
        server: ManagedServerItem,
        newUri: String,
        newExpiresAtMillis: Long,
        onSuccess: () -> Unit,
    ) {
        runAdminOp(
            signedInEmail = signedInEmail,
            successRes = R.string.admin_server_bound,
            notifyGroupRefresh = true,
            onSuccess = onSuccess,
        ) {
            SupabaseMessagingManager.bindManagedServer(
                serverId = server.id,
                targetEmail = server.targetEmail,
                serverName = server.serverName,
                newVlessUri = newUri,
                newExpiresAtMillis = newExpiresAtMillis,
            )
        }
    }

    fun extendManagedServer(
        signedInEmail: String,
        server: ManagedServerItem,
        newExpiresAtMillis: Long,
    ) {
        runAdminOp(
            signedInEmail = signedInEmail,
            successRes = R.string.admin_server_extended,
            notifyGroupRefresh = true,
        ) {
            SupabaseMessagingManager.extendManagedServer(
                serverId = server.id,
                targetEmail = server.targetEmail,
                serverName = server.serverName,
                newExpiresAtMillis = newExpiresAtMillis,
            )
        }
    }

    fun renameManagedServer(
        signedInEmail: String,
        server: ManagedServerItem,
        newName: String,
        onSuccess: () -> Unit,
    ) {
        updateManagedServerMeta(
            signedInEmail = signedInEmail,
            server = server,
            newName = newName,
            countryCode = server.countryCode,
            onSuccess = onSuccess,
        )
    }

    fun updateManagedServerMeta(
        signedInEmail: String,
        server: ManagedServerItem,
        newName: String,
        countryCode: String?,
        onSuccess: () -> Unit,
    ) {
        runAdminOp(
            signedInEmail = signedInEmail,
            successRes = R.string.admin_server_updated_toast,
            notifyGroupRefresh = true,
            onSuccess = onSuccess,
        ) {
            SupabaseMessagingManager.updateManagedServerMeta(
                serverId = server.id,
                targetEmail = server.targetEmail,
                newName = newName,
                countryCode = countryCode,
            )
        }
    }

    fun bulkUpdateUserServers(
        signedInEmail: String,
        targetEmail: String,
        isPublic: Boolean,
        baseName: String?,
        applyCountry: Boolean,
        countryCode: String?,
        individualUpdates: List<Triple<String, String, String?>>,
        onSuccess: () -> Unit,
    ) {
        viewModelScope.launch {
            _isLoading.value = true
            try {
                SupabaseMessagingManager.bulkUpdateUserServers(
                    targetEmail = targetEmail,
                    isPublic = isPublic,
                    baseName = baseName,
                    applyCountry = applyCountry,
                    countryCode = countryCode,
                    individualUpdates = individualUpdates,
                ).onSuccess { updatedCount ->
                    SettingsChangeManager.makeSetupGroupTab()
                    onSuccess()
                    _events.emit(
                        AdminPanelEvent.ToastRes(R.string.admin_bulk_edit_success, updatedCount)
                    )
                    loadDashboardInternal(signedInEmail)
                }.onFailure { err ->
                    _events.emit(
                        AdminPanelEvent.ErrorText(err.message ?: "Toplu güncelleme başarısız")
                    )
                }
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun deleteManagedServer(signedInEmail: String, server: ManagedServerItem) {
        runAdminOp(
            signedInEmail = signedInEmail,
            successRes = R.string.admin_server_deleted,
            notifyGroupRefresh = true,
        ) {
            SupabaseMessagingManager.deleteManagedServer(
                serverId = server.id,
                targetEmail = server.targetEmail,
                serverName = server.serverName,
            )
        }
    }

    fun resendManagedServer(signedInEmail: String, server: ManagedServerItem) {
        val id = server.id.trim()
        if (id.isEmpty()) return
        if (!_resendingServerIds.value.contains(id)) {
            _resendingServerIds.value = _resendingServerIds.value + id
        } else {
            return
        }
        viewModelScope.launch {
            try {
                when (val result = SupabaseMessagingManager.resendManagedServer(server)) {
                    MessagingOpResult.Success -> {
                        SettingsChangeManager.makeSetupGroupTab()
                        val isPublicSrv = server.isPublic ||
                            server.targetEmail.equals(com.myintplus.AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
                        _events.emit(
                            AdminPanelEvent.ToastRes(
                                if (isPublicSrv) R.string.admin_resend_success_public
                                else R.string.admin_resend_success_member
                            )
                        )
                        loadDashboardInternal(signedInEmail)
                    }
                    is MessagingOpResult.Error -> {
                        _events.emit(AdminPanelEvent.ErrorText(result.message))
                    }
                }
            } finally {
                _resendingServerIds.value = _resendingServerIds.value - id
            }
        }
    }

    fun loadPublicServerUsers(serverId: String) {
        viewModelScope.launch {
            _publicServerUsersLoading.value = true
            _publicServerUsersError.value = null
            _publicServerUsers.value = emptyList()
            try {
                val (users, error) = SupabaseMessagingManager.fetchPublicServerUsers(serverId)
                _publicServerUsers.value = users
                _publicServerUsersError.value = error
            } finally {
                _publicServerUsersLoading.value = false
            }
        }
    }

    fun clearPublicServerUsers() {
        _publicServerUsers.value = emptyList()
        _publicServerUsersError.value = null
        _publicServerUsersLoading.value = false
    }

    fun resetExpiredManagedServers(signedInEmail: String) {
        viewModelScope.launch {
            _isLoading.value = true
            try {
                SupabaseMessagingManager.resetExpiredManagedServers()
                    .onSuccess { deletedCount ->
                        SettingsChangeManager.makeSetupGroupTab()
                        _events.emit(AdminPanelEvent.ToastRes(R.string.admin_reset_expired_done, deletedCount))
                        loadDashboardInternal(signedInEmail)
                    }
                    .onFailure { err ->
                        _events.emit(AdminPanelEvent.ErrorText(err.message ?: "Sıfırlama başarısız"))
                    }
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun assignManagedServer(
        signedInEmail: String,
        targetEmail: String,
        rawLink: String,
        customName: String?,
        expiresAtMillis: Long,
        countryCode: String? = null,
        onReset: () -> Unit,
    ) {
        runAdminOp(
            signedInEmail = signedInEmail,
            successRes = R.string.admin_server_assigned,
            notifyGroupRefresh = true,
            onSuccess = onReset,
        ) {
            SupabaseMessagingManager.assignManagedServer(
                targetEmail = targetEmail,
                rawLink = rawLink,
                customName = customName,
                expiresAtMillis = expiresAtMillis,
                countryCode = countryCode,
            )
        }
    }

    fun setUserQuota(
        signedInEmail: String,
        targetEmail: String,
        quotaGb: Double?,
        onSuccess: () -> Unit,
    ) {
        runAdminOp(
            signedInEmail = signedInEmail,
            successRes = R.string.admin_quota_saved,
            notifyGroupRefresh = true,
            onSuccess = onSuccess,
        ) {
            SupabaseMessagingManager.adminSetUserQuota(
                targetEmail = targetEmail,
                quotaGb = quotaGb,
            )
        }
    }

    fun setServerQuota(
        signedInEmail: String,
        serverId: String,
        quotaGb: Double?,
        quotaLabel: String?,
        onSuccess: () -> Unit,
    ) {
        runAdminOp(
            signedInEmail = signedInEmail,
            successRes = R.string.admin_server_quota_saved,
            notifyGroupRefresh = true,
            onSuccess = onSuccess,
        ) {
            SupabaseMessagingManager.adminSetServerQuota(
                serverId = serverId,
                quotaGb = quotaGb,
                quotaLabel = quotaLabel,
            )
        }
    }

    fun assignBatchManagedServers(
        signedInEmail: String,
        targetEmail: String?,
        isPublic: Boolean,
        entries: List<BatchServerEntry>,
        expiresAtMillis: Long,
        onReset: () -> Unit,
    ) {
        if (!assignSubmitLock.compareAndSet(false, true)) {
            return
        }
        viewModelScope.launch {
            _isLoading.value = true
            try {
                SupabaseMessagingManager.assignBatchManagedServers(
                    targetEmail = targetEmail,
                    isPublic = isPublic,
                    entries = entries,
                    expiresAtMillis = expiresAtMillis,
                ).onSuccess { savedCount ->
                    SettingsChangeManager.makeSetupGroupTab()
                    onReset()
                    _events.emit(
                        AdminPanelEvent.ToastRes(
                            resId = if (isPublic) {
                                R.string.admin_assign_batch_success_public
                            } else {
                                R.string.admin_assign_batch_success_member
                            },
                            arg = savedCount,
                        )
                    )
                    loadDashboardInternal(signedInEmail)
                }.onFailure { err ->
                    _events.emit(
                        AdminPanelEvent.ErrorText(err.message ?: "Toplu sunucu ataması başarısız")
                    )
                }
            } finally {
                _isLoading.value = false
                assignSubmitLock.set(false)
            }
        }
    }

    fun publishAnnouncement(
        signedInEmail: String,
        title: String,
        message: String,
        isMaintenance: Boolean,
        targetEmail: String?,
        onReset: () -> Unit,
    ) {
        runAdminOp(
            signedInEmail = signedInEmail,
            successRes = R.string.admin_announcement_published,
            onSuccess = onReset,
        ) {
            SupabaseMessagingManager.publishAnnouncement(
                title = title,
                message = message,
                isMaintenance = isMaintenance,
                targetEmail = targetEmail,
            )
        }
    }

    fun deleteAnnouncement(signedInEmail: String, ann: AppAnnouncementItem) {
        runAdminOp(signedInEmail, successRes = R.string.admin_undo_done) {
            SupabaseMessagingManager.deleteAnnouncement(ann.id)
        }
    }

    private fun runAdminOp(
        signedInEmail: String,
        successRes: Int,
        notifyGroupRefresh: Boolean = false,
        onSuccess: (() -> Unit)? = null,
        block: suspend () -> MessagingOpResult,
    ) {
        viewModelScope.launch {
            _isLoading.value = true
            try {
                when (val result = block()) {
                    MessagingOpResult.Success -> {
                        if (notifyGroupRefresh) {
                            SettingsChangeManager.makeSetupGroupTab()
                        }
                        onSuccess?.invoke()
                        _events.emit(AdminPanelEvent.ToastRes(successRes))
                        loadDashboardInternal(signedInEmail)
                    }
                    is MessagingOpResult.Error -> {
                        _events.emit(AdminPanelEvent.ErrorText(result.message))
                    }
                }
            } finally {
                _isLoading.value = false
            }
        }
    }
}
