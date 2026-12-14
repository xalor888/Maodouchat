package com.maodouchat.ai.agent

import android.content.Context
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentServiceMessagePolicy
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.AgentTranscript
import com.maodouchat.domain.messaging.AgentTurnEvent

/**
 * 一轮事件回填：只写发起它的会话。
 *
 * 用户中途切走时，token 累计进旧会话的流式缓冲，终稿与工具结果写进旧会话的
 * messages，界面（当前会话的 `messages`/`streamingText`）一概不动；切回来时
 * `switchSession` 再从桶里还原。写盘统一走 `MaodouAgentPersistence` 的串行队列。
 */
internal class MaodouAgentEventSink(
    private val service: MaodouAgentService,
    private val context: Context,
    private val turnSessionId: String?,
) {
    private val isOpen: Boolean get() = service.currentSessionId.value == turnSessionId

    suspend fun onEvent(event: AgentTurnEvent) {
        when (event) {
            is AgentTurnEvent.TextDelta -> {
                val id = turnSessionId.orEmpty()
                service.streamingBySession[id] =
                    service.streamingBySession.getOrDefault(id, "") + event.text
                if (isOpen) service.streamingBuffer.append(event.text)
            }
            is AgentTurnEvent.AssistantFinal -> {
                service.turnRouting.append(
                    turnSessionId,
                    AgentChatMessage(role = "assistant", content = event.text),
                )
                turnSessionId?.let {
                    service.streamingBySession.remove(it)
                    service.runningSessions.remove(it)
                }
                service.streamingBuffer.clear()
                if (isOpen) service.ballState.value = BallState.IDLE
                service.persistence.persistSuspendFor(context, turnSessionId)
            }
            is AgentTurnEvent.ToolStarted -> {
                // 审批前就把 assistant(tool_calls) 落盘：暂停/重启后结果行才能配对，
                // 否则回放时是孤立 tool 行，三协议都直接 400。
                val recorded = service.turnRouting.edit(turnSessionId) { rows ->
                    AgentTranscript.toolRequested(
                        rows,
                        AgentToolCall(
                            id = event.callId,
                            name = event.name,
                            argumentsJson = event.argumentsJson,
                        ),
                    )
                }
                if (recorded) service.persistence.persistAsyncFor(context, turnSessionId)
            }
            is AgentTurnEvent.ToolFinished -> {
                val recorded = service.turnRouting.edit(turnSessionId) { rows ->
                    AgentTranscript.toolFinished(
                        rows,
                        name = event.name,
                        result = AgentServiceMessagePolicy.toolResultStored(event.result),
                        callId = event.toolCallId.orEmpty(),
                        argumentsJson = event.argumentsJson,
                    )
                }
                // 工具回执立刻入队：下一轮模型输出前进程被杀，恢复后也能看到「已执行」。
                if (recorded) service.persistence.persistAsyncFor(context, turnSessionId)
            }
            is AgentTurnEvent.NeedsApproval -> {
                service.streamingBuffer.flush()
                turnSessionId?.let { service.pendingBySession[it] = event.pending }
                MaodouAgentApprovalPersistence.persist(
                    context.applicationContext,
                    event.pending,
                    sessionId = turnSessionId,
                )
                if (isOpen) {
                    service.pendingApproval.value = event.pending
                    service.ballState.value = BallState.PENDING_APPROVAL
                }
                // 审批卡之前的工具回执必须一起落盘，否则恢复后上下文断裂。
                service.persistence.persistAsyncFor(context, turnSessionId)
            }
            is AgentTurnEvent.Failed -> {
                turnSessionId?.let {
                    service.runningSessions.remove(it)
                    service.errorBySession[it] = event.message
                    service.streamingBySession.remove(it)
                }
                // 失败前已流式生成的部分文本也算本轮内容：转成 assistant 行再落盘。
                val partial = service.streamingBuffer.currentText()
                if (partial.isNotBlank()) {
                    service.turnRouting.append(
                        turnSessionId,
                        AgentChatMessage(role = "assistant", content = partial),
                    )
                }
                service.streamingBuffer.clear()
                if (isOpen) {
                    service.failWith(event.message)
                    service.ballState.value = BallState.IDLE
                }
                service.persistence.persistAsyncFor(context, turnSessionId)
            }
        }
    }
}
