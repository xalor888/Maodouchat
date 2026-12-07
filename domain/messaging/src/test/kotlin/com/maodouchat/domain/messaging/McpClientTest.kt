package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.McpClient
import com.maodouchat.domain.messaging.McpError
import com.maodouchat.domain.messaging.McpServerInfo
import com.maodouchat.domain.messaging.McpTool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * MCP 客户端协议层：JSON-RPC 2.0 编解码、`initialize` 握手、`tools/list`、
 * `tools/call`、错误对象映射。传输层由 [McpTransport] 注入，这里用内存假传输。
 */
class McpClientTest {

    private class FakeTransport(
        private val handler: (String) -> String
    ) : McpTransport {
        val sent = mutableListOf<String>()
        override suspend fun exchange(requestJson: String): String {
            sent += requestJson
            return handler(requestJson)
        }
    }

    private fun server(handler: (String) -> String) = McpClient(FakeTransport(handler))

    @Test
    fun `initialize sends protocol version and parses server info`() = kotlinx.coroutines.runBlocking {
        lateinit var request: org.json.JSONObject
        val client = server { body ->
            request = org.json.JSONObject(body)
            """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-06-18","capabilities":{"tools":{}},"serverInfo":{"name":"demo","version":"1.2.3"}}}"""
        }
        val info: McpServerInfo = client.initialize()
        assertEquals("demo", info.name)
        assertEquals("1.2.3", info.version)
        assertEquals("2025-06-18", info.protocolVersion)
        assertEquals("2.0", request.getString("jsonrpc"))
        assertEquals("initialize", request.getString("method"))
        assertEquals(1, request.getInt("id"))
        assertEquals(
            McpClient.SUPPORTED_PROTOCOL_VERSION,
            request.getJSONObject("params").getString("protocolVersion")
        )
    }

    @Test
    fun `initialize sends the client capabilities and info`() = kotlinx.coroutines.runBlocking {
        lateinit var params: org.json.JSONObject
        val client = server { body ->
            params = org.json.JSONObject(body).getJSONObject("params")
            """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-06-18","capabilities":{},"serverInfo":{"name":"s","version":"1"}}}"""
        }
        client.initialize()
        val info = params.getJSONObject("clientInfo")
        assertEquals(McpClient.CLIENT_NAME, info.getString("name"))
        assertEquals(McpClient.CLIENT_VERSION, info.getString("version"))
        assertTrue(params.getJSONObject("capabilities").has("roots"))
    }

    @Test
    fun `tools list parses name description and schema`() = kotlinx.coroutines.runBlocking {
        val client = server {
            """{"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"list_chats","description":"列出会话","inputSchema":{"type":"object","properties":{"limit":{"type":"integer"}},"required":["limit"]}}]}}"""
        }
        val tools: List<McpTool> = client.listTools()
        assertEquals(1, tools.size)
        assertEquals("list_chats", tools[0].name)
        assertEquals("列出会话", tools[0].description)
        assertEquals("integer", tools[0].inputSchema.getJSONObject("properties").getJSONObject("limit").getString("type"))
    }

    @Test
    fun `tools list follows nextCursor pagination`() = kotlinx.coroutines.runBlocking {
        var call = 0
        val client = server {
            call++
            if (call == 1) {
                """{"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"a"}],"nextCursor":"page2"}}"""
            } else {
                """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"b"}]}}"""
            }
        }
        val tools = client.listTools()
        assertEquals(listOf("a", "b"), tools.map { it.name })
        assertEquals(2, call)
    }

    @Test
    fun `tools call returns text content`() = kotlinx.coroutines.runBlocking {
        lateinit var request: org.json.JSONObject
        val client = server { body ->
            request = org.json.JSONObject(body)
            """{"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"c1\tAlice"}],"isError":false}}"""
        }
        val result = client.callTool("list_chats", """{"limit":10}""")
        assertEquals("c1\tAlice", result.text)
        assertEquals(false, result.isError)
        assertEquals("tools/call", request.getString("method"))
        val params = request.getJSONObject("params")
        assertEquals("list_chats", params.getString("name"))
        assertEquals(10, params.getJSONObject("arguments").getInt("limit"))
    }

    @Test
    fun `tools call flags isError results`() = kotlinx.coroutines.runBlocking {
        val client = server {
            """{"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"boom"}],"isError":true}}"""
        }
        val result = client.callTool("x", "{}")
        assertTrue(result.isError)
        assertEquals("boom", result.text)
    }

    @Test
    fun `jsonrpc error object becomes McpError with code and message`() = kotlinx.coroutines.runBlocking {
        val client = server {
            """{"jsonrpc":"2.0","id":1,"error":{"code":-32601,"message":"Method not found"}}"""
        }
        val error = assertFailsWith<McpError> { client.listTools() }
        assertEquals(-32601, error.code)
        assertEquals("Method not found", error.message)
    }

    @Test
    fun `invalid json becomes a protocol McpError`() = kotlinx.coroutines.runBlocking {
        val client = server { "not json" }
        val error = assertFailsWith<McpError> { client.initialize() }
        assertEquals(McpError.PARSE_ERROR, error.code)
    }

    @Test
    fun `mismatched response id becomes a protocol McpError`() = kotlinx.coroutines.runBlocking {
        val client = server {
            """{"jsonrpc":"2.0","id":999,"result":{"tools":[]}}"""
        }
        val error = assertFailsWith<McpError> { client.listTools() }
        assertEquals(McpError.INVALID_RESPONSE, error.code)
    }

    @Test
    fun `tool results are converted to openai tool specs`() = kotlinx.coroutines.runBlocking {
        val client = server {
            """{"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"x","description":"d","inputSchema":{"type":"object","properties":{}}}]}}"""
        }
        val specs = client.openAiTools()
        val fn = (specs.single()["function"] as Map<*, *>)
        assertEquals("x", fn["name"])
        assertEquals("d", fn["description"])
        assertEquals("function", specs.single()["type"])
    }

    @Test
    fun `tool calls are namespaced to avoid clashing with builtin tools`() {
        assertEquals("mcp__srv__list_chats", McpClient.namespaced("srv", "list_chats"))
        assertEquals("list_chats", McpClient.unnamespaced("mcp__srv__list_chats"))
        assertEquals(null, McpClient.unnamespaced("list_chats"))
    }
}
