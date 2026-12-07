package com.maodouchat.domain.messaging

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject

/**
 * MCP 客户端接**真实外部 server**（不是进程内的假实现）：
 * - stdio：拉起一个 python3 子进程，走真实管道做 initialize / tools/list / tools/call；
 * - HTTP：在真实端口上起 `com.sun.net.httpserver`，走真实 socket 做同样三步。
 *
 * 之前只有 `McpLoopbackTest`（内存传输）——协议逻辑对，但没验证过「线」，
 * 子进程握手、真实 HTTP 状态码/SSE 帧都没跑过。
 */
class McpLiveServerTest {

    private fun pythonAvailable(): Boolean =
        runCatching {
            ProcessBuilder("python3", "-c", "print('ok')")
                .redirectErrorStream(true)
                .start()
                .waitFor() == 0
        }.getOrDefault(false)

    /** 一个真的外部 MCP server 子进程：暴露 list_dir / read_file 两个文件系统工具。 */
    private fun writeFilesystemServer(root: File): File {
        val script = File.createTempFile("mcp-fs-server", ".py")
        script.deleteOnExit()
        script.writeText(
            """
            import json, os, sys

            ROOT = sys.argv[1]

            def tool_list():
                return {"tools": [
                    {"name": "list_dir", "description": "list files",
                     "inputSchema": {"type": "object", "properties": {}}},
                    {"name": "read_file", "description": "read a file",
                     "inputSchema": {"type": "object",
                                     "properties": {"name": {"type": "string"}},
                                     "required": ["name"]}},
                ]}

            def call_tool(params):
                name = params.get("name")
                args = params.get("arguments") or {}
                if name == "list_dir":
                    files = sorted(os.listdir(ROOT))
                    return {"content": [{"type": "text", "text": "\n".join(files)}], "isError": False}
                if name == "read_file":
                    target = os.path.join(ROOT, args.get("name", ""))
                    try:
                        with open(target, "r", encoding="utf-8") as handle:
                            return {"content": [{"type": "text", "text": handle.read()}], "isError": False}
                    except OSError as error:
                        return {"content": [{"type": "text", "text": "Error: " + str(error)}], "isError": True}
                return {"content": [{"type": "text", "text": "unknown tool"}], "isError": True}

            for line in sys.stdin:
                line = line.strip()
                if not line:
                    continue
                request = json.loads(line)
                rid = request.get("id")
                if rid is None:
                    continue
                method = request.get("method")
                params = request.get("params") or {}
                if method == "initialize":
                    result = {"protocolVersion": "2025-06-18", "capabilities": {"tools": {}},
                              "serverInfo": {"name": "fs-server", "version": "2.1"}}
                elif method == "tools/list":
                    result = tool_list()
                elif method == "tools/call":
                    result = call_tool(params)
                else:
                    print(json.dumps({"jsonrpc": "2.0", "id": rid,
                                      "error": {"code": -32601, "message": "no method"}}), flush=True)
                    continue
                print(json.dumps({"jsonrpc": "2.0", "id": rid, "result": result}), flush=True)
            """.trimIndent()
        )
        return script
    }

    @Test
    fun `stdio client talks to a real external filesystem MCP server`() = runBlocking {
        if (!pythonAvailable()) {
            println("跳过：本机没有 python3")
            return@runBlocking
        }
        val root = Files.createTempDirectory("mcp-fs-root").toFile()
        File(root, "hello.txt").writeText("hello from the real server")
        val script = writeFilesystemServer(root)
        McpStdioTransport(listOf("python3", script.absolutePath, root.absolutePath)).use { transport ->
            val client = McpClient(transport)
            val info = client.initialize()
            assertEquals("fs-server", info.name)
            assertEquals("2.1", info.version)

            val tools = client.listTools()
            assertEquals(setOf("list_dir", "read_file"), tools.map { it.name }.toSet())
            assertTrue(tools.all { it.inputSchema.getString("type") == "object" })

            val listing = client.callTool("list_dir", "{}")
            assertTrue(listing.text.contains("hello.txt"), "真实 server 的目录列表：${listing.text}")

            val read = client.callTool("read_file", """{"name":"hello.txt"}""")
            assertEquals(false, read.isError)
            assertEquals("hello from the real server", read.text)
        }
        root.deleteRecursively()
    }

    @Test
    fun `stdio tool error is surfaced not swallowed`() = runBlocking {
        if (!pythonAvailable()) {
            println("跳过：本机没有 python3")
            return@runBlocking
        }
        val root = Files.createTempDirectory("mcp-fs-root-err").toFile()
        val script = writeFilesystemServer(root)
        McpStdioTransport(listOf("python3", script.absolutePath, root.absolutePath)).use { transport ->
            val client = McpClient(transport)
            client.initialize()
            val missing = client.callTool("read_file", """{"name":"nope.txt"}""")
            assertTrue(missing.isError, "不存在的文件要标 isError")
            assertTrue(missing.text.startsWith("Error:"), missing.text)
        }
        root.deleteRecursively()
    }

    @Test
    fun `http client talks to a real MCP endpoint over a real port`() = runBlocking {
        val toolsJson = """
            {"jsonrpc":"2.0","id":%d,"result":{"tools":[
              {"name":"echo","description":"echo","inputSchema":{"type":"object","properties":{}}}
            ]}}
        """.trimIndent()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/mcp") { exchange ->
            val body = exchange.requestBody.bufferedReader().readText()
            val request = JSONObject(body)
            val id = request.optInt("id")
            val method = request.optString("method")
            val response = when (method) {
                "initialize" -> JSONObject()
                    .put("jsonrpc", "2.0").put("id", id)
                    .put(
                        "result",
                        JSONObject()
                            .put("protocolVersion", "2025-06-18")
                            .put("capabilities", JSONObject().put("tools", JSONObject()))
                            .put("serverInfo", JSONObject().put("name", "http-server").put("version", "3"))
                    )
                    .toString()
                "tools/list" -> toolsJson.format(id)
                "tools/call" -> JSONObject()
                    .put("jsonrpc", "2.0").put("id", id)
                    .put(
                        "result",
                        JSONObject().put(
                            "content",
                            org.json.JSONArray().put(
                                JSONObject().put("type", "text")
                                    .put("text", "echo:" + request.optJSONObject("params")?.optJSONObject("arguments")?.optString("text"))
                            )
                        ).put("isError", false)
                    )
                    .toString()
                else -> JSONObject()
                    .put("jsonrpc", "2.0").put("id", id)
                    .put("error", JSONObject().put("code", -32601).put("message", "no method"))
                    .toString()
            }
            val bytes = response.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val port = server.address.port
            val client = McpClient(McpHttpTransport("http://127.0.0.1:$port/mcp", OkHttpClient()))
            assertEquals("http-server", client.initialize().name)
            assertEquals(listOf("echo"), client.listTools().map { it.name })
            assertEquals("echo:hi", client.callTool("echo", """{"text":"hi"}""").text)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `http transport surfaces a non-2xx response as an error`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/mcp") { exchange ->
            val bytes = "nope".toByteArray()
            exchange.sendResponseHeaders(503, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val port = server.address.port
            val client = McpClient(McpHttpTransport("http://127.0.0.1:$port/mcp", OkHttpClient()))
            val failure = runCatching { client.initialize() }.exceptionOrNull()
            assertTrue(failure != null, "503 必须抛错，不能当成空结果")
            assertTrue(failure!!.message.orEmpty().contains("503"), failure.message.orEmpty())
        } finally {
            server.stop(0)
        }
    }

    /**
     * 真实现场：官方 MCP SDK 的 Streamable HTTP server 在 `initialize` 响应头里下发
     * `Mcp-Session-Id`，后续每个请求都必须带回去，否则 400。
     * 之前的传输层完全不看/不回传这个头——接真实 server 时 tools/list 直接失败。
     */
    @Test
    fun `http client echoes the session id issued by a real streamable server`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/mcp") { exchange ->
            val body = exchange.requestBody.bufferedReader().readText()
            val request = JSONObject(body)
            val id = request.optInt("id")
            val method = request.optString("method")
            val session = exchange.requestHeaders.getFirst("Mcp-Session-Id")

            if (method != "initialize" && session != "sess-abc") {
                val bytes = "missing mcp session".toByteArray()
                exchange.sendResponseHeaders(400, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
                return@createContext
            }

            val response = when (method) {
                "initialize" -> {
                    exchange.responseHeaders.add("Mcp-Session-Id", "sess-abc")
                    JSONObject()
                        .put("jsonrpc", "2.0").put("id", id)
                        .put(
                            "result",
                            JSONObject()
                                .put("protocolVersion", "2025-06-18")
                                .put("capabilities", JSONObject().put("tools", JSONObject()))
                                .put("serverInfo", JSONObject().put("name", "session-server").put("version", "1"))
                        )
                        .toString()
                }
                "tools/list" -> JSONObject()
                    .put("jsonrpc", "2.0").put("id", id)
                    .put(
                        "result",
                        JSONObject().put(
                            "tools",
                            org.json.JSONArray().put(
                                JSONObject().put("name", "ping").put("description", "p")
                                    .put("inputSchema", JSONObject().put("type", "object"))
                            )
                        )
                    )
                    .toString()
                else -> JSONObject()
                    .put("jsonrpc", "2.0").put("id", id)
                    .put("error", JSONObject().put("code", -32601).put("message", "no method"))
                    .toString()
            }
            val bytes = response.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val port = server.address.port
            val client = McpClient(McpHttpTransport("http://127.0.0.1:$port/mcp", OkHttpClient()))
            assertEquals("session-server", client.initialize().name)
            assertEquals(listOf("ping"), client.listTools().map { it.name })
        } finally {
            server.stop(0)
        }
    }
}
