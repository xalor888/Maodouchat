package com.maodouchat.ai.agent

import android.content.Context
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentServiceMessagePolicy
import com.maodouchat.domain.messaging.AgentSessionEngine
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.AgentToolReceiptStore
import com.maodouchat.domain.messaging.AgentTurnEvent
import com.maodouchat.domain.messaging.AgentTurnMessagePolicy
import com.maodouchat.domain.messaging.LocalAiProvider
import com.maodouchat.domain.messaging.PendingAgentApproval
import com.maodouchat.domain.messaging.ToolReceipt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 单轮 Agent 执行器：模型调用、工具回执、事件回填与落盘都在这里。
 *
 * 账号切换由 [MaodouAgentService.resetForAccountChange] 取消本 Job；此外
 * [canContinue] 在每次工具执行、回执读写、事件回填与落盘前复检，旧账号的
 * 在途轮次不能借用新账号令牌继续执行。
 */
internal class MaodouAgentTurnRunner(
    private val appContext: Context,
    private val provider: LocalAiProvider,
    private val approvedCall: AgentToolCall?,
    private val lastUserText: String,
    private val history: List<AgentChatMessage>,
    private val styleHint: String?,
    private val turnSessionId: String?,
    private val turnKey: String,
    private val scope: CoroutineScope,
    private val complete: MaodouAgentService.ModelComplete,
    private val executeTool: suspend (String, String) -> String,
    private val receipts: AgentToolReceiptStore,
    private val appendMessage: (String?, AgentChatMessage) -> Unit,
    private val isCurrentSession: (String?) -> Boolean,
    private val persistQueued: (String?) -> Unit,
    private val persistNow: suspend (String?) -> Unit,
    private val awaitWrites: suspend () -> Unit,
    private val streaming: AgentStreamingBuffer,
    private val onPendingApproval: (PendingAgentApproval) -> Unit,
    private val onBallState: (BallState) -> Unit,
    private val onError: (String) -> Unit,
    private val canContinue: () -> Boolean,
) {

    fun start(): Job = scope.launch {
        try {
            AgentSessionEngine(
                complete = complete,
                executeTool = ::executeToolIfSameOwner,
                receipts = gatedReceipts(),
            ).runTurn(
                provider = provider,
                history = AgentTurnMessagePolicy.dropDuplicateLastUser(history, lastUserText),
                userText = lastUserText,
                styleHint = styleHint,
                approvedCall = approvedCall,
                turnKey = turnKey,
            ).collect { event ->
                withContext(Dispatchers.Main) {
                    requireSameOwner()
                    when (event) {
                        is AgentTurnEvent.TextDelta -> streaming.append(event.text)
                        is AgentTurnEvent.AssistantFinal -> {
                            appendMessage(turnSessionId, AgentChatMessage(role = "assistant", content = event.text))
                            streaming.clear()
                            if (isCurrentSession(turnSessionId)) onBallState(BallState.IDLE)
                            persistNow(turnSessionId)
                        }
                        is AgentTurnEvent.ToolStarted -> Unit
                        is AgentTurnEvent.ToolFinished -> {
                            appendMessage(
                                turnSessionId,
                                AgentChatMessage(
                                    role = "tool",
                                    content = AgentServiceMessagePolicy.toolResultStored(event.result),
                                    toolCallId = event.toolCallId,
                                    toolName = event.name,
                                ),
                            )
                            // 工具回执立刻入队：下一轮模型输出前进程被杀，恢复后也能看到「已执行」。
                            persistQueued(turnSessionId)
                        }
                        is AgentTurnEvent.NeedsApproval -> {
                            streaming.flush()
                            MaodouAgentApprovalPersistence.persist(
                                appContext,
                                event.pending,
                                sessionId = turnSessionId,
                            )
                            if (isCurrentSession(turnSessionId)) {
                                onPendingApproval(event.pending)
                                onBallState(BallState.PENDING_APPROVAL)
                            }
                            // 审批卡之前的工具回执必须一起落盘，否则恢复后上下文断裂。
                            persistQueued(turnSessionId)
                        }
                        is AgentTurnEvent.Failed -> {
                            val partial = streaming.currentText()
                            if (partial.isNotBlank()) {
                                appendMessage(turnSessionId, AgentChatMessage(role = "assistant", content = partial))
                            }
                            streaming.clear()
                            if (isCurrentSession(turnSessionId)) {
                                onError(event.message)
                                onBallState(BallState.IDLE)
                            }
                            persistQueued(turnSessionId)
                        }
                    }
                }
            }
        } finally {
            withContext(NonCancellable) { awaitWrites() }
        }
    }

    private suspend fun executeToolIfSameOwner(name: String, argumentsJson: String): String {
        requireSameOwner()
        val result = executeTool(name, argumentsJson)
        requireSameOwner()
        return result
    }

    private fun gatedReceipts(): AgentToolReceiptStore = object : AgentToolReceiptStore {
        override suspend fun find(turnKey: String, fingerprint: String): ToolReceipt? {
            requireSameOwner()
            return receipts.find(turnKey, fingerprint)
        }

        override suspend fun record(receipt: ToolReceipt) {
            requireSameOwner()
            receipts.record(receipt)
        }

        override suspend fun pendingApprovals(turnKey: String): List<ToolReceipt> {
            requireSameOwner()
            return receipts.pendingApprovals(turnKey)
        }
    }

    private fun requireSameOwner() {
        if (!canContinue()) {
            throw CancellationException("Agent turn belongs to a previous account")
        }
    }
}
