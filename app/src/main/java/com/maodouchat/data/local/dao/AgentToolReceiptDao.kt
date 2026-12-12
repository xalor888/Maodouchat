package com.maodouchat.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.maodouchat.data.local.entity.AgentToolReceiptEntity

@Dao
interface AgentToolReceiptDao {
    @Query(
        "SELECT * FROM agent_tool_receipts " +
            "WHERE ownerUserId = :ownerUserId AND turnKey = :turnKey AND fingerprint = :fingerprint"
    )
    fun findBlocking(ownerUserId: String, turnKey: String, fingerprint: String): AgentToolReceiptEntity?

    @Query(
        "SELECT * FROM agent_tool_receipts " +
            "WHERE ownerUserId = :ownerUserId AND turnKey = :turnKey AND state = 'AWAITING_APPROVAL'"
    )
    fun pendingApprovalsBlocking(ownerUserId: String, turnKey: String): List<AgentToolReceiptEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertBlocking(entity: AgentToolReceiptEntity)

    @Query("DELETE FROM agent_tool_receipts WHERE ownerUserId = :ownerUserId AND turnKey = :turnKey")
    fun clearTurnBlocking(ownerUserId: String, turnKey: String): Int
}
