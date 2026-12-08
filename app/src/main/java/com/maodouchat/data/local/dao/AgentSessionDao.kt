package com.maodouchat.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.maodouchat.data.local.entity.AgentSessionEntity
import com.maodouchat.domain.messaging.AgentSessionCodec

@Dao
interface AgentSessionDao {
    @Query("SELECT * FROM agent_sessions WHERE ownerUserId = :ownerUserId ORDER BY sortOrder ASC")
    fun sessionsForOwnerBlocking(ownerUserId: String): List<AgentSessionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAllBlocking(entities: List<AgentSessionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertOneRowBlocking(entity: AgentSessionEntity)

    @Query("SELECT sortOrder FROM agent_sessions WHERE ownerUserId = :ownerUserId AND id = :id")
    fun sortOrderBlocking(ownerUserId: String, id: String): Int?

    @Query("SELECT MAX(sortOrder) FROM agent_sessions WHERE ownerUserId = :ownerUserId")
    fun maxSortOrderBlocking(ownerUserId: String): Int?

    @Query("SELECT COUNT(*) FROM agent_sessions WHERE ownerUserId = :ownerUserId")
    fun countBlocking(ownerUserId: String): Int

    @Query(
        "DELETE FROM agent_sessions WHERE ownerUserId = :ownerUserId AND id NOT IN " +
            "(SELECT id FROM agent_sessions WHERE ownerUserId = :ownerUserId " +
            "ORDER BY sortOrder DESC LIMIT :keep)"
    )
    fun pruneToRecentBlocking(ownerUserId: String, keep: Int): Int

    @Query("DELETE FROM agent_sessions WHERE ownerUserId = :ownerUserId")
    fun deleteForUserBlocking(ownerUserId: String): Int

    @Query("DELETE FROM agent_sessions WHERE ownerUserId = :ownerUserId AND id = :id")
    fun deleteSessionBlocking(ownerUserId: String, id: String): Int

    @Transaction
    fun replaceAllBlocking(ownerUserId: String, entities: List<AgentSessionEntity>) {
        deleteForUserBlocking(ownerUserId)
        if (entities.isNotEmpty()) upsertAllBlocking(entities)
    }

    /**
     * 单会话增量 upsert，不触碰同账号其他会话。
     *
     * `sortOrder` 由库内现状决定：已有行沿用原序号（改内容不改变最近会话顺序）；
     * 新行追加到末尾。写入后按保留上限裁剪最旧的超额行，与全量路径
     * `AgentSessionCodec.retainRecent` 的语义一致。
     */
    @Transaction
    fun upsertOneBlocking(ownerUserId: String, session: AgentSessionEntity) {
        val existingOrder = sortOrderBlocking(ownerUserId, session.id)
        // 新行取 max+1 而不是 count：删过会话后 count 会和现有序号撞车，
        // 撞车会让保留上限裁剪的 ORDER BY 变成不确定顺序。
        val sortOrder = existingOrder ?: ((maxSortOrderBlocking(ownerUserId) ?: -1) + 1)
        upsertOneRowBlocking(session.copy(ownerUserId = ownerUserId, sortOrder = sortOrder))
        // 只有新会话把库存推到上限之外才裁剪；改内容/追加消息不触发全表删除。
        if (existingOrder == null && countBlocking(ownerUserId) > AgentSessionCodec.MAX_STORED_SESSIONS) {
            pruneToRecentBlocking(ownerUserId, AgentSessionCodec.MAX_STORED_SESSIONS)
        }
    }
}
