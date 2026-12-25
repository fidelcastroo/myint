package com.myintplus.handler

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import com.tencent.mmkv.MMKV
import com.tencent.mmkv.MMKVHandler
import com.tencent.mmkv.MMKVLogLevel
import com.tencent.mmkv.MMKVRecoverStrategic
import com.myintplus.AppConfig
import com.myintplus.AppConfig.DEFAULT_SUBSCRIPTION_ID
import com.myintplus.AppConfig.PREF_IS_BOOTED
import com.myintplus.AppConfig.PREF_ROUTING_RULESET
import com.myintplus.AppConfig.TAG
import com.myintplus.BuildConfig
import com.myintplus.dto.entities.AssetUrlCache
import com.myintplus.dto.entities.AssetUrlItem
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.dto.entities.RulesetItem
import com.myintplus.dto.entities.ServerAffiliationInfo
import com.myintplus.dto.entities.SubscriptionCache
import com.myintplus.dto.entities.SubscriptionItem
import com.myintplus.dto.entities.WebDavConfig
import com.myintplus.extension.moveGuid
import com.myintplus.util.JsonUtil
import com.myintplus.util.Utils
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop

internal class ProfileStorageException(message: String) : IllegalStateException(message)

object MmkvManager {

    //region private

    private const val ID_MAIN = "MAIN"
    private const val ID_PROFILE_FULL_CONFIG = "PROFILE_FULL_CONFIG"
    private const val ID_SERVER_RAW = "SERVER_RAW"
    private const val ID_SERVER_AFF = "SERVER_AFF"
    private const val ID_SUB = "SUB"
    private const val ID_ASSET = "ASSET"
    private const val ID_SETTING = "SETTING"
    private const val KEY_SELECTED_SERVER = "SELECTED_SERVER"
    private const val KEY_ANG_CONFIGS = "ANG_CONFIGS"
    private const val KEY_SUB_SERVER_PREFIX = "SUB_SERVERS_"
    private const val KEY_SUB_IDS = "SUB_IDS"
    private const val KEY_WEBDAV_CONFIG = "WEBDAV_CONFIG"

    private val recoveryHandler = object : MMKVHandler {
        override fun onMMKVCRCCheckFail(mmapID: String) =
            recoverFromStorageError(mmapID, "CRC check")

        override fun onMMKVFileLengthError(mmapID: String) =
            recoverFromStorageError(mmapID, "file length check")

        override fun wantLogRedirecting(): Boolean = false

        override fun mmkvLog(
            level: MMKVLogLevel,
            file: String,
            line: Int,
            function: String,
            message: String
        ) = Unit
    }

    private val mainStorage by lazy { MMKV.mmkvWithID(ID_MAIN, MMKV.MULTI_PROCESS_MODE) }
    private val profileFullStorage by lazy { MMKV.mmkvWithID(ID_PROFILE_FULL_CONFIG, MMKV.MULTI_PROCESS_MODE) }
    private val serverRawStorage by lazy { MMKV.mmkvWithID(ID_SERVER_RAW, MMKV.MULTI_PROCESS_MODE) }
    private val serverAffStorage by lazy { MMKV.mmkvWithID(ID_SERVER_AFF, MMKV.MULTI_PROCESS_MODE) }
    private val subStorage by lazy { MMKV.mmkvWithID(ID_SUB, MMKV.MULTI_PROCESS_MODE) }
    private val assetStorage by lazy { MMKV.mmkvWithID(ID_ASSET, MMKV.MULTI_PROCESS_MODE) }
    private val settingsStorage by lazy { MMKV.mmkvWithID(ID_SETTING, MMKV.MULTI_PROCESS_MODE) }

    private inline fun <T> withProfileIndexLock(block: () -> T): T {
        return synchronized(mainStorage) {
            mainStorage.lock()
            try {
                block()
            } finally {
                mainStorage.unlock()
            }
        }
    }

    private fun removeProfilePayloads(guids: Collection<String>) {
        if (guids.isEmpty()) return
        val keys = guids.toTypedArray()
        profileFullStorage.removeValuesForKeys(keys)
        serverAffStorage.removeValuesForKeys(keys)
        serverRawStorage.removeValuesForKeys(keys)
    }

    private fun requireStorageWrite(success: Boolean, message: String) {
        if (!success) throw ProfileStorageException(message)
    }

    private fun persistServerList(serverList: List<String>, subscriptionId: String): Boolean {
        return mainStorage.encode(serverListKey(subscriptionId), JsonUtil.toJson(serverList))
    }

    private fun serverListKey(subscriptionId: String): String {
        return "$KEY_SUB_SERVER_PREFIX${getSubscriptionId(subscriptionId)}"
    }

    /**
     * Returns every server referenced outside the target group, or null if the raw indexes
     * cannot provide a complete view.
     */
    private fun decodeServersReferencedByOtherGroups(subscriptionId: String): Set<String>? {
        val targetKey = serverListKey(subscriptionId)
        val keys = mainStorage.allKeys() ?: return null
        if (targetKey !in keys) return null

        val referencedServers = mutableSetOf<String>()
        for (key in keys) {
            if (!key.startsWith(KEY_SUB_SERVER_PREFIX) || key == targetKey) continue

            val json = mainStorage.decodeString(key)
            if (json.isNullOrBlank()) return null
            val serverIds = JsonUtil.fromJsonSafe(json, Array<String>::class.java) ?: return null
            referencedServers.addAll(serverIds)
        }
        return referencedServers
    }

    //endregion

    /**
     * Initializes MMKV with best-effort recovery so a damaged store is not silently discarded.
     */
    fun initialize(context: Context) {
        val logLevel = if (BuildConfig.DEBUG) {
            MMKVLogLevel.LevelDebug
        } else {
            MMKVLogLevel.LevelInfo
        }
        MMKV.initialize(
            context,
            context.filesDir.resolve("mmkv").absolutePath,
            null,
            logLevel,
            recoveryHandler
        )
    }

    private fun recoverFromStorageError(mmapID: String, error: String): MMKVRecoverStrategic {
        Log.e(TAG, "MMKV $error failed for $mmapID; attempting data recovery")
        return MMKVRecoverStrategic.OnErrorRecover
    }

    //region Server

    /**
     * Reads the legacy server list from KEY_ANG_CONFIGS for migration.
     * This method is for migration purposes only.
     *
     * @return The JSON string of legacy server list, or null if not exists.
     */
    fun readLegacyServerList(): String? {
        return mainStorage.decodeString(KEY_ANG_CONFIGS)
    }


    /**
     * Gets the selected server GUID.
     *
     * @return The selected server GUID.
     */
    fun getSelectServer(): String? {
        return mainStorage.decodeString(KEY_SELECTED_SERVER)
    }

    /**
     * Sets the selected server GUID.
     *
     * @param guid The server GUID.
     */
    fun setSelectServer(guid: String) {
        withProfileIndexLock {
            mainStorage.encode(KEY_SELECTED_SERVER, guid)
        }
        CloudSyncManager.scheduleAutoBackup()
    }

    /**
     * Encodes the server list for a given subscription.
     * Saves to the subscription's serverList (including default subscription for ungrouped servers).
     *
     * @param serverList The list of server GUIDs.
     * @param subscriptionId The subscription ID.
     */
    fun encodeServerList(serverList: MutableList<String>, subscriptionId: String) {
        withProfileIndexLock {
            persistServerList(serverList, subscriptionId)
        }
        CloudSyncManager.scheduleAutoBackup()
    }

    /** Reorder the complete stored index without replacing it with a filtered or stale UI snapshot. */
    internal fun moveServerInGroup(groupId: String, fromGuid: String, toGuid: String): List<String>? =
        withProfileIndexLock {
            val order = decodeServerList(groupId)
            if (!order.moveGuid(fromGuid, toGuid)) return@withProfileIndexLock null
            requireStorageWrite(persistServerList(order, groupId), "Failed to save profile order")
            order
        }.also {
            if (it != null) CloudSyncManager.scheduleAutoBackup()
        }

    internal fun moveServerStepInGroup(groupId: String, guid: String, delta: Int): List<String>? {
        if (delta == 0) return null
        return withProfileIndexLock {
            val order = decodeServerList(groupId)
            val fromIndex = order.indexOf(guid)
            val toIndex = fromIndex + delta
            if (fromIndex < 0 || toIndex !in order.indices) return@withProfileIndexLock null
            val targetGuid = order[toIndex]
            if (!order.moveGuid(guid, targetGuid)) return@withProfileIndexLock null
            requireStorageWrite(persistServerList(order, groupId), "Failed to save profile order")
            order
        }.also {
            if (it != null) CloudSyncManager.scheduleAutoBackup()
        }
    }


    /**
     * Decodes the server list for a given subscription.
     * If subscriptionId is empty, returns ungrouped servers.
     * Otherwise, returns servers from the specified subscription's serverList.
     *
     * @param subscriptionId The subscription ID.
     * @return The list of server GUIDs.
     */
    fun decodeServerList(subscriptionId: String): MutableList<String> {
        val json = mainStorage.decodeString(serverListKey(subscriptionId))
        return if (json.isNullOrBlank()) {
            mutableListOf()
        } else {
            JsonUtil.fromJsonSafe(json, Array<String>::class.java)?.toMutableList() ?: mutableListOf()
        }
    }

    /**
     * Decodes all server list (merged from all subscriptions including default subscription).
     * Use this when you need the complete server list.
     *
     * @return The list of all server GUIDs.
     */
    fun decodeAllServerList(): MutableList<String> {
        val allServers = mutableListOf<String>()
        val subsList = decodeSubsList()

        // If DEFAULT_SUBSCRIPTION_ID is not in the subscriptions list, add its servers
        if (!subsList.contains(DEFAULT_SUBSCRIPTION_ID)) {
            allServers.addAll(decodeServerList(DEFAULT_SUBSCRIPTION_ID))
        }

        // Add servers from all subscriptions
        subsList.forEach { guid ->
            allServers.addAll(decodeServerList(guid))
        }

        return allServers
    }


    /**
     * Decodes the server configuration.
     *
     * @param guid The server GUID.
     * @return The server configuration.
     */
    fun decodeServerConfig(guid: String): ProfileItem? {
        if (guid.isBlank()) {
            return null
        }
        val json = profileFullStorage.decodeString(guid)
        if (json.isNullOrBlank()) {
            return null
        }
        return JsonUtil.fromJsonSafe(json, ProfileItem::class.java)
    }


    /**
     * Encodes the server configuration.
     *
     * @param guid The server GUID.
     * @param config The server configuration.
     * @return The server GUID.
     */
    fun encodeServerConfig(guid: String, config: ProfileItem, triggerBackup: Boolean = true): String {
        val key = guid.ifBlank { Utils.getUuid() }
        withProfileIndexLock {
            requireStorageWrite(
                profileFullStorage.encode(key, JsonUtil.toJson(config)),
                "Failed to save profile payload",
            )

            // Use default subscription for servers without subscription
            val subId = getSubscriptionId(config.subscriptionId)
            val serverList = decodeServerList(subId)

            if (!serverList.contains(key)) {
                serverList.add(0, key)
                requireStorageWrite(
                    persistServerList(serverList, subId),
                    "Failed to publish profile index",
                )
                if (getSelectServer().isNullOrBlank() && !config.isExpired()) {
                    requireStorageWrite(
                        mainStorage.encode(KEY_SELECTED_SERVER, key),
                        "Failed to update selected profile",
                    )
                }
            }
        }

        if (triggerBackup) {
            CloudSyncManager.triggerImmediateBackup()
        }
        return key
    }

    internal fun updateServerProfileInPlace(guid: String, config: ProfileItem, triggerBackup: Boolean = false) {
        if (guid.isBlank()) return
        withProfileIndexLock {
            if (profileFullStorage.containsKey(guid)) {
                requireStorageWrite(
                    profileFullStorage.encode(guid, JsonUtil.toJson(config)),
                    "Failed to update profile payload",
                )
                profileFullStorage.sync()
            }
        }
        if (triggerBackup) {
            CloudSyncManager.scheduleAutoBackup()
        }
    }

    /**
     * Saves a profile batch before publishing its group index and removing replaced payloads.
     *
     * @param profiles Generated GUIDs and parsed profiles, in insertion order.
     * @param rawConfigs Optional raw configuration payloads keyed by profile GUID.
     * @param subscriptionId The destination subscription ID.
     * @param append Whether to append to the existing group index.
     */
    internal fun saveServerProfiles(
        profiles: Map<String, ProfileItem>,
        rawConfigs: Map<String, String>,
        subscriptionId: String,
        append: Boolean,
    ) {
        if (profiles.isEmpty()) return

        withProfileIndexLock {
            val replacedServers = if (append) {
                emptyList()
            } else {
                decodeServerList(subscriptionId).toList()
            }
            val replacedUsageEntries = if (replacedServers.isEmpty()) {
                emptyList()
            } else {
                replacedServers.mapNotNull { oldGuid ->
                    val oldProfile = decodeServerConfig(oldGuid) ?: return@mapNotNull null
                    val oldUsed = decodeServerAffiliationInfo(oldGuid)?.usedBytes ?: 0L
                    if (oldUsed <= 0L) return@mapNotNull null
                    oldProfile to oldUsed
                }
            }
            val previousSelection = getSelectServer()
            val selectedProfile = if (!append &&
                previousSelection != null &&
                previousSelection in replacedServers
            ) {
                decodeServerConfig(previousSelection)
            } else {
                null
            }
            val replacementSelection = ProfileReplacement.findSelectedReplacement(
                profiles = profiles,
                currentSelection = previousSelection,
                selectedProfile = selectedProfile,
            )

            profiles.forEach { (guid, profile) ->
                requireStorageWrite(
                    profileFullStorage.encode(guid, JsonUtil.toJson(profile)),
                    "Failed to save profile payload",
                )
                rawConfigs[guid]?.let { raw ->
                    requireStorageWrite(
                        serverRawStorage.encode(guid, raw),
                        "Failed to save raw profile payload",
                    )
                }
                if (replacedUsageEntries.isNotEmpty()) {
                    val existingAff = decodeServerAffiliationInfo(guid)
                    if (existingAff == null || existingAff.usedBytes <= 0L) {
                        val carriedBytes = ProfileReplacement.findMatchedUsedBytes(profile, replacedUsageEntries)
                        if (carriedBytes > 0L) {
                            val updatedAff = (existingAff ?: ServerAffiliationInfo()).apply {
                                usedBytes = carriedBytes
                            }
                            serverAffStorage.encode(guid, JsonUtil.toJson(updatedAff))
                        }
                    }
                }
            }

            val serverList = if (append) {
                decodeServerList(subscriptionId)
            } else {
                ProfileReplacement.findKeptGroups(
                    replacedProfiles = replacedServers.associateWith(::decodeServerConfig),
                    profiles = profiles.values,
                ).toMutableList()
            }
            val indexedServers = serverList.toHashSet()
            profiles.keys.forEach { guid ->
                if (indexedServers.add(guid)) {
                    serverList.add(0, guid)
                }
            }
            requireStorageWrite(
                persistServerList(serverList, subscriptionId),
                "Failed to publish profile index",
            )
            replacementSelection?.let { guid ->
                requireStorageWrite(
                    mainStorage.encode(KEY_SELECTED_SERVER, guid),
                    "Failed to update selected profile",
                )
            }
            if (replacedServers.isEmpty()) return@withProfileIndexLock

            val protectedServer = replacementSelection ?: previousSelection
            val referencedByOtherGroups = decodeServersReferencedByOtherGroups(subscriptionId)
            val removablePayloads = ProfileReplacement.findRemovablePayloads(
                replacedServers = replacedServers,
                replacementServers = serverList.toSet(),
                protectedServer = protectedServer,
                serversReferencedByOtherGroups = referencedByOtherGroups,
            )
            removeProfilePayloads(removablePayloads)
        }
        CloudSyncManager.triggerImmediateBackup()
    }

    /**
     * Removes the server configuration.
     *
     * @param guid The server GUID.
     */
    fun removeServer(guid: String, triggerBackup: Boolean = true) {
        if (guid.isBlank()) {
            return
        }

        // Get config to determine which subscription to update
        val config = decodeServerConfig(guid)
        val subId = getSubscriptionId(config?.subscriptionId)

        // Remove from appropriate server list
        val serverList = decodeServerList(subId)
        serverList.remove(guid)
        if (triggerBackup) {
            encodeServerList(serverList, subId)
        } else {
            withProfileIndexLock {
                persistServerList(serverList, subId)
            }
        }

        // Clean up storage
        if (getSelectServer() == guid) {
            mainStorage.remove(KEY_SELECTED_SERVER)
        }
        profileFullStorage.remove(guid)
        serverAffStorage.remove(guid)
        serverRawStorage.remove(guid)
        if (triggerBackup) {
            CloudSyncManager.triggerImmediateBackup()
        }
    }

    /**
     * Removes the server configurations via subscription ID.
     *
     * @param subscriptionId The subscription ID.
     */
    fun removeServerViaSubid(subscriptionId: String?) {
        val subId = getSubscriptionId(subscriptionId)
        val serverList = decodeServerList(subId)

        // Remove all servers in the list
        serverList.forEach { guid ->
            if (getSelectServer() == guid) {
                mainStorage.remove(KEY_SELECTED_SERVER)
            }
            profileFullStorage.remove(guid)
            serverAffStorage.remove(guid)
            serverRawStorage.remove(guid)
        }

        serverList.clear()
        encodeServerList(serverList, subId)
    }

    /**
     * Removes multiple server configurations from a subscription.
     *
     * @param guids The list of server GUIDs.
     * @param subscriptionId The subscription ID.
     */
    fun removeServers(guids: List<String>, subscriptionId: String) {
        if (guids.isEmpty()) return
        val subId = getSubscriptionId(subscriptionId)
        val serverList = decodeServerList(subId)
        if (serverList.removeAll(guids)) {
            encodeServerList(serverList, subId)
        }

        val selectedServer = getSelectServer()
        guids.forEach { guid ->
            if (selectedServer == guid) {
                mainStorage.remove(KEY_SELECTED_SERVER)
            }
            profileFullStorage.remove(guid)
            serverAffStorage.remove(guid)
            serverRawStorage.remove(guid)
        }
        CloudSyncManager.triggerImmediateBackup()
    }

    /**
     * Decodes the server affiliation information.
     *
     * @param guid The server GUID.
     * @return The server affiliation information.
     */
    fun decodeServerAffiliationInfo(guid: String): ServerAffiliationInfo? {
        if (guid.isBlank()) {
            return null
        }
        val json = serverAffStorage.decodeString(guid)
        if (json.isNullOrBlank()) {
            return null
        }
        return JsonUtil.fromJsonSafe(json, ServerAffiliationInfo::class.java)
    }

    /**
     * Encodes the server test delay in milliseconds.
     *
     * @param guid The server GUID.
     * @param testResult The test delay in milliseconds.
     */
    fun encodeServerTestDelayMillis(guid: String, testResult: Long) {
        if (guid.isBlank()) {
            return
        }
        val aff = decodeServerAffiliationInfo(guid) ?: ServerAffiliationInfo()
        aff.testDelayMillis = testResult
        serverAffStorage.encode(guid, JsonUtil.toJson(aff))
    }

    /**
     * Clears all test delay results.
     *
     * @param keys The list of server GUIDs.
     */
    fun clearAllTestDelayResults(keys: List<String>?) {
        keys?.forEach { key ->
            decodeServerAffiliationInfo(key)?.let { aff ->
                aff.testDelayMillis = 0
                serverAffStorage.encode(key, JsonUtil.toJson(aff))
            }
        }
    }

    /**
     * Removes all server configurations.
     *
     * @return The number of server configurations removed.
     */
    fun removeAllServer(): Int {
        val count = profileFullStorage.allKeys()?.count() ?: 0
        profileFullStorage.clearAll()
        serverAffStorage.clearAll()
        serverRawStorage.clearAll()

        decodeSubscriptions().forEach { sub ->
            encodeServerList(mutableListOf(), sub.guid)
        }
        CloudSyncManager.triggerImmediateBackup()
        return count
    }

    /**
     * Removes invalid server configurations.
     *
     * @param guid The server GUID.
     * @return The number of server configurations removed.
     */
    fun removeInvalidServer(guid: String): Int {
        var count = 0
        if (guid.isNotEmpty()) {
            decodeServerAffiliationInfo(guid)?.let { aff ->
                if (aff.testDelayMillis < 0L) {
                    removeServer(guid)
                    count++
                }
            }
        } else {
            serverAffStorage.allKeys()?.forEach { key ->
                decodeServerAffiliationInfo(key)?.let { aff ->
                    if (aff.testDelayMillis < 0L) {
                        removeServer(key)
                        count++
                    }
                }
            }
        }
        return count
    }

    /**
     * Encodes the raw server configuration.
     *
     * @param guid The server GUID.
     * @param config The raw server configuration.
     */
    fun encodeServerRaw(guid: String, config: String) {
        serverRawStorage.encode(guid, config)
        CloudSyncManager.triggerImmediateBackup()
    }

    /**
     * Decodes the raw server configuration.
     *
     * @param guid The server GUID.
     * @return The raw server configuration.
     */
    fun decodeServerRaw(guid: String): String? {
        return serverRawStorage.decodeString(guid)
    }

    /**
     * Removes profile payloads that are provably absent from their raw SUB_SERVERS_* index.
     *
     * SUB_IDS and SUB are intentionally ignored: either store can be missing after MMKV
     * recovery while the group indexes still identify live profiles. If any group index or
     * profile payload needed for a decision is unreadable, that data is preserved.
     *
     * @return The number of profile payloads removed, or null if cleanup could not run safely.
     */
    internal fun removeOrphanedServerProfiles(): Int? = synchronized(mainStorage) {
        mainStorage.lock()
        try {
            val indexedServersBySubscription = mainStorage.allKeys().orEmpty()
                .asSequence()
                .filter { key -> key.startsWith(KEY_SUB_SERVER_PREFIX) }
                .associate { key ->
                    val subscriptionId = key.removePrefix(KEY_SUB_SERVER_PREFIX)
                    val json = mainStorage.decodeString(key)
                    val serverIds = if (json.isNullOrBlank()) {
                        null
                    } else {
                        JsonUtil.fromJsonSafe(json, Array<String>::class.java)?.toSet()
                    }
                    subscriptionId to serverIds
                }

            val profiles = profileFullStorage.allKeys().orEmpty().map { guid ->
                StoredProfileReference(
                    guid = guid,
                    subscriptionId = decodeServerConfig(guid)?.subscriptionId,
                )
            }
            val orphans = OrphanProfileCleaner.findOrphans(
                profiles = profiles,
                indexedServersBySubscription = indexedServersBySubscription,
                selectedServer = getSelectServer(),
            ) ?: return@synchronized null

            if (orphans.isNotEmpty()) {
                val keys = orphans.toTypedArray()
                profileFullStorage.removeValuesForKeys(keys)
                serverAffStorage.removeValuesForKeys(keys)
                serverRawStorage.removeValuesForKeys(keys)
            }
            orphans.size
        } finally {
            mainStorage.unlock()
        }
    }

    //endregion

    //region Subscriptions

    private fun getSubscriptionId(subscriptionId: String?): String {
        return subscriptionId?.ifEmpty { DEFAULT_SUBSCRIPTION_ID } ?: DEFAULT_SUBSCRIPTION_ID
    }

    /**
     * Initializes the subscription list.
     */
    private fun initSubsList() {
        val subsList = decodeSubsList()
        if (subsList.isNotEmpty()) {
            return
        }
        subStorage.allKeys()?.forEach { key ->
            subsList.add(key)
        }
        encodeSubsList(subsList)
    }

    /**
     * Decodes the subscriptions.
     *
     * @return The list of subscriptions.
     */
    fun decodeSubscriptions(): List<SubscriptionCache> {
        initSubsList()

        val subscriptions = mutableListOf<SubscriptionCache>()
        decodeSubsList().forEach { key ->
            val json = subStorage.decodeString(key)
            if (!json.isNullOrBlank()) {
                val item = JsonUtil.fromJsonSafe(json, SubscriptionItem::class.java) ?: SubscriptionItem()
                subscriptions.add(SubscriptionCache(key, item))
            }
        }
        return subscriptions
    }

    /**
     * Removes the subscription.
     *
     * @param subid The subscription ID.
     */
    fun removeSubscription(subid: String) {
        subStorage.remove(subid)
        val subsList = decodeSubsList()
        subsList.remove(subid)
        encodeSubsList(subsList)

        removeServerViaSubid(subid)
        CloudSyncManager.triggerImmediateBackup()
    }

    /**
     * Encodes the subscription.
     *
     * @param guid The subscription GUID.
     * @param subItem The subscription item.
     */
    fun encodeSubscription(guid: String, subItem: SubscriptionItem) {
        val key = guid.ifBlank { Utils.getUuid() }
        subStorage.encode(key, JsonUtil.toJson(subItem))

        val subsList = decodeSubsList()
        if (!subsList.contains(key)) {
            subsList.add(key)
            encodeSubsList(subsList)
        }
        CloudSyncManager.triggerImmediateBackup()
    }

    /**
     * Decodes the subscription.
     *
     * @param subscriptionId The subscription ID.
     * @return The subscription item.
     */
    fun decodeSubscription(subscriptionId: String): SubscriptionItem? {
        val json = subStorage.decodeString(subscriptionId) ?: return null
        return JsonUtil.fromJsonSafe(json, SubscriptionItem::class.java)
    }

    /**
     * Encodes the subscription list.
     *
     * @param subsList The list of subscription IDs.
     */
    fun encodeSubsList(subsList: MutableList<String>) {
        mainStorage.encode(KEY_SUB_IDS, JsonUtil.toJson(subsList))
        CloudSyncManager.scheduleAutoBackup()
    }

    /**
     * Decodes the subscription list.
     *
     * @return The list of subscription IDs.
     */
    fun decodeSubsList(): MutableList<String> {
        val json = mainStorage.decodeString(KEY_SUB_IDS)
        return if (json.isNullOrBlank()) {
            mutableListOf()
        } else {
            // Keep the first occurrence so a damaged index cannot produce duplicate Compose keys.
            JsonUtil.fromJsonSafe(json, Array<String>::class.java)?.distinct()?.toMutableList() ?: mutableListOf()
        }
    }

    //endregion

    //region Asset

    /**
     * Decodes the asset URLs.
     *
     * @return The list of asset URLs.
     */
    fun decodeAssetUrls(): List<AssetUrlCache> {
        val assetUrlItems = mutableListOf<AssetUrlCache>()
        assetStorage.allKeys()?.forEach { key ->
            val json = assetStorage.decodeString(key)
            if (!json.isNullOrBlank()) {
                val item = JsonUtil.fromJsonSafe(json, AssetUrlItem::class.java) ?: AssetUrlItem()
                assetUrlItems.add(AssetUrlCache(key, item))
            }
        }
        return assetUrlItems.sortedBy { it.assetUrl.addedTime }
    }

    /**
     * Removes the asset URL.
     *
     * @param assetid The asset ID.
     */
    fun removeAssetUrl(assetid: String) {
        assetStorage.remove(assetid)
    }

    /**
     * Encodes the asset.
     *
     * @param assetid The asset ID.
     * @param assetItem The asset item.
     */
    fun encodeAsset(assetid: String, assetItem: AssetUrlItem) {
        val key = assetid.ifBlank { Utils.getUuid() }
        assetStorage.encode(key, JsonUtil.toJson(assetItem))
    }

    /**
     * Decodes the asset.
     *
     * @param assetid The asset ID.
     * @return The asset item.
     */
    fun decodeAsset(assetid: String): AssetUrlItem? {
        val json = assetStorage.decodeString(assetid) ?: return null
        return JsonUtil.fromJsonSafe(json, AssetUrlItem::class.java)
    }

    //endregion

    //region Routing

    /**
     * Decodes the routing rulesets.
     *
     * @return The list of routing rulesets.
     */
    fun decodeRoutingRulesets(): MutableList<RulesetItem>? {
        val ruleset = settingsStorage.decodeString(PREF_ROUTING_RULESET)
        if (ruleset.isNullOrEmpty()) return null
        return JsonUtil.fromJsonSafe(ruleset, Array<RulesetItem>::class.java)?.toMutableList() ?: mutableListOf()
    }

    /**
     * Encodes the routing rulesets.
     *
     * @param rulesetList The list of routing rulesets.
     */
    fun encodeRoutingRulesets(rulesetList: MutableList<RulesetItem>?) {
        if (rulesetList.isNullOrEmpty())
            encodeSettings(PREF_ROUTING_RULESET, "")
        else
            encodeSettings(PREF_ROUTING_RULESET, JsonUtil.toJson(rulesetList))
    }

    //endregion

    //region settings
    /**
     * Encodes the settings.
     *
     * @param key The settings key.
     * @param value The settings value.
     * @return Whether the encoding was successful.
     */
    fun encodeSettings(key: String, value: String?): Boolean {
        val ok = settingsStorage.encode(key, value)
        if (ok && key !in LOCAL_TRANSIENT_SETTING_KEYS) {
            CloudSyncManager.scheduleAutoBackup()
        }
        return ok
    }

    /**
     * Encodes the settings.
     *
     * @param key The settings key.
     * @param value The settings value.
     * @return Whether the encoding was successful.
     */
    fun encodeSettings(key: String, value: Int): Boolean {
        val ok = settingsStorage.encode(key, value)
        if (ok && key !in LOCAL_TRANSIENT_SETTING_KEYS) {
            CloudSyncManager.scheduleAutoBackup()
        }
        return ok
    }

    /**
     * Encodes the settings.
     *
     * @param key The settings key.
     * @param value The settings value.
     * @return Whether the encoding was successful.
     */
    fun encodeSettings(key: String, value: Long): Boolean {
        val ok = settingsStorage.encode(key, value)
        if (ok && key !in LOCAL_TRANSIENT_SETTING_KEYS) {
            CloudSyncManager.scheduleAutoBackup()
        }
        return ok
    }

    /**
     * Encodes the settings.
     *
     * @param key The settings key.
     * @param value The settings value.
     * @return Whether the encoding was successful.
     */
    fun encodeSettings(key: String, value: Float): Boolean {
        val ok = settingsStorage.encode(key, value)
        if (ok && key !in LOCAL_TRANSIENT_SETTING_KEYS) {
            CloudSyncManager.scheduleAutoBackup()
        }
        return ok
    }

    /**
     * Encodes the settings.
     *
     * @param key The settings key.
     * @param value The settings value.
     * @return Whether the encoding was successful.
     */
    fun encodeSettings(key: String, value: Boolean): Boolean {
        val ok = settingsStorage.encode(key, value)
        if (ok && key !in LOCAL_TRANSIENT_SETTING_KEYS) {
            CloudSyncManager.scheduleAutoBackup()
        }
        return ok
    }

    /**
     * Encodes the settings.
     *
     * @param key The settings key.
     * @param value The settings value.
     * @return Whether the encoding was successful.
     */
    fun encodeSettings(key: String, value: MutableSet<String>): Boolean {
        val ok = settingsStorage.encode(key, value)
        if (ok && key !in LOCAL_TRANSIENT_SETTING_KEYS) {
            CloudSyncManager.scheduleAutoBackup()
        }
        return ok
    }

    /**
     * Decodes the settings string.
     *
     * @param key The settings key.
     * @return The settings value.
     */
    fun decodeSettingsString(key: String): String? {
        return settingsStorage.decodeString(key)
    }

    /**
     * Decodes the settings string.
     *
     * @param key The settings key.
     * @param defaultValue The default value.
     * @return The settings value.
     */
    fun decodeSettingsString(key: String, defaultValue: String?): String? {
        return settingsStorage.decodeString(key, defaultValue)
    }

    /**
     * Decodes the settings integer.
     *
     * @param key The settings key.
     * @param defaultValue The default value.
     * @return The settings value.
     */
    fun decodeSettingsInt(key: String, defaultValue: Int): Int {
        return settingsStorage.decodeInt(key, defaultValue)
    }

    /**
     * Decodes the settings long.
     *
     * @param key The settings key.
     * @param defaultValue The default value.
     * @return The settings value.
     */
    fun decodeSettingsLong(key: String, defaultValue: Long): Long {
        return settingsStorage.decodeLong(key, defaultValue)
    }

    /**
     * Decodes the settings float.
     *
     * @param key The settings key.
     * @param defaultValue The default value.
     * @return The settings value.
     */
    fun decodeSettingsFloat(key: String, defaultValue: Float): Float {
        return settingsStorage.decodeFloat(key, defaultValue)
    }

    /**
     * Decodes the settings boolean.
     *
     * @param key The settings key.
     * @return The settings value.
     */
    fun decodeSettingsBool(key: String): Boolean {
        return settingsStorage.decodeBool(key, false)
    }

    /**
     * Decodes the settings boolean.
     *
     * @param key The settings key.
     * @param defaultValue The default value.
     * @return The settings value.
     */
    fun decodeSettingsBool(key: String, defaultValue: Boolean): Boolean {
        return settingsStorage.decodeBool(key, defaultValue)
    }

    /**
     * Decodes the settings string set.
     *
     * @param key The settings key.
     * @return The settings value.
     */
    fun decodeSettingsStringSet(key: String): MutableSet<String>? {
        return settingsStorage.decodeStringSet(key)
    }


    /**
     * Encodes the start on boot setting.
     *
     * @param startOnBoot Whether to start on boot.
     */
    fun encodeStartOnBoot(startOnBoot: Boolean) {
        encodeSettings(PREF_IS_BOOTED, startOnBoot)
    }

    /**
     * Decodes the start on boot setting.
     *
     * @return Whether to start on boot.
     */
    fun decodeStartOnBoot(): Boolean {
        return decodeSettingsBool(PREF_IS_BOOTED, false)
    }

    //endregion

    //region WebDAV

    /**
     * Encodes the WebDAV config as JSON into storage.
     */
    fun encodeWebDavConfig(config: WebDavConfig): Boolean {
        return mainStorage.encode(KEY_WEBDAV_CONFIG, JsonUtil.toJson(config))
    }

    /**
     * Decodes the WebDAV config from storage.
     */
    fun decodeWebDavConfig(): WebDavConfig? {
        val json = mainStorage.decodeString(KEY_WEBDAV_CONFIG) ?: return null
        return JsonUtil.fromJsonSafe(json, WebDavConfig::class.java)
    }

    //endregion

    //region Compose helpers for Settings

    /**
     * MMKV-backed String state, auto-persists and notifies on change.
     */
    @Composable
    fun rememberMmkvString(
        key: String,
        default: String = ""
    ): MutableState<String> {
        val state = remember(key) {
            mutableStateOf(decodeSettingsString(key, default) ?: default)
        }

        LaunchedEffect(key) {
            snapshotFlow { state.value }
                .drop(1)
                .distinctUntilChanged()
                .collectLatest { value ->
                    encodeSettings(key, value)
                    SettingsChangeManager.notifySettingChanged(key)
                }
        }
        return state
    }

    /**
     * MMKV-backed Boolean state, auto-persists and notifies on change.
     */
    @Composable
    fun rememberMmkvBool(
        key: String,
        default: Boolean = false
    ): MutableState<Boolean> {
        val state = remember(key) {
            mutableStateOf(decodeSettingsBool(key, default))
        }

        LaunchedEffect(key) {
            snapshotFlow { state.value }
                .drop(1)
                .distinctUntilChanged()
                .collectLatest { value ->
                    encodeSettings(key, value)
                    SettingsChangeManager.notifySettingChanged(key)
                }
        }
        return state
    }

    //endregion

    //region Auth, Quota & Cloud Sync

    private val LOCAL_TRANSIENT_SETTING_KEYS = setOf(
        AppConfig.PREF_AUTH_EMAIL,
        AppConfig.PREF_AUTH_NAME,
        AppConfig.PREF_CLOUD_LAST_SYNC,
        AppConfig.PREF_CLOUD_VERIFIED_USER_ID,
        AppConfig.PREF_CLOUD_RESTORED_EMAIL,
        AppConfig.PREF_SUPABASE_ACCESS_TOKEN,
        AppConfig.PREF_SUPABASE_REFRESH_TOKEN,
        AppConfig.PREF_SUPABASE_TOKEN_EXPIRES_AT,
        AppConfig.PREF_VPN_SHOULD_STAY_CONNECTED,
        AppConfig.PREF_USER_MANUALLY_DISCONNECTED,
        AppConfig.PREF_BATTERY_PROMPT_SHOWN,
        AppConfig.PREF_NOTIFICATION_PROMPT_SHOWN,
        AppConfig.PREF_IS_ADMIN_VERIFIED,
        AppConfig.PREF_ADMIN_VERIFIED_HASH,
        AppConfig.PREF_READ_MESSAGE_IDS,
        AppConfig.PREF_READ_ANNOUNCEMENT_IDS,
        AppConfig.PREF_NOTIFIED_MESSAGE_IDS,
        AppConfig.PREF_NOTIFIED_ANNOUNCEMENT_IDS,
        AppConfig.PREF_IMPORTED_ASSIGN_MSG_IDS,
        AppConfig.PREF_UNREAD_MESSAGES_COUNT,
        AppConfig.PREF_CACHED_MESSAGES_JSON,
        AppConfig.PREF_CACHED_ANNOUNCEMENTS_JSON,
        AppConfig.PREF_LANGUAGE,
        AppConfig.PREF_APP_LOCALE_MIGRATED,
        AppConfig.PREF_RUNTIME_SOCKS_PORT,
        AppConfig.PREF_VPN_CORE_RUNNING,
        AppConfig.PREF_CLOUD_INITIAL_RESTORE_COMPLETED,
        AppConfig.PREF_USER_QUOTA_BYTES,
        AppConfig.PREF_USER_QUOTA_BYTES_V2,
        AppConfig.PREF_USER_REMOTE_USED_BYTES,
        AppConfig.PREF_INTERNET_BLOCKER_RUNNING,
    )

    private val CLOUD_STRING_KEYS = listOf(
        AppConfig.PREF_VPN_DNS,
        AppConfig.PREF_VPN_BYPASS_LAN,
        AppConfig.PREF_VPN_INTERFACE_ADDRESS_CONFIG_INDEX,
        AppConfig.PREF_VPN_MTU,
        AppConfig.PREF_VPN_MTU_PRESET,
        AppConfig.PREF_VPN_MTU_CUSTOM,
        AppConfig.PREF_ROUTING_DOMAIN_STRATEGY,
        AppConfig.PREF_MUX_CONCURRENCY,
        AppConfig.PREF_MUX_XUDP_CONCURRENCY,
        AppConfig.PREF_MUX_XUDP_QUIC,
        AppConfig.PREF_FRAGMENT_PACKETS,
        AppConfig.PREF_FRAGMENT_LENGTH,
        AppConfig.PREF_FRAGMENT_INTERVAL,
        AppConfig.PREF_FRAGMENT_MAXSPLIT,
        AppConfig.PREF_HYSTERIA_PORT_HOPPING_INTERVAL,
        AppConfig.PREF_OBSERVATORY_LEAST_PING_INTERVAL,
        AppConfig.PREF_OBSERVATORY_LEAST_LOAD_INTERVAL,
        AppConfig.PREF_OBSERVATORY_LEAST_LOAD_METHOD,
        AppConfig.PREF_OBSERVATORY_LEAST_LOAD_SAMPLING,
        AppConfig.PREF_OBSERVATORY_LEAST_LOAD_TIMEOUT,
        AppConfig.PREF_UI_MODE_NIGHT,
        AppConfig.PREF_SOCKS_PORT,
        AppConfig.PREF_SOCKS_USERNAME,
        AppConfig.PREF_SOCKS_PASSWORD,
        AppConfig.PREF_REMOTE_DNS,
        AppConfig.PREF_DOMESTIC_DNS,
        AppConfig.PREF_DNS_HOSTS,
        AppConfig.PREF_DELAY_TEST_URL,
        AppConfig.PREF_IP_API_URL,
        AppConfig.PREF_LOGLEVEL,
        AppConfig.PREF_OUTBOUND_DOMAIN_RESOLVE_METHOD,
        AppConfig.PREF_MODE,
        AppConfig.PREF_GEO_FILES_SOURCES,
        AppConfig.PREF_HEV_TUNNEL_LOGLEVEL,
        AppConfig.PREF_HEV_TUNNEL_RW_TIMEOUT,
        AppConfig.PREF_REAL_PING_CONCURRENCY,
        AppConfig.CACHE_SUBSCRIPTION_ID,
        AppConfig.PREF_SELECTED_UI_THEME,
        AppConfig.PREF_SELECTED_LAUNCHER_ICON,
    )

    private val CLOUD_BOOLEAN_KEYS = listOf(
        AppConfig.PREF_SNIFFING_ENABLED,
        AppConfig.PREF_ROUTE_ONLY_ENABLED,
        AppConfig.PREF_PER_APP_PROXY,
        AppConfig.PREF_BYPASS_APPS,
        AppConfig.PREF_LOCAL_DNS_ENABLED,
        AppConfig.PREF_FAKE_DNS_ENABLED,
        AppConfig.PREF_APPEND_HTTP_PROXY,
        AppConfig.PREF_MUX_ENABLED,
        AppConfig.PREF_FRAGMENT_ENABLED,
        AppConfig.PREF_SPEED_ENABLED,
        AppConfig.PREF_CONFIRM_REMOVE,
        AppConfig.PREF_DOUBLE_COLUMN_DISPLAY,
        AppConfig.PREF_GROUP_ALL_DISPLAY,
        AppConfig.PREF_DYNAMIC_COLOR,
        AppConfig.PREF_IPV6_ENABLED,
        AppConfig.PREF_PREFER_IPV6,
        AppConfig.PREF_ENABLE_LOCAL_PROXY,
        AppConfig.PREF_DYNAMIC_SOCKS_PORT,
        AppConfig.PREF_SOCKS_ENABLE_UDP,
        AppConfig.PREF_DNS_VALIDATE_REGION,
        AppConfig.PREF_DNS_PARALLEL_QUERY,
        AppConfig.PREF_DNS_SERVE_STALE,
        AppConfig.PREF_ROOT_MODE_ENABLE,
        AppConfig.PREF_ROOT_LAN_SHARING,
        AppConfig.PREF_IS_BOOTED,
        AppConfig.PREF_USE_HEV_TUNNEL,
        AppConfig.PREF_UPDATE_SUBSCRIPTION,
        AppConfig.PREF_AUTO_TEST_AFTER_UPDATE_SUBSCRIPTION,
        AppConfig.PREF_AUTO_REMOVE_INVALID_AFTER_TEST,
        AppConfig.PREF_AUTO_SORT_AFTER_TEST,
        AppConfig.PREF_ALLOW_LAN,
        AppConfig.PREF_SOCKS_KEEP_ALIVE_WAKELOCK,
        AppConfig.PREF_TCP_FAST_OPEN,
        AppConfig.PREF_AUTO_RECONNECT,
    )

    private val CLOUD_STRING_SET_KEYS = listOf(
        AppConfig.PREF_PER_APP_PROXY_SET,
        AppConfig.PREF_FAVORITE_SERVER_KEYS,
    )

    private val _favoriteServerKeys = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())
    val favoriteServerKeys: kotlinx.coroutines.flow.StateFlow<Set<String>> = _favoriteServerKeys

    fun refreshFavoriteServerKeys(): Set<String> {
        val keys = runCatching {
            decodeStringSet(AppConfig.PREF_FAVORITE_SERVER_KEYS)
        }.getOrDefault(emptySet())
        _favoriteServerKeys.value = keys
        return keys
    }

    fun getFavoriteServerKeys(): Set<String> {
        val stored = decodeStringSet(AppConfig.PREF_FAVORITE_SERVER_KEYS)
        if (_favoriteServerKeys.value != stored) {
            _favoriteServerKeys.value = stored
        }
        return stored
    }

    fun toggleFavoriteServerKey(key: String): Boolean {
        val clean = key.trim()
        if (clean.isEmpty()) return false
        val current = getFavoriteServerKeys().toMutableSet()
        val nowFav = if (clean in current) {
            current.remove(clean)
            false
        } else {
            current.add(clean)
            true
        }
        encodeStringSet(AppConfig.PREF_FAVORITE_SERVER_KEYS, current)
        settingsStorage.sync()
        _favoriteServerKeys.value = current.toSet()
        CloudSyncManager.scheduleAutoBackup()
        return nowFav
    }

    fun setFavoriteServerKeysFromCloud(keys: Set<String>) {
        encodeStringSet(AppConfig.PREF_FAVORITE_SERVER_KEYS, keys)
        _favoriteServerKeys.value = keys.toSet()
    }

    fun isSignedIn(): Boolean = !getSignedInEmail().isNullOrBlank()

    fun getSignedInEmail(): String? =
        settingsStorage.decodeString(AppConfig.PREF_AUTH_EMAIL)?.trim()?.takeIf { it.isNotEmpty() }

    fun getSignedInDisplayName(): String? =
        settingsStorage.decodeString(AppConfig.PREF_AUTH_NAME)?.trim()?.takeIf { it.isNotEmpty() }

    fun setSignedInAccount(email: String, displayName: String? = null) {
        val cleanEmail = email.trim()
        val previousEmail = AdminPrivacy.normalizeEmail(getSignedInEmail())
        val nextEmail = AdminPrivacy.normalizeEmail(cleanEmail)
        if (previousEmail.isNotEmpty() && previousEmail != nextEmail) {
            settingsStorage.remove(AppConfig.PREF_USER_QUOTA_BYTES)
            settingsStorage.remove(AppConfig.PREF_USER_QUOTA_BYTES_V2)
            settingsStorage.remove(AppConfig.PREF_USER_REMOTE_USED_BYTES)
            settingsStorage.remove(AppConfig.PREF_IS_ADMIN_VERIFIED)
            settingsStorage.remove(AppConfig.PREF_ADMIN_VERIFIED_HASH)
        }
        val resolvedName = AdminPrivacy.resolveRealDisplayName(displayName, cleanEmail)
        settingsStorage.encode(AppConfig.PREF_AUTH_EMAIL, cleanEmail)
        if (resolvedName.isNotEmpty()) {
            settingsStorage.encode(AppConfig.PREF_AUTH_NAME, resolvedName)
        } else {
            settingsStorage.remove(AppConfig.PREF_AUTH_NAME)
        }
        settingsStorage.sync()
    }

    fun getVerifiedCloudUserId(): String? =
        settingsStorage.decodeString(AppConfig.PREF_CLOUD_VERIFIED_USER_ID)?.trim()?.takeIf { it.isNotEmpty() }

    fun setVerifiedCloudUserId(userId: String) {
        settingsStorage.encode(AppConfig.PREF_CLOUD_VERIFIED_USER_ID, userId.trim())
        settingsStorage.sync()
    }

    fun getLastCloudSyncMillis(): Long =
        settingsStorage.decodeString(AppConfig.PREF_CLOUD_LAST_SYNC)?.toLongOrNull() ?: 0L

    fun setLastCloudSyncMillis(millis: Long) {
        settingsStorage.encode(AppConfig.PREF_CLOUD_LAST_SYNC, millis.toString())
        settingsStorage.sync()
    }

    fun getCloudRestoredEmail(): String? =
        settingsStorage.decodeString(AppConfig.PREF_CLOUD_RESTORED_EMAIL)?.trim()?.takeIf { it.isNotEmpty() }

    fun setCloudRestoredEmail(email: String) {
        settingsStorage.encode(AppConfig.PREF_CLOUD_RESTORED_EMAIL, AdminPrivacy.normalizeEmail(email))
        settingsStorage.sync()
    }

    fun getSupabaseAccessToken(): String? =
        settingsStorage.decodeString(AppConfig.PREF_SUPABASE_ACCESS_TOKEN)?.trim()?.takeIf { it.isNotEmpty() }

    fun getSupabaseRefreshToken(): String? =
        settingsStorage.decodeString(AppConfig.PREF_SUPABASE_REFRESH_TOKEN)?.trim()?.takeIf { it.isNotEmpty() }

    fun getSupabaseTokenExpiresAtMillis(): Long =
        settingsStorage.decodeLong(AppConfig.PREF_SUPABASE_TOKEN_EXPIRES_AT, 0L)

    fun setSupabaseSession(accessToken: String, refreshToken: String?, expiresAtMillis: Long) {
        settingsStorage.encode(AppConfig.PREF_SUPABASE_ACCESS_TOKEN, accessToken.trim())
        if (!refreshToken.isNullOrBlank()) {
            settingsStorage.encode(AppConfig.PREF_SUPABASE_REFRESH_TOKEN, refreshToken.trim())
        }
        settingsStorage.encode(AppConfig.PREF_SUPABASE_TOKEN_EXPIRES_AT, expiresAtMillis)
        settingsStorage.sync()
    }

    fun clearSupabaseSession() {
        settingsStorage.remove(AppConfig.PREF_SUPABASE_ACCESS_TOKEN)
        settingsStorage.remove(AppConfig.PREF_SUPABASE_REFRESH_TOKEN)
        settingsStorage.remove(AppConfig.PREF_SUPABASE_TOKEN_EXPIRES_AT)
        settingsStorage.sync()
    }

    fun clearSignedInAccount() {
        settingsStorage.remove(AppConfig.PREF_AUTH_EMAIL)
        settingsStorage.remove(AppConfig.PREF_AUTH_NAME)
        settingsStorage.remove(AppConfig.PREF_CLOUD_LAST_SYNC)
        settingsStorage.remove(AppConfig.PREF_CLOUD_VERIFIED_USER_ID)
        settingsStorage.remove(AppConfig.PREF_CLOUD_RESTORED_EMAIL)
        settingsStorage.remove(AppConfig.PREF_CLOUD_INITIAL_RESTORE_COMPLETED)
        settingsStorage.remove(AppConfig.PREF_USER_QUOTA_BYTES)
        settingsStorage.remove(AppConfig.PREF_USER_QUOTA_BYTES_V2)
        settingsStorage.remove(AppConfig.PREF_USER_REMOTE_USED_BYTES)
        clearSupabaseSession()
        clearMessagingState()
        settingsStorage.sync()
    }

    fun clearMessagingState() {
        settingsStorage.remove(AppConfig.PREF_IS_ADMIN_VERIFIED)
        settingsStorage.remove(AppConfig.PREF_ADMIN_VERIFIED_HASH)
        settingsStorage.remove(AppConfig.PREF_READ_MESSAGE_IDS)
        settingsStorage.remove(AppConfig.PREF_READ_ANNOUNCEMENT_IDS)
        settingsStorage.remove(AppConfig.PREF_NOTIFIED_MESSAGE_IDS)
        settingsStorage.remove(AppConfig.PREF_NOTIFIED_ANNOUNCEMENT_IDS)
        settingsStorage.remove(AppConfig.PREF_IMPORTED_ASSIGN_MSG_IDS)
        settingsStorage.remove(AppConfig.PREF_DISMISSED_MANAGED_SERVER_IDS)
        settingsStorage.remove(AppConfig.PREF_UNREAD_MESSAGES_COUNT)
        settingsStorage.remove(AppConfig.PREF_CACHED_MESSAGES_JSON)
        settingsStorage.remove(AppConfig.PREF_CACHED_ANNOUNCEMENTS_JSON)
        settingsStorage.sync()
    }

    fun setAdminVerifiedForEmail(email: String, verified: Boolean) {
        val hash = CloudSyncManager.computeUserIdSha256(email)
        val allow = verified && AdminPrivacy.isOwnAdminEmail(email)
        settingsStorage.encode(AppConfig.PREF_IS_ADMIN_VERIFIED, allow)
        settingsStorage.encode(AppConfig.PREF_ADMIN_VERIFIED_HASH, if (allow) hash else "")
        settingsStorage.sync()
    }

    fun isAdminVerifiedForEmail(email: String?): Boolean {
        if (!AdminPrivacy.isOwnAdminEmail(email)) return false
        val expectedHash = CloudSyncManager.computeUserIdSha256(email.orEmpty())
        val storedHash = settingsStorage.decodeString(AppConfig.PREF_ADMIN_VERIFIED_HASH).orEmpty()
        return settingsStorage.decodeBool(AppConfig.PREF_IS_ADMIN_VERIFIED, false) && storedHash == expectedHash
    }

    fun decodeStringSet(key: String): Set<String> =
        settingsStorage.decodeStringSet(key)?.toSet() ?: emptySet()

    fun encodeStringSet(key: String, values: Set<String>) {
        settingsStorage.encode(key, values.toMutableSet())
        settingsStorage.sync()
    }

    fun getUnreadMessagesCount(): Int =
        settingsStorage.decodeInt(AppConfig.PREF_UNREAD_MESSAGES_COUNT, 0).coerceAtLeast(0)

    fun setUnreadMessagesCount(count: Int) {
        settingsStorage.encode(AppConfig.PREF_UNREAD_MESSAGES_COUNT, count.coerceAtLeast(0))
        settingsStorage.sync()
    }

    fun saveCachedMessagesJson(json: String) {
        settingsStorage.encode(AppConfig.PREF_CACHED_MESSAGES_JSON, json)
        settingsStorage.sync()
    }

    fun getCachedMessagesJson(): String? =
        settingsStorage.decodeString(AppConfig.PREF_CACHED_MESSAGES_JSON)

    fun saveCachedAnnouncementsJson(json: String) {
        settingsStorage.encode(AppConfig.PREF_CACHED_ANNOUNCEMENTS_JSON, json)
        settingsStorage.sync()
    }

    fun getCachedAnnouncementsJson(): String? =
        settingsStorage.decodeString(AppConfig.PREF_CACHED_ANNOUNCEMENTS_JSON)

    @Synchronized
    fun addServerUsedBytes(guid: String, deltaBytes: Long, forceSync: Boolean = false): Long {
        if (guid.isBlank()) return 0L
        val current = decodeServerAffiliationInfo(guid) ?: ServerAffiliationInfo()
        val updatedTotal = if (deltaBytes > 0L) {
            current.usedBytes.coerceAtLeast(0L) + deltaBytes
        } else {
            current.usedBytes.coerceAtLeast(0L)
        }
        if (deltaBytes > 0L) {
            current.usedBytes = updatedTotal
            serverAffStorage.encode(guid, JsonUtil.toJson(current))
        }
        if (forceSync) {
            serverAffStorage.sync()
        }
        return updatedTotal
    }

    fun syncServerAffStorage() {
        serverAffStorage.sync()
    }

    fun getServerUsedBytes(guid: String): Long {
        if (guid.isBlank()) return 0L
        return decodeServerAffiliationInfo(guid)?.usedBytes?.coerceAtLeast(0L) ?: 0L
    }

    fun getTotalUsedBytes(): Long {
        return decodeAllServerList()
            .asSequence()
            .distinct()
            .sumOf { guid -> decodeServerAffiliationInfo(guid)?.usedBytes?.coerceAtLeast(0L) ?: 0L }
    }

    fun isVpnCoreRunning(): Boolean =
        settingsStorage.decodeBool(AppConfig.PREF_VPN_CORE_RUNNING, false)

    fun setVpnCoreRunning(running: Boolean) {
        settingsStorage.encode(AppConfig.PREF_VPN_CORE_RUNNING, running)
        settingsStorage.sync()
    }

    fun isCloudInitialRestoreCompleted(): Boolean =
        settingsStorage.decodeBool(AppConfig.PREF_CLOUD_INITIAL_RESTORE_COMPLETED, false)

    fun setCloudInitialRestoreCompleted(completed: Boolean) {
        settingsStorage.encode(AppConfig.PREF_CLOUD_INITIAL_RESTORE_COMPLETED, completed)
        settingsStorage.sync()
    }

    private const val QUOTA_UNSET_SENTINEL = Long.MIN_VALUE
    const val QUOTA_UNLIMITED_VALUE = -1L

    fun getUserQuotaBytes(): Long? {
        val raw = settingsStorage.decodeLong(AppConfig.PREF_USER_QUOTA_BYTES_V2, QUOTA_UNSET_SENTINEL)
        return when {
            raw == QUOTA_UNLIMITED_VALUE -> QUOTA_UNLIMITED_VALUE
            raw > 0L -> raw
            else -> null
        }
    }

    fun setUserQuotaBytes(quotaBytes: Long?) {
        val encoded = when {
            quotaBytes == QUOTA_UNLIMITED_VALUE -> QUOTA_UNLIMITED_VALUE
            quotaBytes != null && quotaBytes > 0L -> quotaBytes
            else -> QUOTA_UNSET_SENTINEL
        }
        settingsStorage.encode(AppConfig.PREF_USER_QUOTA_BYTES_V2, encoded)
        settingsStorage.remove(AppConfig.PREF_USER_QUOTA_BYTES)
        settingsStorage.sync()
    }

    fun getRemoteUsedBytes(): Long =
        settingsStorage.decodeLong(AppConfig.PREF_USER_REMOTE_USED_BYTES, 0L).coerceAtLeast(0L)

    fun setRemoteUsedBytes(bytes: Long) {
        settingsStorage.encode(AppConfig.PREF_USER_REMOTE_USED_BYTES, bytes.coerceAtLeast(0L))
        settingsStorage.sync()
    }

    fun getEffectiveTotalUsedBytes(): Long =
        maxOf(getTotalUsedBytes(), getRemoteUsedBytes())

    fun getSelectedEffectiveQuotaState(
        guid: String? = getSelectServer(),
        extraPendingBytes: Long = 0L,
    ): EffectiveQuotaState {
        val selectedGuid = guid?.takeIf { it.isNotBlank() }
        val profile = selectedGuid?.let { decodeServerConfig(it) }
        val localServerUsed = selectedGuid?.let { getServerUsedBytes(it) } ?: 0L
        val isPublicGroup = profile?.subscriptionId == AppConfig.PUBLIC_SERVERS_GROUP_ID
        val base = QuotaHelper.resolveEffectiveQuota(
            selectedProfile = profile,
            serverLocalUsedBytes = localServerUsed,
            userQuotaBytes = getUserQuotaBytes(),
            userEffectiveUsedBytes = getEffectiveTotalUsedBytes(),
            isPublicGroup = isPublicGroup,
        )
        return if (extraPendingBytes > 0L) {
            base.copy(usedBytes = base.usedBytes + extraPendingBytes.coerceAtLeast(0L))
        } else {
            base
        }
    }

    fun getRemainingQuotaBytes(extraPendingBytes: Long = 0L): Long? {
        val state = getSelectedEffectiveQuotaState(extraPendingBytes = extraPendingBytes)
        return state.remainingBytes
    }

    fun isQuotaExhausted(extraPendingBytes: Long = 0L): Boolean {
        val remaining = getRemainingQuotaBytes(extraPendingBytes) ?: return false
        return remaining <= 0L
    }

    fun updateServerRemoteUsage(guid: String, deltaBytes: Long) {
        if (guid.isBlank() || deltaBytes <= 0L) return
        val profile = decodeServerConfig(guid) ?: return
        val updated = profile.copy(
            serverUsedBytes = profile.serverUsedBytes.coerceAtLeast(0L) + deltaBytes
        )
        updateServerProfileInPlace(guid, updated, triggerBackup = false)
    }

    fun isInternetBlockerRunning(): Boolean =
        settingsStorage.decodeBool(AppConfig.PREF_INTERNET_BLOCKER_RUNNING, false)

    fun setInternetBlockerRunning(running: Boolean) {
        settingsStorage.encode(AppConfig.PREF_INTERNET_BLOCKER_RUNNING, running)
        settingsStorage.sync()
    }

    fun getInternetBlockerPackages(): Set<String> =
        decodeStringSet(AppConfig.PREF_INTERNET_BLOCKER_PACKAGES)

    fun setInternetBlockerPackages(packages: Set<String>) {
        encodeStringSet(AppConfig.PREF_INTERNET_BLOCKER_PACKAGES, packages)
    }

    internal fun exportCloudBackupSnapshot(): CloudBackupPayload = withProfileIndexLock {
        val subsList = decodeSubsList().filter { it != AppConfig.PUBLIC_SERVERS_GROUP_ID }
        val subItems = linkedMapOf<String, SubscriptionItem>()
        subStorage.allKeys()?.forEach { subId ->
            if (subId != AppConfig.PUBLIC_SERVERS_GROUP_ID) {
                decodeSubscription(subId)?.let { subItems[subId] = it }
            }
        }

        val profiles = linkedMapOf<String, ProfileItem>()
        val rawConfigs = linkedMapOf<String, String>()
        val affiliations = linkedMapOf<String, ServerAffiliationInfo>()
        val excludedManagedOrPublicGuids = hashSetOf<String>()

        profileFullStorage.allKeys()?.forEach { guid ->
            val profile = decodeServerConfig(guid) ?: return@forEach
            if (profile.isPublicServer ||
                profile.isManagedServer ||
                profile.subscriptionId == AppConfig.PUBLIC_SERVERS_GROUP_ID
            ) {
                excludedManagedOrPublicGuids.add(guid)
                return@forEach
            }
            profiles[guid] = profile
            decodeServerRaw(guid)?.let { rawConfigs[guid] = it }
            decodeServerAffiliationInfo(guid)?.let { aff ->
                if (aff.testDelayMillis != 0L || aff.usedBytes > 0L) {
                    affiliations[guid] = aff
                }
            }
        }

        val serverLists = linkedMapOf<String, List<String>>()
        val allGroupIds = (listOf(DEFAULT_SUBSCRIPTION_ID) + subsList).distinct()
        allGroupIds.forEach { groupId ->
            val list = decodeServerList(groupId).filter { it !in excludedManagedOrPublicGuids }
            if (list.isNotEmpty() || groupId == DEFAULT_SUBSCRIPTION_ID) {
                serverLists[groupId] = list
            }
        }

        val currentSelected = getSelectServer()?.takeIf { guid ->
            guid !in excludedManagedOrPublicGuids
        }

        val stringSettings = linkedMapOf<String, String>()
        CLOUD_STRING_KEYS.forEach { key ->
            if (settingsStorage.containsKey(key)) {
                settingsStorage.decodeString(key)?.let { stringSettings[key] = it }
            }
        }
        val boolSettings = linkedMapOf<String, Boolean>()
        CLOUD_BOOLEAN_KEYS.forEach { key ->
            if (settingsStorage.containsKey(key)) {
                boolSettings[key] = settingsStorage.decodeBool(key, false)
            }
        }
        val stringSetSettings = linkedMapOf<String, List<String>>()
        CLOUD_STRING_SET_KEYS.forEach { key ->
            if (settingsStorage.containsKey(key)) {
                settingsStorage.decodeStringSet(key)?.let { stringSetSettings[key] = it.toList() }
            }
        }

        CloudBackupPayload(
            version = 2,
            updatedAt = System.currentTimeMillis(),
            selectedServerGuid = currentSelected,
            subscriptionIds = subsList,
            subscriptions = subItems,
            serverLists = serverLists,
            profiles = profiles,
            rawConfigs = rawConfigs,
            affiliations = affiliations,
            routingRulesets = decodeRoutingRulesets(),
            settings = CloudSettingsSnapshot(
                strings = stringSettings,
                booleans = boolSettings,
                stringSets = stringSetSettings,
            ),
        )
    }

    internal fun restoreCloudBackupSnapshot(payload: CloudBackupPayload) = withProfileIndexLock {
        val preservedSyncedProfiles = linkedMapOf<String, ProfileItem>()
        val preservedSyncedRaw = linkedMapOf<String, String>()
        val preservedSyncedAff = linkedMapOf<String, ServerAffiliationInfo>()
        val preservedGroupGuids = linkedMapOf<String, MutableList<String>>()

        profileFullStorage.allKeys()?.forEach { guid ->
            val profile = decodeServerConfig(guid) ?: return@forEach
            val isSynced = profile.isPublicServer ||
                profile.isManagedServer ||
                profile.subscriptionId == AppConfig.PUBLIC_SERVERS_GROUP_ID
            if (isSynced) {
                preservedSyncedProfiles[guid] = profile
                decodeServerRaw(guid)?.let { preservedSyncedRaw[guid] = it }
                decodeServerAffiliationInfo(guid)?.let { preservedSyncedAff[guid] = it }
                val targetGroup = profile.subscriptionId.ifBlank { DEFAULT_SUBSCRIPTION_ID }
                preservedGroupGuids.getOrPut(targetGroup) { mutableListOf() }.add(guid)
            }
        }

        profileFullStorage.clearAll()
        serverAffStorage.clearAll()
        serverRawStorage.clearAll()
        subStorage.clearAll()

        mainStorage.allKeys()
            ?.filter { it.startsWith(KEY_SUB_SERVER_PREFIX) }
            ?.toTypedArray()
            ?.let { if (it.isNotEmpty()) mainStorage.removeValuesForKeys(it) }

        payload.subscriptions.forEach { (subId, item) ->
            if (subId != AppConfig.PUBLIC_SERVERS_GROUP_ID) {
                subStorage.encode(subId, JsonUtil.toJson(item))
            }
        }
        mainStorage.encode(
            KEY_SUB_IDS,
            JsonUtil.toJson(payload.subscriptionIds.filter { it != AppConfig.PUBLIC_SERVERS_GROUP_ID }),
        )

        val restoredGroupGuids = linkedMapOf<String, MutableList<String>>()
        payload.serverLists.forEach { (subId, guids) ->
            if (subId != AppConfig.PUBLIC_SERVERS_GROUP_ID) {
                restoredGroupGuids[subId] = guids.filter { it !in preservedSyncedProfiles }.toMutableList()
            }
        }
        preservedGroupGuids.forEach { (subId, syncedGuids) ->
            val merged = (restoredGroupGuids[subId].orEmpty() + syncedGuids).distinct().toMutableList()
            restoredGroupGuids[subId] = merged
        }
        restoredGroupGuids.forEach { (subId, guids) ->
            persistServerList(guids, subId)
        }

        payload.profiles.forEach { (guid, profile) ->
            if (!profile.isPublicServer &&
                !profile.isManagedServer &&
                profile.subscriptionId != AppConfig.PUBLIC_SERVERS_GROUP_ID
            ) {
                profileFullStorage.encode(guid, JsonUtil.toJson(profile))
            }
        }
        payload.rawConfigs.forEach { (guid, raw) ->
            if (guid !in preservedSyncedProfiles) {
                serverRawStorage.encode(guid, raw)
            }
        }
        payload.affiliations.forEach { (guid, aff) ->
            if (guid !in preservedSyncedProfiles) {
                serverAffStorage.encode(guid, JsonUtil.toJson(aff))
            }
        }

        preservedSyncedProfiles.forEach { (guid, profile) ->
            profileFullStorage.encode(guid, JsonUtil.toJson(profile))
        }
        preservedSyncedRaw.forEach { (guid, raw) ->
            serverRawStorage.encode(guid, raw)
        }
        preservedSyncedAff.forEach { (guid, aff) ->
            serverAffStorage.encode(guid, JsonUtil.toJson(aff))
        }

        if (!payload.selectedServerGuid.isNullOrBlank()) {
            mainStorage.encode(KEY_SELECTED_SERVER, payload.selectedServerGuid)
        } else if (preservedSyncedProfiles.isNotEmpty()) {
            mainStorage.encode(KEY_SELECTED_SERVER, preservedSyncedProfiles.keys.first())
        } else {
            mainStorage.remove(KEY_SELECTED_SERVER)
        }

        payload.routingRulesets?.let { rulesets ->
            if (rulesets.isEmpty()) {
                settingsStorage.encode(PREF_ROUTING_RULESET, "")
            } else {
                settingsStorage.encode(PREF_ROUTING_RULESET, JsonUtil.toJson(rulesets))
            }
        }

        payload.settings.strings.forEach { (key, value) ->
            if (key !in LOCAL_TRANSIENT_SETTING_KEYS && key != AppConfig.PREF_UI_MODE_NIGHT) {
                settingsStorage.encode(key, value)
            }
        }
        payload.settings.booleans.forEach { (key, value) ->
            if (key !in LOCAL_TRANSIENT_SETTING_KEYS && key != AppConfig.PREF_DYNAMIC_COLOR) {
                settingsStorage.encode(key, value)
            }
        }
        payload.settings.stringSets.forEach { (key, value) ->
            if (key !in LOCAL_TRANSIENT_SETTING_KEYS) {
                settingsStorage.encode(key, value.toMutableSet())
            }
        }
        settingsStorage.encode(AppConfig.PREF_UI_MODE_NIGHT, "2")
        settingsStorage.encode(AppConfig.PREF_DYNAMIC_COLOR, false)

        mainStorage.sync()
        profileFullStorage.sync()
        serverAffStorage.sync()
        serverRawStorage.sync()
        subStorage.sync()
        settingsStorage.sync()
    }

    //endregion
}
