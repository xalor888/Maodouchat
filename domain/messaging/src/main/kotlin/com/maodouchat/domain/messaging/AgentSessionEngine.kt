package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentToolArgs
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.AgentToolHostPolicy
import com.maodouchat.domain.messaging.AgentToolPolicy
import com.maodouchat.domain.messaging.AgentToolPreview
import com.maodouchat.domain.messaging.AgentTurnEvent
import com.maodouchat.domain.messaging.AgentTurnMessagePolicy
import com.maodouchat.domain.messaging.AgentTurnMessages
import com.maodouchat.domain.messaging.AiPromptSafetyPolicy
import com.maodouchat.domain.messaging.Approval
import com.maodouchat.domain.messaging.LocalAiCompletion
import com.maodouchat.domain.messaging.LocalAiProvider
import com.maodouchat.domain.messaging.PendingAgentApproval
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch

// 轮次执行器：消息装配走 AgentTurnMessages，文本直连走 AgentTextCompletion。
class AgentSessionEngine(
    private val complete: suspend (
        LocalAiProvider,
        List<AgentChatMessage>,
        List<Map<String, Any?>>?,
        ((String) -> Unit)?
    ) -> LocalAiCompletion,
    private val executeTool: suspend (String, String) -> String
) {
    fun runTurn(
        provider: LocalAiProvider,
        history: List<AgentChatMessage>,
        userText: String,
        styleHint: String?,
        approvedCall: AgentToolCall? = null
    ): Flow<AgentTurnEvent> = channelFlow<AgentTurnEvent> {
        val working = AgentTurnMessages.base(provider, history, userText, styleHint)
        if (approvedCall != null) {
            send(AgentTurnMessages.prefillApprovedCall(working, approvedCall, executeTool))
        }
        var rounds = 0
        while (rounds < AgentToolPolicy.MAX_TOOL_ROUNDS) {
            rounds++
            val result = callModel(
                provider, working.toList(), AgentToolPolicy.openaiToolsJson()
            )
            when (result) {
                is LocalAiCompletion.Error -> {
                    send(AgentTurnEvent.Failed(result.message))
                    return@channelFlow
                }
                is LocalAiCompletion.Text -> {
                    val text = AiPromptSafetyPolicy.annotateIfPrivilegedHallucination(
                        result.content.trim(),
                        AgentTurnMessagePolicy.PRIVILEGED_HALLUCINATION_NOTE
                    )
                    send(AgentTurnEvent.AssistantFinal(text))
                    return@channelFlow
                }
                is LocalAiCompletion.Tools -> {
                    working += AgentChatMessage(
                        role = "assistant",
                        content = result.content,
                        toolCalls = result.calls
                    )
                    for (call in result.calls) {
                        val spec = AgentToolPolicy.toolByName(call.name)
                        if (spec == null) {
                            working += AgentChatMessage(
                                role = "tool",
                                content = AgentTurnMessagePolicy.unknownTool(call.name),
                                toolCallId = call.id,
                                toolName = call.name
                            )
                            continue
                        }
                        val args = AgentToolArgs.parseArgs(call.argumentsJson)
                        when (AgentToolPolicy.approvalFor(call.name, args)) {
                            Approval.DENY -> {
                                working += AgentChatMessage(
                                    role = "tool",
                                    content = AgentTurnMessagePolicy.TOOL_DENIED,
                                    toolCallId = call.id,
                                    toolName = call.name
                                )
                            }
                            Approval.NEED_USER -> {
                                send(
                                    AgentTurnEvent.NeedsApproval(
                                        PendingAgentApproval(call, AgentToolPreview.preview(call.name, AgentToolArgs.parseArgs(call.argumentsJson)) ?: AgentToolHostPolicy.previewFallback(call.name, call.argumentsJson))
                                    )
                                )
                                return@channelFlow
                            }
                            Approval.ALLOW -> {
                                if (call.name == AgentToolHostPolicy.REWRITE_TOOL_NAME) {
                                    val rewritten = AgentTextCompletion.rewriteViaModel(provider, args, complete)
                                    working += AgentChatMessage(
                                        role = "tool",
                                        content = rewritten,
                                        toolCallId = call.id,
                                        toolName = call.name
                                    )
                                    send(AgentTurnEvent.ToolFinished(call.name, rewritten, call.id))
                                } else {
                                    send(AgentTurnEvent.ToolStarted(call.name))
                                    val toolResult = executeTool(call.name, call.argumentsJson)
                                    working += AgentChatMessage(
                                        role = "tool",
                                        content = toolResult,
                                        toolCallId = call.id,
                                        toolName = call.name
                                    )
                                    send(AgentTurnEvent.ToolFinished(call.name, toolResult, call.id))
                                }
                            }
                        }
                    }
                }
            }
        }
        send(AgentTurnEvent.Failed(AgentTurnMessagePolicy.TOO_MANY_ROUNDS))
    }

    /**
     * 一次模型请求完成一轮：带完整工具表，同时给增量回调。
     * Chat Completions 的 SSE 已拼 tool_calls，带工具也能流式；provider 关闭流或
     * Responses/Anthropic 带工具时由完整层回落整段。
     */
    private suspend fun kotlinx.coroutines.channels.ProducerScope<AgentTurnEvent>.callModel(
        provider: LocalAiProvider,
        working: List<AgentChatMessage>,
        tools: List<Map<String, Any?>>
    ): LocalAiCompletion = coroutineScope {
        val deltas = Channel<String>(Channel.UNLIMITED)
        val consumer = launch {
            for (delta in deltas) {
                send(AgentTurnEvent.TextDelta(delta))
            }
        }
        val result = try {
            complete(provider, working, tools) { delta ->
                if (delta.isNotEmpty()) deltas.trySend(delta)
            }
        } finally {
            deltas.close()
        }
        consumer.join()
        result
    }
}
