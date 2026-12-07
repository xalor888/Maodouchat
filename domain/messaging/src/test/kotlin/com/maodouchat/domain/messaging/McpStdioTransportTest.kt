package com.maodouchat.domain.messaging

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * 真起一个子进程当 MCP server（用 python3 的极简 echo server），
 * 走真实 stdio 行协议完成 initialize + tools/list + tools/call。
 */
class McpStdioTransportTest {

    private fun pythonAvailable(): Boolean =
        runCatching {
            ProcessBuilder("python3", "-c", "print('ok')")
                .redirectErrorStream(true)
                .start()
                .waitFor()
        }.getOrDefault(1) == 0

    private fun writeServerScript(): File {
        val script = File.createTempFile("mcp-echo-server", ".py")
        script.deleteOnExit()
        script.writeText(
            """
            import json, sys
            for line in sys.stdin:
                line = line.strip()
                if not line:
                    continue
                req = json.loads(line)
                rid = req.get("id")
                if rid is None:
                    continue
                method = req.get("method")
                if method == "initialize":
                    result = {"protocolVersion": "2025-06-18", "capabilities": {"tools": {}},
                              "serverInfo": {"name": "echo", "version": "9"}}
                elif method == "tools/list":
                    result = {"tools": [{"name": "echo", "description": "echo back",
                                         "inputSchema": {"type": "object", "properties": {}}}]}
                elif method == "tools/call":
                    text = req["params"]["arguments"].get("text", "")
                    result = {"content": [{"type": "text", "text": "echo:" + text}], "isError": False}
                else:
                    print(json.dumps({"jsonrpc": "2.0", "id": rid,
                                      "error": {"code": -32601, "message": "nope"}}), flush=True)
                    continue
                print(json.dumps({"jsonrpc": "2.0", "id": rid, "result": result}), flush=True)
            """.trimIndent()
        )
        return script
    }

    @Test
    fun `real subprocess stdio round trip`() = runBlocking {
        if (!pythonAvailable()) return@runBlocking
        val script = writeServerScript()
        McpStdioTransport(listOf("python3", "-u", script.absolutePath)).use { transport ->
            val client = McpClient(transport)
            val info = client.initialize()
            assertEquals("echo", info.name)
            assertEquals("9", info.version)
            val tools = client.listTools()
            assertEquals(listOf("echo"), tools.map { it.name })
            val result = client.callTool("echo", """{"text":"hi"}""")
            assertEquals("echo:hi", result.text)
            assertTrue(transport.isAlive)
        }
    }

    @Test
    fun `closing the transport terminates the child process`() {
        if (!pythonAvailable()) return
        val script = writeServerScript()
        val transport = McpStdioTransport(listOf("python3", "-u", script.absolutePath))
        assertTrue(transport.isAlive)
        transport.close()
        assertTrue(!transport.isAlive)
    }
}
