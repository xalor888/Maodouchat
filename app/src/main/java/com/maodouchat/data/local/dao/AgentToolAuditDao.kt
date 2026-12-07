package com.maodouchat.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.maodouchat.data.local.entity.AgentToolAuditEntity

@Dao
interface AgentToolAuditDao {
    @Insert
    suspend fun insert(row: AgentToolAuditEntity): Long

    @Query(
        """
        SELECT * FROM agent_tool_audit
        WHERE ownerUserId = :ownerUserId
        ORDER BY createdAt DESC, id DESC
        LIMIT :limit
        """
    )
    suspend fun listRecent(ownerUserId: String, limit: Int): List<AgentToolAuditEntity>

    @Query(
        """
        SELECT * FROM agent_tool_audit
        WHERE ownerUserId = :ownerUserId AND chatId = :chatId
        ORDER BY createdAt DESC, id DESC
        LIMIT :limit
        """
    )
    suspend fun listForChat(ownerUserId: String, chatId: String, limit: Int): List<AgentToolAuditEntity>

    /** 每个账号只保留最近 [keep] 条，避免审计表无限增长。 */
    @Query(
        """
        DELETE FROM agent_tool_audit
        WHERE ownerUserId = :ownerUserId
          AND id NOT IN (
            SELECT id FROM agent_tool_audit
            WHERE ownerUserId = :ownerUserId
            ORDER BY createdAt DESC, id DESC
            LIMIT :keep
          )
        """
    )
    suspend fun pruneOwner(ownerUserId: String, keep: Int): Int

    @Query("DELETE FROM agent_tool_audit WHERE ownerUserId = :ownerUserId")
    suspend fun deleteForUser(ownerUserId: String): Int
}
