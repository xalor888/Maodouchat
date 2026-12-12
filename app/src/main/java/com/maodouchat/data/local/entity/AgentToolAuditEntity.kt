package com.maodouchat.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * AI 工具读审计：每次只读工具执行后记一条元数据。
 *
 * 只存 AI 会话 id / 目标会话 id / 工具名 / 时间 / 结果条数，不存消息正文；
 * 按 ownerUserId 隔离，随账号切换自然隔离。写工具不记（审批卡已经覆盖
 * 「执行前/执行后」）。sessionId 让「删除 AI 会话」能级联清掉它产生的审计。
 */
@Entity(
    tableName = "agent_tool_audit",
    indices = [
        Index("ownerUserId"),
        Index("chatId"),
        Index("sessionId"),
        Index("createdAt"),
    ],
)
data class AgentToolAuditEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val ownerUserId: String,
    val toolName: String,
    val chatId: String?,
    val sessionId: String? = null,
    val resultCount: Int,
    val createdAt: Long = System.currentTimeMillis(),
    /** 仅审批结算行使用：rejected / expired；只读审计为 null。 */
    val reason: String? = null,
)
