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
    val pendingApproval = mutableStateOf<PendingAgentApproval?>(null)
    val errorMessage = mutableStateOf<String?>(null)
    val overlayMode = mutableStateOf(AgentOverlayMode.DISABLED)

    private var turnJob: Job? = null
    private var lastUserText: String = ""

    /**
     * 流式文本、待审批、运行态都按会话分桶。
     *
     * 之前它们是全局单值：在 A 里发问后切到 B，A 的 turnJob 继续往 B 的列表写 token
     * 和最终回复，既串台又把 A 的内容并进 B。现在每个事件都带着自己的 turnSessionId。
     */
    private val streamingBySession = mutableMapOf<String, String>()
    private val pendingBySession = mutableMapOf<String, PendingAgentApproval>()
    private val errorBySession = mutableMapOf<String, String>()
    private val runningSessions = mutableSetOf<String>()

    /** 测试用：清空按会话分桶的临时态，避免用例之间互相污染。 */
    internal fun resetSessionScopedState() {
        streamingBySession.clear()
        pendingBySession.clear()
        errorBySession.clear()
        runningSessions.clear()
    }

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
        switchSession(session.id)
        persist(context)
    }

    fun switchSession(id: String) {
        currentSessionId.value = id
        messages.clear()
        messages.addAll(sessions.firstOrNull { it.id == id }?.messages.orEmpty())
        pendingApproval.value = pendingBySession[id]
        streamingText.value = streamingBySession[id].orEmpty()
        errorMessage.value = errorBySession[id]
        ballState.value = when {
            id in runningSessions -> BallState.RUNNING
            pendingApproval.value != null -> BallState.PENDING_APPROVAL
            else -> BallState.IDLE
        }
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
        currentSessionId.value?.let { pendingBySession.remove(it) }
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
        currentSessionId.value?.let {
            pendingBySession.remove(it)
            runningSessions.remove(it)
        }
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
        val id = currentSessionId.value.orEmpty()
        runningSessions.remove(id)
        pendingBySession.remove(id)
        streamingBySession.remove(id)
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
        val turnSessionId = currentSessionId.value.orEmpty()
        if (turnSessionId.isNotBlank()) {
            runningSessions.add(turnSessionId)
            errorBySession.remove(turnSessionId)
        }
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
                    applyTurnEvent(context, turnSessionId, event)
                }
            }
        }
    }

    /**
     * 一轮事件只回填到发起它的会话：用户中途切走时，token 累计进那个会话的流式缓冲，
     * 终稿与工具结果写进那个会话的 messages，界面（当前会话的 `messages`/`streamingText`）
     * 一概不动。切回来时 [switchSession] 会把缓冲还原。
     */
    internal fun applyTurnEvent(context: Context, turnSessionId: String, event: AgentTurnEvent) {
        val isOpen = currentSessionId.value == turnSessionId
        when (event) {
            is AgentTurnEvent.TextDelta -> {
                val buffered = streamingBySession.getOrDefault(turnSessionId, "") + event.text
                streamingBySession[turnSessionId] = buffered
                if (isOpen) streamingText.value = buffered
            }
            is AgentTurnEvent.AssistantFinal -> {
                appendToSession(turnSessionId, AgentChatMessage(role = "assistant", content = event.text))
                streamingBySession.remove(turnSessionId)
                runningSessions.remove(turnSessionId)
                if (isOpen) {
                    streamingText.value = ""
                    ballState.value = BallState.IDLE
                }
                persist(context)
            }
            is AgentTurnEvent.ToolStarted -> Unit
            is AgentTurnEvent.ToolFinished -> {
                appendToSession(
                    turnSessionId,
                    AgentChatMessage(
                        role = "tool",
                        content = AgentServiceMessagePolicy.toolResultStored(event.result),
                        toolName = event.name
                    )
                )
            }
            is AgentTurnEvent.NeedsApproval -> {
                pendingBySession[turnSessionId] = event.pending
                if (isOpen) {
                    pendingApproval.value = event.pending
                    ballState.value = BallState.PENDING_APPROVAL
                }
            }
            is AgentTurnEvent.Failed -> {
                runningSessions.remove(turnSessionId)
                errorBySession[turnSessionId] = event.message
                if (isOpen) {
                    errorMessage.value = event.message
                    ballState.value = BallState.IDLE
                }
            }
        }
    }

    /** 事件按会话落库：当前会话直接改 `messages`，后台会话改它自己的 `messages` 快照。 */
    private fun appendToSession(sessionId: String, message: AgentChatMessage) {
        if (sessionId.isBlank()) return
        if (currentSessionId.value == sessionId) {
            messages.add(message)
            return
        }
        val idx = sessions.indexOfFirst { it.id == sessionId }
        if (idx < 0) return
        val updated = sessions[idx].messages + message
        sessions[idx] = sessions[idx].copy(
            title = AgentSessionTitlePolicy.deriveTitle(updated, sessions[idx].title),
            messages = updated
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
