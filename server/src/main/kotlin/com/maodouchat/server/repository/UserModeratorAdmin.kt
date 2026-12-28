package com.maodouchat.server.repository

import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.isNull
import org.jetbrains.exposed.sql.update



/** 授予/撤销 moderator，写字段 + 审计同一事务（以 update 影响行数为准）。 */
suspend fun UserRepository.setModerator(actorId: String, userId: String, enabled: Boolean): Boolean = serverTransaction {
    val changed = Users.update({ (Users.id eq userId) and Users.deletedAt.isNull() }) {
        it[Users.isModerator] = enabled
    }
    if (changed == 0) return@serverTransaction false
    insertModerationAuditInTx(
        actorId = actorId,
        userId = userId,
        action = if (enabled) "ADMIN_GRANT_MODERATOR" else "ADMIN_REVOKE_MODERATOR",
        detail = "enabled=$enabled",
    )
    true
}



/** 关闭用户 TOTP，写字段 + 审计同一事务。 */
suspend fun UserRepository.disableTotp(actorId: String, userId: String): Boolean = serverTransaction {
    val changed = Users.update({ (Users.id eq userId) and Users.deletedAt.isNull() }) {
        it[Users.totpSecret] = null
        it[Users.totpEnabled] = false
        // 关闭 TOTP 必须同时清空备份恢复码，
        // 否则用户仍可用旧恢复码绕过 TOTP 状态。
        it[Users.totpBackupCodes] = null
    }
    if (changed == 0) return@serverTransaction false
    insertModerationAuditInTx(
        actorId = actorId,
        userId = userId,
        action = "ADMIN_DISABLE_TOTP",
        detail = "admin disabled totp",
    )
    true
}
