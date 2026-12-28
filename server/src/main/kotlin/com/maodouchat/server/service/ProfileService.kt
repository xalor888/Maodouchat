package com.maodouchat.server.service

import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.UserResponse
import com.maodouchat.server.repository.AvatarReplacementResult
import com.maodouchat.server.service.MAX_NAME_LENGTH
import com.maodouchat.server.service.isUniqueViolation
import com.maodouchat.server.service.toPublicUser
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.SqlExpressionBuilder.isNull
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

/**
 * 资料服务：昵称/状态/头像/用户名。
 * 自 `UserRepository` 拆出（B02「拆 ProfileService」），与
 * `CredentialService` / `BlockService` 同构。
 *
 * 事务统一走 [serverTransaction]（`Dispatchers.IO` + 显式绑定 Database）：资料/头像/用户名
 * 在每个客户端的设置页、换头像、抢注用户名时命中，阻塞事务会把 SQL 跑在 Netty 事件循环
 * 线程上，卡住该循环上的全部连接。
 */
class ProfileService {

    suspend fun updateProfile(userId: String, name: String? = null, status: String? = null) {
        serverTransaction {
            val row = Users.selectAll().where { Users.id eq userId }.forUpdate().firstOrNull()
                ?: return@serverTransaction
            if (row[Users.deletedAt] != null) return@serverTransaction
            Users.update({ Users.id eq userId }) {
                name?.trim()?.takeIf { it.isNotBlank() }?.let { value -> it[Users.name] = value.take(MAX_NAME_LENGTH) }
                status?.trim()?.let { value -> it[Users.status] = value.take(MAX_STATUS_LENGTH) }
            }
        }
    }

    suspend fun replaceAvatar(userId: String, avatarUrl: String?): AvatarReplacementResult? = serverTransaction {
        val normalized = avatarUrl?.trim()
        // 非法头像地址返回 null（由路由层 400），不得 require 抛 IllegalArgumentException 变 500
        if (!(normalized == null || isValidAvatarUrl(normalized))) return@serverTransaction null
        val row = Users.selectAll().where { Users.id eq userId }.forUpdate().firstOrNull()
            ?: return@serverTransaction null
        if (row[Users.deletedAt] != null) return@serverTransaction null
        val previousUrl = row[Users.avatar]
        if (previousUrl != normalized) {
            Users.update({ Users.id eq userId }) { it[Users.avatar] = normalized }
        }
        AvatarReplacementResult(previousUrl = previousUrl, currentUrl = normalized)
    }

    suspend fun isCurrentAvatarUrl(avatarUrl: String): Boolean = serverTransaction {
        !Users.selectAll().where { (Users.avatar eq avatarUrl) and Users.deletedAt.isNull() }.empty()
    }

    suspend fun findByUsername(username: String): UserResponse? {
        val clean = normalizeUsernameHandle(username)
        if (clean.isBlank()) return null
        return serverTransaction {
            Users.selectAll().where { (Users.username eq clean) and Users.deletedAt.isNull() }.firstOrNull()
                ?.toPublicUser(anonymous = true)
        }
    }

    suspend fun findIdsByUsernames(usernames: Collection<String>): Map<String, String> {
        val normalized = usernames
            .asSequence()
            .map(::normalizeUsernameHandle)
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
        if (normalized.isEmpty()) return emptyMap()
        return serverTransaction {
            Users.select(Users.id, Users.username)
                .where { (Users.username inList normalized) and Users.deletedAt.isNull() }
                .mapNotNull { row ->
                    row[Users.username]?.lowercase()?.let { handle -> handle to row[Users.id] }
                }
                .toMap()
        }
    }

    /** 设置/更新当前用户的用户名（唯一、小写、去 @ 前缀） */
    suspend fun setUsername(userId: String, username: String): String? {
        val clean = normalizeUsernameHandle(username)
        if (clean.isBlank() || clean.length < 3 || clean.length > 50) return null
        if (!clean.all { it.isLetterOrDigit() || it == '_' || it == '-' }) return null
        return try {
            serverTransaction {
                val existing = Users.selectAll().where { Users.username eq clean }.firstOrNull()
                if (existing != null && existing[Users.id] != userId) return@serverTransaction null
                Users.update({ Users.id eq userId }) {
                    it[Users.username] = clean
                }
                clean
            }
        } catch (error: Exception) {
            // 仅唯一冲突（并发抢注同名）映射「已占用」；DB 故障等不得伪装成冲突静默失败
            if (isUniqueViolation(error)) null else throw error
        }
    }

    private fun normalizeUsernameHandle(raw: String): String =
        raw.trim().lowercase().removePrefix("@")

    /** 清除用户名（设为 null） */
    suspend fun clearUsername(userId: String): Boolean = serverTransaction {
        Users.update({ Users.id eq userId }) { it[Users.username] = null }
        true
    }

    private fun isValidAvatarUrl(value: String): Boolean {
        if (value.length > MAX_AVATAR_LENGTH) return false
        val prefix = "/api/files/avatar/"
        // Allow relative path or absolute URL pointing to this server only.
        return value.startsWith(prefix) ||
            value.startsWith(com.maodouchat.server.config.ServerConfig.baseUrl.trimEnd('/') + prefix)
    }

    private companion object {
        const val MAX_STATUS_LENGTH = 80
        const val MAX_AVATAR_LENGTH = 500
    }
}
