package com.maodouchat.domain.messaging

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient

class OpenAiCompatRetryTest {

    @Test
    fun `agent turn retries a 429 once and returns the second response`() {
        val hits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            val attempt = hits.incrementAndGet()
            val body = if (attempt == 1) {
                """{"error":{"message":"rate limit"}}"""
            } else {
                """{"id":"1","choices":[{"index":0,"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}]}"""
            }
            val status = if (attempt == 1) 429 else 200
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val provider = LocalAiProvider(
                id = "p-retry",
                name = "retry",
                baseUrl = "http://127.0.0.1:${server.address.port}/v1",
                apiKey = "sk-test",
                model = "m",
                protocol = LocalAiProtocol.OPENAI_CHAT_COMPLETIONS,
                stream = false,
            )
            val result = runBlocking {
                OpenAiCompatClient.complete(
                    provider = provider,
                    messages = listOf(AgentChatMessage(role = "user", content = "hi")),
                    tools = listOf(mapOf("type" to "function")),
                    onDelta = null,
                    httpClient = OkHttpClient(),
                )
            }
            assertTrue(result is LocalAiCompletion.Text, result.toString())
            assertEquals("ok", result.content)
            assertEquals(2, hits.get())
            assertEquals(0, AgentRetryStatus.attempt.value)
        } finally {
            server.stop(0)
        }
    }
}
