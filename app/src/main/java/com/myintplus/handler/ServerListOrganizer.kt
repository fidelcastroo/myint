package com.myintplus.handler

import com.myintplus.AppConfig
import com.myintplus.dto.ManagedServerItem
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.dto.entities.ServersCache
import com.myintplus.util.CountryCatalog
import java.text.Collator
import java.util.Locale

/**
 * Pure Kotlin helper for canonical server URI normalization, favorite keys,
 * Turkey-first flag sorting, and duplicate base-name badge numbering.
 */
object ServerListOrganizer {
    private val TURKISH_LOCALE = Locale.forLanguageTag("tr-TR")

    /**
     * Strips leading/trailing whitespace and any #remark fragment so the same
     * underlying server config always resolves to the same canonical key.
     */
    fun canonicalUri(rawUri: String?): String {
        val trimmed = rawUri?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val hashIndex = trimmed.indexOf('#')
        val withoutFragment = if (hashIndex >= 0) trimmed.substring(0, hashIndex) else trimmed
        return withoutFragment.trim()
    }

    /**
     * Stable favorite key persisted in MMKV and cloud backup:
     * prefers Supabase managedServerId, falling back to canonical URI / server endpoint.
     */
    fun favoriteKey(profile: ProfileItem): String {
        val managedId = profile.managedServerId?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (managedId.isNotEmpty()) {
            return "mid:$managedId"
        }
        val endpoint = profile.server?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val port = profile.serverPort?.trim().orEmpty()
        val type = profile.configType.name.lowercase(Locale.ROOT)
        val userKey = profile.password?.trim().orEmpty()
        if (endpoint.isNotEmpty()) {
            return "ep:$type|$endpoint|$port|$userKey"
        }
        val rem = profile.remarks.trim().lowercase(TURKISH_LOCALE)
        return "rem:$rem"
    }

    fun isFavorite(profile: ProfileItem, favoriteKeys: Set<String>): Boolean {
        if (favoriteKeys.isEmpty()) return false
        return favoriteKeys.contains(favoriteKey(profile))
    }

    /**
     * Sort order:
     * 1. TR (Turkey) always first
     * 2. Other countries grouped by flag, sorted alphabetically by Turkish country name
     * 3. Servers without a country flag last
     * Within each group, preserve natural order (and stable ordering by remarks TR locale).
     */
    fun sortServers(servers: List<ServersCache>): List<ServersCache> {
        if (servers.size <= 1) return servers
        val collator = Collator.getInstance(TURKISH_LOCALE).apply { strength = Collator.SECONDARY }
        return servers.withIndex().sortedWith { a, b ->
            val codeA = CountryCatalog.normalizeCode(a.value.profile.countryCode)
            val codeB = CountryCatalog.normalizeCode(b.value.profile.countryCode)
            val rankA = countryRank(codeA)
            val rankB = countryRank(codeB)
            if (rankA != rankB) return@sortedWith rankA.compareTo(rankB)
            if (rankA == 1 && codeA != codeB) {
                val cmpCountry = collator.compare(
                    CountryCatalog.turkishName(codeA),
                    CountryCatalog.turkishName(codeB),
                )
                if (cmpCountry != 0) return@sortedWith cmpCountry
            }
            val nameCmp = collator.compare(
                a.value.profile.remarks.trim(),
                b.value.profile.remarks.trim(),
            )
            if (nameCmp != 0) return@sortedWith nameCmp
            a.index.compareTo(b.index)
        }.map { it.value }
    }

    fun sortManagedServers(servers: List<ManagedServerItem>): List<ManagedServerItem> {
        if (servers.size <= 1) return servers
        val collator = Collator.getInstance(TURKISH_LOCALE).apply { strength = Collator.SECONDARY }
        return servers.withIndex().sortedWith { a, b ->
            val codeA = CountryCatalog.normalizeCode(a.value.countryCode)
            val codeB = CountryCatalog.normalizeCode(b.value.countryCode)
            val rankA = countryRank(codeA)
            val rankB = countryRank(codeB)
            if (rankA != rankB) return@sortedWith rankA.compareTo(rankB)
            if (rankA == 1 && codeA != codeB) {
                val cmpCountry = collator.compare(
                    CountryCatalog.turkishName(codeA),
                    CountryCatalog.turkishName(codeB),
                )
                if (cmpCountry != 0) return@sortedWith cmpCountry
            }
            val nameCmp = collator.compare(a.value.serverName.trim(), b.value.serverName.trim())
            if (nameCmp != 0) return@sortedWith nameCmp
            a.index.compareTo(b.index)
        }.map { it.value }
    }

    private fun countryRank(code: String?): Int = when {
        code == "TR" -> 0
        code != null -> 1
        else -> 2
    }

    /**
     * Computes mini duplicate badge numbers (`null` for single or 1st server, `2` for 2nd, `3` for 3rd...)
     * grouped by `(normalizedCountryCode ?: "", baseName.trim().lowercase(tr-TR))`.
     * Never modifies the underlying server name!
     */
    fun computeDuplicateBadges(servers: List<ServersCache>): Map<String, Int?> {
        val countsByKey = mutableMapOf<Pair<String, String>, Int>()
        val result = LinkedHashMap<String, Int?>(servers.size)
        for (server in servers) {
            val code = CountryCatalog.normalizeCode(server.profile.countryCode).orEmpty()
            val baseName = AdminPrivacy.maskSensitiveText(server.profile.remarks)
                .ifBlank { server.profile.remarks }
                .trim()
                .lowercase(TURKISH_LOCALE)
            val key = code to baseName
            val next = (countsByKey[key] ?: 0) + 1
            countsByKey[key] = next
            result[server.guid] = if (next >= 2) next else null
        }
        return result
    }

    /**
     * Deduplicates true duplicate ManagedServerItems matching on target + isPublic + canonical URI
     * (ignoring #remark fragment), keeping the most recently updated entry.
     * Different URIs with the same name are intentionally preserved!
     */
    fun deduplicateManagedByCanonicalUri(items: List<ManagedServerItem>): List<ManagedServerItem> {
        if (items.size <= 1) return items
        val byId = linkedMapOf<String, ManagedServerItem>()
        val noId = mutableListOf<ManagedServerItem>()
        for (item in items) {
            val cleanId = item.id.trim()
            if (cleanId.isEmpty()) {
                noId += item
            } else {
                val existing = byId[cleanId]
                if (existing == null || item.updatedAtMillis > existing.updatedAtMillis) {
                    byId[cleanId] = item
                }
            }
        }
        val byLogical = linkedMapOf<String, ManagedServerItem>()
        for (item in (byId.values + noId)) {
            val isPub = item.isPublic || item.targetEmail.equals(AppConfig.PUBLIC_SERVER_TARGET_EMAIL, ignoreCase = true)
            val normEmail = if (isPub) AppConfig.PUBLIC_SERVER_TARGET_EMAIL else AdminPrivacy.normalizeEmail(item.targetEmail)
            val canonUri = canonicalUri(item.vlessUri)
            val key = if (canonUri.isNotEmpty()) {
                "$normEmail|$isPub|uri:$canonUri"
            } else {
                "$normEmail|$isPub|name:${item.serverName.trim().lowercase(TURKISH_LOCALE)}"
            }
            val existing = byLogical[key]
            if (existing == null || item.updatedAtMillis > existing.updatedAtMillis) {
                byLogical[key] = item
            }
        }
        return byLogical.values.toList()
    }
}
