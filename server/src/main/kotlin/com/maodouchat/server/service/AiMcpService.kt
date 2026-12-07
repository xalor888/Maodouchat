package com.maodouchat.server.service

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * `/v1/mcp`：把内置工具按 MCP 规范（JSON-RPC 2.0）暴露给外部客户端。
 *
 * 只做协议翻译与鉴权后的身份绑定；执行走 [AiMcpExecutor]，所以本机审批语义
 * 不会因为多了一个 HTTP 入口而绕开：写/发类工具在这里直接拒绝。
 */
class AiMcpService(
    private val tools: List<AiMcpTool> = aiMcpTools,
    private val serverName: String = "maodouchat-server",
    private val serverVersion: String = "1.0.0"
) {

    /** 返回 JSON-RPC 响应；通知（无 id）返回 null，由路由回 202 空体。 */
    suspend fun handle(raw: String, userId: String, executor: AiMcpExecutor): JsonObject? {
        val request = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: return errorResponse(null, PARSE_ERROR, "Parse error")
        val id = request["id"]?.takeIf { it !is JsonNull }
        if (id == null) return null
        val method = (request["method"] as? JsonPrimitive)?.content.orEmpty()
        val params = (request["params"] as? JsonObject) ?: JsonObject(emptyMap())
        return when (method) {
            "initialize" -> resultResponse(id, initializeResult())
            "ping" -> resultResponse(id, buildJsonObject { })
            "tools/list" -> resultResponse(id, buildJsonObject { put("tools", toolsJson()) })
            "tools/call" -> toolsCall(id, params, userId, executor)
            else -> errorResponse(id, METHOD_NOT_FOUND, "Method not found: $method")
        }
    }

    private fun initializeResult(): JsonObject = buildJsonObject {
        put("protocolVersion", PROTOCOL_VERSION)
        put(
            "capabilities",
            buildJsonObject {
                put("tools", buildJsonObject { put("listChanged", false) })
            }
        )
        put(
            "serverInfo",
            buildJsonObject {
                put("name", serverName)
                put("version", serverVersion)
            }
        )
    }

    private suspend fun toolsCall(
        id: JsonElement,
        params: JsonObject,
        userId: String,
        executor: AiMcpExecutor
    ): JsonObject {
        val name = (params["name"] as? JsonPrimitive)?.content.orEmpty()
        val tool = tools.firstOrNull { it.name == name }
            ?: return errorResponse(id, INVALID_PARAMS, "Unknown tool: $name")
        if (tool.risk != AiMcpRisk.READ) {
            // 写/发工具必须在客户端里走本机审批；HTTP 入口没有审批上下文，直接拒绝。
            return errorResponse(
                id,
                INVALID_PARAMS,
                "Tool $name requires in-app approval and is not callable over /v1/mcp"
            )
        }
        val args = (params["arguments"] as? JsonObject) ?: JsonObject(emptyMap())
        val result = runCatching { executor.executeRead(name, args, userId) }
            .getOrElse { AiMcpHostPolicy.fail(it) }
        val isError = result.startsWith(AiMcpHostPolicy.ERROR_PREFIX)
        return resultResponse(
            id,
            buildJsonObject {
                put(
                    "content",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("type", "text")
                                put("text", result)
                            }
                        )
                    }
                )
                put("isError", isError)
            }
        )
    }

    private fun toolsJson(): JsonArray = buildJsonArray {
        tools.forEach { tool ->
            add(
                buildJsonObject {
                    put("name", tool.name)
                    put("description", tool.description)
                    put("inputSchema", inputSchema(tool))
                }
            )
        }
    }

    private fun inputSchema(tool: AiMcpTool): JsonObject = buildJsonObject {
        put("type", "object")
        put(
            "properties",
            buildJsonObject {
                tool.parameters.forEach { (name, param) ->
                    put(
                        name,
                        buildJsonObject {
                            put("type", param.type)
                            put("description", param.description)
                            if (param.enumValues.isNotEmpty()) {
                                put("enum", buildJsonArray { param.enumValues.forEach { add(JsonPrimitive(it)) } })
                            }
                        }
                    )
                }
            }
        )
        put("required", buildJsonArray { tool.required.forEach { add(JsonPrimitive(it)) } })
    }

    private fun resultResponse(id: JsonElement, result: JsonObject): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", result)
    }

    private fun errorResponse(id: JsonElement?, code: Int, message: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id ?: JsonNull)
        put(
            "error",
            buildJsonObject {
                put("code", code)
                put("message", message)
            }
        )
    }

    companion object {
        const val PROTOCOL_VERSION: String = "2025-06-18"
        const val PARSE_ERROR: Int = -32700
        const val METHOD_NOT_FOUND: Int = -32601
        const val INVALID_PARAMS: Int = -32602
    }
}

/** 只读工具的执行端口：实现方负责把工具名映射到服务端仓库查询。 */
fun interface AiMcpExecutor {
    suspend fun executeRead(name: String, arguments: JsonObject, userId: String): String
}

object AiMcpHostPolicy {
    const val ERROR_PREFIX: String = "Error:"

    fun fail(error: Throwable): String = "Error: ${error.message ?: error::class.simpleName}"

    fun missingArgument(name: String): String = "Error: missing required argument $name"

    fun unknownTool(name: String): String = "Error: unknown tool $name"

    fun noResult(): String = "Error: no result"
}
