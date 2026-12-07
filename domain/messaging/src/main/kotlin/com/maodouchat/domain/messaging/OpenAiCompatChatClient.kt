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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// 对话簇：纯文本聊天 + 工具调用。原 OpenAiCompatClient 的 complete 整体搬入，逻辑逐行不变。
object OpenAiCompatChatClient {

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun complete(
        provider: LocalAiProvider,
        messages: List<AgentChatMessage>,
        tools: List<Map<String, Any?>>?,
        onDelta: ((String) -> Unit)? = null,
        httpClient: OkHttpClient
    ): LocalAiCompletion = withContext(Dispatchers.IO) {
        val stream = AgentChatStreamPolicy.shouldStream(provider.stream, onDelta != null, tools)
        val (url, body) = when (provider.protocol) {
            LocalAiProtocol.OPENAI_CHAT_COMPLETIONS ->
                provider.resolvedChatCompletionsUrl() to LocalAiProtocolCodec.chatCompletionsBody(provider, messages, tools, stream)
            LocalAiProtocol.OPENAI_RESPONSES ->
                provider.resolvedResponsesUrl() to LocalAiProtocolCodec.responsesBody(provider, messages, tools, stream)
            LocalAiProtocol.ANTHROPIC_MESSAGES ->
                provider.resolvedAnthropicUrl() to LocalAiProtocolCodec.anthropicBody(provider, messages, tools, stream)
        }
        val requestBuilder = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody(OpenAiCompatHttp.jsonMedia))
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
                val payload = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext LocalAiCompletion.Error(
                        AgentModelErrorPolicy.formatHttpError("模型接口", response.code, payload, response.message)
                    )
                }
                if (stream) {
                    val deltaSink = onDelta ?: return@withContext parseByProtocol(provider.protocol, payload)
                    val streamed = LocalAiProtocolCodec.parseSseChat(payload, deltaSink)
                    if (streamed is LocalAiCompletion.Error) {
                        return@withContext parseByProtocol(provider.protocol, payload)
                    }
                    return@withContext streamed
                }
                parseByProtocol(provider.protocol, payload)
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
