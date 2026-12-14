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
import com.maodouchat.domain.messaging.AgentTranscript
import com.maodouchat.domain.messaging.AgentTurnEvent
import com.maodouchat.domain.messaging.AgentTurnMessagePolicy
import com.maodouchat.domain.messaging.LocalAiCompletion
import com.maodouchat.domain.messaging.LocalAiProvider
import com.maodouchat.domain.messaging.OpenAiCompatClient
import com.maodouchat.domain.messaging.PendingAgentApproval
import com.maodouchat.domain.messaging.ToolReceipt
import com.maodouchat.network.HttpClients
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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
    val expiredApprovalNotice = mutableStateOf(false)
    val errorMessage = mutableStateOf<String?>(null)
    val overlayMode = mutableStateOf(AgentOverlayMode.DISABLED)

    private var turnJob: Job? = null
    private var lastUserText: String = ""

    internal typealias ModelComplete = suspend (
        LocalAiProvider,
        List<AgentChatMessage>,
        List<Map<String, Any?>>?,
        ((String) -> Unit)?
    ) -> LocalAiCompletion

    internal val defaultModelComplete: ModelComplete = { p, messages, tools, onDelta ->
        OpenAiCompatClient.complete(
            p,
            messages,
            tools,
            onDelta,
            HttpClients.chatModel(p.clampedTimeoutSeconds().toLong())
        )
    }

    /** 测试可注入：端到端批准用例用假模型与假工具，不触碰网络。 */
    internal var modelComplete: ModelComplete = defaultModelComplete

    internal val defaultExecuteTool: suspend (String, String) -> String = { name, args ->
        AgentToolHost.execute(name, args)
    }

    internal var executeTool: suspend (String, String) -> String = defaultExecuteTool

    internal val defaultTurnScope: () -> CoroutineScope? = {
        runCatching { MaodouchatApp.instance.applicationScope }.getOrNull()
    }

    internal var turnScope: () -> CoroutineScope? = defaultTurnScope

    /**
     * 会话落盘作用域：默认走应用级 IO scope；测试可注入。
     *
     * 落盘一律经单个消费者协程串行执行——同一会话的多次快照按
     * 入队顺序写，后写的一定更新，不会被旧快照反超覆盖。
     */
    internal val defaultPersistScope: () -> CoroutineScope? = {
        runCatching { MaodouchatApp.instance.applicationScope }.getOrNull()
    }
    internal var persistScope: () -> CoroutineScope? = defaultPersistScope

    private val writeQueue = AgentSessionWriteQueue(
        scopeProvider = { persistScope() },
        writer = { appContext, session -> LocalAiProviderStore.saveSession(appContext, session) },
        replaceAllWriter = { appContext, allSessions ->
            LocalAiProviderStore.saveSessions(appContext, allSessions)
        },
    )

    private val turnRouting = MaodouAgentTurnRouting(
        sessions = sessions,
        messages = messages,
        currentSessionId = { currentSessionId.value },
    )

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
        persistNewSession(context)
    }

    fun switchSession(context: Context, id: String) {
        currentSessionId.value = id
        messages.clear()
        messages.addAll(sessions.firstOrNull { it.id == id }?.messages.orEmpty())
        pendingApproval.value = null
        expiredApprovalNotice.value = false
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
        persistAsync(context)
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
        settleRejected(context, pending)
        ballState.value = BallState.IDLE
    }

    /**
     * 拒绝的唯一结算入口：内存态与恢复态都走这里。
     *
     * 先删库行（幂等），只有真正删掉一行时才写工具回执并落盘；同一
     * `toolCall.id` 被重复交付/重复点击时不会再产生第二条 `role="tool"`
     * 回执，也不会重复写 `rejected` 审计。过期清理只写 `expired` 审计，
     * 不经过这里，因此不会伪造回执。
     */
    internal fun settleRejected(context: Context, pending: PendingAgentApproval) {
        if (messages.any { it.role == "tool" && it.toolCallId == pending.call.id }) return
        MaodouAgentApprovalPersistence.recordRejected(context, pending)
        recordRejected(context, pending.call)
        AgentTranscript.toolRejected(
            messages,
            pending.call,
            AgentServiceMessagePolicy.rejectTool(pending.call.name)
        )
        persistAsync(context)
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

    /** 提示只出现一次：用户读过（或界面消费掉）就清空，下次打开不再弹。 */
    fun dismissExpiredApprovalNotice() {
        expiredApprovalNotice.value = false
    }

    private fun appContextOrNull(): Context? =
        runCatching { MaodouchatApp.instance }.getOrNull()

    private fun appOrNull(context: Context): Context = context.applicationContext

    /** 读回本会话未过期审批；参数损坏的行已被丢弃，过期行顺手写 expired 审计。 */
    private fun restorePendingApproval(context: Context) {
        val sessionId = currentSessionId.value ?: return
        if (MaodouAgentApprovalPersistence.purgeExpiredNotices(context, sessionId)) {
            expiredApprovalNotice.value = true
        }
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
        // 上一轮若在中途结束，半截流式文本不能带进这一轮；每个 turn 都从空白开始。
        streamingBuffer.clear()
        val app = context.applicationContext as? MaodouchatApp ?: MaodouchatApp.instance
        val style = AgentTextCompletion.styleHintFrom(AiWritingStylePreferences.snapshot(context))
        val history = messages.toList().filter { it.role != "system" }
        val scope = turnScope() ?: app.applicationScope
        val turnSessionId = currentSessionId.value
        val turnKey = AgentToolReceiptRoomStore.turnKeyFor(turnSessionId.orEmpty(), history)
        val receiptStore = AgentToolReceiptRoomStore(context, LocalAiRoomAccess.ownerUserId(context))
        turnJob = scope.launch {
            try {
                AgentSessionEngine(
                    complete = modelComplete,
                    executeTool = executeTool,
                    receipts = receiptStore,
                ).runTurn(
                    provider = provider,
                    history = AgentTurnMessagePolicy.dropDuplicateLastUser(history, lastUserText),
                    userText = lastUserText,
                    styleHint = style,
                    approvedCall = approvedCall,
                    turnKey = turnKey,
                ).collect { event ->
                    withContext(Dispatchers.Main) {
                    when (event) {
                        is AgentTurnEvent.TextDelta -> streamingBuffer.append(event.text)
                        is AgentTurnEvent.AssistantFinal -> {
                            turnRouting.append(turnSessionId, AgentChatMessage(role = "assistant", content = event.text))
                            streamingBuffer.clear()
                            if (currentSessionId.value == turnSessionId) {
                                ballState.value = BallState.IDLE
                            }
                            persistSuspendFor(context, turnSessionId)
                        }
                        is AgentTurnEvent.ToolStarted -> {
                            // 审批前就把 assistant(tool_calls) 落盘：暂停/重启后结果行才能配对，
                            // 否则回放时是孤立 tool 行，三协议都直接 400。
                            val recorded = turnRouting.edit(turnSessionId) { rows ->
                                AgentTranscript.toolRequested(
                                    rows,
                                    AgentToolCall(
                                        id = event.callId,
                                        name = event.name,
                                        argumentsJson = event.argumentsJson,
                                    ),
                                )
                            }
                            if (recorded) persistAsyncFor(context, turnSessionId)
                        }
                        is AgentTurnEvent.ToolFinished -> {
                            val recorded = turnRouting.edit(turnSessionId) { rows ->
                                AgentTranscript.toolFinished(
                                    rows,
                                    name = event.name,
                                    result = AgentServiceMessagePolicy.toolResultStored(event.result),
                                    callId = event.toolCallId.orEmpty(),
                                    argumentsJson = event.argumentsJson,
                                )
                            }
                            // 工具回执立刻入队：下一轮模型输出前进程被杀，恢复后也能看到「已执行」。
                            if (recorded) persistAsyncFor(context, turnSessionId)
                        }
                        is AgentTurnEvent.NeedsApproval -> {
                            streamingBuffer.flush()
                            MaodouAgentApprovalPersistence.persist(
                                appOrNull(context),
                                event.pending,
                                sessionId = turnSessionId,
                            )
                            if (currentSessionId.value == turnSessionId) {
                                pendingApproval.value = event.pending
                                ballState.value = BallState.PENDING_APPROVAL
                            }
                            // 审批卡之前的工具回执必须一起落盘，否则恢复后上下文断裂。
                            persistAsyncFor(context, turnSessionId)
                        }
                        is AgentTurnEvent.Failed -> {
                            // 失败前已流式生成的部分文本也算本轮内容：转成 assistant 行再落盘。
                            val partial = streamingBuffer.currentText()
                            if (partial.isNotBlank()) {
                                turnRouting.append(turnSessionId, AgentChatMessage(role = "assistant", content = partial))
                            }
                            streamingBuffer.clear()
                            if (currentSessionId.value == turnSessionId) {
                                errorMessage.value = event.message
                                ballState.value = BallState.IDLE
                            }
                            persistAsyncFor(context, turnSessionId)
                        }
                    }
                    }
                }
            } finally {
                // turn 收尾前把队列清空：最后一个事件可能只是 ToolFinished/Failed，
                // collect 结束不代表这笔写已经完成。
                withContext(NonCancellable) { writeQueue.awaitIdle() }
            }
        }
    }

    /**
     * 同步拍快照（必须在主线程调用），返回带 `messages` 深拷贝的会话值对象；
     * 之后的磁盘写只认这份快照，不会在写时才读一次可变状态。
     */
    private fun snapshotCurrentSession(): AgentSession? {
        val id = currentSessionId.value ?: return null
        return turnRouting.snapshot(id)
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
                executedAt = System.currentTimeMillis(),
            )
        )
    }

    /** 按会话 id 拍快照：事件属于发起它的 turn，切走后也不能读当前会话的 messages。 */
    private fun snapshotSession(id: String): AgentSession? = turnRouting.snapshot(id)

    /** 非阻塞落盘：调用线程只做内存快照与入队，磁盘写由单消费者在 IO 上串行执行。 */
    internal fun persistAsync(context: Context) {
        val snapshot = snapshotCurrentSession() ?: return
        enqueueWrite(context, snapshot)
    }

    private fun persistAsyncFor(context: Context, turnSessionId: String?) {
        val snapshot = turnSessionId?.let(::snapshotSession) ?: snapshotCurrentSession() ?: return
        enqueueWrite(context, snapshot)
    }

    /** 等待落盘完成的版本：回复结束用，保证本轮结果落库后才算收尾。 */
    internal suspend fun persistSuspend(context: Context) {
        val snapshot = snapshotCurrentSession() ?: return
        enqueueWrite(context, snapshot).await()
    }

    private suspend fun persistSuspendFor(context: Context, turnSessionId: String?) {
        val snapshot = turnSessionId?.let(::snapshotSession) ?: snapshotCurrentSession() ?: return
        enqueueWrite(context, snapshot).await()
    }

    /**
     * 新会话落盘：先按 `retainRecent` 全量重排一次，把最旧的一条裁掉、
     * 序号归一——否则增量插入的第一条会被上限裁剪掉、留下一个序号空洞。
     */
    internal fun persistNewSession(context: Context) {
        val snapshot = snapshotCurrentSession() ?: return
        enqueueWrite(context, snapshot, allSessions = sessions.toList())
    }

    private fun enqueueWrite(
        context: Context,
        session: AgentSession,
        allSessions: List<AgentSession>? = null,
    ): CompletableDeferred<Unit> = writeQueue.enqueue(context, session, allSessions)

    /** 测试用：等待当前已入队的落盘全部完成。 */
    internal suspend fun awaitPendingPersists() = writeQueue.awaitIdle()

    /** 测试用：等待当前轮次协程结束（正常结束、失败或等待审批）。 */
    internal suspend fun awaitTurnForTest() {
        turnJob?.join()
    }

    /** 测试诊断：等待落盘队列排空时挂起了几次；忙等会随毫秒数增长。 */
    internal fun awaitIdleWaitCallsForTest(): Int = writeQueue.idleWaitCallsForTest()

    /** 测试用：拍快照并入队，返回本次写入的完成信号（用于在途写入场景）。 */
    internal fun persistForTest(context: Context): CompletableDeferred<Unit> {
        val snapshot = snapshotCurrentSession()
            ?: return CompletableDeferred<Unit>().also { it.complete(Unit) }
        return enqueueWrite(context, snapshot)
    }

    /** 测试用：清空落盘队列并复位消费者，避免用例之间互相污染。 */
    internal fun resetPersistenceForTest() = writeQueue.reset()

    /**
     * 工具卡片的参数：结果行本身不存参数，从同一 callId 的 assistant 行取。
     * 找不到时返回空串，卡片只展示工具名与结果。
     */
    fun argumentsFor(toolCallId: String?): String {
        if (toolCallId.isNullOrBlank()) return ""
        return messages.lastOrNull { row ->
            row.role == "assistant" && row.toolCalls.any { it.id == toolCallId }
        }?.toolCalls?.firstOrNull { it.id == toolCallId }?.argumentsJson.orEmpty()
    }
}
