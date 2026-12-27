package com.maodouchat.domain.messaging

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/**
 * MCP server 侧：把现有 [agentToolCatalog] 按 MCP 规范暴露给外部客户端。
 *
 * 只做协议翻译，不执行工具，执行仍由宿主注入的 [execute] 完成，
 * 所以本机权限/审批语义不会因为多了一个 MCP 入口而绕开。
 */
class McpToolServer(
    private val tools: List<ToolSpec> = agentToolCatalog,
    private val serverName: String = "maodouchat-agent",
    private val serverVersion: String = "1.0.0",
    private val execute: suspend (String, String) -> String = { name, _ ->
        AgentToolHostPolicy.unknownTool(name)
    }
) {

    /** 处理一条 JSON-RPC 消息，返回一条 JSON-RPC 响应（通知返回 null）。 */
    suspend fun handle(raw: String): String? {
        val request = runCatching { JSONObject(raw) }.getOrNull()
            ?: return errorResponse(null, McpError.PARSE_ERROR, "解析失败")
        val id = request.opt("id")
        val method = request.optString("method")
        if (id == null || id == JSONObject.NULL) {
            // 通知（notifications/initialized 等）：不回包。
            return null
        }
        return when (method) {
            "initialize" -> resultResponse(
                id,
                JSONObject()
                    .put("protocolVersion", McpClient.SUPPORTED_PROTOCOL_VERSION)
                    .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                    .put(
                        "serverInfo",
                        JSONObject().put("name", serverName).put("version", serverVersion)
                    )
            )
            "ping" -> resultResponse(id, JSONObject())
            "tools/list" -> resultResponse(
                id,
                JSONObject().put("tools", toolsJson())
            )
            "tools/call" -> toolsCall(id, request.optJSONObject("params") ?: JSONObject())
            else -> errorResponse(id, METHOD_NOT_FOUND, "Method not found: $method")
        }
    }

    private suspend fun toolsCall(id: Any, params: JSONObject): String {
        val name = params.optString("name")
        val spec = tools.firstOrNull { it.name == name }
            ?: return errorResponse(id, INVALID_PARAMS, "Unknown tool: $name")
        val args = params.optJSONObject("arguments")?.toString() ?: "{}"
        val result = try {
            execute(spec.name, args)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AgentToolHostPolicy.unknownTool(spec.name)
        }
        return resultResponse(
            id,
            JSONObject()
                .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", result)))
                .put("isError", result.startsWith("Error:"))
        )
    }

    private fun toolsJson(): JSONArray {
        val array = JSONArray()
        tools.forEach { spec ->
            array.put(
                JSONObject()
                    .put("name", spec.name)
                    .put("description", spec.description)
                    .put("inputSchema", inputSchema(spec))
            )
        }
        return array
    }

    private fun inputSchema(spec: ToolSpec): JSONObject {
        val properties = JSONObject()
        spec.parameters.forEach { (name, param) ->
            val o = JSONObject().put("type", param.type).put("description", param.description)
            param.enumValues?.let { o.put("enum", JSONArray(it)) }
            properties.put(name, o)
        }
        return JSONObject()
            .put("type", "object")
            .put("properties", properties)
            .put("required", JSONArray(spec.required))
    }

    private fun resultResponse(id: Any, result: JSONObject): String =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("result", result)
            .toString()

    private fun errorResponse(id: Any?, code: Int, message: String): String =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id ?: JSONObject.NULL)
            .put(
                "error",
                JSONObject().put("code", code).put("message", message)
            )
            .toString()

    companion object {
        const val METHOD_NOT_FOUND: Int = -32601
        const val INVALID_PARAMS: Int = -32602
    }
}
