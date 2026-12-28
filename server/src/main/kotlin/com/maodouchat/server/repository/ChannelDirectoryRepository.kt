package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MODERATION_AUDIT_DETAIL_MAX_CHARS
import com.maodouchat.server.db.ModerationAuditLog
import com.maodouchat.server.db.SystemSettings
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.isH2Db
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.ChatType
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.sql.LikePattern
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.SqlExpressionBuilder.like
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.andWhere
import org.jetbrains.exposed.sql.count
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.innerJoin
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.lowerCase
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import org.jetbrains.exposed.sql.upsert

internal const val CHANNEL_GOVERNANCE_KEY_PREFIX = "chgov:"
private const val MAX_GOVERNANCE_REASON_CHARS = 200
private const val OWNER_ROLE = "OWNER"

private val governanceJson = Json { ignoreUnknownKeys = true }

enum class ChannelVisibilityState {
    PUBLIC,
    HIDDEN,
    BANNED,
}

enum class ChannelDirectorySort(val wireValue: String) {
    POPULAR("popular"),
    NAME("name"),
    USERNAME("username"),
}

data class ChannelGovernanceState(
    val state: ChannelVisibilityState = ChannelVisibilityState.PUBLIC,
    val reason: String? = null,
    val updatedAt: Long = 0L,
    val updatedBy: String? = null,
)

data class PublicChannelRecord(
    val metadata: PublicChannelMetadata,
    val visibility: ChannelVisibilityState,
)

data class PublicChannelDirectoryPage(
    val channels: List<PublicChannelMetadata>,
    val total: Int,
    val limit: Int,
    val offset: Int,
    val query: String,
    val sort: ChannelDirectorySort,
)

data class AdminChannelGovernanceItem(
    val id: String,
    val username: String?,
    val name: String,
    val description: String?,
    val avatar: String?,
    val subscriberCount: Int,
    val visibility: ChannelVisibilityState,
    val effectivePublic: Boolean,
    val ownerSuspended: Boolean,
    val reason: String?,
    val updatedAt: Long,
    val updatedBy: String?,
)

data class AdminChannelGovernancePage(
    val channels: List<AdminChannelGovernanceItem>,
    val total: Int,
    val limit: Int,
    val offset: Int,
)

sealed interface ChannelGovernanceUpdateResult {
    data class Updated(val item: AdminChannelGovernanceItem) : ChannelGovernanceUpdateResult
    data object ChannelNotFound : ChannelGovernanceUpdateResult
    data object NotChannel : ChannelGovernanceUpdateResult
}

@Serializable
private data class StoredChannelGovernance(
    val state: String,
    val reason: String? = null,
)

internal fun channelGovernanceKey(chatId: String): String = "$CHANNEL_GOVERNANCE_KEY_PREFIX$chatId"

internal fun sanitizeGovernanceReason(raw: String?): String? = raw
    ?.map { char -> if (char.isISOControl()) ' ' else char }
    ?.joinToString("")
    ?.trim()
    ?.replace(Regex("\\s+"), " ")
    ?.take(MAX_GOVERNANCE_REASON_CHARS)
    ?.takeIf(String::isNotEmpty)

internal fun parseChannelVisibilityState(raw: String?): ChannelVisibilityState? = when (raw?.trim()?.uppercase()) {
    "PUBLIC" -> ChannelVisibilityState.PUBLIC
    "HIDDEN" -> ChannelVisibilityState.HIDDEN
    "BANNED" -> ChannelVisibilityState.BANNED
    else -> null
}

internal fun parseChannelDirectorySort(raw: String?): ChannelDirectorySort? {
    val cleaned = raw?.trim()?.lowercase().orEmpty()
    if (cleaned.isEmpty()) return ChannelDirectorySort.POPULAR
    return ChannelDirectorySort.entries.firstOrNull { it.wireValue == cleaned }
}

/** 复用既有 SystemSettings 与 Chats/ChatParticipants/Users，零迁移承载频道目录治理与预览查询。 */
class ChannelDirectoryRepository {
    suspend fun findPublicChannelRecord(
        username: String,
        nowMs: Long = System.currentTimeMillis(),
    ): PublicChannelRecord? {
        val normalized = normalizePublicChannelUsername(username) ?: return null
        if (!CHANNEL_USERNAME_REGEX.matches(normalized)) return null
        return serverTransaction {
            val chat = Chats.select(
                Chats.id,
                Chats.channelUsername,
                Chats.groupName,
                Chats.groupAnnouncement,
                Chats.groupAvatar,
            ).where {
                (Chats.channelUsername eq normalized) and (Chats.chatType eq ChatType.CHANNEL)
            }.limit(1).firstOrNull() ?: return@serverTransaction null

            val chatId = chat[Chats.id]
            val governance = loadGovernanceInTx(chatId)
            if (governance.state == ChannelVisibilityState.BANNED) return@serverTransaction null
            if (hasInactiveOwnerOnlyInTx(chatId, nowMs)) return@serverTransaction null

            val subscriberCount = ChatParticipants.select(ChatParticipants.userId)
                .where { ChatParticipants.chatId eq chatId }
                .count()
                .toInt()
            PublicChannelRecord(
                metadata = PublicChannelMetadata(
                    id = chatId,
                    username = normalized,
                    name = chat[Chats.groupName].orEmpty(),
                    description = chat[Chats.groupAnnouncement],
                    avatar = chat[Chats.groupAvatar],
                    subscriberCount = subscriberCount,
                    isEncrypted = true,
                ),
                visibility = governance.state,
            )
        }
    }

    suspend fun listPublicChannels(
        query: String,
        sort: ChannelDirectorySort,
        limit: Int,
        offset: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): PublicChannelDirectoryPage = serverTransaction {
        val baseQuery = Chats.select(
            Chats.id,
            Chats.channelUsername,
            Chats.groupName,
            Chats.groupAnnouncement,
            Chats.groupAvatar,
        ).where {
            (Chats.chatType eq ChatType.CHANNEL) and Chats.channelUsername.isNotNull()
        }
        if (query.isNotEmpty()) {
            val likePattern = LikePattern("%${escapeLikePattern(query.lowercase())}%", '\\')
            baseQuery.andWhere {
                (Chats.channelUsername.lowerCase() like likePattern) or
                    (Chats.groupName.lowerCase() like likePattern) or
                    (Chats.groupAnnouncement.lowerCase() like likePattern)
            }
        }
        val rows = baseQuery.toList()
        val candidateIds = rows.map { it[Chats.id] }
        if (candidateIds.isEmpty()) {
            return@serverTransaction PublicChannelDirectoryPage(
                channels = emptyList(),
                total = 0,
                limit = limit,
                offset = offset,
                query = query,
                sort = sort,
            )
        }
        val governanceByChatId = loadGovernanceMapInTx(candidateIds)
        val suspendedOwnerIds = inactiveOwnerChatIdsInTx(candidateIds, nowMs)
        val visibleRows = rows.filter { row ->
            val chatId = row[Chats.id]
            val state = governanceByChatId[chatId]?.state ?: ChannelVisibilityState.PUBLIC
            state == ChannelVisibilityState.PUBLIC && chatId !in suspendedOwnerIds
        }
        val visibleIds = visibleRows.map { it[Chats.id] }
        val subscriberCounts = loadSubscriberCountsInTx(visibleIds)
        val entries = visibleRows.mapNotNull { row ->
            val username = normalizePublicChannelUsername(row[Chats.channelUsername]) ?: return@mapNotNull null
            val chatId = row[Chats.id]
            PublicChannelMetadata(
                id = chatId,
                username = username,
                name = row[Chats.groupName].orEmpty(),
                description = row[Chats.groupAnnouncement],
                avatar = row[Chats.groupAvatar],
                subscriberCount = subscriberCounts[chatId] ?: 0,
                isEncrypted = true,
            )
        }
        val sorted = when (sort) {
            ChannelDirectorySort.POPULAR -> entries.sortedWith(
                compareByDescending<PublicChannelMetadata> { it.subscriberCount }
                    .thenBy { it.username }
            )
            ChannelDirectorySort.NAME -> entries.sortedWith(
                compareBy<PublicChannelMetadata> { it.name.lowercase() }
                    .thenBy { it.username }
            )
            ChannelDirectorySort.USERNAME -> entries.sortedBy { it.username }
        }
        val pageItems = if (offset >= sorted.size) emptyList() else sorted.drop(offset).take(limit)
        PublicChannelDirectoryPage(
            channels = pageItems,
            total = sorted.size,
            limit = limit,
            offset = offset,
            query = query,
            sort = sort,
        )
    }

    suspend fun listAdminChannels(
        query: String,
        stateFilter: String?,
        publicOnly: Boolean,
        limit: Int,
        offset: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): AdminChannelGovernancePage = serverTransaction {
        val baseQuery = Chats.select(
            Chats.id,
            Chats.channelUsername,
            Chats.groupName,
            Chats.groupAnnouncement,
            Chats.groupAvatar,
        ).where { Chats.chatType eq ChatType.CHANNEL }
        if (publicOnly) {
            baseQuery.andWhere { Chats.channelUsername.isNotNull() }
        }
        if (query.isNotEmpty()) {
            val likePattern = LikePattern("%${escapeLikePattern(query.lowercase())}%", '\\')
            baseQuery.andWhere {
                (Chats.channelUsername.lowerCase() like likePattern) or
                    (Chats.groupName.lowerCase() like likePattern)
            }
        }
        val rows = baseQuery.toList()
        val chatIds = rows.map { it[Chats.id] }
        if (chatIds.isEmpty()) {
            return@serverTransaction AdminChannelGovernancePage(
                channels = emptyList(),
                total = 0,
                limit = limit,
                offset = offset,
            )
        }
        val governanceByChatId = loadGovernanceMapInTx(chatIds)
        val suspendedOwnerIds = inactiveOwnerChatIdsInTx(chatIds, nowMs)
        val subscriberCounts = loadSubscriberCountsInTx(chatIds)
        val items = rows.map { row ->
            val chatId = row[Chats.id]
            val username = normalizePublicChannelUsername(row[Chats.channelUsername])
            val governance = governanceByChatId[chatId] ?: ChannelGovernanceState()
            val ownerSuspended = chatId in suspendedOwnerIds
            AdminChannelGovernanceItem(
                id = chatId,
                username = username,
                name = row[Chats.groupName].orEmpty(),
                description = row[Chats.groupAnnouncement],
                avatar = row[Chats.groupAvatar],
                subscriberCount = subscriberCounts[chatId] ?: 0,
                visibility = governance.state,
                effectivePublic = username != null &&
                    governance.state == ChannelVisibilityState.PUBLIC &&
                    !ownerSuspended,
                ownerSuspended = ownerSuspended,
                reason = governance.reason,
                updatedAt = governance.updatedAt,
                updatedBy = governance.updatedBy,
            )
        }.filter { item ->
            when (stateFilter) {
                null -> true
                "OWNER_SUSPENDED" -> item.ownerSuspended
                else -> item.visibility.name == stateFilter
            }
        }.sortedWith(
            compareByDescending<AdminChannelGovernanceItem> { it.subscriberCount }
                .thenBy { it.id }
        )
        val pageItems = if (offset >= items.size) emptyList() else items.drop(offset).take(limit)
        AdminChannelGovernancePage(
            channels = pageItems,
            total = items.size,
            limit = limit,
            offset = offset,
        )
    }

    suspend fun updateChannelGovernance(
        chatId: String,
        actorId: String,
        state: ChannelVisibilityState,
        reason: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): ChannelGovernanceUpdateResult = serverTransaction {
        val chat = Chats.selectAll()
            .where { Chats.id eq chatId }
            .forUpdate()
            .firstOrNull() ?: return@serverTransaction ChannelGovernanceUpdateResult.ChannelNotFound
        if (chat[Chats.chatType] != ChatType.CHANNEL) {
            return@serverTransaction ChannelGovernanceUpdateResult.NotChannel
        }
        val before = loadGovernanceInTx(chatId)
        val cleanedReason = sanitizeGovernanceReason(reason)
        val settingKey = channelGovernanceKey(chatId)
        if (state == ChannelVisibilityState.PUBLIC) {
            SystemSettings.deleteWhere { SystemSettings.key eq settingKey }
        } else {
            val encoded = governanceJson.encodeToString(
                StoredChannelGovernance(state = state.name, reason = cleanedReason)
            )
            writeGovernanceSettingInTx(settingKey, encoded, actorId, nowMs)
        }
        val username = normalizePublicChannelUsername(chat[Chats.channelUsername])
        val reasonPart = cleanedReason?.let { "; reason=$it" }.orEmpty()
        ModerationAuditLog.insert {
            it[ModerationAuditLog.actorId] = actorId
            it[ModerationAuditLog.userId] = null
            it[ModerationAuditLog.action] = "CHANNEL_GOV_UPDATED"
            it[ModerationAuditLog.detail] =
                "chatId=$chatId; username=${username ?: "-"}; before=${before.state}; after=$state$reasonPart"
                    .take(MODERATION_AUDIT_DETAIL_MAX_CHARS)
            it[ModerationAuditLog.createdAt] = nowMs
        }
        val subscriberCount = ChatParticipants.select(ChatParticipants.userId)
            .where { ChatParticipants.chatId eq chatId }
            .count()
            .toInt()
        val ownerSuspended = hasInactiveOwnerOnlyInTx(chatId, nowMs)
        val effectiveReason = if (state == ChannelVisibilityState.PUBLIC) null else cleanedReason
        ChannelGovernanceUpdateResult.Updated(
            AdminChannelGovernanceItem(
                id = chatId,
                username = username,
                name = chat[Chats.groupName].orEmpty(),
                description = chat[Chats.groupAnnouncement],
                avatar = chat[Chats.groupAvatar],
                subscriberCount = subscriberCount,
                visibility = state,
                effectivePublic = username != null &&
                    state == ChannelVisibilityState.PUBLIC &&
                    !ownerSuspended,
                ownerSuspended = ownerSuspended,
                reason = effectiveReason,
                updatedAt = if (state == ChannelVisibilityState.PUBLIC) 0L else nowMs,
                updatedBy = if (state == ChannelVisibilityState.PUBLIC) null else actorId,
            )
        )
    }

    companion object {
        internal fun loadGovernanceInTx(chatId: String): ChannelGovernanceState {
            val key = channelGovernanceKey(chatId)
            val row = SystemSettings.selectAll()
                .where { SystemSettings.key eq key }
                .limit(1)
                .firstOrNull() ?: return ChannelGovernanceState()
            return decodeGovernanceRow(
                rawValue = row[SystemSettings.value],
                updatedAt = row[SystemSettings.updatedAt],
                updatedBy = row[SystemSettings.updatedBy],
            )
        }

        internal fun loadGovernanceMapInTx(chatIds: Collection<String>): Map<String, ChannelGovernanceState> {
            if (chatIds.isEmpty()) return emptyMap()
            val keys = chatIds.map(::channelGovernanceKey)
            return SystemSettings.selectAll()
                .where { SystemSettings.key inList keys }
                .associate { row ->
                    val chatId = row[SystemSettings.key].removePrefix(CHANNEL_GOVERNANCE_KEY_PREFIX)
                    chatId to decodeGovernanceRow(
                        rawValue = row[SystemSettings.value],
                        updatedAt = row[SystemSettings.updatedAt],
                        updatedBy = row[SystemSettings.updatedBy],
                    )
                }
        }

        internal fun hasInactiveOwnerOnlyInTx(chatId: String, nowMs: Long): Boolean {
            val owners = ChatParticipants.innerJoin(Users, { ChatParticipants.userId }, { Users.id })
                .select(Users.deletedAt, Users.suspendedUntil)
                .where { (ChatParticipants.chatId eq chatId) and (ChatParticipants.role eq OWNER_ROLE) }
                .toList()
            return owners.isNotEmpty() && owners.none { row ->
                row[Users.deletedAt] == null && row[Users.suspendedUntil] <= nowMs
            }
        }

        internal fun inactiveOwnerChatIdsInTx(chatIds: Collection<String>, nowMs: Long): Set<String> {
            if (chatIds.isEmpty()) return emptySet()
            val ownersByChat = ChatParticipants.innerJoin(Users, { ChatParticipants.userId }, { Users.id })
                .select(ChatParticipants.chatId, Users.deletedAt, Users.suspendedUntil)
                .where { (ChatParticipants.chatId inList chatIds) and (ChatParticipants.role eq OWNER_ROLE) }
                .groupBy { it[ChatParticipants.chatId] }
            return ownersByChat.entries.mapNotNullTo(mutableSetOf()) { (chatId, owners) ->
                val hasActiveOwner = owners.any { row ->
                    row[Users.deletedAt] == null && row[Users.suspendedUntil] <= nowMs
                }
                if (hasActiveOwner) null else chatId
            }
        }

        internal fun deleteGovernanceInTx(chatId: String) {
            val key = channelGovernanceKey(chatId)
            SystemSettings.deleteWhere { SystemSettings.key eq key }
        }

        private fun loadSubscriberCountsInTx(chatIds: Collection<String>): Map<String, Int> {
            if (chatIds.isEmpty()) return emptyMap()
            val countExpr = ChatParticipants.userId.count()
            return ChatParticipants.select(ChatParticipants.chatId, countExpr)
                .where { ChatParticipants.chatId inList chatIds }
                .groupBy(ChatParticipants.chatId)
                .associate { row -> row[ChatParticipants.chatId] to row[countExpr].toInt() }
        }

        private fun decodeGovernanceRow(
            rawValue: String,
            updatedAt: Long,
            updatedBy: String?,
        ): ChannelGovernanceState {
            val parsed = runCatching {
                governanceJson.decodeFromString<StoredChannelGovernance>(rawValue)
            }.getOrNull()
            val state = parsed?.state?.let(::parseChannelVisibilityState)
                ?: return ChannelGovernanceState(
                    state = ChannelVisibilityState.BANNED,
                    reason = "CORRUPTED_GOVERNANCE_STATE",
                    updatedAt = updatedAt,
                    updatedBy = updatedBy,
                )
            return ChannelGovernanceState(
                state = state,
                reason = parsed.reason?.let(::sanitizeGovernanceReason),
                updatedAt = updatedAt,
                updatedBy = updatedBy,
            )
        }

        private fun writeGovernanceSettingInTx(key: String, value: String, actorId: String, nowMs: Long) {
            if (isH2Db()) {
                val existing = SystemSettings.select(SystemSettings.key)
                    .where { SystemSettings.key eq key }
                    .firstOrNull()
                if (existing == null) {
                    SystemSettings.insert {
                        it[SystemSettings.key] = key
                        it[SystemSettings.value] = value
                        it[updatedAt] = nowMs
                        it[updatedBy] = actorId
                    }
                } else {
                    SystemSettings.update({ SystemSettings.key eq key }) {
                        it[SystemSettings.value] = value
                        it[updatedAt] = nowMs
                        it[updatedBy] = actorId
                    }
                }
            } else {
                SystemSettings.upsert(SystemSettings.key) {
                    it[SystemSettings.key] = key
                    it[SystemSettings.value] = value
                    it[updatedAt] = nowMs
                    it[updatedBy] = actorId
                }
            }
        }
    }
}

internal fun normalizePublicChannelUsername(raw: String?): String? = raw
    ?.trim()
    ?.lowercase()
    ?.removePrefix("@")
    ?.takeIf(String::isNotEmpty)
