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
import okio.BufferedSource

// 对话簇：纯文本聊天 + 工具调用。流式分支逐行读 SSE，能在首段到达时立刻回调增量；
// 非流式分支（含 Responses/Anthropic 带工具轮）仍整段 body.string() 后按协议解析。
object OpenAiCompatChatClient {

    suspend fun complete(
        provider: LocalAiProvider,
        messages: List<AgentChatMessage>,
        tools: List<Map<String, Any?>>?,
        onDelta: ((String) -> Unit)? = null,
        httpClient: OkHttpClient
    ): LocalAiCompletion = withContext(Dispatchers.IO) {
        // Chat Completions 的 SSE 已能拼 tool_calls，带工具也可开流。
        // Responses / Anthropic 的流形状仍不支持 tool_calls：带工具的轮次回落到整段。
        val stream = AgentChatStreamPolicy.shouldStream(
            streamEnabled = provider.stream,
            hasDelta = onDelta != null,
            protocol = provider.protocol,
            tools = tools,
        )
        val (url, body) = when (provider.protocol) {
            LocalAiProtocol.OPENAI_CHAT_COMPLETIONS ->
                provider.resolvedChatCompletionsUrl() to LocalAiProtocolCodec.chatCompletionsBody(provider, messages, tools, stream)
            LocalAiProtocol.OPENAI_RESPONSES ->
                provider.resolvedResponsesUrl() to LocalAiProtocolCodec.responsesBody(provider, messages, tools, stream)
            LocalAiProtocol.ANTHROPIC_MESSAGES ->
                provider.resolvedAnthropicUrl() to LocalAiProtocolCodec.anthropicBody(provider, messages, tools, stream)
        }
        val bodyText = body.toString()
        // 只有带工具目录的 agent 轮次进入轨迹；聊天页的改写/摘要等纯文本任务不污染本轮统计。
        if (tools == null) {
            return@withContext execute(provider, url, bodyText, stream, onDelta, httpClient)
        }
        val roundIndex = AgentTurnTrace.beginRound(
            model = provider.model,
            messageCount = messages.size,
            toolCount = tools?.size ?: 0,
            requestBody = bodyText,
        )
        val startedAt = System.nanoTime()
        val result = execute(provider, url, bodyText, stream, onDelta, httpClient)
        AgentTurnTrace.finishRound(
            roundIndex = roundIndex,
            outcome = traceOutcome(result),
            response = traceResponse(result),
            durationMs = (System.nanoTime() - startedAt) / 1_000_000,
        )
        result
    }

    private suspend fun execute(
        provider: LocalAiProvider,
        url: String,
        bodyText: String,
        stream: Boolean,
        onDelta: ((String) -> Unit)?,
        httpClient: OkHttpClient,
    ): LocalAiCompletion = withContext(Dispatchers.IO) {
        val requestBuilder = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .post(bodyText.toRequestBody(OpenAiCompatHttp.jsonMedia))
        OpenAiCompatHttp.applyAuth(requestBuilder, provider)
        try {
            OpenAiCompatHttp.clientFor(provider, httpClient).newCall(requestBuilder.build()).execute().use { response ->
                currentCoroutineContext().ensureActive()
                if (!response.isSuccessful) {
                    val payload = response.body?.string().orEmpty()
                    return@withContext LocalAiCompletion.Error(
                        AgentModelErrorPolicy.formatHttpError("模型接口", response.code, payload, response.message)
                    )
                }
                if (stream) {
                    val source: BufferedSource = response.body?.source()
                        ?: return@withContext LocalAiCompletion.Error("模型响应没有 body")
                    val deltaSink = onDelta ?: return@withContext LocalAiCompletion.Error("缺少流式回调")
                    val accumulator = LocalAiSseCodec.SseChatAccumulator(deltaSink)
                    val raw = StringBuilder()
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line: String = source.readUtf8Line() ?: break
                        raw.append(line).append('\n')
                        accumulator.acceptLine(line)
                    }
                    val streamed = accumulator.result()
                    if (streamed is LocalAiCompletion.Error) {
                        // 网关可能无视 stream=true 直接返回整段 JSON：按原协议再解析一遍。
                        return@withContext parseByProtocol(provider.protocol, raw.toString())
                    }
                    return@withContext streamed
                }
                val payload = response.body?.string().orEmpty()
                parseByProtocol(provider.protocol, payload)
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (error: Exception) {
            LocalAiCompletion.Error(error.message ?: error.javaClass.simpleName)
        }
    }

    private fun traceOutcome(result: LocalAiCompletion): String = when (result) {
        is LocalAiCompletion.Text -> AgentTurnTraceReducer.OUTCOME_TEXT
        is LocalAiCompletion.Tools -> AgentTurnTraceReducer.OUTCOME_TOOLS
        is LocalAiCompletion.Error -> AgentTurnTraceReducer.OUTCOME_ERROR
    }

    private fun traceResponse(result: LocalAiCompletion): String = when (result) {
        is LocalAiCompletion.Text -> result.content
        is LocalAiCompletion.Tools -> buildString {
            if (result.content.isNotBlank()) appendLine(result.content)
            result.calls.forEach { appendLine("${it.name}(${it.argumentsJson})") }
        }
        is LocalAiCompletion.Error -> result.message
    }

    internal fun parseByProtocol(protocol: LocalAiProtocol, payload: String): LocalAiCompletion = when (protocol) {
        LocalAiProtocol.OPENAI_CHAT_COMPLETIONS -> LocalAiProtocolCodec.parseChatCompletions(payload)
        LocalAiProtocol.OPENAI_RESPONSES -> LocalAiProtocolCodec.parseResponses(payload)
        LocalAiProtocol.ANTHROPIC_MESSAGES -> LocalAiProtocolCodec.parseAnthropic(payload)
    }
}
