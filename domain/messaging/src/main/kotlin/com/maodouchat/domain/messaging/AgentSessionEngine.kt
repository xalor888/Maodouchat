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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout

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
                    val text = AiPromptSafetyPolicy.annotateIfPrivilegedHallucination(
                        result.content.trim(),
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
                    var index = 0
                    while (index < result.calls.size) {
                        val call = result.calls[index]
                        val spec = AgentToolPolicy.toolByName(call.name)
                        if (spec == null) {
                            working += AgentChatMessage(
                                role = "tool",
                                content = AgentTurnMessagePolicy.unknownTool(call.name),
                                toolCallId = call.id,
                                toolName = call.name
                            )
                            index++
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
                                index++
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
                                    emit(AgentTurnEvent.ToolFinished(call.name, rewritten))
                                    index++
                                } else {
                                    // 连续的一段只读工具并发执行：它们互不依赖，串行只是白白等。
                                    // 结果仍按模型给的顺序写回历史，事件也按原序发出，不串位。
                                    val batch = mutableListOf<AgentToolCall>()
                                    var next = index
                                    while (next < result.calls.size) {
                                        val candidate = result.calls[next]
                                        if (candidate.name == AgentToolHostPolicy.REWRITE_TOOL_NAME) break
                                        if (AgentToolPolicy.toolByName(candidate.name) == null) break
                                        val candidateArgs = AgentToolArgs.parseArgs(candidate.argumentsJson)
                                        if (AgentToolPolicy.approvalFor(candidate.name, candidateArgs) != Approval.ALLOW) break
                                        batch += candidate
                                        next++
                                    }
                                    batch.forEach { emit(AgentTurnEvent.ToolStarted(it.name)) }
                                    val results = coroutineScope {
                                        batch.map { batched ->
                                            async { batched to runToolWithTimeout(batched) }
                                        }.awaitAll()
                                    }
                                    results.forEach { (batched, toolResult) ->
                                        working += AgentChatMessage(
                                            role = "tool",
                                            content = toolResult,
                                            toolCallId = batched.id,
                                            toolName = batched.name
                                        )
                                        emit(AgentTurnEvent.ToolFinished(batched.name, toolResult))
                                    }
                                    index = next
                                }
                            }
                        }
                    }
                }
            }
        }
        emit(AgentTurnEvent.Failed(AgentTurnMessagePolicy.TOO_MANY_ROUNDS))
    }

    /** 单个工具带超时执行：超时按普通工具结果回填，挂在原 call id 上，历史链不断。 */
    private suspend fun runToolWithTimeout(call: AgentToolCall): String {
        val millis = AgentToolTimeoutPolicy.timeoutMillis(call.name)
        return try {
            withTimeout(millis) { executeTool(call.name, call.argumentsJson) }
        } catch (timeout: TimeoutCancellationException) {
            AgentToolTimeoutPolicy.timeoutResult(call.name, millis)
        }
    }
}
