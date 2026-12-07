package com.maodouchat.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * AI 工具读审计：每次只读工具执行后记一条元数据。
 *
 * 只存会话 id / 工具名 / 时间 / 结果条数，不存消息正文；按 ownerUserId 隔离，
 * 随账号切换自然隔离。写工具不记（审批卡已经覆盖「执行前/执行后」）。
 */
@Entity(
    tableName = "agent_tool_audit",
    indices = [
        Index("ownerUserId"),
        Index("chatId"),
        Index("createdAt"),
    ],
)
data class AgentToolAuditEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val ownerUserId: String,
    val toolName: String,
    val chatId: String?,
    val resultCount: Int,
    val createdAt: Long = System.currentTimeMillis(),
)
