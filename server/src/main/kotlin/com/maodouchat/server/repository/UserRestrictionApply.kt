package com.maodouchat.server.repository

import com.maodouchat.server.db.MODERATION_AUDIT_DETAIL_MAX_CHARS
import com.maodouchat.server.db.ModerationAuditLog
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.Column
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.SqlExpressionBuilder.isNull
import org.jetbrains.exposed.sql.update

internal fun insertModerationAuditInTx(
    actorId: String,
    userId: String,
    action: String,
    detail: String,
    maxDetailChars: Int = MODERATION_AUDIT_DETAIL_MAX_CHARS,
    createdAtMs: Long = System.currentTimeMillis(),
) {
    ModerationAuditLog.insert {
        it[ModerationAuditLog.userId] = userId
        it[ModerationAuditLog.action] = action
        it[ModerationAuditLog.detail] = detail.take(maxDetailChars)
        it[ModerationAuditLog.actorId] = actorId
        it[ModerationAuditLog.createdAt] = createdAtMs
    }
}

private suspend fun UserRepository.applyTimedRestriction(
    actorId: String,
    userId: String,
    column: Column<Long>,
    until: Long,
    auditAction: String,
    auditDetail: String,
): Boolean = serverTransaction {
    val changed = Users.update({ (Users.id eq userId) and Users.deletedAt.isNull() }) {
        it[column] = until
    }
    if (changed == 0) return@serverTransaction false
    insertModerationAuditInTx(actorId, userId, auditAction, auditDetail)
    true
}

suspend fun UserRepository.applyUserSuspension(
    actorId: String,
    userId: String,
    until: Long,
    auditDetail: String,
): Boolean = applyTimedRestriction(actorId, userId, Users.suspendedUntil, until, "ADMIN_STATUS_UPDATE", auditDetail)

suspend fun UserRepository.applyUserPostRestriction(
    actorId: String,
    userId: String,
    until: Long,
    auditDetail: String,
): Boolean = applyTimedRestriction(actorId, userId, Users.postRestrictedUntil, until, "ADMIN_POST_RESTRICT", auditDetail)

suspend fun UserRepository.applyUserMessageRestriction(
    actorId: String,
    userId: String,
    until: Long,
    auditDetail: String,
): Boolean = applyTimedRestriction(actorId, userId, Users.messageRestrictedUntil, until, "ADMIN_MESSAGE_RESTRICT", auditDetail)
