package com.maodouchat.server.plugins

import com.maodouchat.server.model.PinnedMessageResponse

import com.maodouchat.server.repository.WsSessionGuard
import com.maodouchat.server.repository.WsSessionVerdict
import io.ktor.websocket.CloseReason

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
