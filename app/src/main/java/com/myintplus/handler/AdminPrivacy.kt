package com.myintplus.handler

import com.myintplus.security.SecurityVault
import java.util.Locale

/**
 * Privacy masking and runtime-verified admin gate.
 * @author Rıdvan Bişi
 */
object AdminPrivacy {
    const val SENDER_ADMIN = "Yönetim"
    const val SENDER_SYSTEM = "Sistem"
    const val MASKED_ADMIN_ACCOUNT = "Yönetici Hesabı"

    private const val LINK_TAG_PREFIX = "[[myint_link:"
    private const val LINK_TAG_SUFFIX = "]]"
    private val LINK_TAG_REGEX = Regex("""\s*\[\[myint_link:([^\]]+)\]\]""")

    private fun canonicalAdminEmail(): String = SecurityVault.getAdminEmail()

    private fun canonicalAdminLocalPart(): String = SecurityVault.getAdminLocalPart()

    fun normalizeEmail(email: String?): String = email?.trim()?.lowercase(Locale.ROOT).orEmpty()

    fun isOwnAdminEmail(email: String?): Boolean {
        val canonical = canonicalAdminEmail()
        if (canonical.isEmpty() || !SecurityVault.isAppIntegrityValid()) return false
        return normalizeEmail(email) == canonical
    }

    internal fun adminInboxEmail(): String = canonicalAdminEmail()

    fun isVerifiedAdmin(signedInEmail: String?, rpcConfirmed: Boolean): Boolean =
        SecurityVault.isAppIntegrityValid() && isOwnAdminEmail(signedInEmail) && rpcConfirmed

    fun maskProfileEmail(email: String?): String {
        val clean = email?.trim().orEmpty()
        if (clean.isEmpty()) return ""
        return if (isOwnAdminEmail(clean)) MASKED_ADMIN_ACCOUNT else clean
    }

    fun maskDisplayName(displayName: String?, email: String?): String {
        val cleanName = displayName?.trim().orEmpty()
        val localPart = canonicalAdminLocalPart()
        if (isOwnAdminEmail(email) ||
            containsAdminEmail(cleanName) ||
            (localPart.isNotEmpty() && cleanName.equals(localPart, ignoreCase = true))
        ) {
            return SENDER_ADMIN
        }
        return cleanName
    }

    fun sanitizeSenderLabel(senderRole: String?, rawSender: String? = null): String {
        val role = senderRole?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val localPart = canonicalAdminLocalPart()
        return when {
            role == "system" -> SENDER_SYSTEM
            role == "admin" -> SENDER_ADMIN
            containsAdminEmail(rawSender) -> SENDER_ADMIN
            localPart.isNotEmpty() && rawSender?.trim().equals(localPart, ignoreCase = true) -> SENDER_ADMIN
            !rawSender.isNullOrBlank() -> maskSensitiveText(rawSender)
            else -> SENDER_ADMIN
        }
    }

    fun containsAdminEmail(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val canonical = canonicalAdminEmail()
        if (canonical.isEmpty()) return false
        return text.contains(canonical, ignoreCase = true)
    }

    fun maskSensitiveText(text: String?): String {
        if (text.isNullOrBlank()) return ""
        val withoutTags = LINK_TAG_REGEX.replace(text, "")
        val canonical = canonicalAdminEmail()
        if (canonical.isEmpty()) return withoutTags.trim()
        return Regex(Regex.escape(canonical), RegexOption.IGNORE_CASE)
            .replace(withoutTags, SENDER_ADMIN)
            .trim()
    }

    fun extractEmbeddedLink(body: String?): String? {
        if (body.isNullOrBlank()) return null
        val match = LINK_TAG_REGEX.find(body) ?: return null
        return match.groupValues.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun appendEmbeddedLink(visibleBody: String, rawLink: String?): String {
        val sanitizedVisible = maskSensitiveText(visibleBody)
        val cleanLink = rawLink?.trim().orEmpty()
        if (cleanLink.isEmpty()) return sanitizedVisible
        return "$sanitizedVisible\n$LINK_TAG_PREFIX$cleanLink$LINK_TAG_SUFFIX"
    }
}
