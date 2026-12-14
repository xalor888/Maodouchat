package com.maodouchat.server.service

import com.maodouchat.server.model.SendSignalRequest
import com.maodouchat.server.repository.SignalingMessage
import com.maodouchat.server.repository.SignalingStoreOutcome
import com.maodouchat.server.repository.consumeForUser
import com.maodouchat.server.repository.storeMonotonic
import io.ktor.http.HttpStatusCode

// 通话信令发送/挂断：校验 → 顺序准入（含预检）→ 邀请限流 → 单调落库；终端信令同事务清旧信令并撤销会话级 TURN。
suspend fun CallSignalingService.send(request: SendSignalRequest, fromUserId: String): SendOutcome {
    val rejected = validate(request, fromUserId)
    if (rejected != null) return rejected
    // 预检只用于「旧信令不消耗邀请配额」；真正的准入在 storeMonotonic 的事务内原子完成。
    val stale = rejectIfStale(request, fromUserId)
    if (stale != null) return stale

    if (CallInviteRateLimiter.isInitialInvite(request.type, request.groupId, request.groupInvite)) {
        val key = CallInviteRateLimiter.sessionKey(request.callId, request.groupId, request.toUserId)
        val decision = callInviteRateLimiter.tryAcquire(fromUserId, key)
        if (!decision.allowed) {
            return Rejected(
                HttpStatusCode.TooManyRequests,
                "发起通话过于频繁，请稍后再试",
                "CALL_INVITE_RATE_LIMITED",
                decision.retryAfterSeconds,
            )
        }
    }

    val terminal = isTerminal(request.type)
    val stored = signalingRepository.storeMonotonic(
        fromUserId = fromUserId,
        toUserId = request.toUserId,
        type = request.type,
        payload = request.payload,
        callId = request.callId,
        groupId = request.groupId,
        groupMemberIds = request.groupMemberIds,
        groupInvite = request.groupInvite,
        epoch = request.epoch,
        sequence = request.sequence,
        idempotencyKey = request.idempotencyKey,
        terminal = terminal,
    )
    if (stored is SignalingStoreOutcome.Stale) {
        return Rejected(HttpStatusCode.Conflict, "信令顺序已过期", "CALL_SIGNAL_STALE")
    }
    if (terminal) revokeTurnForCall(request.callId, fromUserId, request.toUserId)
    return Stored(request)
}

suspend fun CallSignalingService.hangUp(request: SendSignalRequest, userId: String): SendOutcome {
    val rejected = validate(request, userId)
    if (rejected != null) return rejected
    val stale = rejectIfStale(request, userId)
    if (stale != null) return stale
    val stored = signalingRepository.storeMonotonic(
        fromUserId = userId,
        toUserId = request.toUserId,
        type = "hang-up",
        payload = request.payload,
        callId = request.callId,
        groupId = request.groupId,
        groupMemberIds = request.groupMemberIds,
        groupInvite = request.groupInvite,
        epoch = request.epoch,
        sequence = request.sequence,
        idempotencyKey = request.idempotencyKey,
        terminal = true,
    )
    if (stored is SignalingStoreOutcome.Stale) {
        return Rejected(HttpStatusCode.Conflict, "信令顺序已过期", "CALL_SIGNAL_STALE")
    }
    revokeTurnForCall(request.callId, userId, request.toUserId)
    return Stored(request.copy(type = "hang-up"))
}

fun CallSignalingService.pending(userId: String, offersOnly: Boolean): List<SignalingMessage> =
    signalingRepository.consumeForUser(userId, offersOnly)

internal fun CallSignalingService.revokeTurnForCall(callId: String, vararg userIds: String) {
    val turn = turnCredentialService ?: return
    if (callId.isBlank()) return
    userIds.forEach { turn.revokeForCall(it, callId) }
}
