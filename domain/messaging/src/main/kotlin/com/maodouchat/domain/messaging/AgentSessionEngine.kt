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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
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
        approvedCall: AgentToolCall? = null,
        streamFinalAnswer: Boolean = true,
    ): Flow<AgentTurnEvent> = flow {
        val working = AgentTurnMessages.base(provider, history, userText, styleHint)
        if (approvedCall != null) {
            emit(AgentTurnMessages.prefillApprovedCall(working, approvedCall, executeTool))
        }
        var rounds = 0
        while (rounds < AgentToolPolicy.MAX_TOOL_ROUNDS) {
            rounds++
            when (
                val result = complete(
                    provider,
                    working,
                    AgentToolPolicy.openaiToolsJson(),
                    null
                )
            ) {
                is LocalAiCompletion.Error -> {
                    emit(AgentTurnEvent.Failed(result.message))
                    return@flow
                }
                is LocalAiCompletion.Text -> {
                    val finalContent = streamFinalContent(provider, working, result.content, streamFinalAnswer)
                    val text = AiPromptSafetyPolicy.annotateIfPrivilegedHallucination(
                        finalContent.trim(),
                        AgentTurnMessagePolicy.PRIVILEGED_HALLUCINATION_NOTE
                    )
                    emit(AgentTurnEvent.AssistantFinal(text))
                    return@flow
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
                                emit(
                                    AgentTurnEvent.NeedsApproval(
                                        PendingAgentApproval(call, AgentToolPreview.preview(call.name, AgentToolArgs.parseArgs(call.argumentsJson)) ?: AgentToolHostPolicy.previewFallback(call.name, call.argumentsJson))
                                    )
                                )
                                return@flow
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
                                    emit(AgentTurnEvent.ToolFinished(call.name, rewritten, call.id))
                                } else {
                                    emit(AgentTurnEvent.ToolStarted(call.name))
                                    val toolResult = executeTool(call.name, call.argumentsJson)
                                    working += AgentChatMessage(
                                        role = "tool",
                                        content = toolResult,
                                        toolCallId = call.id,
                                        toolName = call.name
                                    )
                                    emit(AgentTurnEvent.ToolFinished(call.name, toolResult, call.id))
                                }
                            }
                        }
                    }
                }
            }
        }
        emit(AgentTurnEvent.Failed(AgentTurnMessagePolicy.TOO_MANY_ROUNDS))
    }

    /**
     * 工具轮与 SSE 互斥：[LocalAiSseCodec.parseSseChat] 只解析 content/reasoning，
     * 不解析 `tool_calls`，所以带工具的轮次必须整段返回。模型决定直接回答（返回整段文本）
     * 后，再发一次不带工具的请求拿最终答案并转发增量；最终流失败时回落到已拿到的整段答案。
     * 代价是每次文本回答会多一次模型请求：首轮必须带工具以便模型能调工具，而 SSE 又不能
     * 与工具同流，所以最终答案只能在不带工具的第二次请求里拿增量。
     */
    private suspend fun FlowCollector<AgentTurnEvent>.streamFinalContent(
        provider: LocalAiProvider,
        working: List<AgentChatMessage>,
        draft: String,
        streamFinalAnswer: Boolean,
    ): String {
        if (!streamFinalAnswer || !provider.stream) return draft
        return coroutineScope {
            val deltas = Channel<String>(Channel.UNLIMITED)
            var streamed: LocalAiCompletion? = null
            var streamError: Throwable? = null
            val producer = launch {
                try {
                    streamed = complete(provider, working, null) { delta ->
                        if (delta.isNotEmpty()) deltas.trySend(delta)
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    streamError = error
                } finally {
                    deltas.close()
                }
            }
            for (delta in deltas) {
                emit(AgentTurnEvent.TextDelta(delta))
            }
            producer.join()
            streamError?.let { throw it }
            when (val result = streamed) {
                is LocalAiCompletion.Text -> result.content.ifBlank { draft }
                is LocalAiCompletion.Tools -> result.content.ifBlank { draft }
                is LocalAiCompletion.Error -> draft
                null -> draft
            }
        }
    }
}
