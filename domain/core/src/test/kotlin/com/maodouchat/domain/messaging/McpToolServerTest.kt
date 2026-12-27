package com.maodouchat.domain.messaging

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpToolServerTest {

    private val echoTool = ToolSpec(
        name = "echo_text",
        description = "Echo input text",
        parameters = mapOf(
            "text" to Parameter(type = "string", description = "Text to echo"),
        ),
        required = listOf("text"),
        risk = Risk.READ,
    )

    @Test
    fun `invalid json returns parse error`() = runTest {
        val server = McpToolServer(tools = listOf(echoTool))
        val response = JSONObject(requireNotNull(server.handle("{not-json")))
        assertEquals(McpError.PARSE_ERROR, response.getJSONObject("error").getInt("code"))
        assertTrue(response.isNull("id"))
    }

    @Test
    fun `notification without id produces no response`() = runTest {
        val server = McpToolServer(tools = listOf(echoTool))
        assertNull(server.handle("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
    }

    @Test
    fun `initialize ping and tools list return expected payloads`() = runTest {
        val server = McpToolServer(tools = listOf(echoTool), serverName = "test-agent", serverVersion = "2.0.0")
        val init = JSONObject(requireNotNull(server.handle("""{"jsonrpc":"2.0","id":1,"method":"initialize"}""")))
        assertEquals(McpClient.SUPPORTED_PROTOCOL_VERSION, init.getJSONObject("result").getString("protocolVersion"))
        assertEquals("test-agent", init.getJSONObject("result").getJSONObject("serverInfo").getString("name"))

        val ping = JSONObject(requireNotNull(server.handle("""{"jsonrpc":"2.0","id":2,"method":"ping"}""")))
        assertEquals(0, ping.getJSONObject("result").length())

        val listed = JSONObject(requireNotNull(server.handle("""{"jsonrpc":"2.0","id":3,"method":"tools/list"}""")))
        val firstTool = listed.getJSONObject("result").getJSONArray("tools").getJSONObject(0)
        assertEquals("echo_text", firstTool.getString("name"))
        assertEquals("string", firstTool.getJSONObject("inputSchema").getJSONObject("properties").getJSONObject("text").getString("type"))
    }

    @Test
    fun `tools call forwards arguments and maps errors without hiding cancellation`() = runTest {
        var receivedArgs = ""
        val server = McpToolServer(tools = listOf(echoTool)) { name, args ->
            receivedArgs = args
            "$name:$args"
        }
        val ok = JSONObject(
            requireNotNull(
                server.handle("""{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"echo_text","arguments":{"text":"hi"}}}""")
            )
        )
        assertEquals("""{"text":"hi"}""", receivedArgs)
        val result = ok.getJSONObject("result")
        assertFalse(result.getBoolean("isError"))
        assertEquals("""echo_text:{"text":"hi"}""", result.getJSONArray("content").getJSONObject(0).getString("text"))

        val unknownTool = JSONObject(
            requireNotNull(server.handle("""{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"missing"}}"""))
        )
        assertEquals(McpToolServer.INVALID_PARAMS, unknownTool.getJSONObject("error").getInt("code"))

        val unknownMethod = JSONObject(
            requireNotNull(server.handle("""{"jsonrpc":"2.0","id":6,"method":"unknown/op"}"""))
        )
        assertEquals(McpToolServer.METHOD_NOT_FOUND, unknownMethod.getJSONObject("error").getInt("code"))

        val failingServer = McpToolServer(tools = listOf(echoTool)) { _, _ -> throw IllegalStateException("boom") }
        val failed = JSONObject(
            requireNotNull(failingServer.handle("""{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"echo_text"}}"""))
        )
        assertTrue(failed.getJSONObject("result").getBoolean("isError"))
        assertEquals("Error: unknown tool echo_text", failed.getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text"))

        val cancellingServer = McpToolServer(tools = listOf(echoTool)) { _, _ -> throw CancellationException("stop") }
        assertFailsWith<CancellationException> {
            cancellingServer.handle("""{"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"echo_text"}}""")
        }
    }
}
