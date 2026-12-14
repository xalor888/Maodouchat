package com.maodouchat.ai.agent

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.maodouchat.MaodouchatApp
import com.maodouchat.ai.AiPrivacyPreferences
import com.maodouchat.ai.AiWritingStylePreferences
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentOverlayMode
import com.maodouchat.domain.messaging.AgentServiceMessagePolicy
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentSessionEngine
import com.maodouchat.domain.messaging.AgentSessionTitlePolicy
import com.maodouchat.domain.messaging.AgentTextCompletion
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.AgentToolArgs
import com.maodouchat.domain.messaging.AgentToolHostPolicy
import com.maodouchat.domain.messaging.AgentToolPreview
import com.maodouchat.domain.messaging.AgentToolReceiptPolicy
import com.maodouchat.domain.messaging.ToolReceipt
import com.maodouchat.domain.messaging.AgentTurnEvent
import com.maodouchat.domain.messaging.AgentTurnMessagePolicy
import com.maodouchat.domain.messaging.LocalAiProvider
import com.maodouchat.domain.messaging.OpenAiCompatClient
import com.maodouchat.domain.messaging.PendingAgentApproval
import com.maodouchat.network.HttpClients
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object MaodouAgentService {

    val sessions: SnapshotStateList<AgentSession> = mutableStateListOf()
    val messages: SnapshotStateList<AgentChatMessage> = mutableStateListOf()
    val currentSessionId = mutableStateOf<String?>(null)
    val ballState = mutableStateOf(BallState.IDLE)
    val streamingText = mutableStateOf("")
    val pendingApproval = mutableStateOf<PendingAgentApproval?>(null)
    val errorMessage = mutableStateOf<String?>(null)
    val overlayMode = mutableStateOf(AgentOverlayMode.DISABLED)

    private var turnJob: Job? = null
    private var lastUserText: String = ""

    fun init(context: Context) {
        overlayMode.value = LocalAiProviderStore.overlayMode(context)
        if (sessions.isEmpty()) {
            sessions.clear()
            sessions.addAll(LocalAiProviderStore.loadSessions(context))
            if (sessions.isEmpty()) newSession(context)
            else switchSession(sessions.last().id)
        }
        restorePendingApproval(context)
    }

    fun newSession(context: Context) {
        val session = AgentSession(
            id = "s_${UUID.randomUUID()}",
            title = AgentSessionTitlePolicy.DEFAULT_TITLE,
            createdAt = System.currentTimeMillis(),
            messages = emptyList()
        )
        sessions.add(session)
        switchSession(session.id)
        persist(context)
    }

    fun switchSession(id: String) {
        currentSessionId.value = id
        messages.clear()
        messages.addAll(sessions.firstOrNull { it.id == id }?.messages.orEmpty())
        pendingApproval.value = null
        streamingText.value = ""
        ballState.value = BallState.IDLE
    }

    fun send(context: Context, text: String) {
        val trimmed = text.trim()
        if (trimmed.isBlank()) return
        if (!AiPrivacyPreferences.userEnabled(context) || !AiPrivacyPreferences.consentAccepted(context)) {
            errorMessage.value = AgentServiceMessagePolicy.AI_NOT_ENABLED
            return
        }
        val provider = LocalAiProviderStore.activeProvider(context)
        if (provider == null || provider.apiKey.isBlank()) {
            errorMessage.value = LocalAiGateway.missingProviderMessage()
            return
        }
        lastUserText = trimmed
        messages.add(AgentChatMessage(role = "user", content = trimmed))
        persist(context)
        runEngine(context, provider, approvedCall = null)
    }

    fun approvePending(context: Context) {
        val pending = pendingApproval.value ?: return
        pendingApproval.value = null
        val provider = LocalAiProviderStore.activeProvider(context)
        if (provider == null || provider.apiKey.isBlank()) {
            ballState.value = BallState.IDLE
            errorMessage.value = LocalAiGateway.missingProviderMessage()
            return
        }
        runEngine(context, provider, approvedCall = pending.call)
    }

    fun rejectPending(context: Context) {
        val pending = pendingApproval.value ?: return
        pendingApproval.value = null
        messages.add(
            AgentChatMessage(
                role = "tool",
                content = AgentServiceMessagePolicy.rejectTool(pending.call.name),
                toolCallId = pending.call.id,
                toolName = pending.call.name
            )
        )
        persist(context)
        recordRejected(context, pending.call)
        ballState.value = BallState.IDLE
    }

    fun cancelTurn() {
        turnJob?.cancel()
        turnJob = null
        ballState.value = BallState.IDLE
        pendingApproval.value = null
        streamingText.value = ""
    }

    private fun runEngine(context: Context, provider: LocalAiProvider, approvedCall: AgentToolCall?) {
        turnJob?.cancel()
        ballState.value = BallState.RUNNING
        errorMessage.value = null
        val app = context.applicationContext as? MaodouchatApp ?: MaodouchatApp.instance
        val style = AgentTextCompletion.styleHintFrom(AiWritingStylePreferences.snapshot(context))
        val history = messages.toList().filter { it.role != "system" }
        val sessionId = currentSessionId.value.orEmpty()
        val turnKey = AgentToolReceiptRoomStore.turnKeyFor(sessionId, history)
        val receiptStore = AgentToolReceiptRoomStore(context, LocalAiRoomAccess.ownerUserId(context))
        turnJob = app.applicationScope.launch {
            AgentSessionEngine(
                complete = { p, messages, tools, onDelta ->
                    OpenAiCompatClient.complete(p, messages, tools, onDelta, HttpClients.chatModel(p.clampedTimeoutSeconds().toLong()))
                },
                executeTool = { name, args -> AgentToolHost.execute(name, args) },
                receipts = receiptStore
            ).runTurn(
                provider = provider,
                history = AgentTurnMessagePolicy.dropDuplicateLastUser(history, lastUserText),
                userText = lastUserText,
                styleHint = style,
                approvedCall = approvedCall,
                turnKey = turnKey
            ).collect { event ->
                withContext(Dispatchers.Main) {
                when (event) {
                    is AgentTurnEvent.TextDelta -> streamingText.value += event.text
                    is AgentTurnEvent.AssistantFinal -> {
                        messages.add(AgentChatMessage(role = "assistant", content = event.text))
                        streamingText.value = ""
                        ballState.value = BallState.IDLE
                        persist(context)
                    }
                    is AgentTurnEvent.ToolStarted -> Unit
                    is AgentTurnEvent.ToolFinished -> {
                        messages.add(
                            AgentChatMessage(
                                role = "tool",
                                content = AgentServiceMessagePolicy.toolResultStored(event.result),
                                toolCallId = event.callId.takeIf { it.isNotBlank() },
                                toolName = event.name
                            )
                        )
                        // 工具结果立刻落盘：进程在下一轮完成前被杀，恢复时也能看到「已执行」。
                        persist(context)
                    }
                    is AgentTurnEvent.NeedsApproval -> {
                        pendingApproval.value = event.pending
                        ballState.value = BallState.PENDING_APPROVAL
                    }
                    is AgentTurnEvent.Failed -> {
                        errorMessage.value = event.message
                        ballState.value = BallState.IDLE
                    }
                }
                }
            }
        }
    }

    /**
     * 进程重启后把上次没点掉的审批卡摆回来——否则用户既看不到待确认动作，
     * 会话又已经落盘，只能靠记忆判断「刚才那步到底做没做」。
     */
    private fun restorePendingApproval(context: Context) {
        val sessionId = currentSessionId.value ?: return
        val owner = LocalAiRoomAccess.ownerUserId(context)
        if (owner.isBlank()) return
        val turnKey = AgentToolReceiptRoomStore.turnKey(sessionId, messages.count { it.role == "user" })
        val awaiting = runCatching {
            LocalAiRoomAccess.onDb {
                LocalAiRoomAccess.database(context).agentToolReceiptDao()
                    .pendingApprovalsBlocking(owner, turnKey)
            }
        }.getOrDefault(emptyList())
        val first = awaiting.firstOrNull() ?: return
        pendingApproval.value = PendingAgentApproval(
            call = AgentToolCall(first.callId, first.toolName, first.argumentsJson),
            preview = AgentToolPreview.preview(first.toolName, AgentToolArgs.parseArgs(first.argumentsJson))
                ?: AgentToolHostPolicy.previewFallback(first.toolName, first.argumentsJson)
        )
        lastUserText = messages.lastOrNull { it.role == "user" }?.content.orEmpty()
        ballState.value = BallState.PENDING_APPROVAL
    }

    private fun recordRejected(context: Context, call: AgentToolCall) {
        if (!AgentToolReceiptPolicy.requiresReceipt(call.name)) return
        val sessionId = currentSessionId.value.orEmpty()
        val turnKey = AgentToolReceiptRoomStore.turnKeyFor(sessionId, messages.toList())
        val store = AgentToolReceiptRoomStore(context, LocalAiRoomAccess.ownerUserId(context))
        store.recordBlocking(
            ToolReceipt(
                callId = call.id,
                toolName = call.name,
                argumentsJson = call.argumentsJson,
                result = "",
                state = ToolReceipt.State.REJECTED,
                turnKey = turnKey,
                executedAt = System.currentTimeMillis()
            )
        )
    }

    private fun persist(context: Context) {
        val id = currentSessionId.value ?: return
        val idx = sessions.indexOfFirst { it.id == id }
        if (idx < 0) return
        val title = AgentSessionTitlePolicy.deriveTitle(messages.toList(), sessions[idx].title)
        sessions[idx] = sessions[idx].copy(title = title, messages = messages.toList())
        LocalAiProviderStore.saveSessions(context, sessions.toList())
    }
}
