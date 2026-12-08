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
    val hasStreaming = mutableStateOf(false)
    val pendingApproval = mutableStateOf<PendingAgentApproval?>(null)
    val errorMessage = mutableStateOf<String?>(null)
    val overlayMode = mutableStateOf(AgentOverlayMode.DISABLED)

    private var turnJob: Job? = null
    private var lastUserText: String = ""
    private val streamingBuffer = AgentStreamingBuffer(
        streamingText = streamingText,
        hasStreaming = hasStreaming,
    )

    fun init(context: Context) {
        overlayMode.value = LocalAiProviderStore.overlayMode(context)
        if (sessions.isEmpty()) {
            sessions.clear()
            sessions.addAll(LocalAiProviderStore.loadSessions(context))
            if (sessions.isEmpty()) newSession(context)
            else switchSession(context, sessions.last().id)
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
        switchSession(context, session.id)
        persist(context)
    }

    fun switchSession(context: Context, id: String) {
        currentSessionId.value = id
        messages.clear()
        messages.addAll(sessions.firstOrNull { it.id == id }?.messages.orEmpty())
        pendingApproval.value = null
        streamingBuffer.clear()
        ballState.value = BallState.IDLE
        restorePendingApproval(context)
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
        if (pending.restoredFromDisk) {
            // 进程重建后原一次性审批凭证已不存在；恢复行只能拒绝，批准必须让用户重发请求。
            errorMessage.value = AgentServiceMessagePolicy.APPROVAL_RESTORED_APPROVE_BLOCKED
            return
        }
        pendingApproval.value = null
        val provider = LocalAiProviderStore.activeProvider(context)
        if (provider == null || provider.apiKey.isBlank()) {
            ballState.value = BallState.IDLE
            errorMessage.value = LocalAiGateway.missingProviderMessage()
            return
        }
        MaodouAgentApprovalPersistence.recordApproved(context, pending)
        runEngine(context, provider, approvedCall = pending.call)
    }

    fun rejectPending(context: Context) {
        val pending = pendingApproval.value ?: return
        pendingApproval.value = null
        MaodouAgentApprovalPersistence.recordRejected(context, pending)
        messages.add(
            AgentChatMessage(
                role = "tool",
                content = AgentServiceMessagePolicy.rejectTool(pending.call.name),
                toolCallId = pending.call.id,
                toolName = pending.call.name
            )
        )
        persist(context)
        ballState.value = BallState.IDLE
    }

    fun cancelTurn() {
        turnJob?.cancel()
        turnJob = null
        ballState.value = BallState.IDLE
        pendingApproval.value = null
        streamingBuffer.clear()
        val sessionId = currentSessionId.value
        val context = appContextOrNull()
        if (sessionId != null && context != null) {
            MaodouAgentApprovalPersistence.clearForSession(context, sessionId)
        }
    }

    private fun appContextOrNull(): Context? =
        runCatching { MaodouchatApp.instance }.getOrNull()

    private fun appOrNull(context: Context): Context = context.applicationContext

    /** 读回本会话未过期审批；参数损坏的行已被丢弃，过期行顺手写 expired 审计。 */
    private fun restorePendingApproval(context: Context) {
        val sessionId = currentSessionId.value ?: return
        MaodouAgentApprovalPersistence.purgeExpired(context, sessionId)
        val restored = MaodouAgentApprovalPersistence.restore(context, sessionId) ?: return
        pendingApproval.value = restored
        ballState.value = BallState.PENDING_APPROVAL
    }

    internal fun onTextDelta(text: String) {
        streamingBuffer.append(text)
    }

    internal fun clearStreaming() {
        streamingBuffer.clear()
    }

    private fun runEngine(context: Context, provider: LocalAiProvider, approvedCall: AgentToolCall?) {
        turnJob?.cancel()
        ballState.value = BallState.RUNNING
        errorMessage.value = null
        val app = context.applicationContext as? MaodouchatApp ?: MaodouchatApp.instance
        val style = AgentTextCompletion.styleHintFrom(AiWritingStylePreferences.snapshot(context))
        val history = messages.toList().filter { it.role != "system" }
        turnJob = app.applicationScope.launch {
            AgentSessionEngine(
                complete = { p, messages, tools, onDelta ->
                    OpenAiCompatClient.complete(p, messages, tools, onDelta, HttpClients.chatModel(p.clampedTimeoutSeconds().toLong()))
                },
                executeTool = { name, args -> AgentToolHost.execute(name, args) }
            ).runTurn(
                provider = provider,
                history = AgentTurnMessagePolicy.dropDuplicateLastUser(history, lastUserText),
                userText = lastUserText,
                styleHint = style,
                approvedCall = approvedCall
            ).collect { event ->
                withContext(Dispatchers.Main) {
                when (event) {
                    is AgentTurnEvent.TextDelta -> streamingBuffer.append(event.text)
                    is AgentTurnEvent.AssistantFinal -> {
                        messages.add(AgentChatMessage(role = "assistant", content = event.text))
                        streamingBuffer.clear()
                        ballState.value = BallState.IDLE
                        persist(context)
                    }
                    is AgentTurnEvent.ToolStarted -> Unit
                    is AgentTurnEvent.ToolFinished -> {
                        messages.add(
                            AgentChatMessage(
                                role = "tool",
                                content = AgentServiceMessagePolicy.toolResultStored(event.result),
                                toolName = event.name
                            )
                        )
                    }
                    is AgentTurnEvent.NeedsApproval -> {
                        streamingBuffer.flush()
                        MaodouAgentApprovalPersistence.persist(appOrNull(context), event.pending)
                        pendingApproval.value = event.pending
                        ballState.value = BallState.PENDING_APPROVAL
                    }
                    is AgentTurnEvent.Failed -> {
                        streamingBuffer.flush()
                        errorMessage.value = event.message
                        ballState.value = BallState.IDLE
                    }
                }
                }
            }
        }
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
