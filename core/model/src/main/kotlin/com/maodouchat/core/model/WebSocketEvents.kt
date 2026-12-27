package com.maodouchat.core.model

sealed class WebSocketEvent {
    data class PostDeleted(val postId: String) : WebSocketEvent()
    /** 评论增删改后的轻量刷新信号；payload 只带 postId，不含评论正文。 */
    data class PostCommentsChanged(val postId: String) : WebSocketEvent()
    data class StoriesChanged(val authorId: String) : WebSocketEvent()
    data class ChatTopicsChanged(val chatId: String) : WebSocketEvent()
    data class ChatTopicReadChanged(
        val chatId: String,
        val topicId: String,
        val lastReadMessageId: String? = null,
        val lastReadTimestampMs: Long = 0L,
        val markedUnread: Boolean = false,
        val unreadCount: Int = 0,
        val firstUnreadMessageId: String? = null,
        val updatedAtMs: Long = 0L,
    ) : WebSocketEvent()
    data class PinnedMessagesUpdated(
        val chatId: String,
        val actorId: String,
        val pins: List<PinnedMessageDto>
    ) : WebSocketEvent()
    data class DisappearingMessagesUpdated(
        val chatId: String,
        val seconds: Int,
        val updatedAt: Long = 0L
    ) : WebSocketEvent()
    data class UserOnline(
        val userId: String,
        val isOnline: Boolean,
        val lastSeen: Long = 0,
        val onlineRevoked: Boolean = false,
        val statusRevoked: Boolean = false
    ) : WebSocketEvent()
    data class AdminBroadcast(val title: String, val text: String, val ts: Long = 0L) : WebSocketEvent()
    data class SignalingReceived(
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
    ) : WebSocketEvent()
    data class ServerError(
        val code: String? = null,
        val retryAfterSeconds: Long? = null,
        val message: String = "",
    ) : WebSocketEvent()
    data class UserTyping(val userId: String, val chatId: String, val isTyping: Boolean) : WebSocketEvent()
    data class GroupRevisionChanged(
        val chatId: String,
        val memberRevision: Long,
        val reason: String,
        val actorId: String? = null,
        val targetUserId: String? = null
    ) : WebSocketEvent()
    data class FriendRequestUpdated(
        val action: String,
        val request: FriendRequestDto
    ) : WebSocketEvent()
    /** 群玩法实时事件（checkin_updated / chain_created / chain_updated / pk_created / pk_updated / pk_closed）。 */
    data class GroupPlayUpdated(
        val chatId: String,
        val event: String,
        val payloadJson: String
    ) : WebSocketEvent()
    /** 群邀请事件（CREATED / ACCEPTED / DECLINED / CANCELLED）。 */
    data class GroupInviteUpdated(
        val action: String,
        val invite: GroupInvitationDto
    ) : WebSocketEvent()
    data class Connected(val success: Boolean) : WebSocketEvent()
    /** 无 `pts` 载荷的 V2 唤醒事件（兼容旧服务端 `"{}"` 或 `pts` 缺失/降级路径）。 */
    data object InboxAvailableV2 : WebSocketEvent()
    /**
     * 携带服务端最新可见最大事件序号 `pts` 的 V2 唤醒事件。
     *
     * 选择保留 [InboxAvailableV2] `data object` 不动、新增本类型，以避免破坏既有等值判断、
     * 订阅方及测试（如 `WebSocketEventsTest`、`AccountScopedRealtimeConnectionManagerTest`）。
     * 仅当唤醒帧携带合法非负 `pts` 时派发本类型；旧格式 `"{}"` 或读取降级时仍派发 [InboxAvailableV2]。
     *
     * **语义警告：服务端 `pts` ≠ 客户端已消费水位！**
     * [pts] 仅表示「服务端至少已产生到该序号的事件」（`UserSyncRepository.currentPts(userId)`），
     * **严禁**将其直接传作 `GET /api/v2/sync?since=...` 的起点，也不得写入 `SyncCursorStore`。
     */
    data class InboxAvailableV2WithPts(val pts: Long) : WebSocketEvent()
    data class Error(
        val kind: WebSocketErrorKind,
        val debugDetail: String? = null
    ) : WebSocketEvent()
    data object Disconnected : WebSocketEvent()
}
