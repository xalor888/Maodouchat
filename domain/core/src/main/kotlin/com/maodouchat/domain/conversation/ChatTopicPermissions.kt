package com.maodouchat.domain.conversation

internal object ChatTopicPermissions {
    fun isManagerRole(myMemberRole: String?): Boolean {
        val normalized = myMemberRole?.trim()?.uppercase().orEmpty()
        return normalized == "OWNER" || normalized == "ADMIN"
    }

    fun canManageTopics(isSyncedGroup: Boolean, myMemberRole: String?): Boolean =
        if (!isSyncedGroup) true else isManagerRole(myMemberRole)

    fun canAssignMessage(
        isSyncedGroup: Boolean,
        myMemberRole: String?,
        currentUserId: String,
        messageSenderId: String,
        isMuted: Boolean,
    ): Boolean {
        if (!isSyncedGroup) return true
        if (isManagerRole(myMemberRole)) return true
        return !isMuted && currentUserId.isNotBlank() && messageSenderId == currentUserId
    }

    fun canUnassignMessage(
        isSyncedGroup: Boolean,
        myMemberRole: String?,
        currentUserId: String,
        messageSenderId: String,
        isMuted: Boolean,
        topicIsClosed: Boolean,
    ): Boolean {
        if (!isSyncedGroup) return true
        if (isManagerRole(myMemberRole)) return true
        return !isMuted && !topicIsClosed && currentUserId.isNotBlank() && messageSenderId == currentUserId
    }

    fun canSelectTopic(
        isSyncedGroup: Boolean,
        myMemberRole: String?,
        topicIsClosed: Boolean,
    ): Boolean {
        if (!isSyncedGroup) return true
        if (isManagerRole(myMemberRole)) return true
        return !topicIsClosed
    }

    fun canSendInTopic(
        isSyncedGroup: Boolean,
        myMemberRole: String?,
        topicIsClosed: Boolean,
        isMuted: Boolean,
        isContactBlocked: Boolean = false,
    ): Boolean {
        if (isContactBlocked) return false
        if (!isSyncedGroup) return true
        if (isMuted) return false
        if (isManagerRole(myMemberRole)) return true
        return !topicIsClosed
    }
}
