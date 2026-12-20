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
 * deterministic Turkey-first flag sorting, and duplicate base-name badge numbering.
 */
object ServerListOrganizer {
    private val TURKISH_LOCALE = Locale.forLanguageTag("tr-TR")
    private val SYNTHETIC_SUFFIX_REGEX = Regex("""\s*(?:\[\d+\]|\(\d+\))\s*$""")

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
     * Removes trailing synthetic numeric badge suffixes like " [2]" or " (3)"
     * for grouping/sorting ONLY; never mutates stored server names.
     */
    fun stripSyntheticSuffix(rawName: String?): String {
        val trimmed = rawName?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        var current = trimmed
        while (true) {
            val next = SYNTHETIC_SUFFIX_REGEX.replace(current, "").trim()
            if (next.isEmpty() || next == current) break
            current = next
        }
        return current
    }

    fun normalizedBaseName(rawName: String?): String {
        val masked = AdminPrivacy.maskSensitiveText(rawName).ifBlank { rawName.orEmpty() }
        return stripSyntheticSuffix(masked).lowercase(TURKISH_LOCALE)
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
        val rem = normalizedBaseName(profile.remarks)
        return "rem:$rem"
    }

    fun isFavorite(profile: ProfileItem, favoriteKeys: Set<String>): Boolean {
        if (favoriteKeys.isEmpty()) return false
        return favoriteKeys.contains(favoriteKey(profile))
    }

    private fun compareCountryGroups(
        collator: Collator,
        codeA: String?,
        codeB: String?,
    ): Int {
        val rankA = countryRank(codeA)
        val rankB = countryRank(codeB)
        if (rankA != rankB) return rankA.compareTo(rankB)
        if (rankA == 1 && codeA != codeB) {
            val cmpCountry = collator.compare(
                CountryCatalog.turkishName(codeA),
                CountryCatalog.turkishName(codeB),
            )
            if (cmpCountry != 0) return cmpCountry
            return codeA.orEmpty().compareTo(codeB.orEmpty())
        }
        return 0
    }

    /**
     * Deterministic display order:
     * 1. TR (Turkey) always first
     * 2. Other countries grouped by country_code, sorted alphabetically by Turkish country name
     * 3. Servers without a country flag last
     * Within each country group, servers sharing the same normalized base name are ALWAYS adjacent,
     * sorted deterministically by `(addedTime ASC, managedServerId ASC, guid ASC)`.
     */
    fun sortServers(servers: List<ServersCache>): List<ServersCache> {
        if (servers.size <= 1) return servers
        val collator = Collator.getInstance(TURKISH_LOCALE).apply { strength = Collator.SECONDARY }
        return servers.sortedWith { a, b ->
            val codeA = CountryCatalog.normalizeCode(a.profile.countryCode)
            val codeB = CountryCatalog.normalizeCode(b.profile.countryCode)
            val countryCmp = compareCountryGroups(collator, codeA, codeB)
            if (countryCmp != 0) return@sortedWith countryCmp

            val baseA = normalizedBaseName(a.profile.remarks)
            val baseB = normalizedBaseName(b.profile.remarks)
            val baseCmp = collator.compare(baseA, baseB)
            if (baseCmp != 0) return@sortedWith baseCmp
            val rawBaseCmp = baseA.compareTo(baseB)
            if (rawBaseCmp != 0) return@sortedWith rawBaseCmp

            val timeCmp = a.profile.addedTime.compareTo(b.profile.addedTime)
            if (timeCmp != 0) return@sortedWith timeCmp

            val midA = a.profile.managedServerId?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val midB = b.profile.managedServerId?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val midCmp = midA.compareTo(midB)
            if (midCmp != 0) return@sortedWith midCmp

            a.guid.compareTo(b.guid)
        }
    }

    /**
     * Deterministic display order for Admin Panel managed servers:
     * same country/base-name grouping, then `(sortOrder ASC, updatedAtMillis ASC, id ASC, canonicalUri ASC)`.
     */
    fun sortManagedServers(servers: List<ManagedServerItem>): List<ManagedServerItem> {
        if (servers.size <= 1) return servers
        val collator = Collator.getInstance(TURKISH_LOCALE).apply { strength = Collator.SECONDARY }
        return servers.sortedWith { a, b ->
            val codeA = CountryCatalog.normalizeCode(a.countryCode)
            val codeB = CountryCatalog.normalizeCode(b.countryCode)
            val countryCmp = compareCountryGroups(collator, codeA, codeB)
            if (countryCmp != 0) return@sortedWith countryCmp

            val baseA = normalizedBaseName(a.serverName)
            val baseB = normalizedBaseName(b.serverName)
            val baseCmp = collator.compare(baseA, baseB)
            if (baseCmp != 0) return@sortedWith baseCmp
            val rawBaseCmp = baseA.compareTo(baseB)
            if (rawBaseCmp != 0) return@sortedWith rawBaseCmp

            val orderCmp = a.sortOrder.compareTo(b.sortOrder)
            if (orderCmp != 0) return@sortedWith orderCmp

            val timeCmp = a.updatedAtMillis.compareTo(b.updatedAtMillis)
            if (timeCmp != 0) return@sortedWith timeCmp

            val idCmp = a.id.trim().compareTo(b.id.trim())
            if (idCmp != 0) return@sortedWith idCmp

            canonicalUri(a.vlessUri).compareTo(canonicalUri(b.vlessUri))
        }
    }

    private fun countryRank(code: String?): Int = when {
        code == "TR" -> 0
        code != null -> 1
        else -> 2
    }

    /**
     * Computes mini duplicate badge numbers (`null` for single or 1st server, `2` for 2nd, `3` for 3rd...)
     * grouped by `(normalizedCountryCode ?: "", normalizedBaseName)`.
     * Never modifies the underlying server name!
     */
    fun computeDuplicateBadges(servers: List<ServersCache>): Map<String, Int?> {
        val countsByKey = mutableMapOf<Pair<String, String>, Int>()
        val result = LinkedHashMap<String, Int?>(servers.size)
        for (server in servers) {
            val code = CountryCatalog.normalizeCode(server.profile.countryCode).orEmpty()
            val baseName = normalizedBaseName(server.profile.remarks)
            val key = code to baseName
            val next = (countsByKey[key] ?: 0) + 1
            countsByKey[key] = next
            result[server.guid] = if (next >= 2) next else null
        }
        return result
    }

    fun computeManagedDuplicateBadges(servers: List<ManagedServerItem>): Map<String, Int?> {
        val countsByKey = mutableMapOf<Pair<String, String>, Int>()
        val result = LinkedHashMap<String, Int?>(servers.size)
        for (server in servers) {
            val code = CountryCatalog.normalizeCode(server.countryCode).orEmpty()
            val baseName = normalizedBaseName(server.serverName)
            val key = code to baseName
            val next = (countsByKey[key] ?: 0) + 1
            countsByKey[key] = next
            val idKey = server.id.ifBlank { "${server.targetEmail}|${server.isPublic}|${canonicalUri(server.vlessUri)}|${server.sortOrder}" }
            result[idKey] = if (next >= 2) next else null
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
                "$normEmail|$isPub|name:${normalizedBaseName(item.serverName)}"
            }
            val existing = byLogical[key]
            if (existing == null || item.updatedAtMillis > existing.updatedAtMillis) {
                byLogical[key] = item
            }
        }
        return byLogical.values.toList()
    }
}
