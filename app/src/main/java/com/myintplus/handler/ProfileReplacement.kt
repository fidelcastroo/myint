package com.myintplus.handler

import com.myintplus.dto.entities.ProfileItem
import com.myintplus.extension.isGroupType

internal object ProfileReplacement {

    /**
     * Finds the profile that should become selected after publishing a replacement batch.
     * The first profile becomes selected when the store has no current selection.
     */
    fun findSelectedReplacement(
        profiles: Map<String, ProfileItem>,
        currentSelection: String?,
        selectedProfile: ProfileItem?,
    ): String? {
        if (profiles.isEmpty()) return null
        if (currentSelection.isNullOrBlank()) return profiles.keys.first()
        if (selectedProfile == null) return null

        if (selectedProfile.remarks.isNotBlank()) {
            profiles.entries.firstOrNull { (_, candidate) ->
                isSameText(candidate.remarks, selectedProfile.remarks) &&
                        isSameText(candidate.server, selectedProfile.server) &&
                        isSameText(candidate.serverPort, selectedProfile.serverPort) &&
                        isSameText(candidate.password, selectedProfile.password)
            }?.key?.let { return it }

            profiles.entries.firstOrNull { (_, candidate) ->
                isSameText(candidate.remarks, selectedProfile.remarks)
            }?.key?.let { return it }
        }

        profiles.entries.firstOrNull { (_, candidate) ->
            isSameText(candidate.server, selectedProfile.server) &&
                    isSameText(candidate.serverPort, selectedProfile.serverPort) &&
                    isSameText(candidate.password, selectedProfile.password)
        }?.key?.let { return it }

        profiles.entries.firstOrNull { (_, candidate) ->
            isSameText(candidate.server, selectedProfile.server) &&
                    isSameText(candidate.serverPort, selectedProfile.serverPort)
        }?.key?.let { return it }

        profiles.entries.firstOrNull { (_, candidate) ->
            isSameText(candidate.server, selectedProfile.server)
        }?.key?.let { return it }

        return profiles.keys.firstOrNull()
    }

    /**
     * Finds replaced payloads that are safe to remove.
     *
     * A null cross-group reference set means that at least one raw group index could not
     * be read. In that case deletion fails closed.
     */
    fun findRemovablePayloads(
        replacedServers: Collection<String>,
        replacementServers: Set<String>,
        protectedServer: String?,
        serversReferencedByOtherGroups: Set<String>?,
    ): Set<String> {
        if (serversReferencedByOtherGroups == null) return emptySet()

        return replacedServers.filterTo(linkedSetOf()) { guid ->
            guid != protectedServer &&
                    guid !in replacementServers &&
                    guid !in serversReferencedByOtherGroups
        }
    }

    /**
     * Finds the replaced group profiles that stay in the replaced group index.
     *
     * Groups are kept so that groups created by hand survive a subscription update. A group
     * that the batch imports again (same type and remarks) is dropped: share links such as
     * v2rayn:// create it with a new GUID on every update, so keeping it would add a copy.
     */
    fun findKeptGroups(
        replacedProfiles: Map<String, ProfileItem?>,
        profiles: Collection<ProfileItem>,
    ): List<String> {
        val importedGroups = profiles
            .filter { it.configType.isGroupType() }
            .mapTo(hashSetOf()) { it.configType to it.remarks }

        return replacedProfiles.filter { (_, profile) ->
            profile != null &&
                    profile.configType.isGroupType() &&
                    (profile.configType to profile.remarks) !in importedGroups
        }.keys.toList()
    }

    fun findMatchedUsedBytes(
        candidate: ProfileItem,
        replacedEntries: List<Pair<ProfileItem, Long>>,
    ): Long {
        if (replacedEntries.isEmpty()) return 0L

        if (candidate.remarks.isNotBlank()) {
            replacedEntries.firstOrNull { (old, used) ->
                used > 0L &&
                    isSameText(candidate.remarks, old.remarks) &&
                    isSameText(candidate.server, old.server) &&
                    isSameText(candidate.serverPort, old.serverPort) &&
                    isSameText(candidate.password, old.password)
            }?.second?.let { return it }

            replacedEntries.firstOrNull { (old, used) ->
                used > 0L && isSameText(candidate.remarks, old.remarks)
            }?.second?.let { return it }
        }

        replacedEntries.firstOrNull { (old, used) ->
            used > 0L &&
                isSameText(candidate.server, old.server) &&
                isSameText(candidate.serverPort, old.serverPort) &&
                isSameText(candidate.password, old.password)
        }?.second?.let { return it }

        replacedEntries.firstOrNull { (old, used) ->
            used > 0L &&
                isSameText(candidate.server, old.server) &&
                isSameText(candidate.serverPort, old.serverPort)
        }?.second?.let { return it }

        return 0L
    }

    private fun isSameText(left: String?, right: String?): Boolean {
        if (left.isNullOrBlank() || right.isNullOrBlank()) return false
        return left.trim().equals(right.trim(), ignoreCase = true)
    }
}
