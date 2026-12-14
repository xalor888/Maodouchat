package com.maodouchat.ai.agent

import android.content.Context
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.AgentToolReceiptPolicy
import com.maodouchat.domain.messaging.ToolReceipt

/** 拒绝回执台账：只对需要幂等保护的副作用工具落 REJECTED。 */
internal fun recordRejectedReceipt(
    context: Context,
    sessionId: String,
    messages: List<AgentChatMessage>,
    call: AgentToolCall,
) {
    if (!AgentToolReceiptPolicy.requiresReceipt(call.name)) return
    val turnKey = AgentToolReceiptRoomStore.turnKeyFor(sessionId, messages)
    val store = AgentToolReceiptRoomStore(context, LocalAiRoomAccess.ownerUserId(context))
    store.recordBlocking(
        ToolReceipt(
            callId = call.id,
            toolName = call.name,
            argumentsJson = call.argumentsJson,
            result = "",
            state = ToolReceipt.State.REJECTED,
            turnKey = turnKey,
            executedAt = System.currentTimeMillis(),
        )
    )
}
