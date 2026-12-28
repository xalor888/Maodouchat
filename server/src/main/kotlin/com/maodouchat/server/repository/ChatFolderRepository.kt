package com.maodouchat.server.repository

import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.db.ChatFolders
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.Users
import com.maodouchat.server.model.ChatFolderDto
import com.maodouchat.server.model.ChatFolderRuleDto
import com.maodouchat.server.model.ChatFoldersSyncRequest
import com.maodouchat.server.model.ChatFoldersSyncResponse
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.SqlExpressionBuilder.neq
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll

class ChatFolderRepository {

    private val json = Json { ignoreUnknownKeys = true }

    // 文件夹名空白折叠：每次同步都在重新编译，提到类级复用。
    private val whitespaceCollapseRegex = Regex("\\s+")

    private data class StoredFolderRule(
        val ruleJson: String?,
        val ruleUpdatedAt: Long,
    )

    private data class ResolvedFolderRow(
        val folder: ChatFolderDto,
        val ruleJson: String?,
        val ruleUpdatedAt: Long,
        val ruleConflict: Boolean,
    )

    suspend fun getFolders(userId: String): ChatFoldersSyncResponse = serverTransaction {
        loadFoldersInTransaction(userId)
    }

    private fun loadFoldersInTransaction(
        userId: String,
        conflictFolderIds: Set<String> = emptySet(),
    ): ChatFoldersSyncResponse {
        val storedFolders = ChatFolders.selectAll()
            .where { ChatFolders.userId eq userId }
            .orderBy(ChatFolders.sortOrder to SortOrder.ASC)
            .map { row ->
                ChatFolderDto(
                    id = row[ChatFolders.folderId],
                    name = row[ChatFolders.name],
                    sortOrder = row[ChatFolders.sortOrder],
                    chatIds = decodeChatIds(row[ChatFolders.chatIdsJson]),
                    updatedAt = row[ChatFolders.updatedAt],
                    rule = decodeRule(row[ChatFolders.ruleJson]),
                    ruleUpdatedAt = row[ChatFolders.ruleUpdatedAt].coerceAtLeast(0L),
                )
            }
        val storedChatIds = storedFolders.flatMap(ChatFolderDto::chatIds).distinct()
        val memberChatIds = memberChatIdsInTransaction(userId, storedChatIds)
        val storedExcludedChatIds = storedFolders
            .flatMap { folder -> folder.rule?.excludedChatIds.orEmpty() }
            .distinct()
        val nonSecretExcludedChatIds = nonSecretMemberChatIdsInTransaction(userId, storedExcludedChatIds)
        val visibleFolders = storedFolders.map { folder ->
            folder.copy(
                chatIds = folder.chatIds.filter(memberChatIds::contains),
                rule = filterRuleExcludedChats(folder.rule, nonSecretExcludedChatIds),
                ruleConflict = folder.id in conflictFolderIds,
            )
        }
        val maxUpdated = visibleFolders.maxOfOrNull { maxOf(it.updatedAt, it.ruleUpdatedAt) } ?: 0L
        return ChatFoldersSyncResponse(folders = visibleFolders, updatedAt = maxUpdated)
    }

    /**
     * 全量替换当前用户的云端文件夹（客户端本地为权威合并后推送）。
     */
    suspend fun replaceFolders(userId: String, request: ChatFoldersSyncRequest): ChatFoldersSyncResponse = serverTransaction {
        val owner = Users.selectAll().where { Users.id eq userId }.forUpdate().firstOrNull()
            ?: return@serverTransaction ChatFoldersSyncResponse(emptyList(), 0L)
        if (owner[Users.deletedAt] != null) return@serverTransaction ChatFoldersSyncResponse(emptyList(), 0L)
        val now = System.currentTimeMillis()
        val existingById = ChatFolders.selectAll()
            .where { ChatFolders.userId eq userId }
            .associate { row ->
                row[ChatFolders.folderId] to StoredFolderRule(
                    ruleJson = row[ChatFolders.ruleJson],
                    ruleUpdatedAt = row[ChatFolders.ruleUpdatedAt].coerceAtLeast(0L),
                )
            }
        val normalizedInput = request.folders
            .asSequence()
            .mapNotNull { folder ->
                val id = folder.id.trim().take(80)
                val name = folder.name.trim().replace(whitespaceCollapseRegex, " ").take(MAX_NAME_LEN)
                if (id.isEmpty() || name.isEmpty()) null
                else ChatFolderDto(
                    id = id,
                    name = name,
                    sortOrder = folder.sortOrder.coerceIn(0, 999),
                    chatIds = folder.chatIds
                        .map(String::trim)
                        .filter(::isValidChatId)
                        .distinct()
                        .take(MAX_CHATS_PER_FOLDER),
                    updatedAt = now,
                    rule = normalizeRule(folder.rule),
                    ruleUpdatedAt = folder.ruleUpdatedAt.coerceAtLeast(0L),
                    baseRuleUpdatedAt = folder.baseRuleUpdatedAt?.coerceAtLeast(0L),
                )
            }
            .distinctBy(ChatFolderDto::id)
            .take(MAX_FOLDERS)
            .toList()
        val requestedChatIds = normalizedInput.flatMap(ChatFolderDto::chatIds).distinct()
        val memberChatIds = memberChatIdsInTransaction(userId, requestedChatIds, lockRows = true)
        val existingDecodedRules = existingById.mapValues { (_, stored) -> decodeRule(stored.ruleJson) }
        val allExcludedChatIds = (
            normalizedInput.flatMap { folder -> folder.rule?.excludedChatIds.orEmpty() } +
                existingDecodedRules.values.flatMap { rule -> rule?.excludedChatIds.orEmpty() }
            ).distinct()
        val nonSecretExcludedChatIds = nonSecretMemberChatIdsInTransaction(
            userId = userId,
            chatIds = allExcludedChatIds,
            lockRows = true,
        )
        val resolvedRows = normalizedInput
            .map { folder ->
                val existing = existingById[folder.id]
                val existingRule = filterRuleExcludedChats(existingDecodedRules[folder.id], nonSecretExcludedChatIds)
                val incomingRule = filterRuleExcludedChats(folder.rule, nonSecretExcludedChatIds)
                val (resolvedRuleJson, resolvedRuleUpdatedAt, ruleConflict) = resolveFolderRule(
                    existing = existing,
                    existingRule = existingRule,
                    incoming = folder,
                    incomingRule = incomingRule,
                    now = now,
                )
                ResolvedFolderRow(
                    folder = folder.copy(chatIds = folder.chatIds.filter(memberChatIds::contains)),
                    ruleJson = resolvedRuleJson,
                    ruleUpdatedAt = resolvedRuleUpdatedAt,
                    ruleConflict = ruleConflict,
                )
            }
            .sortedBy { it.folder.sortOrder }
        val conflictFolderIds = resolvedRows
            .filter(ResolvedFolderRow::ruleConflict)
            .mapTo(hashSetOf()) { it.folder.id }

        ChatFolders.deleteWhere { ChatFolders.userId eq userId }
        resolvedRows.forEach { resolved ->
            val folder = resolved.folder
            ChatFolders.insert {
                it[ChatFolders.userId] = userId
                it[folderId] = folder.id
                it[name] = folder.name
                it[sortOrder] = folder.sortOrder
                it[chatIdsJson] = json.encodeToString(folder.chatIds)
                it[ruleJson] = resolved.ruleJson
                it[ruleUpdatedAt] = resolved.ruleUpdatedAt
                it[updatedAt] = now
            }
        }
        loadFoldersInTransaction(userId, conflictFolderIds = conflictFolderIds)
    }

    private fun resolveFolderRule(
        existing: StoredFolderRule?,
        existingRule: ChatFolderRuleDto?,
        incoming: ChatFolderDto,
        incomingRule: ChatFolderRuleDto?,
        now: Long,
    ): Triple<String?, Long, Boolean> {
        val existingTs = existing?.ruleUpdatedAt ?: 0L
        val incomingTs = incoming.ruleUpdatedAt
        val isLegacyClient = incoming.rule == null &&
            incomingTs == 0L &&
            incoming.baseRuleUpdatedAt == null
        if (isLegacyClient) {
            return Triple(existing?.ruleJson, existingTs, false)
        }
        val baseTs = incoming.baseRuleUpdatedAt
        if (baseTs != null) {
            if (existing == null) {
                return when {
                    incomingRule != null -> Triple(encodeRule(incomingRule), now, false)
                    incomingTs > 0L -> Triple(null, now, false)
                    else -> Triple(null, 0L, false)
                }
            }
            if (baseTs == existingTs) {
                if (incomingRule == existingRule) {
                    return Triple(existing.ruleJson, existingTs, false)
                }
                return Triple(incomingRule?.let(::encodeRule), maxOf(existingTs + 1L, now), false)
            }
            if (incomingRule == existingRule) {
                return Triple(existing.ruleJson, existingTs, false)
            }
            return Triple(existing.ruleJson, existingTs, true)
        }
        if (existing == null) {
            return when {
                incomingRule != null -> Triple(encodeRule(incomingRule), now, false)
                incomingTs > 0L -> Triple(null, now, false)
                else -> Triple(null, 0L, false)
            }
        }
        if (incomingRule == existingRule) {
            return Triple(existing.ruleJson, existingTs, false)
        }
        if (incomingTs > existingTs || (incomingTs == 0L && existingTs == 0L)) {
            return Triple(incomingRule?.let(::encodeRule), maxOf(existingTs + 1L, now), false)
        }
        return Triple(existing.ruleJson, existingTs, true)
    }

    private fun memberChatIdsInTransaction(
        userId: String,
        chatIds: List<String>,
        lockRows: Boolean = false
    ): Set<String> {
        if (chatIds.isEmpty()) return emptySet()
        val query = ChatParticipants.select(ChatParticipants.chatId)
            .where {
                (ChatParticipants.userId eq userId) and
                    (ChatParticipants.chatId inList chatIds)
            }
            .orderBy(ChatParticipants.chatId to SortOrder.ASC)
        val rows = if (lockRows) query.forUpdate().toList() else query.toList()
        return rows.mapTo(hashSetOf()) { it[ChatParticipants.chatId] }
    }

    private fun nonSecretMemberChatIdsInTransaction(
        userId: String,
        chatIds: List<String>,
        lockRows: Boolean = false,
    ): Set<String> {
        val memberIds = memberChatIdsInTransaction(userId, chatIds, lockRows = lockRows)
        if (memberIds.isEmpty()) return emptySet()
        return Chats.select(Chats.id)
            .where { (Chats.id inList memberIds.toList()) and (Chats.chatType neq "SECRET") }
            .mapTo(hashSetOf()) { it[Chats.id] }
    }

    private fun decodeChatIds(raw: String): List<String> = runCatching {
        json.decodeFromString<List<String>>(raw)
            .map { it.trim() }
            .filter(::isValidChatId)
            .distinct()
    }.getOrDefault(emptyList())

    private fun normalizeRule(rule: ChatFolderRuleDto?): ChatFolderRuleDto? {
        if (rule == null) return null
        val mutedFilter = rule.mutedFilter.trim().takeIf { it in ALLOWED_MUTED_FILTERS } ?: "ANY"
        val keyword = rule.keyword.trim().replace(whitespaceCollapseRegex, " ").take(MAX_RULE_KEYWORD_LEN)
        val excludedChatIds = rule.excludedChatIds
            .map(String::trim)
            .filter(::isValidChatId)
            .distinct()
            .sorted()
            .take(MAX_CHATS_PER_FOLDER)
        val normalized = ChatFolderRuleDto(
            includeDirect = rule.includeDirect,
            includeGroups = rule.includeGroups,
            includeChannels = rule.includeChannels,
            unreadOnly = rule.unreadOnly,
            mutedFilter = mutedFilter,
            keyword = keyword,
            excludedChatIds = excludedChatIds,
        )
        val isEmpty = !normalized.includeDirect &&
            !normalized.includeGroups &&
            !normalized.includeChannels &&
            !normalized.unreadOnly &&
            normalized.mutedFilter == "ANY" &&
            normalized.keyword.isEmpty() &&
            normalized.excludedChatIds.isEmpty()
        return if (isEmpty) null else normalized
    }

    private fun filterRuleExcludedChats(
        rule: ChatFolderRuleDto?,
        allowedChatIds: Set<String>,
    ): ChatFolderRuleDto? {
        if (rule == null) return null
        return normalizeRule(
            rule.copy(excludedChatIds = rule.excludedChatIds.filter(allowedChatIds::contains)),
        )
    }

    private fun encodeRule(rule: ChatFolderRuleDto): String = json.encodeToString(rule)

    private fun decodeRule(raw: String?): ChatFolderRuleDto? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            normalizeRule(json.decodeFromString<ChatFolderRuleDto>(raw))
        }.getOrNull()
    }

    private fun isValidChatId(value: String): Boolean =
        value.isNotBlank() && value.length <= 64 && value.all { it.isLetterOrDigit() || it == '_' || it == '-' }

    companion object {
        private const val MAX_FOLDERS = 28
        private const val MAX_NAME_LEN = 48
        private const val MAX_CHATS_PER_FOLDER = 500
        private const val MAX_RULE_KEYWORD_LEN = 32
        private val ALLOWED_MUTED_FILTERS = setOf("ANY", "EXCLUDE_MUTED", "ONLY_MUTED")
    }
}
