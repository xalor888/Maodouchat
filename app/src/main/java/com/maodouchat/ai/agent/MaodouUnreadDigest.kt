package com.maodouchat.ai.agent

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import com.maodouchat.MaodouchatApp
import com.maodouchat.R
import com.maodouchat.ai.AiPrivacyPreferences
import com.maodouchat.domain.messaging.AgentErrorPresentationPolicy
import com.maodouchat.domain.messaging.AiPromptSafetyPolicy
import com.maodouchat.domain.messaging.UnreadDigestChat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 未读摘要的一次性状态机：入口点一次 → 取数（经 `AgentReadableScopes`）→
 * 单次模型调用 → 结果。明文只存在于这一次调用的输入里，不落会话、不写日志。
 */
object MaodouUnreadDigest {

    sealed interface State {
        data object Idle : State
        data object Loading : State
        data object Empty : State

        /** 有未读，但没有任何可读文本（纯图片/表情/文件）。 */
        data class NoText(val totalUnread: Int) : State

        data class Failed(
            val kind: AgentErrorPresentationPolicy.Kind,
            val scopeUnavailable: Boolean = false,
        ) : State

        data class Ready(
            val summary: String,
            val chats: List<UnreadDigestChat>,
            val totalUnread: Int,
            val includedMessages: Int,
            val truncated: Boolean,
        ) : State
    }

    val state = mutableStateOf<State>(State.Idle)

    private var job: Job? = null
    private var generation = 0

    fun open(context: Context) {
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
            when (val read = AgentUnreadDigestReads.collect(app.database, userId)) {
                AgentUnreadDigestReads.Result.Unavailable -> publish(
                    generationAtStart,
                    State.Failed(AgentErrorPresentationPolicy.Kind.UNKNOWN, scopeUnavailable = true),
                )
                is AgentUnreadDigestReads.Result.Ready -> {
                    val digest = read.digest
                    if (digest.chats.isEmpty()) {
                        publish(
                            generationAtStart,
                            if (digest.totalUnread > 0) State.NoText(digest.totalUnread) else State.Empty,
                        )
                        return@launch
                    }
                    LocalAiGateway.summarizeUnread(
                        appContext,
                        digest.contextMessages,
                        digest.truncated,
                    ).fold(
                        onSuccess = { raw ->
                            val summary = AiPromptSafetyPolicy.annotateIfPrivilegedHallucination(
                                raw.trim().take(MAX_SUMMARY_CHARS),
                                appContext.getString(R.string.chat_ai_privilege_hallucination_disclaimer),
                            )
                            publish(
                                generationAtStart,
                                if (summary.isBlank()) {
                                    State.Failed(AgentErrorPresentationPolicy.Kind.UPSTREAM)
                                } else {
                                    State.Ready(
                                        summary = summary,
                                        chats = digest.chats,
                                        totalUnread = digest.totalUnread,
                                        includedMessages = digest.includedMessages,
                                        truncated = digest.truncated,
                                    )
                                },
                            )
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

    private const val MAX_SUMMARY_CHARS = 3_000
}
