package com.maodouchat.data.repository

import com.maodouchat.domain.conversation.LikeQueryPolicy
import com.maodouchat.data.local.dao.UserDao
import com.maodouchat.data.local.entity.toDomain
import com.maodouchat.data.local.entity.toEntity
import com.maodouchat.domain.contacts.UserMergePolicy
import com.maodouchat.core.model.User
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 用户数据仓库
 */
class UserRepository(private val userDao: UserDao) {

    /** 获取所有用户（按名称排序） */
    fun getAllUsers(): Flow<List<User>> =
        userDao.getAllUsers().map { list -> list.map { it.toDomain() } }

    /** 按 ID 获取单个用户（离线回退） */
    suspend fun getUserById(userId: String): User? =
        userDao.getUserById(userId)?.toDomain()

    /** 本地关键字搜索联系人（用于离线回退） */
    suspend fun searchUsers(keyword: String, limit: Int = 50): List<User> {
        val escaped = LikeQueryPolicy.escapeForContains(keyword)
        if (escaped.isBlank()) return emptyList()
        return userDao.searchUsers(escaped, limit).map { it.toDomain() }
    }

    /**
     * 批量插入/更新用户资料。
     * 服务端 UserDto 不含本地备注：若传入 nickname 为空，则保留库中已有备注。
     */
    suspend fun insertUsers(users: List<User>) {
        if (users.isEmpty()) return
        // 权威用户资料同步：在线态与 lastSeen 跟随服务端（离线态可覆盖本地在线态），
        // 空 nickname/avatar/email/status 仍保留本地已有值。
        // 9.213：批量预查替代逐条 getUserById（N+1），分批 500 规避绑定变量上限。
        val existingById = HashMap<String, com.maodouchat.data.local.entity.UserEntity>(users.size)
        users.map { it.id }.chunked(500).forEach { chunk ->
            userDao.getUsersByIds(chunk).forEach { existingById[it.id] = it }
        }
        val merged = users.map { incoming ->
            UserMergePolicy.merge(
                incoming,
                existingById[incoming.id]?.toDomain(),
                authoritative = true,
            ).toEntity()
        }
        userDao.insertUsers(merged)
    }

    /** 给联系人设置本地备注名 */
    suspend fun setNickname(userId: String, nickname: String) =
        userDao.setNickname(userId, nickname.ifBlank { null })

    /** 应用实时在线状态与可见性变更 */
    suspend fun applyRealtimeVisibility(
        userId: String,
        isOnline: Boolean,
        onlineRevoked: Boolean,
        statusRevoked: Boolean,
        updatedAt: Long = System.currentTimeMillis()
    ) {
        userDao.applyRealtimeVisibility(
            userId = userId,
            isOnline = isOnline,
            onlineRevoked = onlineRevoked,
            statusRevoked = statusRevoked,
            updatedAt = updatedAt
        )
    }
}
