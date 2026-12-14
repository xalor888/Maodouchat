package com.maodouchat.domain.messaging

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Socket
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 「停止生成」必须真的关掉上游 HTTP 请求，而不是只停止协程收集。
 *
 * 旧实现用阻塞的 `Call.execute()` 读完全部 body：协程取消既不会打断 socket，
 * 也不会 close 连接，上游会继续生成、继续计费。
 */
class OpenAiCompatChatCancelTest {

    private val provider = LocalAiProvider(
        id = "p",
        name = "t",
        baseUrl = "http://127.0.0.1:1/v1",
        apiKey = "k",
        model = "m",
        timeoutSeconds = 60
    )

    @Test
    fun `cancelling the caller closes the upstream connection`() = runBlocking {
        val server = ServerSocket(0)
        val streaming = CountDownLatch(1)
        val peerClosed = CompletableDeferred<Boolean>()
        val accepted = CompletableDeferred<Socket>()
        val serverThread = thread(isDaemon = true, name = "sse-cancel-server") {
            try {
                server.accept().use { socket ->
                    accepted.complete(socket)
                    socket.soTimeout = 0
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = socket.getOutputStream()
                    out.write(
                        (
                            "HTTP/1.1 200 OK\r\n" +
                                "Content-Type: text/event-stream\r\n" +
                                "\r\n"
                            ).toByteArray()
                    )
                    out.write(
                        """data: {"choices":[{"delta":{"content":"hi"}}]}""" .plus("\n\n").toByteArray()
                    )
                    out.flush()
                    streaming.countDown()
                    // 流保持打开：只有客户端主动取消才会看到 EOF / 写失败。
                    val closed = runCatching { socket.getInputStream().read() }
                    peerClosed.complete(closed.exceptionOrNull() != null || closed.getOrNull() == -1)
                }
            } catch (_: Throwable) {
                streaming.countDown()
                peerClosed.complete(false)
            }
        }

        val localProvider = provider.copy(baseUrl = "http://127.0.0.1:${server.localPort}/v1")
        val deltas = mutableListOf<String>()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val job = scope.launch {
            OpenAiCompatChatClient.complete(
                localProvider,
                listOf(AgentChatMessage(role = "user", content = "hi")),
                tools = null,
                onDelta = { deltas += it },
                httpClient = OkHttpClient()
            )
        }

        assertTrue(streaming.await(5, TimeUnit.SECONDS), "upstream never started streaming")
        job.cancel()
        val closed = runCatching { withTimeout(5_000) { peerClosed.await() } }.getOrDefault(false)
        scope.cancel()
        server.close()
        if (accepted.isCompleted) accepted.getCompleted().close()
        serverThread.join(1_000)
        assertTrue(closed, "stopping the turn left the upstream HTTP stream open")
    }
}
