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
import com.maodouchat.domain.messaging.Risk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// 轮次执行器：消息装配走 AgentTurnMessages，文本直连走 AgentTextCompletion。
class AgentSessionEngine(
    private val complete: suspend (
        LocalAiProvider,
        List<AgentChatMessage>,
        List<Map<String, Any?>>?,
        ((String) -> Unit)?
    ) -> LocalAiCompletion,
    private val executeTool: suspend (String, String) -> String,
    private val receipts: AgentToolReceiptStore? = null
) {
    fun runTurn(
        provider: LocalAiProvider,
        history: List<AgentChatMessage>,
        userText: String,
        styleHint: String?,
        approvedCall: AgentToolCall? = null,
        /** 轮次标识（会话 + 第几条用户消息）；回执按它分桶，跨轮不误判重复。 */
        turnKey: String = "",
        /** 审批凭证：只有引擎在 NEED_USER 时签发，构造器 internal，直接造引擎绕不过去。 */
        approvalToken: AgentApprovalToken? = null
    ): Flow<AgentTurnEvent> = channelFlow<AgentTurnEvent> {
        // 审批后继续同一轮时，历史末尾已经有那条带 tool_calls 的 assistant 行：
        // 不能再补一条用户消息，也不能再补一条 assistant 行（会撞重复 tool_call id）。
        val working = if (approvedCall != null) {
            AgentTurnMessages.resume(provider, history, styleHint)
        } else {
            AgentTurnMessages.base(provider, history, userText, styleHint)
        }
        if (approvedCall != null) {
            val approval = AgentToolPolicy.approvalFor(
                approvedCall.name,
                AgentToolArgs.parseArgs(approvedCall.argumentsJson)
            )
            // 只读工具本来就不需要审批；写/发送必须有引擎签发、绑定本次调用且未用过的凭证；
            // 目录里不存在的工具始终拒绝（凭证也救不回来）。
            val allowed = when (approval) {
                Approval.ALLOW -> true
                Approval.NEED_USER -> AgentApprovalRegistry.consume(approvalToken, approvedCall)
                Approval.DENY -> {
                    AgentApprovalRegistry.revoke(approvalToken)
                    false
                }
            }
            if (!allowed) {
                send(AgentTurnEvent.Failed(AgentTurnMessagePolicy.APPROVAL_REQUIRED))
                return@channelFlow
            }
            val replayed = replaySideEffect(approvedCall, turnKey)
            if (replayed != null) {
                working += AgentChatMessage(role = "assistant", content = "", toolCalls = listOf(approvedCall))
                working += AgentChatMessage(
                    role = "tool",
                    content = replayed,
                    toolCallId = approvedCall.id,
                    toolName = approvedCall.name
                )
                send(
                    AgentTurnEvent.ToolFinished(
                        approvedCall.name,
                        replayed,
                        approvedCall.id,
                        approvedCall.argumentsJson
                    )
                )
            } else {
                // 台账里没有回执时，再看历史里是否已有同一 callId 的结果：
                // 副作用工具（发消息、加好友…）绝不能因为用户点「重试」再执行一遍。
                val executed = if (AgentToolPolicy.toolByName(approvedCall.name)?.risk != Risk.READ) {
                    AgentFailureRetryPolicy.alreadyExecuted(approvedCall, working)
                } else {
                    null
                }
                if (executed != null) {
                    send(
                        AgentTurnEvent.ToolFinished(
                            approvedCall.name,
                            executed.content,
                            approvedCall.id,
                            approvedCall.argumentsJson
                        )
                    )
                } else {
                    send(
                        AgentTurnMessages.prefillApprovedCall(working, approvedCall) { name, args ->
                            // 已开始执行的副作用工具必须跑完：半途中断会让“消息发没发出去”变成未知。
                            withContext(NonCancellable) {
                                runWithReceipt(approvedCall, name, args, turnKey)
                            }
                        }
                    )
                }
            }
        }
        var rounds = 0
        while (rounds < AgentToolPolicy.MAX_TOOL_ROUNDS) {
            // 停止后不要再发起新一轮模型调用。
            currentCoroutineContext().ensureActive()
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
                    var index = 0
                    while (index < result.calls.size) {
                        val call = result.calls[index]
                        // 重试/重复轮次里模型可能再次要求同一个 callId：已有结果就回放，
                        // 不能对副作用工具再执行一遍（只读工具重跑无副作用，保持原行为）。
                        val replayed = if (AgentToolPolicy.toolByName(call.name)?.risk != Risk.READ) {
                            AgentFailureRetryPolicy.alreadyExecuted(call, working)
                        } else {
                            null
                        }
                        if (replayed != null) {
                            send(
                                AgentTurnEvent.ToolFinished(
                                    call.name,
                                    replayed.content,
                                    call.id,
                                    call.argumentsJson
                                )
                            )
                            index++
                            continue
                        }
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
                        // 恢复/重放时已有回执就直接回放，绝不再执行副作用工具。
                        replaySideEffect(call, turnKey)?.let { replayed ->
                            working += AgentChatMessage(
                                role = "tool",
                                content = replayed,
                                toolCallId = call.id,
                                toolName = call.name
                            )
                            send(
                                AgentTurnEvent.ToolFinished(
                                    call.name,
                                    replayed,
                                    call.id,
                                    call.argumentsJson
                                )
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
                                recordAwaitingApproval(call, turnKey)
                                val token = AgentApprovalRegistry.issue(call)
                                send(
                                    AgentTurnEvent.NeedsApproval(
                                        PendingAgentApproval(
                                            call,
                                            AgentToolPreview.preview(call.name, AgentToolArgs.parseArgs(call.argumentsJson))
                                                ?: AgentToolHostPolicy.previewFallback(call.name, call.argumentsJson),
                                            token = token,
                                        )
                                    )
                                )
                                return@channelFlow
                            }
                            Approval.ALLOW -> {
                                // 停止后不再启动新的副作用工具。
                                currentCoroutineContext().ensureActive()
                                if (call.name == AgentToolHostPolicy.REWRITE_TOOL_NAME) {
                                    val rewritten = AgentTextCompletion.rewriteViaModel(provider, args, complete)
                                    working += AgentChatMessage(
                                        role = "tool",
                                        content = rewritten,
                                        toolCallId = call.id,
                                        toolName = call.name
                                    )
                                    send(
                                        AgentTurnEvent.ToolFinished(
                                            call.name,
                                            rewritten,
                                            call.id,
                                            call.argumentsJson
                                        )
                                    )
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
                                    batch.forEach {
                                        send(AgentTurnEvent.ToolStarted(it.name, it.id, it.argumentsJson))
                                    }
                                    val results = coroutineScope {
                                        batch.map { batched ->
                                            async { batched to runToolWithTimeout(batched, turnKey) }
                                        }.awaitAll()
                                    }
                                    results.forEach { (batched, toolResult) ->
                                        working += AgentChatMessage(
                                            role = "tool",
                                            content = toolResult,
                                            toolCallId = batched.id,
                                            toolName = batched.name
                                        )
                                        send(
                                            AgentTurnEvent.ToolFinished(
                                                batched.name,
                                                toolResult,
                                                batched.id,
                                                batched.argumentsJson
                                            )
                                        )
                                    }
                                    index = next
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
     * 已有回执就直接返回要回填给模型的内容，不执行工具：
     * - COMPLETED：原结果回放；
     * - STARTED：上次执行到一半被杀，结果未知——不能重跑，如实告诉模型去核实。
     * 只读工具与未配置台账时返回 null，走正常执行。
     */
    private suspend fun replaySideEffect(call: AgentToolCall, turnKey: String): String? {
        if (receipts == null || !AgentToolReceiptPolicy.requiresReceipt(call.name)) return null
        val fingerprint = AgentToolReceiptPolicy.fingerprint(call.name, call.argumentsJson)
        return when (val receipt = receipts.find(turnKey, fingerprint)) {
            null -> null
            else -> when (receipt.state) {
                ToolReceipt.State.COMPLETED ->
                    AgentToolReceiptPolicy.replayNote(call.name) + receipt.result
                ToolReceipt.State.STARTED ->
                    AgentToolReceiptPolicy.indeterminate(call.name)
                ToolReceipt.State.REJECTED ->
                    AgentTurnMessagePolicy.TOOL_DENIED
                ToolReceipt.State.AWAITING_APPROVAL -> null
            }
        }
    }

    /** 审批卡弹出时落一条 AWAITING_APPROVAL，进程被杀后恢复会话能重新把卡片摆出来。 */
    private suspend fun recordAwaitingApproval(call: AgentToolCall, turnKey: String) {
        val store = receipts ?: return
        if (!AgentToolReceiptPolicy.requiresReceipt(call.name)) return
        store.record(
            ToolReceipt(
                callId = call.id,
                toolName = call.name,
                argumentsJson = call.argumentsJson,
                result = "",
                state = ToolReceipt.State.AWAITING_APPROVAL,
                turnKey = turnKey,
                executedAt = System.currentTimeMillis()
            )
        )
    }

    /**
     * 副作用工具两段式落台账：执行前认领 STARTED，执行后写 COMPLETED + 结果。
     * 只读工具不写台账（重跑无副作用，回执反而会拿到过期数据）。
     */
    private suspend fun runWithReceipt(
        call: AgentToolCall,
        name: String,
        argumentsJson: String,
        turnKey: String
    ): String {
        val store = receipts
        if (store == null || !AgentToolReceiptPolicy.requiresReceipt(name)) {
            return executeTool(name, argumentsJson)
        }
        store.record(
            ToolReceipt(
                callId = call.id,
                toolName = name,
                argumentsJson = argumentsJson,
                result = "",
                state = ToolReceipt.State.STARTED,
                turnKey = turnKey,
                executedAt = System.currentTimeMillis()
            )
        )
        val result = executeTool(name, argumentsJson)
        store.record(
            ToolReceipt(
                callId = call.id,
                toolName = name,
                argumentsJson = argumentsJson,
                result = result,
                state = ToolReceipt.State.COMPLETED,
                turnKey = turnKey,
                executedAt = System.currentTimeMillis()
            )
        )
        return result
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

    /** 单个工具带超时执行：超时按普通工具结果回填，挂在原 call id 上，历史链不断。 */
    private suspend fun runToolWithTimeout(call: AgentToolCall, turnKey: String): String =
        // 超时仍由 withTimeout 自己取消；NonCancellable 只挡用户的“停止生成”。
        withContext(NonCancellable) {
        val millis = AgentToolTimeoutPolicy.timeoutMillis(call.name)
        try {
            withTimeout(millis) { runWithReceipt(call, call.name, call.argumentsJson, turnKey) }
        } catch (timeout: TimeoutCancellationException) {
            AgentToolTimeoutPolicy.timeoutResult(call.name, millis)
        }
    }
}
