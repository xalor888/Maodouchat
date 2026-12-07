package com.maodouchat.domain.messaging

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject

/**
 * 真实 HTTP 传输：本地起一个 JDK HttpServer 冒充 MCP streamable-http endpoint，
 * 断言 POST 的是 JSON-RPC、解析的是 result，并且 SSE 单帧也能取到 JSON。
 */
class McpHttpTransportTest {

    private var server: HttpServer? = null

    @AfterTest
    fun tearDown() {
        server?.stop(0)
    }

    private fun start(handler: (String) -> Pair<String, String>): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/mcp") { exchange ->
            val body = exchange.requestBody.readBytes().decodeToString()
            val (contentType, response) = handler(body)
            val bytes = response.toByteArray()
            exchange.responseHeaders.add("Content-Type", contentType)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        s.start()
        server = s
        return "http://127.0.0.1:${s.address.port}/mcp"
    }

    private fun clientFor(url: String) = McpClient(McpHttpTransport(url, OkHttpClient()))

    @Test
    fun `json response round trip`() = runBlocking {
        val seen = AtomicReference<JSONObject>()
        val url = start { body ->
            val req = JSONObject(body)
            seen.set(req)
            "application/json" to JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", req.getLong("id"))
                .put(
                    "result",
                    JSONObject()
                        .put("protocolVersion", "2025-06-18")
                        .put("serverInfo", JSONObject().put("name", "http-srv").put("version", "1"))
                )
                .toString()
        }
        val info = clientFor(url).initialize()
        assertEquals("http-srv", info.name)
        assertEquals("initialize", seen.get().getString("method"))
        assertEquals("2.0", seen.get().getString("jsonrpc"))
    }

    @Test
    fun `sse single frame response is unwrapped`() = runBlocking {
        val url = start { body ->
            val req = JSONObject(body)
            val payload = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", req.getLong("id"))
                .put("result", JSONObject().put("tools", org.json.JSONArray()))
                .toString()
            "text/event-stream" to "event: message\ndata: $payload\n\n"
        }
        assertEquals(emptyList(), clientFor(url).listTools())
    }

    @Test
    fun `non 2xx becomes an error`(): Unit = runBlocking {
        val local = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        local.createContext("/mcp") { exchange ->
            val bytes = "nope".toByteArray()
            exchange.sendResponseHeaders(500, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        local.start()
        server = local
        val url = "http://127.0.0.1:${local.address.port}/mcp"
        kotlin.test.assertFailsWith<IllegalStateException> {
            clientFor(url).initialize()
        }
        Unit
    }
}
