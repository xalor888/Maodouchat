package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Message

/**
 * 会话话题领域策略门面：按规范化、权限、变更、消息解析、已读状态与摘要拆至同包内部对象，
 * 保留既有公开常量、签名、默认参数与重载不变。
 */
object ChatTopicPolicy {
    const val DEFAULT_ICON_EMOJI = "💬"
    const val MAX_TITLE_LENGTH = 32
    const val MAX_TOPICS_PER_CHAT = 50
    const val MAX_ASSIGNMENTS_PER_CHAT = 2000

    val ICON_CHOICES: List<String> = listOf(
        "💬",
        "📢",
        "📌",
        "❓",
        "💡",
        "🛠️",
        "🎉",
        "📋",
    )

    fun normalizeTitle(raw: String): String =
        ChatTopicNormalization.normalizeTitle(raw)

    fun normalizeIcon(raw: String): String =
        ChatTopicNormalization.normalizeIcon(raw)

    fun isManagerRole(myMemberRole: String?): Boolean =
        ChatTopicPermissions.isManagerRole(myMemberRole)

    fun canManageTopics(isSyncedGroup: Boolean, myMemberRole: String?): Boolean =
        ChatTopicPermissions.canManageTopics(isSyncedGroup, myMemberRole)

    fun canAssignMessage(
        isSyncedGroup: Boolean,
        myMemberRole: String?,
        currentUserId: String,
        messageSenderId: String,
        isMuted: Boolean,
    ): Boolean = ChatTopicPermissions.canAssignMessage(
        isSyncedGroup = isSyncedGroup,
        myMemberRole = myMemberRole,
        currentUserId = currentUserId,
        messageSenderId = messageSenderId,
        isMuted = isMuted,
    )

    fun canUnassignMessage(
        isSyncedGroup: Boolean,
        myMemberRole: String?,
        currentUserId: String,
        messageSenderId: String,
        isMuted: Boolean,
        topicIsClosed: Boolean,
    ): Boolean = ChatTopicPermissions.canUnassignMessage(
        isSyncedGroup = isSyncedGroup,
        myMemberRole = myMemberRole,
        currentUserId = currentUserId,
        messageSenderId = messageSenderId,
        isMuted = isMuted,
        topicIsClosed = topicIsClosed,
    )

    fun canSelectTopic(
        isSyncedGroup: Boolean,
        myMemberRole: String?,
        topicIsClosed: Boolean,
    ): Boolean = ChatTopicPermissions.canSelectTopic(
        isSyncedGroup = isSyncedGroup,
        myMemberRole = myMemberRole,
        topicIsClosed = topicIsClosed,
    )

    fun canSendInTopic(
        isSyncedGroup: Boolean,
        myMemberRole: String?,
        topicIsClosed: Boolean,
        isMuted: Boolean,
        isContactBlocked: Boolean = false,
    ): Boolean = ChatTopicPermissions.canSendInTopic(
        isSyncedGroup = isSyncedGroup,
        myMemberRole = myMemberRole,
        topicIsClosed = topicIsClosed,
        isMuted = isMuted,
        isContactBlocked = isContactBlocked,
    )

    fun sortTopics(topics: List<ChatTopic>): List<ChatTopic> =
        ChatTopicNormalization.sortTopics(topics)

    fun normalizeData(data: ChatTopicStoreData): ChatTopicStoreData =
        ChatTopicNormalization.normalizeData(data)

    fun createTopic(
        data: ChatTopicStoreData,
        title: String,
        iconEmoji: String = DEFAULT_ICON_EMOJI,
        nowMs: Long,
        idGenerator: () -> String,
    ): ChatTopicMutationResult = ChatTopicMutations.createTopic(
        data = data,
        title = title,
        iconEmoji = iconEmoji,
        nowMs = nowMs,
        idGenerator = idGenerator,
    )

    fun updateTopic(
        data: ChatTopicStoreData,
        topicId: String,
        title: String,
        iconEmoji: String,
        nowMs: Long,
    ): ChatTopicMutationResult = ChatTopicMutations.updateTopic(
        data = data,
        topicId = topicId,
        title = title,
        iconEmoji = iconEmoji,
        nowMs = nowMs,
    )

    fun togglePinned(
        data: ChatTopicStoreData,
        topicId: String,
        nowMs: Long,
    ): ChatTopicMutationResult = ChatTopicMutations.togglePinned(data, topicId, nowMs)

    fun toggleClosed(
        data: ChatTopicStoreData,
        topicId: String,
        nowMs: Long,
    ): ChatTopicMutationResult = ChatTopicMutations.toggleClosed(data, topicId, nowMs)

    fun deleteTopic(
        data: ChatTopicStoreData,
        topicId: String,
    ): ChatTopicStoreData = ChatTopicMutations.deleteTopic(data, topicId)

    fun assignMessage(
        data: ChatTopicStoreData,
        messageId: String,
        topicId: String?,
        nowMs: Long,
    ): ChatTopicStoreData = ChatTopicMutations.assignMessage(data, messageId, topicId, nowMs)

    fun resolveTopicForMessage(
        data: ChatTopicStoreData,
        messageId: String,
        messagesById: Map<String, Message>,
    ): ChatTopic? = ChatTopicMessageResolution.resolveTopicForMessage(data, messageId, messagesById)

    fun resolveTopicsByMessageId(
        data: ChatTopicStoreData,
        messages: List<Message>,
    ): Map<String, ChatTopic> = ChatTopicMessageResolution.resolveTopicsByMessageId(data, messages)

    fun messagesInTopic(
        data: ChatTopicStoreData,
        topicId: String,
        messages: List<Message>,
    ): List<Message> = ChatTopicMessageResolution.messagesInTopic(data, topicId, messages)

    fun visibleMessagesInTopic(
        data: ChatTopicStoreData,
        topicId: String,
        messages: List<Message>,
        currentUserId: String = "",
    ): List<Message> = ChatTopicMessageResolution.visibleMessagesInTopic(data, topicId, messages, currentUserId)

    fun compareWatermark(
        timestampA: Long,
        messageIdA: String?,
        timestampB: Long,
        messageIdB: String?,
    ): Int = ChatTopicReadStatePolicy.compareWatermark(timestampA, messageIdA, timestampB, messageIdB)

    fun isMessageAfterWatermark(
        timestampMs: Long,
        messageId: String,
        lastReadTimestampMs: Long,
        lastReadMessageId: String?,
    ): Boolean = ChatTopicReadStatePolicy.isMessageAfterWatermark(
        timestampMs = timestampMs,
        messageId = messageId,
        lastReadTimestampMs = lastReadTimestampMs,
        lastReadMessageId = lastReadMessageId,
    )

    fun mergeReadState(
        local: ChatTopicReadState?,
        remote: ChatTopicReadState?,
    ): ChatTopicReadState? = ChatTopicReadStatePolicy.mergeReadState(local, remote)

    fun mergeReadStates(
        local: Map<String, ChatTopicReadState>,
        remote: Map<String, ChatTopicReadState>,
        validTopicIds: Set<String>,
    ): Map<String, ChatTopicReadState> = ChatTopicReadStatePolicy.mergeReadStates(local, remote, validTopicIds)

    fun applyReadStateUpdate(
        data: ChatTopicStoreData,
        readState: ChatTopicReadState,
    ): ChatTopicStoreData = ChatTopicReadStatePolicy.applyReadStateUpdate(data, readState)

    fun replaceReadState(
        data: ChatTopicStoreData,
        readState: ChatTopicReadState,
    ): ChatTopicStoreData = ChatTopicReadStatePolicy.replaceReadState(data, readState)

    fun markTopicReadLocal(
        data: ChatTopicStoreData,
        topicId: String,
        messageId: String?,
        timestampMs: Long,
        nowMs: Long,
        isSyncedGroup: Boolean = false,
        messages: List<Message> = emptyList(),
        currentUserId: String = "",
    ): ChatTopicStoreData = ChatTopicReadStatePolicy.markTopicReadLocal(
        data = data,
        topicId = topicId,
        messageId = messageId,
        timestampMs = timestampMs,
        nowMs = nowMs,
        isSyncedGroup = isSyncedGroup,
        messages = messages,
        currentUserId = currentUserId,
    )

    fun markTopicUnreadLocal(
        data: ChatTopicStoreData,
        topicId: String,
        nowMs: Long,
        messages: List<Message> = emptyList(),
        isSyncedGroup: Boolean = false,
    ): ChatTopicStoreData = ChatTopicReadStatePolicy.markTopicUnreadLocal(
        data = data,
        topicId = topicId,
        nowMs = nowMs,
        messages = messages,
        isSyncedGroup = isSyncedGroup,
    )

    fun markAllTopicsReadLocal(
        data: ChatTopicStoreData,
        messages: List<Message>,
        currentUserId: String,
        nowMs: Long,
        isSyncedGroup: Boolean = false,
    ): ChatTopicStoreData = ChatTopicReadStatePolicy.markAllTopicsReadLocal(
        data = data,
        messages = messages,
        currentUserId = currentUserId,
        nowMs = nowMs,
        isSyncedGroup = isSyncedGroup,
    )

    fun unreadInfoForTopic(
        data: ChatTopicStoreData,
        topicId: String,
        messages: List<Message>,
        currentUserId: String = "",
        isSyncedGroup: Boolean = false,
    ): ChatTopicUnreadInfo = ChatTopicSummaryPolicy.unreadInfoForTopic(
        data = data,
        topicId = topicId,
        messages = messages,
        currentUserId = currentUserId,
        isSyncedGroup = isSyncedGroup,
    )

    fun totalUnreadMessages(summaries: List<ChatTopicSummary>): Int =
        ChatTopicSummaryPolicy.totalUnreadMessages(summaries)

    fun totalUnreadTopics(summaries: List<ChatTopicSummary>): Int =
        ChatTopicSummaryPolicy.totalUnreadTopics(summaries)

    fun summarizeTopics(
        data: ChatTopicStoreData,
        messages: List<Message>,
        previewOf: (Message) -> String,
    ): List<ChatTopicSummary> = summarizeTopics(
        data = data,
        messages = messages,
        previewOf = previewOf,
        currentUserId = "",
        isSyncedGroup = false,
    )

    fun summarizeTopics(
        data: ChatTopicStoreData,
        messages: List<Message>,
        previewOf: (Message) -> String,
        currentUserId: String,
        isSyncedGroup: Boolean = false,
    ): List<ChatTopicSummary> = ChatTopicSummaryPolicy.summarizeTopics(
        data = data,
        messages = messages,
        previewOf = previewOf,
        currentUserId = currentUserId,
        isSyncedGroup = isSyncedGroup,
    )
}
