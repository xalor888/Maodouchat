package com.maodouchat.domain.conversation

import com.maodouchat.core.model.ChatFolderRuleDto

data class ChatFolderRuleMergeResult(
    val rule: ChatFolderRule?,
    val meta: ChatFolderRuleSyncEntry,
    val needsPush: Boolean,
)

object ChatFolderRuleSyncPolicy {
    fun normalizeNullable(rule: ChatFolderRule?): ChatFolderRule? =
        rule?.let(ChatFolderRulePolicy::normalizeRule)?.takeUnless(ChatFolderRule::isEmpty)

    fun toDto(rule: ChatFolderRule?): ChatFolderRuleDto? {
        val normalized = normalizeNullable(rule) ?: return null
        return ChatFolderRuleDto(
            includeDirect = normalized.includeDirect,
            includeGroups = normalized.includeGroups,
            includeChannels = normalized.includeChannels,
            unreadOnly = normalized.unreadOnly,
            mutedFilter = normalized.mutedFilter.name,
            keyword = normalized.keyword,
            excludedChatIds = normalized.excludedChatIds.sorted(),
        )
    }

    fun fromDto(dto: ChatFolderRuleDto?): ChatFolderRule? {
        if (dto == null) return null
        val mutedFilter = runCatching {
            FolderMutedFilter.valueOf(dto.mutedFilter.trim())
        }.getOrDefault(FolderMutedFilter.ANY)
        return normalizeNullable(
            ChatFolderRule(
                includeDirect = dto.includeDirect,
                includeGroups = dto.includeGroups,
                includeChannels = dto.includeChannels,
                unreadOnly = dto.unreadOnly,
                mutedFilter = mutedFilter,
                keyword = dto.keyword,
                excludedChatIds = dto.excludedChatIds.toSet(),
            ),
        )
    }

    fun nextLocalTimestamp(
        previous: ChatFolderRuleSyncEntry?,
        nowMs: Long,
    ): Long {
        val safeNow = nowMs.coerceAtLeast(1L)
        val minNext = maxOf(
            previous?.updatedAt ?: 0L,
            previous?.baseUpdatedAt ?: 0L,
        ) + 1L
        return maxOf(safeNow, minNext)
    }

    fun pruneMetaToExistingFolders(
        meta: Map<String, ChatFolderRuleSyncEntry>,
        folders: List<ChatFolder>,
    ): Map<String, ChatFolderRuleSyncEntry> {
        if (meta.isEmpty()) return meta
        val validIds = folders.mapTo(hashSetOf()) { it.id }
        val filtered = meta.filterKeys { it in validIds }
        return if (filtered.size == meta.size) meta else filtered
    }

    fun mergeRule(
        localRule: ChatFolderRule?,
        localMeta: ChatFolderRuleSyncEntry?,
        remoteRule: ChatFolderRule?,
        remoteRuleUpdatedAt: Long,
    ): ChatFolderRuleMergeResult {
        val localNorm = normalizeNullable(localRule)
        val remoteNorm = normalizeNullable(remoteRule)
        val safeRemoteTs = remoteRuleUpdatedAt.coerceAtLeast(0L)
        val syncedEntry = ChatFolderRuleSyncEntry(
            updatedAt = safeRemoteTs,
            dirty = false,
            baseRule = remoteNorm,
            baseUpdatedAt = safeRemoteTs,
            hasBase = true,
        )

        if (localMeta == null || !localMeta.dirty) {
            val isLegacyLocalOnlyRule = localMeta == null &&
                localNorm != null &&
                remoteNorm == null &&
                safeRemoteTs == 0L
            if (isLegacyLocalOnlyRule) {
                return ChatFolderRuleMergeResult(
                    rule = localNorm,
                    meta = ChatFolderRuleSyncEntry(
                        updatedAt = 0L,
                        dirty = true,
                        baseRule = null,
                        baseUpdatedAt = 0L,
                        hasBase = true,
                    ),
                    needsPush = true,
                )
            }
            return ChatFolderRuleMergeResult(
                rule = remoteNorm,
                meta = syncedEntry,
                needsPush = false,
            )
        }

        if (localMeta.hasBase && safeRemoteTs == localMeta.baseUpdatedAt) {
            if (localNorm == remoteNorm) {
                return ChatFolderRuleMergeResult(
                    rule = remoteNorm,
                    meta = syncedEntry,
                    needsPush = false,
                )
            }
            return ChatFolderRuleMergeResult(
                rule = localNorm,
                meta = localMeta,
                needsPush = true,
            )
        }

        if (localNorm == remoteNorm) {
            return ChatFolderRuleMergeResult(
                rule = remoteNorm,
                meta = syncedEntry,
                needsPush = false,
            )
        }

        val merged = mergeConflictingRules(
            baseRule = normalizeNullable(localMeta.baseRule),
            hasBase = localMeta.hasBase,
            localRule = localNorm,
            localUpdatedAt = localMeta.updatedAt,
            remoteRule = remoteNorm,
            remoteUpdatedAt = safeRemoteTs,
        )
        if (merged == remoteNorm) {
            return ChatFolderRuleMergeResult(
                rule = remoteNorm,
                meta = syncedEntry,
                needsPush = false,
            )
        }
        val nextUpdatedAt = maxOf(localMeta.updatedAt, safeRemoteTs + 1L)
        return ChatFolderRuleMergeResult(
            rule = merged,
            meta = ChatFolderRuleSyncEntry(
                updatedAt = nextUpdatedAt,
                dirty = true,
                baseRule = remoteNorm,
                baseUpdatedAt = safeRemoteTs,
                hasBase = true,
            ),
            needsPush = true,
        )
    }

    private fun mergeConflictingRules(
        baseRule: ChatFolderRule?,
        hasBase: Boolean,
        localRule: ChatFolderRule?,
        localUpdatedAt: Long,
        remoteRule: ChatFolderRule?,
        remoteUpdatedAt: Long,
    ): ChatFolderRule? {
        val localWins = when {
            localUpdatedAt > remoteUpdatedAt -> true
            localUpdatedAt < remoteUpdatedAt -> false
            else -> ChatFolderRuleJsonPolicy.encodeRuleCanonical(localRule) >
                ChatFolderRuleJsonPolicy.encodeRuleCanonical(remoteRule)
        }
        if (!hasBase) {
            return if (localWins) localRule else remoteRule
        }
        if (localRule == null) {
            return if (remoteRule == baseRule || localWins) null else remoteRule
        }
        if (remoteRule == null) {
            return if (localRule == baseRule || !localWins) null else localRule
        }

        val baseOrEmpty = baseRule ?: ChatFolderRule()
        val mergedExcluded = mergeExcludedChatIds(
            base = baseOrEmpty.excludedChatIds,
            local = localRule.excludedChatIds,
            remote = remoteRule.excludedChatIds,
        )
        return normalizeNullable(
            ChatFolderRule(
                includeDirect = mergeField(
                    baseOrEmpty.includeDirect,
                    localRule.includeDirect,
                    remoteRule.includeDirect,
                    localWins,
                ),
                includeGroups = mergeField(
                    baseOrEmpty.includeGroups,
                    localRule.includeGroups,
                    remoteRule.includeGroups,
                    localWins,
                ),
                includeChannels = mergeField(
                    baseOrEmpty.includeChannels,
                    localRule.includeChannels,
                    remoteRule.includeChannels,
                    localWins,
                ),
                unreadOnly = mergeField(
                    baseOrEmpty.unreadOnly,
                    localRule.unreadOnly,
                    remoteRule.unreadOnly,
                    localWins,
                ),
                mutedFilter = mergeField(
                    baseOrEmpty.mutedFilter,
                    localRule.mutedFilter,
                    remoteRule.mutedFilter,
                    localWins,
                ),
                keyword = mergeField(
                    baseOrEmpty.keyword,
                    localRule.keyword,
                    remoteRule.keyword,
                    localWins,
                ),
                excludedChatIds = mergedExcluded,
            ),
        )
    }

    private fun <T> mergeField(
        base: T,
        local: T,
        remote: T,
        localWins: Boolean,
    ): T {
        val localChanged = local != base
        val remoteChanged = remote != base
        return when {
            localChanged && !remoteChanged -> local
            remoteChanged && !localChanged -> remote
            localChanged && remoteChanged -> if (localWins) local else remote
            else -> base
        }
    }

    private fun mergeExcludedChatIds(
        base: Set<String>,
        local: Set<String>,
        remote: Set<String>,
    ): Set<String> {
        val localAdded = local - base
        val localRemoved = base - local
        val remoteAdded = remote - base
        val remoteRemoved = base - remote
        return (base - localRemoved - remoteRemoved) + localAdded + remoteAdded
    }
}
