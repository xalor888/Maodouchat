package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentChatStreamPolicy
import com.maodouchat.domain.messaging.AgentModelErrorPolicy
import com.maodouchat.domain.messaging.LocalAiCompletion
import com.maodouchat.domain.messaging.LocalAiProtocol
import com.maodouchat.domain.messaging.LocalAiProtocolCodec
import com.maodouchat.domain.messaging.LocalAiProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

// 对话簇：纯文本聊天 + 工具调用。原 OpenAiCompatClient 的 complete 整体搬入，逻辑逐行不变。
object OpenAiCompatChatClient {

    suspend fun complete(
        provider: LocalAiProvider,
        messages: List<AgentChatMessage>,
        tools: List<Map<String, Any?>>?,
        onDelta: ((String) -> Unit)? = null,
        httpClient: OkHttpClient
    ): LocalAiCompletion = withContext(Dispatchers.IO) {
        val stream = AgentChatStreamPolicy.shouldStream(provider.stream, onDelta != null, tools)
        // 单次请求的 prompt 预算：超了从最旧的历史开始裁，不把整段历史原样发出去。
        val budgeted = AiTokenBudgetPolicy.trim(messages)
        val (url, body) = when (provider.protocol) {
            LocalAiProtocol.OPENAI_CHAT_COMPLETIONS ->
                provider.resolvedChatCompletionsUrl() to LocalAiProtocolCodec.chatCompletionsBody(provider, budgeted.messages, tools, stream)
            LocalAiProtocol.OPENAI_RESPONSES ->
                provider.resolvedResponsesUrl() to LocalAiProtocolCodec.responsesBody(provider, budgeted.messages, tools, stream)
            LocalAiProtocol.ANTHROPIC_MESSAGES ->
                provider.resolvedAnthropicUrl() to LocalAiProtocolCodec.anthropicBody(provider, budgeted.messages, tools, stream)
        }
        val bodyText = body.toString()
        // 用量按真正发出去的请求体估算（含 system、工具目录与 JSON 包装），不是只算消息正文。
        AiUsageMeter.onRequest(AiTokenBudgetPolicy.estimateTokens(bodyText), budgeted.omittedMessages)
        val requestBuilder = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .post(bodyText.toRequestBody(OpenAiCompatHttp.jsonMedia))
        OpenAiCompatHttp.applyAuth(requestBuilder, provider)
        try {
            OpenAiCompatHttp.clientFor(provider, httpClient).newCall(requestBuilder.build()).execute().use { response ->
                currentCoroutineContext().ensureActive()
                val payload = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext LocalAiCompletion.Error(
                        AgentModelErrorPolicy.formatHttpError("模型接口", response.code, payload, response.message)
                    )
                }
                val result = if (stream) {
                    val deltaSink = onDelta
                    if (deltaSink == null) {
                        parseByProtocol(provider.protocol, payload)
                    } else {
                        val streamed = LocalAiProtocolCodec.parseSseChat(payload, deltaSink)
                        if (streamed is LocalAiCompletion.Error) {
                            parseByProtocol(provider.protocol, payload)
                        } else {
                            streamed
                        }
                    }
                } else {
                    parseByProtocol(provider.protocol, payload)
                }
                AiUsageMeter.onResponse(completionTokens(result))
                result
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (error: Exception) {
            LocalAiCompletion.Error(error.message ?: error.javaClass.simpleName)
        }
    }

    private fun completionTokens(result: LocalAiCompletion): Int = when (result) {
        is LocalAiCompletion.Text -> AiTokenBudgetPolicy.estimateTokens(result.content)
        is LocalAiCompletion.Tools -> AiTokenBudgetPolicy.estimateTokens(
            result.content + result.calls.joinToString("") { it.argumentsJson }
        )
        is LocalAiCompletion.Error -> 0
    }

    internal fun parseByProtocol(protocol: LocalAiProtocol, payload: String): LocalAiCompletion = when (protocol) {
        LocalAiProtocol.OPENAI_CHAT_COMPLETIONS -> LocalAiProtocolCodec.parseChatCompletions(payload)
        LocalAiProtocol.OPENAI_RESPONSES -> LocalAiProtocolCodec.parseResponses(payload)
        LocalAiProtocol.ANTHROPIC_MESSAGES -> LocalAiProtocolCodec.parseAnthropic(payload)
    }
}
