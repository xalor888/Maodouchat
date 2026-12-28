package com.maodouchat.domain.conversation

enum class FolderMutedFilter {
    ANY,
    EXCLUDE_MUTED,
    ONLY_MUTED,
}

enum class ChatFolderMembership {
    MANUAL,
    RULE,
    EXCLUDED,
    NONE,
}

data class ChatFolderRule(
    val includeDirect: Boolean = false,
    val includeGroups: Boolean = false,
    val includeChannels: Boolean = false,
    val unreadOnly: Boolean = false,
    val mutedFilter: FolderMutedFilter = FolderMutedFilter.ANY,
    val keyword: String = "",
    val excludedChatIds: Set<String> = emptySet(),
) {
    val hasDynamicFilter: Boolean
        get() = includeDirect ||
            includeGroups ||
            includeChannels ||
            unreadOnly ||
            mutedFilter != FolderMutedFilter.ANY ||
            keyword.isNotBlank()

    val isEmpty: Boolean
        get() = !hasDynamicFilter && excludedChatIds.isEmpty()
}

data class FolderMembershipToggleResult(
    val folders: List<ChatFolder>,
    val rules: Map<String, ChatFolderRule>,
)

data class ChatFolderRuleSyncEntry(
    val updatedAt: Long = 0L,
    val dirty: Boolean = false,
    val baseRule: ChatFolderRule? = null,
    val baseUpdatedAt: Long = 0L,
    val hasBase: Boolean = false,
)
