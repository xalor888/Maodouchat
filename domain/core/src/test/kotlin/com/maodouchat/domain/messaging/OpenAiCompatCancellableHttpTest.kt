package com.maodouchat.domain.messaging

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.reflect.KClass
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OpenAiCompatCancellableHttpTest {
    private val provider = LocalAiProvider(
        id = "p",
        name = "t",
        baseUrl = "https://example.test/v1",
        apiKey = "k",
        model = "m",
        timeoutSeconds = 30,
    )

    @Test
    fun `cancelling vision cancels the underlying call`() = runBlocking {
        assertCancellationCancelsCall("""{"choices":[{"message":{"content":"ok"}}]}""") { client ->
            OpenAiCompatVisionClient.completeVision(
                provider = provider,
                instruction = "describe",
                imageBase64 = "aGVsbG8=",
                mimeType = "image/png",
                httpClient = client,
            )
        }
    }

    @Test
    fun `cancelling audio cancels the underlying call`() = runBlocking {
        assertCancellationCancelsCall("""{"text":"ok"}""") { client ->
            OpenAiCompatAudioClient.transcribeAudio(
                provider = provider,
                audioBase64 = "aGVsbG8=",
                mimeType = "audio/mpeg",
                httpClient = client,
            )
        }
    }

    @Test
    fun `cancelling a cancellable execution cancels the fake call`() = runBlocking {
        val call = FakeCall()
        val deferred = async(Dispatchers.Default) {
            runCatching { OpenAiCompatHttp.executeCancellable(call) }
        }
        assertTrue(call.awaitEnqueued(2_000), "call was never enqueued")

        deferred.cancelAndJoin()

        assertTrue(call.awaitCanceled(2_000), "cancelling the coroutine must cancel the Call")
    }

    @Test
    fun `a response delivered after cancellation is closed`() = runBlocking {
        val call = FakeCall()
        val body = TrackingResponseBody()
        val response = Response.Builder()
            .request(call.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body)
            .build()
        val deferred = async(Dispatchers.Default) {
            runCatching { OpenAiCompatHttp.executeCancellable(call) }
        }
        assertTrue(call.awaitEnqueued(2_000), "call was never enqueued")

        deferred.cancel()
        assertTrue(call.awaitCanceled(2_000), "cancelling the coroutine must cancel the Call")
        call.deliver(response)
        deferred.join()

        assertTrue(body.closed.get(), "a response arriving after cancellation must be closed")
    }

    @Test
    fun `cancelling while the body is read cancels the call and closes the response`() = runBlocking {
        val reading = CountDownLatch(1)
        val callRef = AtomicReference<Call>()
        val bodyClosed = AtomicBoolean(false)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val call = chain.call()
                callRef.set(call)
                val source = object : Source {
                    override fun timeout(): Timeout = Timeout.NONE

                    override fun close() = Unit

                    override fun read(sink: Buffer, byteCount: Long): Long {
                        reading.countDown()
                        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                        while (!call.isCanceled() && System.nanoTime() < deadline) {
                            Thread.sleep(5)
                        }
                        if (!call.isCanceled()) return -1L
                        throw IOException("canceled")
                    }
                }
                val body = object : ResponseBody() {
                    override fun contentType() = "application/json".toMediaType()

                    override fun contentLength(): Long = -1L

                    override fun source(): BufferedSource = source.buffer()

                    override fun close() {
                        bodyClosed.set(true)
                        super.close()
                    }
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body)
                    .build()
            }
            .build()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val job = scope.launch {
            OpenAiCompatVisionClient.completeVision(
                provider = provider,
                instruction = "describe",
                imageBase64 = "aGVsbG8=",
                mimeType = "image/png",
                httpClient = client,
            )
        }
        assertTrue(reading.await(5, TimeUnit.SECONDS), "body read never started")

        job.cancel()
        val canceled = runCatching {
            withTimeout(2_000) {
                while (!callRef.get().isCanceled()) delay(10)
            }
        }.isSuccess
        job.join()
        scope.cancel()

        assertTrue(canceled, "cancelling during body read must cancel the Call")
        assertTrue(bodyClosed.get(), "the response body must be closed after cancellation")
    }

    @Test
    fun `vision still maps IOException to an error result`() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { throw IOException("network down") }
            .build()

        val result = OpenAiCompatVisionClient.completeVision(
            provider = provider,
            instruction = "describe",
            imageBase64 = "aGVsbG8=",
            mimeType = "image/png",
            httpClient = client,
        )

        val error = assertIs<LocalAiCompletion.Error>(result)
        assertTrue(error.message.contains("network down"))
    }

    @Test
    fun `audio still maps IOException to an error result`() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { throw IOException("network down") }
            .build()

        val result = OpenAiCompatAudioClient.transcribeAudio(
            provider = provider,
            audioBase64 = "aGVsbG8=",
            mimeType = "audio/mpeg",
            httpClient = client,
        )

        val error = assertIs<LocalAiCompletion.Error>(result)
        assertTrue(error.message.contains("network down"))
    }

    private suspend fun assertCancellationCancelsCall(
        responseBody: String,
        callClient: suspend (OkHttpClient) -> Unit,
    ) {
        val entered = CountDownLatch(1)
        val cancelObserved = CompletableDeferred<Boolean>()
        val release = CountDownLatch(1)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                entered.countDown()
                val call = chain.call()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                var canceled = false
                while (System.nanoTime() < deadline) {
                    if (call.isCanceled()) {
                        canceled = true
                        break
                    }
                    Thread.sleep(10)
                }
                cancelObserved.complete(canceled)
                release.await(5, TimeUnit.SECONDS)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(responseBody.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val job = scope.launch { callClient(client) }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS), "request never reached the interceptor")
            job.cancel()
            val canceled = runCatching {
                withTimeout(2_000) { cancelObserved.await() }
            }.getOrDefault(false)
            assertTrue(canceled, "cancelling the coroutine must call OkHttp Call.cancel()")
        } finally {
            release.countDown()
            job.join()
            scope.cancel()
        }
    }
}

private class TrackingResponseBody : ResponseBody() {
    val closed = AtomicBoolean(false)

    override fun contentType() = "application/json".toMediaType()

    override fun contentLength(): Long = 2L

    override fun source(): BufferedSource = Buffer().writeUtf8("{}")

    override fun close() {
        closed.set(true)
        super.close()
    }
}

private class FakeCall : Call {
    private val enqueued = CountDownLatch(1)
    private val canceled = CountDownLatch(1)
    private val request = Request.Builder().url("https://example.test/v1/test").build()
    @Volatile
    private var callback: Callback? = null

    override fun request(): Request = request

    override fun execute(): Response = throw IOException("not used")

    override fun enqueue(responseCallback: Callback) {
        callback = responseCallback
        enqueued.countDown()
    }

    override fun cancel() {
        canceled.countDown()
    }

    override fun isExecuted(): Boolean = callback != null

    override fun isCanceled(): Boolean = canceled.count == 0L

    override fun timeout(): Timeout = Timeout.NONE

    override fun addEventListener(eventListener: EventListener) = Unit

    override fun <T : Any> tag(type: KClass<T>): T? = null

    override fun <T> tag(type: Class<out T>): T? = null

    override fun <T : Any> tag(type: KClass<T>, computeIfAbsent: () -> T): T = computeIfAbsent()

    override fun <T : Any> tag(type: Class<T>, computeIfAbsent: () -> T): T = computeIfAbsent()

    override fun clone(): Call = FakeCall()

    fun awaitEnqueued(timeoutMs: Long): Boolean = enqueued.await(timeoutMs, TimeUnit.MILLISECONDS)

    fun awaitCanceled(timeoutMs: Long): Boolean = canceled.await(timeoutMs, TimeUnit.MILLISECONDS)

    fun deliver(response: Response) {
        callback?.onResponse(this, response)
    }
}
