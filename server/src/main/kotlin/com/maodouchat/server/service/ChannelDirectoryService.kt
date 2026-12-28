package com.maodouchat.server.service

import com.maodouchat.server.repository.AdminChannelGovernancePage
import com.maodouchat.server.repository.CHANNEL_USERNAME_REGEX
import com.maodouchat.server.repository.ChannelDirectoryRepository
import com.maodouchat.server.repository.ChannelDirectorySort
import com.maodouchat.server.repository.ChannelGovernanceUpdateResult
import com.maodouchat.server.repository.ChannelVisibilityState
import com.maodouchat.server.repository.PublicChannelDirectoryPage
import com.maodouchat.server.repository.PublicChannelRecord
import com.maodouchat.server.repository.normalizePublicChannelUsername
import com.maodouchat.server.repository.parseChannelDirectorySort
import com.maodouchat.server.repository.parseChannelVisibilityState

/** 公开频道目录检索、匿名预览读取与管理端治理门面（含短期 LRU 缓存与世代失效）。 */
class ChannelDirectoryService(
    private val repository: ChannelDirectoryRepository = ChannelDirectoryRepository(),
) {
    fun isValidUsername(username: String): Boolean = CHANNEL_USERNAME_REGEX.matches(username)

    fun normalizeQuery(raw: String?): String? {
        if (raw == null) return ""
        val trimmed = raw.trim()
        if (trimmed.length > MAX_DIRECTORY_QUERY_CHARS) return null
        if (trimmed.any(Char::isISOControl)) return null
        return trimmed
    }

    fun parseSort(raw: String?): ChannelDirectorySort? = parseChannelDirectorySort(raw)

    fun parseVisibilityState(raw: String?): ChannelVisibilityState? = parseChannelVisibilityState(raw)

    fun parseAdminStateFilter(raw: String?): String? {
        val normalized = raw?.trim()?.uppercase().orEmpty()
        if (normalized.isEmpty()) return null
        return normalized.takeIf { it in ALLOWED_ADMIN_STATE_FILTERS }
    }

    fun isValidAdminStateFilter(raw: String?): Boolean {
        val normalized = raw?.trim()?.uppercase().orEmpty()
        return normalized.isEmpty() || normalized in ALLOWED_ADMIN_STATE_FILTERS
    }

    suspend fun findPublicChannelRecord(
        username: String,
        cacheService: CacheService? = null,
    ): PublicChannelRecord? {
        val normalized = normalizePublicChannelUsername(username) ?: return null
        if (!CHANNEL_USERNAME_REGEX.matches(normalized)) return null
        if (cacheService != null) {
            cacheService.getPublicChannel(normalized)?.let { return it }
        }
        val epoch = cacheService?.currentPublicChannelEpoch() ?: 0L
        val record = repository.findPublicChannelRecord(normalized) ?: return null
        if (cacheService != null) {
            cacheService.putPublicChannelIfEpochMatches(epoch, normalized, record)
        }
        return record
    }

    suspend fun listPublicChannels(
        query: String,
        sort: ChannelDirectorySort,
        limit: Int,
        offset: Int,
        cacheService: CacheService? = null,
    ): PublicChannelDirectoryPage {
        val boundedLimit = limit.coerceIn(1, MAX_DIRECTORY_LIMIT)
        val boundedOffset = offset.coerceIn(0, MAX_DIRECTORY_OFFSET)
        val cacheKey = "${query.length}:$query|${sort.wireValue}|$boundedLimit|$boundedOffset"
        if (cacheService != null) {
            cacheService.getPublicChannelDirectory(cacheKey)?.let { return it }
        }
        val epoch = cacheService?.currentPublicChannelEpoch() ?: 0L
        val page = repository.listPublicChannels(
            query = query,
            sort = sort,
            limit = boundedLimit,
            offset = boundedOffset,
        )
        if (cacheService != null) {
            cacheService.putPublicChannelDirectoryIfEpochMatches(epoch, cacheKey, page)
        }
        return page
    }

    suspend fun listAdminChannels(
        query: String,
        stateFilter: String?,
        publicOnly: Boolean,
        limit: Int,
        offset: Int,
    ): AdminChannelGovernancePage = repository.listAdminChannels(
        query = query,
        stateFilter = stateFilter,
        publicOnly = publicOnly,
        limit = limit.coerceIn(1, 100),
        offset = offset.coerceAtLeast(0),
    )

    suspend fun updateChannelGovernance(
        chatId: String,
        actorId: String,
        state: ChannelVisibilityState,
        reason: String?,
    ): ChannelGovernanceUpdateResult {
        val result = repository.updateChannelGovernance(
            chatId = chatId,
            actorId = actorId,
            state = state,
            reason = reason,
        )
        if (result is ChannelGovernanceUpdateResult.Updated) {
            CacheService.invalidatePublicChannelsIfActive()
        }
        return result
    }

    companion object {
        const val MAX_DIRECTORY_QUERY_CHARS = 64
        const val DEFAULT_DIRECTORY_LIMIT = 20
        const val MAX_DIRECTORY_LIMIT = 50
        const val MAX_DIRECTORY_OFFSET = 10_000
        private val ALLOWED_ADMIN_STATE_FILTERS = setOf("PUBLIC", "HIDDEN", "BANNED", "OWNER_SUSPENDED")
    }
}
