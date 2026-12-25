package com.myintplus.handler

import com.myintplus.security.SecurityVault

/**
 * Cloud endpoint and schema identifiers backed by SecurityVault.
 * @author Rıdvan Bişi
 */
object CloudSyncConfig {
    val SUPABASE_URL: String
        get() = SecurityVault.getSupabaseUrl()

    val SUPABASE_ANON_KEY: String
        get() = SecurityVault.getSupabaseAnonKey()

    const val TABLE_USER_BACKUPS = "user_backups"
    const val TABLE_USER_CLOUD_BACKUPS = "user_cloud_backups"
    const val TABLE_APP_ANNOUNCEMENTS = "app_announcements"
    const val TABLE_APP_MESSAGES = "app_messages"
    const val TABLE_MANAGED_SERVERS = "managed_servers"
    const val TABLE_RENEWAL_REQUESTS = "renewal_requests"
    const val TABLE_APP_USERS = "app_users"
    const val TABLE_MEMBER_USAGE = "member_usage"
    const val TABLE_PUBLIC_SERVER_USAGE = "public_server_usage"
    const val TABLE_SERVER_USER_USAGE = "server_user_usage"
    const val TABLE_FORCED_UPDATE_RULES = "forced_update_rules"
    const val TABLE_FORCED_UPDATE_EXEMPTIONS = "forced_update_exemptions"

    const val RPC_CHECK_IS_ADMIN = "check_is_admin"
    const val RPC_ADMIN_GET_MEMBERS = "admin_get_members"
    const val RPC_REPORT_MEMBER_USAGE = "report_member_usage"
    const val RPC_INCREMENT_USER_TRAFFIC = "increment_user_traffic"
    const val RPC_ADMIN_UPSERT_SERVER = "admin_upsert_server"
    const val RPC_ADMIN_BATCH_UPSERT_SERVERS = "admin_batch_upsert_servers"
    const val RPC_GET_USER_MANAGED_SERVERS = "get_user_managed_servers"
    const val RPC_ADMIN_UPDATE_SERVER_META = "admin_update_server_meta"
    const val RPC_ADMIN_BULK_UPDATE_USER_SERVERS = "admin_bulk_update_user_servers"
    const val RPC_UPDATE_USER_DISPLAY_NAME = "update_user_display_name"
    const val RPC_UPSERT_CLOUD_BACKUP = "upsert_cloud_backup"
    const val RPC_GET_CLOUD_BACKUP = "get_cloud_backup"
    const val RPC_RECORD_PUBLIC_SERVER_USAGE = "record_public_server_usage"
    const val RPC_ADMIN_GET_PUBLIC_SERVER_USERS = "admin_get_public_server_users"
    const val RPC_ADMIN_SET_USER_QUOTA = "admin_set_user_quota"
    const val RPC_ADMIN_SET_SERVER_QUOTA = "admin_set_server_quota"
    const val RPC_INCREMENT_SERVER_TRAFFIC = "increment_server_traffic"
    const val RPC_GET_USER_QUOTA_STATUS = "get_user_quota_status"
    const val RPC_ADMIN_SEND_FORCED_UPDATE_ALL = "admin_send_forced_update_all"
    const val RPC_ADMIN_SEND_FORCED_UPDATE_USERS = "admin_send_forced_update_users"
    const val RPC_ADMIN_GET_FORCED_UPDATE_RULES = "admin_get_forced_update_rules"
    const val RPC_ADMIN_REVOKE_FORCED_UPDATE = "admin_revoke_forced_update"
    const val RPC_ADMIN_REVOKE_ALL_FORCED_UPDATES = "admin_revoke_all_forced_updates"
    const val RPC_ADMIN_CANCEL_FORCED_UPDATE_FOR_USERS = "admin_cancel_forced_update_for_users"
    const val RPC_ADMIN_GET_FORCED_UPDATE_EXEMPTIONS = "admin_get_forced_update_exemptions"
    const val RPC_ADMIN_REMOVE_FORCED_UPDATE_EXEMPTION = "admin_remove_forced_update_exemption"
    const val RPC_GET_PENDING_FORCED_UPDATE = "get_pending_forced_update"

    fun isConfigured(): Boolean {
        val url = SUPABASE_URL
        val key = SUPABASE_ANON_KEY
        return (url.startsWith("https://") || url.startsWith("http://")) && key.isNotBlank()
    }
}
