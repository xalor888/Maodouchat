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

    /** 同一工具调用是否已写过某种结算原因（用于拒绝幂等）。 */
    @Query(
        """
        SELECT COUNT(*) FROM agent_tool_audit
        WHERE ownerUserId = :ownerUserId AND chatId = :chatId AND reason = :reason
        """
    )
    fun countByReasonBlocking(ownerUserId: String, chatId: String, reason: String): Int

    @Insert
    fun insertBlocking(row: AgentToolAuditEntity): Long

    /** 删除某个 AI 会话产生的全部审计；旧数据 sessionId 为空，不会被误删。 */
    @Query("DELETE FROM agent_tool_audit WHERE ownerUserId = :ownerUserId AND sessionId = :sessionId")
    fun deleteForSessionBlocking(ownerUserId: String, sessionId: String): Int
}
