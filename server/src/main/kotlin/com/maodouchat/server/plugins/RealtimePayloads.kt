package com.maodouchat.server.plugins

import com.maodouchat.server.model.PinnedMessageResponse
import com.maodouchat.server.model.WsMessage
import com.maodouchat.server.repository.UserSyncRepository
import com.maodouchat.server.repository.WsSessionGuard
import com.maodouchat.server.repository.WsSessionVerdict
import io.ktor.websocket.CloseReason
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * WS 复检失败的关闭帧。文案与改造前逐字一致：
 * - access token 到期是可恢复状态 → 1013 TRY_AGAIN_LATER（客户端刷新后重连）；
 * - 注销/封禁/吊销/踢线 → 1008 VIOLATED_POLICY（客户端按永久登出处理）。
 */
internal fun wsCloseReason(guard: WsSessionGuard): CloseReason = when (guard.verdict) {
    WsSessionVerdict.EXPIRED ->
        CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "会话已过期")
    WsSessionVerdict.ACCOUNT_DELETED ->
        CloseReason(CloseReason.Codes.VIOLATED_POLICY, "账号已注销")
    WsSessionVerdict.SUSPENDED ->
        CloseReason(
            CloseReason.Codes.VIOLATED_POLICY,
            wsRestrictionMessage(guard.suspendedUntil, "账号已被临时封禁"),
        )
    else -> CloseReason(CloseReason.Codes.VIOLATED_POLICY, "会话已失效")
}

internal fun wsRestrictionMessage(until: Long, action: String): String =
    restrictionMessage(until, action)

@kotlinx.serialization.Serializable
internal data class PostDeletedPayload(val postId: String)

/** 评论增删改后的轻量刷新信号：只带 postId，不含评论正文。 */
@kotlinx.serialization.Serializable
internal data class PostCommentsChangedPayload(val postId: String)

@kotlinx.serialization.Serializable
internal data class StoriesChangedPayload(val authorId: String)

@kotlinx.serialization.Serializable
internal data class ChatTopicsChangedPayload(val chatId: String)

@kotlinx.serialization.Serializable
internal data class ChatTopicReadChangedPayload(
    val chatId: String,
    val topicId: String,
    val lastReadMessageId: String? = null,
    val lastReadTimestampMs: Long,
    val markedUnread: Boolean,
    val unreadCount: Int,
    val firstUnreadMessageId: String? = null,
    val updatedAtMs: Long,
)

@kotlinx.serialization.Serializable
internal data class UserStatusPayload(
    val userId: String,
    val isOnline: Boolean,
    val lastSeen: Long = 0,
    val onlineRevoked: Boolean = false,
    val statusRevoked: Boolean = false
)

@kotlinx.serialization.Serializable
internal data class OutgoingSignalingPayload(
    val toUserId: String,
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

@kotlinx.serialization.Serializable
internal data class IncomingSignalingPayload(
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

@kotlinx.serialization.Serializable
internal data class TypingPayload(val userId: String, val chatId: String, val isTyping: Boolean)

@kotlinx.serialization.Serializable
internal data class PinnedMessagesUpdatedPayload(
    val chatId: String,
    val actorId: String,
    val pins: List<PinnedMessageResponse>
)

/**
 * `INBOX_AVAILABLE_V2` 唤醒帧载荷字段名常量。
 *
 * 服务端独立构建、不依赖 `core:model`，因此与客户端 `core:model` 中的同名常量
 * `INBOX_AVAILABLE_V2_PTS_FIELD` 保持镜像一致；修改此字段名时必须两端同步。
 */
internal const val INBOX_AVAILABLE_V2_PTS_FIELD = "pts"

/**
 * `INBOX_AVAILABLE_V2` 唤醒帧载荷。
 *
 * - 正常路径携带接收者当前可见最大事件序号：`{"pts":12345}`（来自 `UserSyncRepository.currentPts(userId)`）；
 * - **语义约定（严禁混用）**：此处 `pts` 仅表示「服务端至少已产生到该序号的事件」，**不等于**客户端已消费水位，
 *   客户端不得将其直接传作 `GET /api/v2/sync?since=...` 的起点，也不得写入 `SyncCursorStore`；
 * - 向后兼容：旧客户端忽略未知字段；服务端读取 `pts` 失败时退回 `"{}"`。
 */
@kotlinx.serialization.Serializable
internal data class InboxAvailableV2Payload(
    val pts: Long? = null,
)

/** 构造 `INBOX_AVAILABLE_V2` 唤醒帧 JSON；`pts` 为空或负数时退回旧格式 `"{}"`。 */
internal fun encodeInboxAvailableV2Wakeup(
    json: Json,
    pts: Long?,
): String {
    val payload = if (pts != null && pts >= 0L) {
        json.encodeToString(InboxAvailableV2Payload(pts = pts))
    } else {
        "{}"
    }
    return json.encodeToString(WsMessage("INBOX_AVAILABLE_V2", payload))
}

/**
 * 按收件人分别读取 `pts` 并发送 best-effort `INBOX_AVAILABLE_V2` 唤醒帧。
 *
 * - `pts` 为 per-user 视角，群消息与私聊消息均须对每个收件人独立读取；
 * - 单个收件人的 `pts` 读取失败不得影响消息发送或其他收件人的唤醒（除 [CancellationException] 透传外，
 *   失败时记 warn 日志并退回旧格式 `"{}"`）。
 */
internal suspend fun publishInboxAvailableV2Wakeups(
    recipientUserIds: Iterable<String>,
    json: Json,
    userSyncRepository: UserSyncRepository = UserSyncRepository(),
    publish: suspend (userId: String, message: String) -> Unit = { userId, message ->
        LocalRealtimeBus.publish(userId, message)
    },
    currentPtsProvider: suspend (userId: String) -> Long = { userId ->
        userSyncRepository.currentPts(userId)
    },
) {
    recipientUserIds.forEach { recipientId ->
        val pts = try {
            currentPtsProvider(recipientId)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            wsLogger.warn(
                "INBOX_AVAILABLE_V2 pts lookup failed for userId={}, falling back to empty payload: {}",
                recipientId,
                error.javaClass.simpleName,
            )
            null
        }
        publish(recipientId, encodeInboxAvailableV2Wakeup(json, pts))
    }
}
