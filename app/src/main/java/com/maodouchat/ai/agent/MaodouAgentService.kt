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
import com.maodouchat.domain.messaging.AgentFailureRetryPolicy
import com.maodouchat.domain.messaging.AgentRetryState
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
    val pendingApproval = mutableStateOf<PendingAgentApproval?>(null)
    val errorMessage = mutableStateOf<String?>(null)
    /** 最近一次失败是否可重试；界面据此决定要不要显示「重试」按钮。 */
    val errorRetryable = mutableStateOf(false)
    val overlayMode = mutableStateOf(AgentOverlayMode.DISABLED)

    private var turnJob: Job? = null
    private var lastUserText: String = ""
    private val retryState = AgentRetryState()

    fun init(context: Context) {
        overlayMode.value = LocalAiProviderStore.overlayMode(context)
        if (sessions.isEmpty()) {
            sessions.clear()
            sessions.addAll(LocalAiProviderStore.loadSessions(context))
            if (sessions.isEmpty()) newSession(context)
            else switchSession(sessions.last().id)
        }
    }

    fun newSession(context: Context) {
        val session = AgentSession(
            id = "s_${UUID.randomUUID()}",
            title = AgentSessionTitlePolicy.DEFAULT_TITLE,
            createdAt = System.currentTimeMillis(),
            messages = emptyList()
        )
        sessions.add(session)
        retryState.onNewSession(session.id)
        switchSession(session.id)
        persist(context)
    }

    fun switchSession(id: String) {
        retryState.onSessionSwitched(id)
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
            failWith(AgentServiceMessagePolicy.AI_NOT_ENABLED)
            return
        }
        val provider = LocalAiProviderStore.activeProvider(context)
        if (provider == null || provider.apiKey.isBlank()) {
            failWith(LocalAiGateway.missingProviderMessage())
            return
        }
        lastUserText = trimmed
        retryState.beginTurn(currentSessionId.value.orEmpty(), trimmed)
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
            failWith(LocalAiGateway.missingProviderMessage())
            return
        }
        retryState.recordApprovedCall(pending.call)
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
        ballState.value = BallState.IDLE
    }

    /**
     * 重试上一轮失败：复用同一条用户消息与同一个待执行工具调用，
     * 不追加新用户消息、不重新生成 callId——副作用工具因此不会被执行第二遍。
     */
    fun retry(context: Context) {
        val provider = LocalAiProviderStore.activeProvider(context)
        if (provider == null || provider.apiKey.isBlank()) {
            failWith(LocalAiGateway.missingProviderMessage())
            return
        }
        // 目标绑定会话：切过会话就没有可重试的一轮，避免把上一轮塞进当前会话。
        val target = retryState.current(currentSessionId.value) ?: return
        errorMessage.value = null
        errorRetryable.value = false
        retryState.beginTurn(target.sessionId, target.userText)
        target.approvedCall?.let(retryState::recordApprovedCall)
        runEngine(context, provider, approvedCall = target.approvedCall)
    }

    fun dismissError() {
        errorMessage.value = null
        errorRetryable.value = false
    }

    private fun failWith(message: String) {
        errorMessage.value = message
        errorRetryable.value = AgentFailureRetryPolicy.classify(message).retryable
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
        errorRetryable.value = false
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
                                toolName = event.name
                            )
                        )
                    }
                    is AgentTurnEvent.NeedsApproval -> {
                        pendingApproval.value = event.pending
                        ballState.value = BallState.PENDING_APPROVAL
                    }
                    is AgentTurnEvent.Failed -> {
                        failWith(event.message)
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
