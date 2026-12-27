package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat

object ChatFolderRulePolicy {
    private val keywordWhitespaceRegex = Regex("\\s+")
    const val MAX_KEYWORD_LEN = 32
    const val MAX_EXCLUDED_CHATS = 500

    fun normalizeKeyword(raw: String?): String =
        raw.orEmpty().trim().replace(keywordWhitespaceRegex, " ").take(MAX_KEYWORD_LEN)

    fun normalizeRule(rule: ChatFolderRule): ChatFolderRule {
        val cleanedKeyword = normalizeKeyword(rule.keyword)
        val cleanedExcluded = rule.excludedChatIds
            .asSequence()
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinct()
            .take(MAX_EXCLUDED_CHATS)
            .toSet()
        return rule.copy(
            keyword = cleanedKeyword,
            excludedChatIds = cleanedExcluded,
        )
    }

    fun withRule(
        existing: Map<String, ChatFolderRule>,
        folderId: String,
        rule: ChatFolderRule,
    ): Map<String, ChatFolderRule> {
        val cleanFolderId = folderId.trim()
        if (cleanFolderId.isEmpty()) return existing
        val normalized = normalizeRule(rule)
        if (normalized.isEmpty) {
            return if (cleanFolderId in existing) existing - cleanFolderId else existing
        }
        return existing + (cleanFolderId to normalized)
    }

    fun pruneToExistingFolders(
        rules: Map<String, ChatFolderRule>,
        folders: List<ChatFolder>,
    ): Map<String, ChatFolderRule> {
        if (rules.isEmpty()) return rules
        val validIds = folders.mapTo(hashSetOf()) { it.id }
        val filtered = rules.filterKeys { it in validIds }
        return if (filtered.size == rules.size) rules else filtered
    }

    fun matchesDynamicRule(
        rule: ChatFolderRule,
        chat: Chat,
        secretChatIds: Set<String> = emptySet(),
        currentUserId: String = "",
    ): Boolean {
        if (chat.isSecret || chat.id in secretChatIds) return false
        val normalized = normalizeRule(rule)
        if (!normalized.hasDynamicFilter) return false

        val anyTypeSelected = normalized.includeDirect ||
            normalized.includeGroups ||
            normalized.includeChannels
        if (anyTypeSelected) {
            val isChannel = chat.isChannel
            val isGroup = chat.isGroup && !isChannel
            val isDirect = !chat.isGroup && !isChannel && !chat.isSecret
            val typeMatched = (normalized.includeDirect && isDirect) ||
                (normalized.includeGroups && isGroup) ||
                (normalized.includeChannels && isChannel)
            if (!typeMatched) return false
        }

        if (normalized.unreadOnly && !ChatFolderPolicy.isUnreadChat(chat.unreadCount, chat.markedUnread)) {
            return false
        }
        when (normalized.mutedFilter) {
            FolderMutedFilter.ANY -> Unit
            FolderMutedFilter.EXCLUDE_MUTED -> if (chat.notificationsMuted) return false
            FolderMutedFilter.ONLY_MUTED -> if (!chat.notificationsMuted) return false
        }

        if (normalized.keyword.isNotEmpty() && !matchesKeyword(chat, normalized.keyword, currentUserId)) {
            return false
        }
        return true
    }

    fun includesChat(
        folder: ChatFolder,
        rule: ChatFolderRule?,
        chat: Chat,
        secretChatIds: Set<String> = emptySet(),
        currentUserId: String = "",
        manualChatIds: Set<String>? = null,
    ): Boolean {
        if (chat.isSecret || chat.id in secretChatIds) return false
        if (rule != null && chat.id in rule.excludedChatIds) return false
        val isManual = if (manualChatIds != null) chat.id in manualChatIds else chat.id in folder.chatIds
        if (isManual) return true
        return rule != null && matchesDynamicRule(rule, chat, secretChatIds, currentUserId)
    }

    fun membershipStatus(
        folder: ChatFolder,
        rule: ChatFolderRule?,
        chat: Chat,
        secretChatIds: Set<String> = emptySet(),
        currentUserId: String = "",
    ): ChatFolderMembership {
        if (chat.isSecret || chat.id in secretChatIds) return ChatFolderMembership.NONE
        if (rule != null && chat.id in rule.excludedChatIds) return ChatFolderMembership.EXCLUDED
        if (chat.id in folder.chatIds) return ChatFolderMembership.MANUAL
        if (rule != null && matchesDynamicRule(rule, chat, secretChatIds, currentUserId)) {
            return ChatFolderMembership.RULE
        }
        return ChatFolderMembership.NONE
    }

    fun toggleChatMembership(
        folders: List<ChatFolder>,
        rules: Map<String, ChatFolderRule>,
        folderId: String,
        chat: Chat,
        secretChatIds: Set<String> = emptySet(),
        currentUserId: String = "",
    ): FolderMembershipToggleResult {
        if (chat.id.isBlank() || chat.isSecret || chat.id in secretChatIds) {
            return FolderMembershipToggleResult(folders = folders, rules = rules)
        }
        val folder = folders.firstOrNull { it.id == folderId }
            ?: return FolderMembershipToggleResult(folders = folders, rules = rules)
        val currentRule = rules[folderId] ?: ChatFolderRule()
        val matchesRule = matchesDynamicRule(currentRule, chat, secretChatIds, currentUserId)
        val status = membershipStatus(folder, rules[folderId], chat, secretChatIds, currentUserId)

        return when (status) {
            ChatFolderMembership.MANUAL -> {
                val updatedFolders = ChatFolderPolicy.setChatInFolder(folders, folderId, chat.id, included = false)
                val updatedRules = if (matchesRule) {
                    withRule(rules, folderId, currentRule.copy(excludedChatIds = currentRule.excludedChatIds + chat.id))
                } else {
                    rules
                }
                FolderMembershipToggleResult(folders = updatedFolders, rules = updatedRules)
            }

            ChatFolderMembership.RULE -> {
                val updatedRules = withRule(
                    rules,
                    folderId,
                    currentRule.copy(excludedChatIds = currentRule.excludedChatIds + chat.id),
                )
                FolderMembershipToggleResult(folders = folders, rules = updatedRules)
            }

            ChatFolderMembership.EXCLUDED -> {
                val nextRule = currentRule.copy(excludedChatIds = currentRule.excludedChatIds - chat.id)
                val updatedRules = withRule(rules, folderId, nextRule)
                val updatedFolders = if (matchesRule) {
                    folders
                } else {
                    ChatFolderPolicy.setChatInFolder(folders, folderId, chat.id, included = true)
                }
                FolderMembershipToggleResult(folders = updatedFolders, rules = updatedRules)
            }

            ChatFolderMembership.NONE -> {
                val updatedFolders = ChatFolderPolicy.setChatInFolder(folders, folderId, chat.id, included = true)
                val updatedRules = if (chat.id in currentRule.excludedChatIds) {
                    withRule(rules, folderId, currentRule.copy(excludedChatIds = currentRule.excludedChatIds - chat.id))
                } else {
                    rules
                }
                FolderMembershipToggleResult(folders = updatedFolders, rules = updatedRules)
            }
        }
    }

    fun removeChatFromAllFolders(
        folders: List<ChatFolder>,
        rules: Map<String, ChatFolderRule>,
        chat: Chat,
        secretChatIds: Set<String> = emptySet(),
        currentUserId: String = "",
    ): FolderMembershipToggleResult {
        if (chat.id.isBlank() || chat.isSecret || chat.id in secretChatIds) {
            return FolderMembershipToggleResult(folders = folders, rules = rules)
        }
        val updatedFolders = ChatFolderPolicy.moveChatToFolder(folders, chat.id, targetFolderId = null)
        var updatedRules = rules
        folders.forEach { folder ->
            val existingRule = updatedRules[folder.id] ?: return@forEach
            if (matchesDynamicRule(existingRule, chat, secretChatIds, currentUserId) &&
                chat.id !in existingRule.excludedChatIds
            ) {
                updatedRules = withRule(
                    updatedRules,
                    folder.id,
                    existingRule.copy(excludedChatIds = existingRule.excludedChatIds + chat.id),
                )
            }
        }
        return FolderMembershipToggleResult(folders = updatedFolders, rules = updatedRules)
    }

    fun countMatches(
        folder: ChatFolder?,
        rule: ChatFolderRule,
        chats: List<Chat>,
        secretChatIds: Set<String> = emptySet(),
        currentUserId: String = "",
        includeArchived: Boolean = false,
    ): Int {
        val normalized = normalizeRule(rule)
        val manualIds = folder?.chatIds?.toSet().orEmpty()
        return chats.count { chat ->
            if (!includeArchived && chat.archived) return@count false
            if (folder == null) {
                matchesDynamicRule(normalized, chat, secretChatIds, currentUserId)
            } else {
                includesChat(
                    folder = folder,
                    rule = normalized.takeUnless { it.isEmpty },
                    chat = chat,
                    secretChatIds = secretChatIds,
                    currentUserId = currentUserId,
                    manualChatIds = manualIds,
                )
            }
        }
    }

    private fun matchesKeyword(chat: Chat, keyword: String, currentUserId: String): Boolean {
        if (chat.groupName?.contains(keyword, ignoreCase = true) == true) return true
        val participantsExceptSelf = if (currentUserId.isBlank()) {
            chat.participants
        } else {
            chat.participants.filterNot { it.id == currentUserId }
        }
        return participantsExceptSelf.any { user ->
            user.displayName.contains(keyword, ignoreCase = true) ||
                user.name.contains(keyword, ignoreCase = true) ||
                (user.nickname?.contains(keyword, ignoreCase = true) == true)
        }
    }
}
