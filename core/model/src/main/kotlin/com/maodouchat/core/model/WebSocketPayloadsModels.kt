package com.maodouchat.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class WsMessage(val type: String, val payload: String)

/**
 * `INBOX_AVAILABLE_V2` 唤醒帧载荷字段名常量（与服务端 `RealtimePayloads.kt` 同名常量镜像一致）。
 *
 * 服务端独立构建、不依赖 `core:model`；修改此字段名时必须两端同步。
 */
const val INBOX_AVAILABLE_V2_PTS_FIELD = "pts"

private val defaultInboxAvailableV2Json = Json { ignoreUnknownKeys = true }

/**
 * `INBOX_AVAILABLE_V2` 唤醒帧载荷（兼容旧格式 `"{}"`）。
 *
 * **语义警告：服务端 `pts` ≠ 客户端已消费水位！**
 * [pts] 仅表示服务端唤醒瞬间观察到的该用户当前可见最大事件序号
 * （`UserSyncRepository.currentPts(userId)`），严禁直接传作 `GET /api/v2/sync?since=...` 的起点，
 * 也不得写入 `SyncCursorStore`。
 */
@Serializable
data class IncomingInboxAvailableV2(
    val pts: Long? = null,
)

/**
 * 解析 `INBOX_AVAILABLE_V2` 唤醒帧 payload 为对应的 [WebSocketEvent]。
 *
 * - 携带合法非负 `pts` 时返回 [WebSocketEvent.InboxAvailableV2WithPts]；
 * - 旧格式 `"{}"`、空串、`pts == null`、负值或 JSON 解析失败时一律降级为
 *   [WebSocketEvent.InboxAvailableV2]（唤醒是 best-effort 通知，不得因可选字段异常丢弃唤醒）。
 */
fun parseInboxAvailableV2Event(
    payload: String,
    json: Json = defaultInboxAvailableV2Json,
): WebSocketEvent {
    if (payload.isBlank()) return WebSocketEvent.InboxAvailableV2
    val pts = runCatching {
        json.decodeFromString(IncomingInboxAvailableV2.serializer(), payload).pts
    }.getOrNull()
    return if (pts != null && pts >= 0L) {
        WebSocketEvent.InboxAvailableV2WithPts(pts)
    } else {
        WebSocketEvent.InboxAvailableV2
    }
}

@Serializable
data class TypingPayload(val userId: String, val chatId: String, val isTyping: Boolean)

@Serializable
data class AdminBroadcastPayload(
    val title: String = "System",
    val text: String = "",
    val actorId: String = "",
    val ts: Long = 0L
)

@Serializable
data class IncomingUserStatus(
    val userId: String,
    val isOnline: Boolean,
    val lastSeen: Long = 0,
    val onlineRevoked: Boolean = false,
    val statusRevoked: Boolean = false
)

@Serializable
data class IncomingSignaling(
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
)

@Serializable
data class IncomingServerError(
    val error: String = "",
    val code: String? = null,
    val retryAfterSeconds: Long? = null,
)

@Serializable
data class IncomingPostDeleted(val postId: String)

@Serializable
data class IncomingPostCommentsChanged(val postId: String)

@Serializable
data class IncomingStoriesChanged(val authorId: String)

@Serializable
data class IncomingChatTopicsChanged(val chatId: String)

@Serializable
data class IncomingChatTopicReadChanged(
    val chatId: String,
    val topicId: String,
    val lastReadMessageId: String? = null,
    val lastReadTimestampMs: Long = 0L,
    val markedUnread: Boolean = false,
    val unreadCount: Int = 0,
    val firstUnreadMessageId: String? = null,
    val updatedAtMs: Long = 0L,
)

@Serializable
data class IncomingPinnedMessagesUpdated(
    val chatId: String,
    val actorId: String = "",
    val pins: List<PinnedMessageDto> = emptyList()
)

@Serializable
data class IncomingDisappearingMessagesUpdated(
    val chatId: String,
    val seconds: Int = 0,
    val updatedAt: Long = 0
)

@Serializable
data class IncomingTyping(val userId: String, val chatId: String, val isTyping: Boolean)

@Serializable
data class IncomingFriendRequestEvent(
    val action: String,
    val request: FriendRequestDto
)

@Serializable
data class IncomingGroupInviteEvent(
    val action: String,
    val invite: GroupInvitationDto
)

@Serializable
data class IncomingGroupRevisionChanged(
    val chatId: String,
    val memberRevision: Long,
    val reason: String,
    val actorId: String? = null,
    val targetUserId: String? = null
)

@Serializable
data class PinnedMessageDto(
    val chatId: String,
    val messageId: String,
    val pinnedBy: String,
    val pinnedAt: Long
)
