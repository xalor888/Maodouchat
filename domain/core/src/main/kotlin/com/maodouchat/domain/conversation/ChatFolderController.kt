package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.ChatFolderDto
import com.maodouchat.core.model.ChatFoldersSyncResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 会话列表「文件夹 + 未读优先」控制器。
 * 把文件夹的本地/云端同步、排序、移动会话等逻辑从 ChatListViewModel 抽出；
 * 只依赖注入进来的 scope 与端口，不依赖 ViewModel 或 Application 单例。
 */
class ChatFolderController(
    private val scope: CoroutineScope,
    private val getFolders: () -> List<ChatFolder>,
    private val updateFolders: (List<ChatFolder>) -> Unit,
    private val getSelectedFolderId: () -> String?,
    private val updateSelectedFolderId: (String?) -> Unit,
    private val getSecretChatIds: () -> Set<String>,
    private val getChats: () -> List<Chat>,
    private val updateUnreadPriorityEnabled: (Boolean) -> Unit,
    private val getLocalFolders: () -> List<ChatFolder>,
    private val setLocalFolders: (List<ChatFolder>) -> Unit,
    private val isUnreadPriorityEnabled: () -> Boolean,
    private val persistUnreadPriorityEnabled: (Boolean) -> Unit,
    private val foldersEnabled: () -> Boolean,
    private val ownerUserId: () -> String,
    private val hasSession: () -> Boolean,
    private val sessionMayContinue: (String) -> Boolean,
    private val fetchRemoteFolders: suspend () -> Result<ChatFoldersSyncResponse>,
    private val pushRemoteFolders: suspend (List<ChatFolderDto>) -> Result<ChatFoldersSyncResponse>,
    private val getFolderRules: () -> Map<String, ChatFolderRule> = { emptyMap() },
    private val updateFolderRules: (Map<String, ChatFolderRule>) -> Unit = {},
    private val getLocalFolderRules: () -> Map<String, ChatFolderRule> = { emptyMap() },
    private val setLocalFolderRules: (Map<String, ChatFolderRule>) -> Unit = {},
    private val getCurrentUserId: () -> String = ownerUserId,
    private val getLocalFolderRuleSyncMeta: () -> Map<String, ChatFolderRuleSyncEntry> = { emptyMap() },
    private val setLocalFolderRuleSyncMeta: (Map<String, ChatFolderRuleSyncEntry>) -> Unit = {},
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val syncMutex = Mutex()
    private val pendingPushOwner = AtomicReference<String?>(null)
    private val pushWorkerRunning = AtomicBoolean(false)
    private var folderRuleSyncMeta: Map<String, ChatFolderRuleSyncEntry> = emptyMap()

    fun loadFolders() {
        val folders = getLocalFolders()
        updateFolders(folders)
        val rules = sanitizeRules(getLocalFolderRules(), folders)
        updateFolderRules(rules)
        folderRuleSyncMeta = ChatFolderRuleSyncPolicy.pruneMetaToExistingFolders(
            getLocalFolderRuleSyncMeta(),
            folders,
        )
        syncFoldersFromCloud()
    }

    /** 拉取云端文件夹并与本地合并（云端更新时间更新时优先云端，否则推本地）。 */
    private fun syncFoldersFromCloud() {
        val ownerId = ownerUserId()
        if (!hasSession()) return
        scope.launch {
            syncMutex.withLock {
                if (!sessionMayContinue(ownerId)) return@withLock
                val remoteResult = fetchRemoteFolders()
                val remoteError = remoteResult.exceptionOrNull()
                if (remoteError is CancellationException) throw remoteError
                val remote = remoteResult.getOrNull() ?: return@withLock
                if (!sessionMayContinue(ownerId)) return@withLock
                val local = getFolders()
                if (remote.folders.isEmpty() && local.isNotEmpty()) {
                    pushFoldersLocked(ownerId, allowRetry = true)
                    return@withLock
                }
                if (remote.folders.isEmpty()) return@withLock
                val mapped = remote.folders.map { dto ->
                    ChatFolder(
                        id = dto.id,
                        name = dto.name,
                        chatIds = dto.chatIds,
                        sortOrder = dto.sortOrder,
                    )
                }.sortedBy { it.sortOrder }
                val secretIds = secretChatIdSet()
                val currentRules = getFolderRules()
                val currentMeta = currentRuleSyncMeta()
                val mergedRules = linkedMapOf<String, ChatFolderRule>()
                val mergedMeta = linkedMapOf<String, ChatFolderRuleSyncEntry>()
                var shouldPush = false
                remote.folders.forEach { dto ->
                    val remoteRule = stripSecretExclusions(
                        ChatFolderRuleSyncPolicy.fromDto(dto.rule),
                        secretIds,
                    )
                    val localRule = stripSecretExclusions(currentRules[dto.id], secretIds)
                    val mergeResult = ChatFolderRuleSyncPolicy.mergeRule(
                        localRule = localRule,
                        localMeta = currentMeta[dto.id],
                        remoteRule = remoteRule,
                        remoteRuleUpdatedAt = dto.ruleUpdatedAt,
                    )
                    if (mergeResult.rule != null) {
                        mergedRules[dto.id] = mergeResult.rule
                    }
                    mergedMeta[dto.id] = mergeResult.meta
                    if (mergeResult.needsPush) {
                        shouldPush = true
                    }
                }
                setLocalFolders(mapped)
                updateFolders(mapped)
                if (mergedRules != currentRules) {
                    setLocalFolderRules(mergedRules)
                    updateFolderRules(mergedRules)
                }
                persistRuleSyncMeta(mergedMeta)
                val selectedId = getSelectedFolderId()
                val selectedStillExists = selectedId == null ||
                    ChatFolderPolicy.isSystemFilter(selectedId) ||
                    mapped.any { folder -> folder.id == selectedId }
                updateSelectedFolderId(if (selectedStillExists) selectedId else null)
                if (shouldPush) {
                    pushFoldersLocked(ownerId, allowRetry = true)
                }
            }
        }
    }

    private fun pushFoldersToCloud() {
        val ownerId = ownerUserId()
        if (!hasSession()) return
        pendingPushOwner.set(ownerId)
        if (!pushWorkerRunning.compareAndSet(false, true)) return
        scope.launch {
            try {
                while (true) {
                    val nextOwner = pendingPushOwner.getAndSet(null) ?: break
                    syncMutex.withLock {
                        pushFoldersLocked(nextOwner, allowRetry = true)
                    }
                }
            } finally {
                pushWorkerRunning.set(false)
                if (pendingPushOwner.get() != null) {
                    pushFoldersToCloud()
                }
            }
        }
    }

    private suspend fun pushFoldersLocked(ownerId: String, allowRetry: Boolean) {
        if (!hasSession() || !sessionMayContinue(ownerId)) return
        val folders = getFolders()
        val secretIds = secretChatIdSet()
        val rules = sanitizeRules(getFolderRules(), folders, secretIds)
        val metaSnapshot = ChatFolderRuleSyncPolicy.pruneMetaToExistingFolders(
            currentRuleSyncMeta(),
            folders,
        )
        val payload = folders.map { folder ->
            val rule = rules[folder.id]
            val entry = metaSnapshot[folder.id]
            val ruleUpdatedAt = when {
                entry != null -> entry.updatedAt
                rule != null -> nowMs().coerceAtLeast(1L)
                else -> 0L
            }
            val baseRuleUpdatedAt = if (entry?.hasBase == true) entry.baseUpdatedAt else null
            ChatFolderDto(
                id = folder.id,
                name = folder.name,
                sortOrder = folder.sortOrder,
                chatIds = folder.chatIds,
                rule = ChatFolderRuleSyncPolicy.toDto(rule),
                ruleUpdatedAt = ruleUpdatedAt,
                baseRuleUpdatedAt = baseRuleUpdatedAt,
            )
        }
        val result = pushRemoteFolders(payload)
        val error = result.exceptionOrNull()
        if (error is CancellationException) throw error
        val response = result.getOrNull() ?: return
        if (!sessionMayContinue(ownerId)) return
        if (response.folders.isEmpty() && payload.isNotEmpty()) return
        val sentById = payload.associateBy(ChatFolderDto::id)
        val currentFolders = getFolders()
        val currentRules = sanitizeRules(getFolderRules(), currentFolders, secretIds)
        val currentMeta = ChatFolderRuleSyncPolicy.pruneMetaToExistingFolders(
            currentRuleSyncMeta(),
            currentFolders,
        )
        val nextRules = currentRules.toMutableMap()
        val nextMeta = currentMeta.toMutableMap()
        var rulesChanged = false
        var metaChanged = false
        var needsRetry = false
        response.folders.forEach { respDto ->
            val sentDto = sentById[respDto.id] ?: return@forEach
            if (currentFolders.none { it.id == respDto.id }) return@forEach
            val remoteRule = stripSecretExclusions(
                ChatFolderRuleSyncPolicy.fromDto(respDto.rule),
                secretIds,
            )
            val remoteTs = respDto.ruleUpdatedAt.coerceAtLeast(0L)
            val sentRule = ChatFolderRuleSyncPolicy.fromDto(sentDto.rule)
            val isLegacyServerResponse = !respDto.ruleConflict &&
                respDto.rule == null &&
                remoteTs == 0L &&
                (sentRule != null || sentDto.ruleUpdatedAt > 0L)
            if (isLegacyServerResponse) return@forEach
            val liveEntry = currentMeta[respDto.id]
            val localEditedDuringFlight = liveEntry != null &&
                (liveEntry.updatedAt != sentDto.ruleUpdatedAt ||
                    stripSecretExclusions(currentRules[respDto.id], secretIds) != sentRule)
            if (localEditedDuringFlight) {
                val updatedEntry = liveEntry.copy(
                    baseRule = remoteRule,
                    baseUpdatedAt = remoteTs,
                    hasBase = true,
                    dirty = true,
                )
                if (nextMeta[respDto.id] != updatedEntry) {
                    nextMeta[respDto.id] = updatedEntry
                    metaChanged = true
                }
                if (pendingPushOwner.get() == null) {
                    needsRetry = true
                }
                return@forEach
            }
            if (!respDto.ruleConflict) {
                val syncedEntry = ChatFolderRuleSyncEntry(
                    updatedAt = remoteTs,
                    dirty = false,
                    baseRule = remoteRule,
                    baseUpdatedAt = remoteTs,
                    hasBase = true,
                )
                if (remoteRule != currentRules[respDto.id]) {
                    if (remoteRule == null) nextRules.remove(respDto.id) else nextRules[respDto.id] = remoteRule
                    rulesChanged = true
                }
                if (nextMeta[respDto.id] != syncedEntry) {
                    nextMeta[respDto.id] = syncedEntry
                    metaChanged = true
                }
                return@forEach
            }
            val sentEntry = metaSnapshot[respDto.id] ?: ChatFolderRuleSyncEntry(
                updatedAt = sentDto.ruleUpdatedAt,
                dirty = true,
                baseRule = null,
                baseUpdatedAt = sentDto.baseRuleUpdatedAt ?: 0L,
                hasBase = sentDto.baseRuleUpdatedAt != null,
            )
            val mergeResult = ChatFolderRuleSyncPolicy.mergeRule(
                localRule = sentRule,
                localMeta = sentEntry,
                remoteRule = remoteRule,
                remoteRuleUpdatedAt = remoteTs,
            )
            if (mergeResult.rule != currentRules[respDto.id]) {
                if (mergeResult.rule == null) nextRules.remove(respDto.id) else nextRules[respDto.id] = mergeResult.rule
                rulesChanged = true
            }
            if (nextMeta[respDto.id] != mergeResult.meta) {
                nextMeta[respDto.id] = mergeResult.meta
                metaChanged = true
            }
            if (mergeResult.needsPush) {
                needsRetry = true
            }
        }
        if (rulesChanged) {
            setLocalFolderRules(nextRules)
            updateFolderRules(nextRules)
        }
        if (metaChanged) {
            persistRuleSyncMeta(nextMeta)
        }
        if (needsRetry && allowRetry) {
            pushFoldersLocked(ownerId, allowRetry = false)
        }
    }

    fun loadUnreadPriority() {
        refreshUnreadPriorityPreference()
    }

    /** 从设置页返回时同步开关（不外发）。 */
    fun refreshUnreadPriorityPreference() {
        val enabled = isUnreadPriorityEnabled()
        updateUnreadPriorityEnabled(enabled)
    }

    fun setUnreadPriorityEnabled(enabled: Boolean) {
        persistUnreadPriorityEnabled(enabled)
        updateUnreadPriorityEnabled(enabled)
    }

    private fun persistFolders(folders: List<ChatFolder>, push: Boolean = true) {
        val secretIds = secretChatIdSet()
        val sanitized = folders.map { folder ->
            folder.copy(chatIds = folder.chatIds.filterNot { it in secretIds })
        }
        setLocalFolders(sanitized)
        updateFolders(sanitized)
        val selectedId = getSelectedFolderId()
        val selectedStillExists = selectedId == null ||
            ChatFolderPolicy.isSystemFilter(selectedId) ||
            sanitized.any { folder -> folder.id == selectedId }
        updateSelectedFolderId(if (selectedStillExists) selectedId else null)
        if (push) {
            pushFoldersToCloud()
        }
    }

    fun selectFolder(folderId: String?) {
        val id = folderId?.takeIf { raw -> raw.isNotBlank() }
        // System filters and user folders both sticky for this session only
        updateSelectedFolderId(id)
    }

    fun createFolder(name: String): Boolean {
        if (!foldersEnabled()) {
            return false
        }
        val next = ChatFolderPolicy.createFolder(getFolders(), name)
            ?: return false
        persistFolders(next)
        return true
    }

    fun renameFolder(folderId: String, name: String): Boolean {
        val next = ChatFolderPolicy.renameFolder(getFolders(), folderId, name)
            ?: return false
        persistFolders(next)
        return true
    }

    fun deleteFolder(folderId: String) {
        val next = ChatFolderPolicy.deleteFolder(getFolders(), folderId)
        persistFolders(next, push = false)
        persistFolderRules(
            rules = ChatFolderRulePolicy.pruneToExistingFolders(getFolderRules(), next),
            deletedFolderIds = setOf(folderId),
            push = true,
        )
    }

    /** 文件夹上下移（交换 sortOrder，本地+云端同步）。 */
    fun moveFolder(folderId: String, delta: Int): Boolean {
        val next = ChatFolderPolicy.moveFolder(getFolders(), folderId, delta)
            ?: return false
        persistFolders(next)
        return true
    }

    /** 拖拽排序，把文件夹移到目标位置（插入语义，云端同步）。 */
    fun reorderFolder(folderId: String, targetIndex: Int): Boolean {
        val next = ChatFolderPolicy.reorderFolder(getFolders(), folderId, targetIndex)
            ?: return false
        persistFolders(next)
        return true
    }

    fun moveChatToFolder(chatId: String, folderId: String?) {
        if (chatId.isBlank()) return
        val moving = getChats().firstOrNull { it.id == chatId }
        if (moving?.isSecret == true || chatId in getSecretChatIds()) return
        persistFolders(
            ChatFolderPolicy.moveChatToFolder(
                existing = getFolders(),
                chatId = chatId,
                targetFolderId = folderId
            )
        )
    }

    fun saveFolderRule(folderId: String, rule: ChatFolderRule): Boolean {
        if (getFolders().none { it.id == folderId }) return false
        val nextRules = ChatFolderRulePolicy.withRule(getFolderRules(), folderId, rule)
        val currentRules = sanitizeRules(getFolderRules(), getFolders())
        val sanitizedNext = sanitizeRules(nextRules, getFolders())
        if (sanitizedNext == currentRules) return true
        persistFolderRules(sanitizedNext, push = true)
        return true
    }

    fun toggleChatInFolder(chatId: String, folderId: String) {
        if (chatId.isBlank()) return
        val targetChat = resolveChat(chatId) ?: return
        val result = ChatFolderRulePolicy.toggleChatMembership(
            folders = getFolders(),
            rules = getFolderRules(),
            folderId = folderId,
            chat = targetChat,
            secretChatIds = getSecretChatIds(),
            currentUserId = getCurrentUserId(),
        )
        persistMembershipChange(result)
    }

    fun removeChatFromAllFolders(chatId: String) {
        if (chatId.isBlank()) return
        val targetChat = resolveChat(chatId) ?: return
        val result = ChatFolderRulePolicy.removeChatFromAllFolders(
            folders = getFolders(),
            rules = getFolderRules(),
            chat = targetChat,
            secretChatIds = getSecretChatIds(),
            currentUserId = getCurrentUserId(),
        )
        persistMembershipChange(result)
    }

    private fun persistMembershipChange(result: FolderMembershipToggleResult) {
        val foldersChanged = result.folders != getFolders()
        val rulesChanged = result.rules != getFolderRules()
        if (foldersChanged) {
            persistFolders(result.folders, push = !rulesChanged)
        }
        if (rulesChanged) {
            persistFolderRules(result.rules, push = true)
        }
    }

    private fun resolveChat(chatId: String): Chat? {
        val existing = getChats().firstOrNull { it.id == chatId }
        if (existing != null) {
            return existing.takeUnless { it.isSecret || chatId in getSecretChatIds() }
        }
        if (chatId in getSecretChatIds()) return null
        return Chat(id = chatId)
    }

    private fun persistFolderRules(
        rules: Map<String, ChatFolderRule>,
        deletedFolderIds: Set<String> = emptySet(),
        push: Boolean = false,
    ) {
        val folders = getFolders()
        val secretIds = secretChatIdSet()
        val previousRules = sanitizeRules(getFolderRules(), folders, secretIds)
        val pruned = sanitizeRules(rules, folders, secretIds)
        val changedFolderIds = (previousRules.keys + pruned.keys)
            .filter { folderId -> folderId !in deletedFolderIds && previousRules[folderId] != pruned[folderId] }
            .toSet()
        val nextMeta = ChatFolderRuleSyncPolicy
            .pruneMetaToExistingFolders(currentRuleSyncMeta(), folders)
            .toMutableMap()
        deletedFolderIds.forEach(nextMeta::remove)
        if (changedFolderIds.isNotEmpty()) {
            val clock = nowMs()
            changedFolderIds.forEach { folderId ->
                val previousEntry = nextMeta[folderId]
                nextMeta[folderId] = ChatFolderRuleSyncEntry(
                    updatedAt = ChatFolderRuleSyncPolicy.nextLocalTimestamp(previousEntry, clock),
                    dirty = true,
                    baseRule = previousEntry?.baseRule,
                    baseUpdatedAt = previousEntry?.baseUpdatedAt ?: 0L,
                    hasBase = previousEntry?.hasBase == true,
                )
            }
        }
        setLocalFolderRules(pruned)
        updateFolderRules(pruned)
        persistRuleSyncMeta(nextMeta)
        if (push) {
            pushFoldersToCloud()
        }
    }

    private fun secretChatIdSet(): Set<String> =
        getSecretChatIds() + getChats().filter { it.isSecret }.map { it.id }.toSet()

    private fun stripSecretExclusions(
        rule: ChatFolderRule?,
        secretIds: Set<String>,
    ): ChatFolderRule? {
        if (rule == null) return null
        val cleaned = if (secretIds.isEmpty()) {
            rule
        } else {
            rule.copy(excludedChatIds = rule.excludedChatIds.filterNot { it in secretIds }.toSet())
        }
        return ChatFolderRuleSyncPolicy.normalizeNullable(cleaned)
    }

    private fun sanitizeRules(
        rules: Map<String, ChatFolderRule>,
        folders: List<ChatFolder>,
        secretIds: Set<String> = secretChatIdSet(),
    ): Map<String, ChatFolderRule> =
        ChatFolderRulePolicy.pruneToExistingFolders(rules, folders)
            .entries
            .mapNotNull { (folderId, rule) ->
                val normalized = stripSecretExclusions(rule, secretIds)
                if (normalized == null) null else folderId to normalized
            }
            .toMap()

    private fun currentRuleSyncMeta(): Map<String, ChatFolderRuleSyncEntry> =
        folderRuleSyncMeta.ifEmpty { getLocalFolderRuleSyncMeta() }

    private fun persistRuleSyncMeta(meta: Map<String, ChatFolderRuleSyncEntry>) {
        folderRuleSyncMeta = meta
        setLocalFolderRuleSyncMeta(meta)
    }
}
