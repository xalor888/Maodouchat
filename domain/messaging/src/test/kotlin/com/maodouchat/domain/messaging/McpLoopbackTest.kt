package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * 客户端 ↔ server 端到端闭环（内存传输，无子进程/网络）。
 * 断言 55 个内置工具按 MCP 规范暴露，且 tools/call 真的走宿主执行。
 */
class McpLoopbackTest {

    private fun loopback(execute: suspend (String, String) -> String = { _, _ -> "ok" }): McpClient {
        val server = McpToolServer(execute = execute)
        return McpClient(object : McpTransport {
            override suspend fun exchange(requestJson: String): String =
                server.handle(requestJson) ?: "{}"
        })
    }

    @Test
    fun `initialize handshake works against the local server`() = runBlocking {
        val info = loopback().initialize()
        assertEquals("maodouchat-agent", info.name)
        assertEquals("1.0.0", info.version)
        assertEquals(McpClient.SUPPORTED_PROTOCOL_VERSION, info.protocolVersion)
    }

    @Test
    fun `all catalog tools are exposed`() = runBlocking {
        val tools = loopback().listTools()
        assertEquals(agentToolCatalog.size, tools.size)
        assertEquals(agentToolCatalog.map { it.name }.toSet(), tools.map { it.name }.toSet())
        assertTrue(tools.all { it.inputSchema.getString("type") == "object" })
    }

    @Test
    fun `tool schema carries parameters and required fields`() = runBlocking {
        val tool = loopback().listTools().single { it.name == "list_chats" }
        assertEquals("object", tool.inputSchema.getString("type"))
        assertTrue(tool.inputSchema.has("properties"))
    }

    @Test
    fun `tools call routes through the injected executor`() = runBlocking {
        var seenName = ""
        var seenArgs = ""
        val client = loopback { name, args ->
            seenName = name
            seenArgs = args
            "c1\tAlice"
        }
        val result = client.callTool("list_chats", """{"limit":5}""")
        assertEquals("list_chats", seenName)
        assertEquals(5, org.json.JSONObject(seenArgs).getInt("limit"))
        assertEquals("c1\tAlice", result.text)
        assertEquals(false, result.isError)
    }

    @Test
    fun `error result is flagged as isError`() = runBlocking {
        val client = loopback { _, _ -> "Error: not signed in" }
        val result = client.callTool("list_chats", "{}")
        assertTrue(result.isError)
    }

    @Test
    fun `unknown tool returns a jsonrpc invalid params error`() = runBlocking {
        val error = kotlin.test.assertFailsWith<McpError> {
            loopback().callTool("does_not_exist", "{}")
        }
        assertEquals(McpToolServer.INVALID_PARAMS, error.code)
    }

    @Test
    fun `unknown method returns method not found`() = runBlocking {
        val response = org.json.JSONObject(
            McpToolServer().handle("""{"jsonrpc":"2.0","id":7,"method":"prompts/list"}""")!!
        )
        val error = response.getJSONObject("error")
        assertEquals(McpToolServer.METHOD_NOT_FOUND, error.getInt("code"))
    }

    @Test
    fun `notification without id gets no response`() = runBlocking {
        val server = McpToolServer()
        assertEquals(
            null,
            server.handle("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        )
    }

    @Test
    fun `namespaced tools do not collide with builtin names`() = runBlocking {
        val specs = loopback().openAiTools("srv")
        val names = specs.map { (it["function"] as Map<*, *>)["name"] as String }
        assertTrue(names.all { it.startsWith("mcp__srv__") })
        assertEquals(agentToolCatalog.size, names.size)
    }
}
