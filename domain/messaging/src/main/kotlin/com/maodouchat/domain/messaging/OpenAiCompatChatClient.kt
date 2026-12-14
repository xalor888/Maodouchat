package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentChatStreamPolicy
import com.maodouchat.domain.messaging.AgentModelErrorPolicy
import com.maodouchat.domain.messaging.LocalAiCompletion
import com.maodouchat.domain.messaging.LocalAiProtocol
import com.maodouchat.domain.messaging.LocalAiProtocolCodec
import com.maodouchat.domain.messaging.LocalAiProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// 对话簇：纯文本聊天 + 工具调用。流式分支逐行读 SSE，能在首段到达时立刻回调增量；
// 非流式分支（含 Responses/Anthropic 带工具轮）仍整段 body.string() 后按协议解析。
object OpenAiCompatChatClient {

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun complete(
        provider: LocalAiProvider,
        messages: List<AgentChatMessage>,
        tools: List<Map<String, Any?>>?,
        onDelta: ((String) -> Unit)? = null,
        httpClient: OkHttpClient
    ): LocalAiCompletion {
        var result = completeOnce(provider, messages, tools, onDelta, httpClient)
        // 只有 agent 轮次（带工具目录）参与单次重试；聊天页纯文本任务走既有重试。
        if (tools == null || onDelta != null) return result
        var completedAttempts = 1
        while (AgentRetryPolicy.shouldRetry(result, completedAttempts)) {
            AgentRetryStatus.begin(completedAttempts)
            try {
                delay(AgentRetryPolicy.backoffMs(completedAttempts))
                result = completeOnce(provider, messages, tools, onDelta, httpClient)
            } finally {
                AgentRetryStatus.clear()
            }
            completedAttempts++
        }
        return result
    }

    private suspend fun completeOnce(
        provider: LocalAiProvider,
        messages: List<AgentChatMessage>,
        tools: List<Map<String, Any?>>?,
        onDelta: ((String) -> Unit)?,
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
        // 只有带工具目录的 agent 轮次进入轨迹；聊天页的改写/摘要等纯文本任务不污染本轮统计。
        if (tools == null) {
            return@withContext execute(provider, url, bodyText, stream, onDelta, httpClient, budgeted.omittedMessages)
        }
        val roundIndex = AgentTurnTrace.beginRound(
            model = provider.model,
            messageCount = messages.size,
            toolCount = tools?.size ?: 0,
            requestBody = bodyText,
        )
        val startedAt = System.nanoTime()
        val result = execute(provider, url, bodyText, stream, onDelta, httpClient, budgeted.omittedMessages)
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
        omittedMessages: Int = 0,
    ): LocalAiCompletion = withContext(Dispatchers.IO) {
        val requestBuilder = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .post(bodyText.toRequestBody(OpenAiCompatHttp.jsonMedia))
        OpenAiCompatHttp.applyAuth(requestBuilder, provider)
        val client = OpenAiCompatHttp.clientFor(provider, httpClient)
        val call = client.newCall(requestBuilder.build())
        // 读 body 是阻塞调用，协程取消不会打断它；挂在 Job 完成回调上才能取消到 socket。
        val cancelOnStop = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is kotlinx.coroutines.CancellationException) call.cancel()
        }
        try {
            executeCancellable(call).use { response ->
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
                        return@withContext parseByProtocol(provider.protocol, raw.toString()).also {
                            AiUsageMeter.onResponse(estimateCompletionTokens(it))
                        }
                    }
                    return@withContext streamed.also {
                        AiUsageMeter.onResponse(estimateCompletionTokens(it))
                    }
                }
                val payload = response.body?.string().orEmpty()
                parseByProtocol(provider.protocol, payload).also {
                    AiUsageMeter.onResponse(estimateCompletionTokens(it))
                }
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (error: Exception) {
            // 取消时 call.cancel() 会让阻塞读抛 IOException；这里不能再包成 Error 返回，
            // 否则“已停止”的一轮会被当成一次失败的模型请求。
            currentCoroutineContext().ensureActive()
            LocalAiCompletion.Error(error.message ?: error.javaClass.simpleName)
        } finally {
            cancelOnStop?.dispose()
        }
    }

    private fun estimateCompletionTokens(result: LocalAiCompletion): Int = when (result) {
        is LocalAiCompletion.Text -> AiTokenBudgetPolicy.estimateTokens(result.content)
        is LocalAiCompletion.Tools -> AiTokenBudgetPolicy.estimateTokens(
            result.content + result.calls.joinToString("") { it.name + it.argumentsJson }
        )
        is LocalAiCompletion.Error -> 0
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

    // 用 enqueue + 协程取消回调持有 Call：停止生成时真正 cancel 掉上游请求并关闭连接。
    // 阻塞的 execute() 无法被协程取消打断，旧实现会在用户点停止后继续读完整个响应。
    private suspend fun executeCancellable(call: Call): Response =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isCancelled) return
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (continuation.isCancelled) {
                        response.close()
                        return
                    }
                    continuation.resume(response)
                }
            })
        }

    internal fun parseByProtocol(protocol: LocalAiProtocol, payload: String): LocalAiCompletion = when (protocol) {
        LocalAiProtocol.OPENAI_CHAT_COMPLETIONS -> LocalAiProtocolCodec.parseChatCompletions(payload)
        LocalAiProtocol.OPENAI_RESPONSES -> LocalAiProtocolCodec.parseResponses(payload)
        LocalAiProtocol.ANTHROPIC_MESSAGES -> LocalAiProtocolCodec.parseAnthropic(payload)
    }
}
