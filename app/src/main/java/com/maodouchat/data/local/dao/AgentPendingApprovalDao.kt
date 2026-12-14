package com.maodouchat.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.maodouchat.data.local.entity.AgentPendingApprovalEntity

@Dao
interface AgentPendingApprovalDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(row: AgentPendingApprovalEntity)

    @Query(
        """
        SELECT * FROM agent_pending_approvals
        WHERE ownerUserId = :ownerUserId AND sessionId = :sessionId AND expiresAt > :now
        ORDER BY createdAt DESC, id DESC
        LIMIT 1
        """
    )
    fun latestActive(ownerUserId: String, sessionId: String, now: Long): AgentPendingApprovalEntity?

    @Query(
        """
        SELECT * FROM agent_pending_approvals
        WHERE ownerUserId = :ownerUserId AND sessionId = :sessionId AND expiresAt <= :now
        ORDER BY createdAt ASC, id ASC
        """
    )
    fun expired(ownerUserId: String, sessionId: String, now: Long): List<AgentPendingApprovalEntity>

    @Query("SELECT * FROM agent_pending_approvals WHERE ownerUserId = :ownerUserId AND id = :id")
    fun byId(ownerUserId: String, id: String): AgentPendingApprovalEntity?

    @Query("DELETE FROM agent_pending_approvals WHERE ownerUserId = :ownerUserId AND id = :id")
    fun deleteById(ownerUserId: String, id: String): Int

    @Query(
        "DELETE FROM agent_pending_approvals WHERE ownerUserId = :ownerUserId AND sessionId = :sessionId"
    )
    fun deleteForSessionBlocking(ownerUserId: String, sessionId: String): Int

    @Query("DELETE FROM agent_pending_approvals WHERE ownerUserId = :ownerUserId")
    fun deleteForUserBlocking(ownerUserId: String): Int

    /** 同一会话只保留最新一张待审批卡；旧行是被新请求取代的，不做审计。 */
    @Transaction
    fun replaceForSession(row: AgentPendingApprovalEntity) {
        deleteForSessionBlocking(row.ownerUserId, row.sessionId)
        insert(row)
    }
}
