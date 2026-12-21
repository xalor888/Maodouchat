package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentHttpAuthPolicy
import com.maodouchat.domain.messaging.LocalAiProvider
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

// 三簇客户端（对话 / 视觉 / 音频）共用的 HTTP 装配：超时与鉴权头都从 provider 取。
internal object OpenAiCompatHttp {
    internal val jsonMedia = "application/json; charset=utf-8".toMediaType()

    internal fun clientFor(provider: LocalAiProvider, baseClient: OkHttpClient): OkHttpClient {
        val timeout = provider.clampedTimeoutSeconds().toLong()
        return baseClient.newBuilder().readTimeout(timeout, TimeUnit.SECONDS).build()
    }

    internal fun applyAuth(builder: Request.Builder, provider: LocalAiProvider) {
        AgentHttpAuthPolicy.authHeaders(provider).forEach { (k, v) -> builder.addHeader(k, v) }
    }

    /**
     * 用 enqueue 持有 OkHttp Call，让协程取消能真正中断 socket。
     * 取消后到达的 Response 必须关闭；resume 已取消的 continuation 会被跳过。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal suspend fun executeCancellable(call: Call): Response =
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
                    continuation.resume(response) { _, _, _ -> response.close() }
                }
            })
        }
}

/**
 * 用一个子协程守 Call：父协程取消时立即 cancel 到 socket，
 * 覆盖 executeCancellable 已恢复、但 body 仍阻塞在读取中的窗口。
 */
internal class CallCancellationGuard(
    private val job: Job,
    private val completed: AtomicBoolean,
) {
    fun dispose() {
        completed.set(true)
        job.cancel()
    }
}

internal fun CoroutineScope.cancelCallOnCoroutineCancellation(call: Call): CallCancellationGuard {
    val completed = AtomicBoolean(false)
    val job = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            if (!completed.get()) call.cancel()
        }
    }
    return CallCancellationGuard(job, completed)
}
