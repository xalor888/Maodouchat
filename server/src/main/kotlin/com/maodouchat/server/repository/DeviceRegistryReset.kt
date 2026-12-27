package com.maodouchat.server.repository

import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.DeviceEventSequences
import com.maodouchat.server.db.MessagingV2Envelopes
import com.maodouchat.server.db.PushTokens
import com.maodouchat.server.db.SignalDevices
import com.maodouchat.server.db.SignalKeys
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.service.IdentitySecurityEventPolicy
import com.maodouchat.server.service.IdentitySecurityEventRecorder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

data class ResetDeviceIdentityOutcome(
    /** 被清空的 Signal 设备号（升序）。 */
    val clearedDeviceIds: List<Int>,
    /** 解绑了 signalDeviceId 的 auth session（需踢掉其 WS 连接）。 */
    val detachedSessionIds: Set<String>,
)

/**
 * 显式身份重置（密码/验证码二次确认后调用）。
 *
 * 与 [deleteDeviceAndRevokeSessionsGuarded] 的 `LAST_CONFIRMED` 保护互补而非绕过：
 * 后者防止误删唯一设备导致收不到消息；这里是用户主动放弃旧身份的唯一出路：
 * 清空全部设备/密钥后，下一次 upload 命中 [initialDeviceStatus] 的首设备自确认。
 *
 * auth session 本身保留（当前登录态不中断），只解绑 signalDeviceId，允许重新绑定。
 */
suspend fun DeviceRegistry.resetDeviceIdentity(userId: String): ResetDeviceIdentityOutcome? = serverTransaction {
    Users.selectAll()
        .where { Users.id eq userId }
        .forUpdate()
        .firstOrNull()
        ?: return@serverTransaction null

    val now = System.currentTimeMillis()
    val clearedDeviceIds = (
        SignalDevices.selectAll().where { SignalDevices.userId eq userId }.map { it[SignalDevices.deviceId] } +
            SignalKeys.selectAll().where { SignalKeys.userId eq userId }.map { it[SignalKeys.deviceId] }
        ).distinct().sorted()

    val boundSessionIds = AuthSessions.selectAll().where {
        (AuthSessions.userId eq userId) and AuthSessions.signalDeviceId.isNotNull()
    }.forUpdate().map { it[AuthSessions.id] }.toSet()

    if (boundSessionIds.isNotEmpty()) {
        AuthSessions.update({
            (AuthSessions.userId eq userId) and AuthSessions.signalDeviceId.isNotNull()
        }) {
            it[signalDeviceId] = null
            it[updatedAt] = now
        }
        boundSessionIds.forEach { sessionId ->
            PushTokens.deleteWhere {
                (PushTokens.userId eq userId) and (PushTokens.authSessionId eq sessionId)
            }
        }
    }

    SignalDevices.deleteWhere { SignalDevices.userId eq userId }
    SignalKeys.deleteWhere { SignalKeys.userId eq userId }
    MessagingV2Envelopes.deleteWhere { MessagingV2Envelopes.recipientUserId eq userId }
    clearedDeviceIds.forEach { deviceId ->
        DeviceEventSequences.deleteWhere {
            (DeviceEventSequences.userId eq userId) and (DeviceEventSequences.deviceId eq deviceId)
        }
    }

    IdentitySecurityEventRecorder.recordInTx(
        userId = userId,
        action = IdentitySecurityEventPolicy.ACTION_IDENTITY_RESET,
        detail = IdentitySecurityEventPolicy.resetDetail(clearedDeviceIds.size, boundSessionIds.size),
        nowMs = now,
    )

    ResetDeviceIdentityOutcome(clearedDeviceIds = clearedDeviceIds, detachedSessionIds = boundSessionIds)
}
