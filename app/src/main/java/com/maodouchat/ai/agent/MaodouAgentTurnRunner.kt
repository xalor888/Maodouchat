package com.maodouchat.ai.agent

import com.maodouchat.domain.messaging.AgentApprovalToken
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentSessionEngine
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.AgentToolReceiptStore
import com.maodouchat.domain.messaging.AgentTurnEvent
import com.maodouchat.domain.messaging.AgentTurnMessagePolicy
import com.maodouchat.domain.messaging.LocalAiProvider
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
 * [canContinue] 在每次工具执行、回执读写、事件回填前复检，旧账号的在途轮次
 * 不能借用新账号令牌继续执行，也不能把事件写进新账号的会话。
 */
internal class MaodouAgentTurnRunner(
    private val provider: LocalAiProvider,
    private val approvedCall: AgentToolCall?,
    private val approvalToken: AgentApprovalToken?,
    private val lastUserText: String,
    private val history: List<AgentChatMessage>,
    private val styleHint: String?,
    private val turnSessionId: String?,
    private val turnKey: String,
    private val scope: CoroutineScope,
    private val complete: MaodouAgentService.ModelComplete,
    private val executeTool: suspend (String, String) -> String,
    private val receipts: AgentToolReceiptStore,
    private val sink: MaodouAgentEventSink,
    private val awaitWrites: suspend () -> Unit,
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
                approvalToken = approvalToken,
            ).collect { event ->
                withContext(Dispatchers.Main) {
                    requireSameOwner()
                    sink.onEvent(event)
                }
            }
        } finally {
            // turn 收尾前把队列清空：最后一个事件可能只是 ToolFinished/Failed，
            // collect 结束不代表这笔写已经完成。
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
