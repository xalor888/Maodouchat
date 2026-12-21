package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AiWritingStylePolicy
import com.maodouchat.domain.messaging.Snapshot
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentCompletionResultPolicy
import com.maodouchat.domain.messaging.AgentCompletionTextPolicy
import com.maodouchat.domain.messaging.AgentTextTaskPolicy
import com.maodouchat.domain.messaging.LocalAiCompletion
import com.maodouchat.domain.messaging.LocalAiProvider
import com.maodouchat.domain.messaging.normalizeAiRewriteMode
import okhttp3.OkHttpClient

// 单轮文本直连调用：改写/翻译/摘要等走这里，不经过工具轮次。
object AgentTextCompletion {
    // K2 后端 bug：suspend 函数的函数类型默认参数（lambda 或函数引用都会）
    // 在 IR lowering 抛 "has no continuation"，所以默认实现改走重载显式传入。
    suspend fun completeText(
        provider: LocalAiProvider,
        instruction: String,
        userContent: String,
        onDelta: ((String) -> Unit)? = null,
        maxContentChars: Int = AgentCompletionTextPolicy.MAX_USER_CONTENT_CHARS,
        complete: suspend (
            LocalAiProvider,
            List<AgentChatMessage>,
            List<Map<String, Any?>>?,
            ((String) -> Unit)?
        ) -> LocalAiCompletion
    ): Result<String> {
        val messages = listOf(
            AgentChatMessage(role = "system", content = instruction),
            AgentChatMessage(
                role = "user",
                content = AgentCompletionTextPolicy.capUserContent(userContent, maxContentChars)
            )
        )
        return AgentCompletionResultPolicy.toResult(complete(provider, messages, null, onDelta))
    }

    suspend fun completeText(
        provider: LocalAiProvider,
        instruction: String,
        userContent: String,
        onDelta: ((String) -> Unit)? = null,
        maxContentChars: Int = AgentCompletionTextPolicy.MAX_USER_CONTENT_CHARS,
        httpClient: OkHttpClient
    ): Result<String> {
        val messages = listOf(
            AgentChatMessage(role = "system", content = instruction),
            AgentChatMessage(
                role = "user",
                content = AgentCompletionTextPolicy.capUserContent(userContent, maxContentChars)
            )
        )
        return AgentCompletionResultPolicy.toResult(
            OpenAiCompatClient.complete(provider, messages, null, onDelta, httpClient)
        )
    }

    suspend fun rewriteViaModel(
        provider: LocalAiProvider,
        args: Map<String, String>,
        complete: suspend (
            LocalAiProvider,
            List<AgentChatMessage>,
            List<Map<String, Any?>>?,
            ((String) -> Unit)?
        ) -> LocalAiCompletion
    ): String {
        val text = args["text"].orEmpty()
        if (text.isBlank()) return AgentCompletionResultPolicy.blankTextError()
        val mode = normalizeAiRewriteMode(args["mode"])
        return completeText(
            provider = provider,
            instruction = AgentTextTaskPolicy.rewriteBaseInstruction(mode, args["targetLanguage"]),
            userContent = text,
            onDelta = null,
            complete = complete,
        ).getOrElse { it.message ?: AgentCompletionResultPolicy.rewriteFailedFallback() }
    }

    fun styleHintFrom(snapshot: Snapshot): String? =
        AiWritingStylePolicy.rewriteStyleHint(snapshot)
}
