package com.maodouchat.ai.agent

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import com.maodouchat.MaodouchatApp
import com.maodouchat.ai.AiPrivacyPreferences
import com.maodouchat.domain.messaging.AgentErrorPresentationPolicy
import com.maodouchat.domain.messaging.AgentInboxExtractPolicy
import com.maodouchat.domain.messaging.InboxExtractItem
import com.maodouchat.domain.messaging.InboxExtractParse
import com.maodouchat.domain.messaging.InboxExtractSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「@我 / 问题 / 时间约定」提取的一次性状态机。
 *
 * 取数与未读摘要共用 `AgentInboxReads`（范围 / 预算 / 审计），模型只挑行与抄时间原文，
 * 正文与时间解析都在本地完成。勾选状态按账号持久化到本地偏好（见 `MaodouInboxHandledStore`），
 * 不写库、不写日志，也不额外存消息明文。
 */
object MaodouInboxExtract {

    sealed interface State {
        data object Idle : State
        data object Loading : State

        /** 没有未读，或未读里没有可提取的文本/命中项。 */
        data object Empty : State

        /** 有未读，但没有任何可读文本（纯图片/表情/文件）。 */
        data class NoText(val totalUnread: Int) : State

        data class Failed(
            val kind: AgentErrorPresentationPolicy.Kind,
            val scopeUnavailable: Boolean = false,
        ) : State

        data class Ready(
            val items: List<InboxExtractItem>,
            val totalUnread: Int,
            val includedMessages: Int,
            val truncated: Boolean,
        ) : State
    }

    val state = mutableStateOf<State>(State.Idle)

    /** 已勾掉的事项 key；进程重建后由 [restoreHandled] 从本地偏好恢复。 */
    val handled = mutableStateOf<Set<String>>(emptySet())

    private var job: Job? = null
    private var generation = 0

    fun open(context: Context) {
        restoreHandled(context)
        if (state.value is State.Loading) return
        generate(context)
    }

    fun retry(context: Context) {
        generate(context)
    }

    fun close() {
        generation++
        job?.cancel()
        job = null
        state.value = State.Idle
    }

    fun toggleHandled(context: Context, key: String) {
        if (key.isBlank()) return
        handled.value = MaodouInboxHandledStore.toggle(context.applicationContext, key)
    }

    /** 从本地偏好恢复当前账号的勾选；没有登录态时为空集。 */
    fun restoreHandled(context: Context) {
        handled.value = MaodouInboxHandledStore.load(context.applicationContext)
    }

    /** 进程内状态复位（测试与收件箱关闭时用），不碰磁盘。 */
    fun clearHandled() {
        handled.value = emptySet()
    }

    private fun generate(context: Context) {
        generation++
        val generationAtStart = generation
        job?.cancel()
        job = null

        if (!AiPrivacyPreferences.userEnabled(context) || !AiPrivacyPreferences.consentAccepted(context)) {
            state.value = State.Failed(AgentErrorPresentationPolicy.Kind.DISABLED)
            return
        }
        val provider = LocalAiProviderStore.activeProvider(context)
        if (provider == null || provider.apiKey.isBlank()) {
            state.value = State.Failed(AgentErrorPresentationPolicy.Kind.PROVIDER_MISSING)
            return
        }

        state.value = State.Loading
        val appContext = context.applicationContext
        val app = appContext as? MaodouchatApp ?: MaodouchatApp.instance
        job = app.applicationScope.launch {
            val userId = AgentToolPorts.fromApp(app).userId
            when (
                val read = AgentInboxReads.collect(
                    app.database,
                    userId,
                    AgentInboxExtractPolicy.LINE_OVERHEAD_CHARS,
                )
            ) {
                AgentInboxReads.Result.Unavailable -> publish(
                    generationAtStart,
                    State.Failed(AgentErrorPresentationPolicy.Kind.UNKNOWN, scopeUnavailable = true),
                )
                is AgentInboxReads.Result.Ready -> {
                    val snapshot = read.snapshot
                    if (snapshot.lines.isEmpty()) {
                        publish(
                            generationAtStart,
                            if (snapshot.totalUnread > 0) State.NoText(snapshot.totalUnread) else State.Empty,
                        )
                        return@launch
                    }
                    val sources = snapshot.lines.mapIndexed { index, line ->
                        InboxExtractSource(
                            index = index + 1,
                            chatId = line.chatId,
                            chatTitle = line.chatTitle,
                            sender = line.sender,
                            text = line.text,
                            sentAtMillis = line.sentAtMillis,
                        )
                    }
                    val transcript = sources.joinToString("\n") {
                        AgentInboxExtractPolicy.sourceLine(
                            index = it.index,
                            chatTitle = it.chatTitle,
                            sender = it.sender,
                            text = it.text,
                            sentAtMillis = it.sentAtMillis,
                        )
                    }
                    LocalAiGateway.extractInboxItems(appContext, transcript, snapshot.truncated).fold(
                        onSuccess = { raw ->
                            when (val parsed = AgentInboxExtractPolicy.parse(raw)) {
                                InboxExtractParse.Invalid -> publish(
                                    generationAtStart,
                                    State.Failed(AgentErrorPresentationPolicy.Kind.UPSTREAM),
                                )
                                InboxExtractParse.None -> publish(generationAtStart, State.Empty)
                                is InboxExtractParse.Candidates -> {
                                    val items = AgentInboxExtractPolicy.assemble(sources, parsed.items)
                                    publish(
                                        generationAtStart,
                                        if (items.isEmpty()) {
                                            State.Failed(AgentErrorPresentationPolicy.Kind.UPSTREAM)
                                        } else {
                                            State.Ready(
                                                items = items,
                                                totalUnread = snapshot.totalUnread,
                                                includedMessages = snapshot.includedMessages,
                                                truncated = snapshot.truncated,
                                            )
                                        },
                                    )
                                }
                            }
                        },
                        onFailure = { error ->
                            publish(
                                generationAtStart,
                                State.Failed(AgentErrorPresentationPolicy.classify(error.message)),
                            )
                        },
                    )
                }
            }
        }
    }

    private suspend fun publish(generationAtStart: Int, next: State) {
        withContext(Dispatchers.Main.immediate) {
            if (generation == generationAtStart && state.value !is State.Idle) {
                state.value = next
            }
        }
    }

}
