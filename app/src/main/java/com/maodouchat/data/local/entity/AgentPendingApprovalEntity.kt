package com.maodouchat.data.local.entity

import androidx.room.Entity
import androidx.room.Index

/**
 * 等待用户批准的一行。
 *
 * 只存工具名、参数 JSON、所属 AI 会话与 10 分钟有效期，不存消息正文；
 * 与 `agent_tool_audit` 同一敏感度口径。进程被杀后由恢复路径读回。
 */
@Entity(
    tableName = "agent_pending_approvals",
    primaryKeys = ["ownerUserId", "id"],
    indices = [
        Index("ownerUserId"),
        Index(value = ["ownerUserId", "sessionId"]),
        Index(value = ["ownerUserId", "expiresAt"]),
    ],
)
data class AgentPendingApprovalEntity(
    val id: String,
    val ownerUserId: String,
    val sessionId: String,
    val toolName: String,
    val argsJson: String,
    val createdAt: Long,
    val expiresAt: Long,
)
