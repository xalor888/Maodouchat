package com.maodouchat.domain.messaging

import org.json.JSONArray
import org.json.JSONObject

/**
 * MCP（Model Context Protocol）客户端协议层。
 *
 * 只负责 JSON-RPC 2.0 报文与 `initialize` / `tools/list` / `tools/call` 语义；
 * 传输由 [McpTransport] 注入（stdio 子进程或 HTTP 都由上层提供），
 * 因此这里可以在纯 JVM 上断言，不需要真起一个 MCP server。
 */
class McpClient(
    private val transport: McpTransport,
    private val clientName: String = CLIENT_NAME,
    private val clientVersion: String = CLIENT_VERSION
) {

    private var nextId: Long = 1
    private var initialized = false

    suspend fun initialize(): McpServerInfo {
        val result = request(
            "initialize",
            JSONObject()
                .put("protocolVersion", SUPPORTED_PROTOCOL_VERSION)
                .put(
                    "capabilities",
                    JSONObject()
                        .put("roots", JSONObject().put("listChanged", false))
                        .put("sampling", JSONObject())
                )
                .put(
                    "clientInfo",
                    JSONObject().put("name", clientName).put("version", clientVersion)
                )
        )
        val info = result.optJSONObject("serverInfo") ?: JSONObject()
        initialized = true
        return McpServerInfo(
            name = info.optString("name"),
            version = info.optString("version"),
            protocolVersion = result.optString("protocolVersion", SUPPORTED_PROTOCOL_VERSION)
        )
    }

    /** 按 `nextCursor` 翻页取全量工具。 */
    suspend fun listTools(): List<McpTool> {
        val tools = mutableListOf<McpTool>()
        var cursor: String? = null
        do {
            val params = JSONObject()
            if (cursor != null) params.put("cursor", cursor)
            val result = request("tools/list", params)
            val array = result.optJSONArray("tools") ?: JSONArray()
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val name = o.optString("name").trim()
                if (name.isBlank()) continue
                tools += McpTool(
                    name = name,
                    description = o.optString("description"),
                    inputSchema = o.optJSONObject("inputSchema") ?: JSONObject().put("type", "object")
                )
            }
            cursor = result.optString("nextCursor").takeIf { it.isNotBlank() }
        } while (cursor != null)
        return tools
    }

    suspend fun callTool(name: String, argumentsJson: String): McpToolResult {
        val args = runCatching { JSONObject(argumentsJson.ifBlank { "{}" }) }.getOrElse { JSONObject() }
        val result = request(
            "tools/call",
            JSONObject().put("name", name).put("arguments", args)
        )
        val content = result.optJSONArray("content") ?: JSONArray()
        val text = buildString {
            for (i in 0 until content.length()) {
                val block = content.optJSONObject(i) ?: continue
                if (block.optString("type") != "text") continue
                if (isNotEmpty()) append('\n')
                append(block.optString("text"))
            }
        }
        return McpToolResult(text = text, isError = result.optBoolean("isError", false))
    }

    /** 转成 OpenAI Chat Completions 的 `tools` 数组，便于和内置 55 个工具并列。 */
    suspend fun openAiTools(serverKey: String = ""): List<Map<String, Any?>> =
        listTools().map { tool ->
            mapOf(
                "type" to "function",
                "function" to mapOf(
                    "name" to if (serverKey.isBlank()) tool.name else namespaced(serverKey, tool.name),
                    "description" to tool.description,
                    "parameters" to jsonToMap(tool.inputSchema)
                )
            )
        }

    private suspend fun request(method: String, params: JSONObject): JSONObject {
        val id = nextId++
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("method", method)
            .put("params", params)
        val raw = transport.exchange(payload.toString())
        val response = runCatching { JSONObject(raw) }.getOrNull()
            ?: throw McpError(McpError.PARSE_ERROR, "MCP 响应不是 JSON")
        val error = response.optJSONObject("error")
        if (error != null) {
            throw McpError(
                error.optInt("code", McpError.SERVER_ERROR),
                error.optString("message")
            )
        }
        if (response.optLong("id", -1L) != id) {
            throw McpError(McpError.INVALID_RESPONSE, "MCP 响应 id 不匹配")
        }
        return response.optJSONObject("result") ?: JSONObject()
    }

    companion object {
        const val SUPPORTED_PROTOCOL_VERSION: String = "2025-06-18"
        const val CLIENT_NAME: String = "maodouchat"
        const val CLIENT_VERSION: String = "1.0.0"

        private const val NAMESPACE_PREFIX = "mcp__"

        fun namespaced(serverKey: String, toolName: String): String =
            "$NAMESPACE_PREFIX${serverKey}__$toolName"

        fun unnamespaced(name: String): String? {
            if (!name.startsWith(NAMESPACE_PREFIX)) return null
            val separator = name.indexOf("__", NAMESPACE_PREFIX.length)
            if (separator < 0) return null
            return name.substring(separator + 2).takeIf { it.isNotBlank() }
        }

        internal fun jsonToMap(value: Any?): Any? = when (value) {
            is JSONObject -> value.keys().asSequence().associateWith { jsonToMap(value.opt(it)) }
            is JSONArray -> (0 until value.length()).map { jsonToMap(value.opt(it)) }
            JSONObject.NULL -> null
            else -> value
        }
    }
}

/** 传输层：stdio 子进程、HTTP POST 或测试内存都实现这一个接口。 */
interface McpTransport {
    /** 发送一行 JSON-RPC 请求，返回一行 JSON-RPC 响应。 */
    suspend fun exchange(requestJson: String): String
}

data class McpServerInfo(
    val name: String,
    val version: String,
    val protocolVersion: String
)

data class McpTool(
    val name: String,
    val description: String,
    val inputSchema: JSONObject
)

data class McpToolResult(
    val text: String,
    val isError: Boolean
)

class McpError(
    val code: Int,
    override val message: String
) : RuntimeException(message) {
    companion object {
        const val PARSE_ERROR: Int = -32700
        const val INVALID_RESPONSE: Int = -32600
        const val SERVER_ERROR: Int = -32000
    }
}
