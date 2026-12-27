package com.maodouchat.core.realtime

/**
 * 领域类型化实时事件集合。
 * 将传输层的 WebSocket 帧与原始 JSON 解析解耦，分发为强类型领域事件。
 */
sealed class RealtimeDomainEvent {
    /**
     * 消息到达唤醒事件（只唤醒 V2 inbox sync，可安全合并/去重）。
     *
     * [serverPts] 是唤醒帧携带的服务端最新可见最大事件序号只读提示（`null` 表示旧格式 `"{}"` 或降级）。
     * **语义警告：服务端 `pts` ≠ 客户端已消费水位！**
     * 严禁将 [serverPts] 传作 `GET /api/v2/sync?since=...` 的起点，也不得写入 [SyncCursorStore]。
     */
    data class Wake(
        val timestamp: Long = System.currentTimeMillis(),
        val serverPts: Long? = null,
    ) : RealtimeDomainEvent()

    /** 用户在线状态事件。 */
    data class Presence(
        val userId: String,
        val isOnline: Boolean,
        val lastSeen: Long = 0L,
        val onlineRevoked: Boolean = false,
        val statusRevoked: Boolean = false
    ) : RealtimeDomainEvent()

    /** 对方打字状态事件。 */
    data class Typing(
        val userId: String,
        val chatId: String,
        val isTyping: Boolean
    ) : RealtimeDomainEvent()

    /** 通话信令事件。 */
    data class CallSignaling(
        val fromUserId: String,
        val type: String,
        val payload: String,
        val callId: String = "",
        val groupId: String = "",
        val groupMemberIds: List<String> = emptyList(),
        val groupInvite: Boolean = false,
        val epoch: Long = 0,
        val sequence: Long = 0,
        val idempotencyKey: String = "",
    ) : RealtimeDomainEvent()

    /** 群版本变更事件。 */
    data class GroupRevision(
        val chatId: String,
        val memberRevision: Long,
        val reason: String,
        val actorId: String? = null,
        val targetUserId: String? = null
    ) : RealtimeDomainEvent()

    /** 群玩法动态事件。 */
    data class GroupPlay(
        val chatId: String,
        val event: String,
        val payloadJson: String
    ) : RealtimeDomainEvent()

    /** 群聊话题或消息话题归属元数据变更事件（不含消息正文与话题明文）。 */
    data class GroupTopicsChanged(
        val chatId: String,
    ) : RealtimeDomainEvent()

    /** 当前账号其他设备上的群聊话题已读/未读状态变更（仅推送给本人多端，不含正文或话题标题）。 */
    data class GroupTopicReadChanged(
        val chatId: String,
        val topicId: String,
        val lastReadMessageId: String? = null,
        val lastReadTimestampMs: Long = 0L,
        val markedUnread: Boolean = false,
        val unreadCount: Int = 0,
        val firstUnreadMessageId: String? = null,
        val updatedAtMs: Long = 0L,
    ) : RealtimeDomainEvent()

    /** 群邀请变更事件。 */
    data class GroupInvite(
        val action: String,
        val inviteId: String,
        val chatId: String,
        val inviterId: String,
        val inviteeId: String,
        val inviterName: String = "",
        val chatName: String = "",
    ) : RealtimeDomainEvent()

    /** 管理员广播事件。 */
    data class AdminNotice(
        val title: String,
        val text: String,
        val timestamp: Long = 0L
    ) : RealtimeDomainEvent()

    /** 社交动态/好友变更事件。 */
    data class SocialUpdate(
        val kind: String,
        val targetId: String,
        val action: String? = null,
        val fromUserId: String = "",
        val fromUserName: String = "",
        val toUserId: String = "",
        val message: String = "",
    ) : RealtimeDomainEvent()

    /** 服务端通用或信令错误事件。 */
    data class RealtimeError(
        val code: String? = null,
        val message: String? = null,
        val retryAfterSeconds: Long? = null
    ) : RealtimeDomainEvent()

    /** 连接状态变更。 */
    data class ConnectionStateChanged(
        val state: RealtimeConnectionState,
        val message: String? = null
    ) : RealtimeDomainEvent()
}

enum class RealtimeConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    FAILED
}
