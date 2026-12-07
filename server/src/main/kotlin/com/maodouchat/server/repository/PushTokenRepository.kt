package com.maodouchat.server.repository

import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.PushTokens
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.service.isUniqueViolation
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

data class PushTokenRecord(
    val userId: String,
    val deviceId: String,
    val token: String,
    val platform: String,
    val timezoneOffsetMinutes: Int,
    val authSessionId: String?,
    val updatedAt: Long = 0L
)

class PushTokenRepository {
    suspend fun register(
        userId: String,
        deviceId: String,
        token: String,
        platform: String,
        timezoneOffsetMinutes: Int,
        authSessionId: String
    ): Boolean {
        // 8.46 修复：FCM token 长度/格式校验——此前任意字符串直接入库（列宽 512），
        // 攻击者可灌大量垃圾 token 占存储，FCM 侧逐个 400 后才被清理。
        val safeToken = token.trim()
        // 与路由 32..512、列宽 varchar(512) 对齐。此前上限 255 会把合法 FCM token
        // 判失败，路由把任意 false 映射成 401「登录会话已被撤销」。
        if (safeToken.length !in 32..512) return false
        if (!safeToken.all { it.isLetterOrDigit() || it == ':' || it == '_' || it == '-' || it == '.' }) {
            return false
        }
        // 并发 token 迁移（不同账号抢同一 FCM token）时 delete+insert 交叉可能撞 token 唯一索引。
        // 8.48 的两段式「事务内 catch 后 delete 重试」在 PG 上是死路：唯一冲突已 abort 整事务，
        // 同事务 DELETE 必 25P02。正确姿势：catch 在事务外，Exposed 回滚后在全新事务重放。
        return try {
            serverTransaction { registerInTransaction(userId, deviceId, safeToken, platform, timezoneOffsetMinutes, authSessionId) }
        } catch (conflict: org.jetbrains.exposed.exceptions.ExposedSQLException) {
            if (!isUniqueViolation(conflict)) throw conflict
            serverTransaction { registerInTransaction(userId, deviceId, safeToken, platform, timezoneOffsetMinutes, authSessionId) }
        }
    }

    private fun registerInTransaction(
        userId: String,
        deviceId: String,
        safeToken: String,
        platform: String,
        timezoneOffsetMinutes: Int,
        authSessionId: String
    ): Boolean {
        val activeSession = AuthSessions.selectAll().where {
            (AuthSessions.id eq authSessionId) and
                (AuthSessions.userId eq userId) and
                AuthSessions.revokedAt.isNull()
        }.forUpdate().firstOrNull()
        if (activeSession == null) return false
        // A Firebase registration token belongs to one app installation. Moving it to
        // another account must remove the previous account mapping first.
        PushTokens.deleteWhere { PushTokens.token eq safeToken }
        val existing = PushTokens.selectAll().where {
            (PushTokens.userId eq userId) and (PushTokens.deviceId eq deviceId)
        }.firstOrNull()
        val now = System.currentTimeMillis()
        if (existing == null) {
            PushTokens.insert {
                it[PushTokens.userId] = userId
                it[PushTokens.deviceId] = deviceId
                it[PushTokens.authSessionId] = authSessionId
                it[PushTokens.token] = safeToken
                it[PushTokens.platform] = platform
                it[PushTokens.timezoneOffsetMinutes] = timezoneOffsetMinutes
                it[PushTokens.updatedAt] = now
            }
        } else {
            PushTokens.update({ (PushTokens.userId eq userId) and (PushTokens.deviceId eq deviceId) }) {
                it[PushTokens.token] = safeToken
                it[PushTokens.authSessionId] = authSessionId
                it[PushTokens.platform] = platform
                it[PushTokens.timezoneOffsetMinutes] = timezoneOffsetMinutes
                it[PushTokens.updatedAt] = now
            }
        }
        return true
    }

    suspend fun getForUser(userId: String): List<PushTokenRecord> = serverTransaction {
        val activeSessionIds = AuthSessions.select(AuthSessions.id).where {
            (AuthSessions.userId eq userId) and AuthSessions.revokedAt.isNull()
        }.map { it[AuthSessions.id] }.toSet()
        PushTokens.selectAll()
            .where { PushTokens.userId eq userId }
            .filter { row -> row[PushTokens.authSessionId]?.let(activeSessionIds::contains) == true }
            .map { it.toPushTokenRecord() }
    }

    /**
     * 8.48 修复 H8：批量获取多用户的活跃推送 token（FCM 批量投递用）。
     * 一次事务内取全部活跃 session 再过滤 token，替代逐用户 getForUser。
     */
    suspend fun getForUsers(userIds: List<String>): Map<String, List<PushTokenRecord>> = serverTransaction {
        if (userIds.isEmpty()) return@serverTransaction emptyMap()
        val activeSessionIds = AuthSessions.select(AuthSessions.id).where {
            (AuthSessions.userId inList userIds) and AuthSessions.revokedAt.isNull()
        }.map { it[AuthSessions.id] }.toSet()
        PushTokens.selectAll()
            .where { PushTokens.userId inList userIds }
            .filter { row -> row[PushTokens.authSessionId]?.let(activeSessionIds::contains) == true }
            .map { it.toPushTokenRecord() }
            .groupBy { it.userId }
    }

    /** 全部注册过推送 token 的用户 id（去重，供系统公告广播等全量推送）。 */
    suspend fun listUserIds(): List<String> = serverTransaction {
        PushTokens.select(PushTokens.userId).distinct().map { it[PushTokens.userId] }
    }

    suspend fun remove(userId: String, deviceId: String) = serverTransaction {
        PushTokens.deleteWhere { (PushTokens.userId eq userId) and (PushTokens.deviceId eq deviceId) }
    }

    suspend fun removeAllForUser(userId: String) = serverTransaction {
        PushTokens.deleteWhere { PushTokens.userId eq userId }
    }

    suspend fun removeForAuthSession(userId: String, authSessionId: String) = serverTransaction {
        PushTokens.deleteWhere {
            (PushTokens.userId eq userId) and (PushTokens.authSessionId eq authSessionId)
        }
    }

    suspend fun removeToken(token: String) = serverTransaction {
        PushTokens.deleteWhere { PushTokens.token eq token }
    }

    private fun ResultRow.toPushTokenRecord() = PushTokenRecord(
        userId = this[PushTokens.userId],
        deviceId = this[PushTokens.deviceId],
        token = this[PushTokens.token],
        platform = this[PushTokens.platform],
        timezoneOffsetMinutes = this[PushTokens.timezoneOffsetMinutes],
        authSessionId = this[PushTokens.authSessionId],
        updatedAt = this[PushTokens.updatedAt]
    )
}
