package com.maodouchat.domain.messaging

fun isActiveChatEvent(activeChatId: String, eventChatId: String): Boolean =
    activeChatId.isNotBlank() && eventChatId == activeChatId

fun shouldApplyContactPresence(
    isGroupChat: Boolean,
    contactId: String,
    eventUserId: String
): Boolean = !isGroupChat && contactId.isNotBlank() && contactId == eventUserId

enum class GroupRevisionImpact { IGNORE, REFRESH, CURRENT_USER_REMOVED }

fun groupRevisionImpact(
    activeChatId: String,
    currentUserId: String,
    eventChatId: String,
    targetUserId: String?,
    reason: String
): GroupRevisionImpact = when {
    !isActiveChatEvent(activeChatId, eventChatId) -> GroupRevisionImpact.IGNORE
    reason == DISSOLVED_REASON -> GroupRevisionImpact.CURRENT_USER_REMOVED
    currentUserId.isNotBlank() &&
        targetUserId == currentUserId &&
        reason in MEMBER_REMOVAL_REASONS -> GroupRevisionImpact.CURRENT_USER_REMOVED
    else -> GroupRevisionImpact.REFRESH
}

fun shouldInvalidateGroupKey(
    currentRevision: Long,
    eventRevision: Long,
    impact: GroupRevisionImpact
): Boolean = impact == GroupRevisionImpact.CURRENT_USER_REMOVED || eventRevision > currentRevision

private val MEMBER_REMOVAL_REASONS = setOf("MEMBER_REMOVED", "MEMBER_LEFT")
private const val DISSOLVED_REASON = "GROUP_DISSOLVED"
