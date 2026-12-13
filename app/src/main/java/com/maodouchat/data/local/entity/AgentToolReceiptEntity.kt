package com.maodouchat.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import com.maodouchat.domain.messaging.AgentToolReceiptPolicy
import com.maodouchat.domain.messaging.ToolReceipt

/**
 * 副作用工具的执行回执（幂等台账）。
 *
 * 主键是 `(ownerUserId, turnKey, fingerprint)`：同一轮里同样的工具 + 同样的参数只会有
 * 一条记录，进程杀掉重启后据此判断「这个动作是否已经发生过」。`callId` 只作追溯用——
 * 重启后模型会生成新的 call id，靠它去重会失效。
 */
@Entity(
    tableName = "agent_tool_receipts",
    primaryKeys = ["ownerUserId", "turnKey", "fingerprint"],
    indices = [
        Index(value = ["ownerUserId"]),
        Index(value = ["ownerUserId", "turnKey"]),
    ],
)
data class AgentToolReceiptEntity(
    val ownerUserId: String,
    val turnKey: String,
    val fingerprint: String,
    val callId: String,
    val toolName: String,
    val argumentsJson: String,
    val result: String,
    val state: String,
    val executedAt: Long,
)

fun ToolReceipt.toEntity(ownerUserId: String): AgentToolReceiptEntity =
    AgentToolReceiptEntity(
        ownerUserId = ownerUserId,
        turnKey = turnKey,
        fingerprint = AgentToolReceiptPolicy.fingerprint(toolName, argumentsJson),
        callId = callId,
        toolName = toolName,
        argumentsJson = argumentsJson,
        result = result,
        state = state.name,
        executedAt = executedAt,
    )

/** 状态列是枚举名原文；未知值按「结果未知」处理，宁可多问一次也不再执行。 */
fun AgentToolReceiptEntity.toModel(): ToolReceipt =
    ToolReceipt(
        callId = callId,
        toolName = toolName,
        argumentsJson = argumentsJson,
        result = result,
        state = runCatching { ToolReceipt.State.valueOf(state) }.getOrDefault(ToolReceipt.State.STARTED),
        turnKey = turnKey,
        executedAt = executedAt,
    )
