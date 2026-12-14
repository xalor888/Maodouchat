package com.maodouchat.server.service

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `/v1/mcp`：把服务端可读数据按 MCP 2025-06-18 暴露给外部客户端。
 *
 * 只做协议翻译、工具级 scope 校验与身份绑定；执行走 [AiMcpExecutor]，所以本机审批语义
 * 不会因为多了一个 HTTP 入口而绕开：写/发工具既不在 `tools/list` 里，也不可 `tools/call`。
 */
class AiMcpService(
    private val tools: List<AiMcpExternalTool> = aiMcpExternalTools,
    private val serverName: String = "maodouchat-server",
    private val serverTitle: String = "Maodouchat MCP Server",
    private val serverVersion: String = "1.0.0"
) {

    /**
     * 返回 JSON-RPC 响应；通知（没有 id）返回 null，由路由回 202 空体。
     *
     * [scopes] 来自 access token 的 `scope` claim；没有 claim 时使用
     * [AiMcpReadScopeGate.effectiveScopes] 的全量只读默认值。
     */
    suspend fun handle(
        raw: String,
        userId: String,
        scopes: Set<String>,
        executor: AiMcpExecutor
    ): JsonObject? {
        val root = try {
            Json.parseToJsonElement(raw)
        } catch (_: Exception) {
            return AiMcpJsonRpc.error(null, AiMcpJsonRpc.PARSE_ERROR, "Parse error")
        }
        if (root !is JsonObject) {
            return AiMcpJsonRpc.error(
                null,
                AiMcpJsonRpc.INVALID_REQUEST,
                "Invalid Request: expected one JSON-RPC object"
            )
        }

        val hasId = root.containsKey("id")
        val id = root["id"]
        if (!hasId) {
            // Notification：MCP 只要求初始化后的 notifications/initialized，但 JSON-RPC 规定
            // 通知一律不返回响应；未知通知也按 202 接受，不影响后续请求。
            val method = root.string("method")
                ?: return AiMcpJsonRpc.error(
                    null,
                    AiMcpJsonRpc.INVALID_REQUEST,
                    "Invalid Request: method must be a string"
                )
            if (!isValidJsonRpcVersion(root)) {
                return AiMcpJsonRpc.error(
                    null,
                    AiMcpJsonRpc.INVALID_REQUEST,
                    "Invalid Request: jsonrpc must be \"2.0\""
                )
            }
            val params = root["params"]
            if (params != null && params !is JsonObject) {
                return AiMcpJsonRpc.error(
                    null,
                    AiMcpJsonRpc.INVALID_PARAMS,
                    "Invalid params: params must be an object"
                )
            }
            if (method.isBlank()) {
                return AiMcpJsonRpc.error(
                    null,
                    AiMcpJsonRpc.INVALID_REQUEST,
                    "Invalid Request: method must not be blank"
                )
            }
            return null
        }

        if (id == null || id is JsonNull || !isValidId(id)) {
            return AiMcpJsonRpc.error(
                null,
                AiMcpJsonRpc.INVALID_REQUEST,
                "Invalid Request: id must be a string or number and must not be null"
            )
        }
        if (!isValidJsonRpcVersion(root)) {
            return AiMcpJsonRpc.error(
                id,
                AiMcpJsonRpc.INVALID_REQUEST,
                "Invalid Request: jsonrpc must be \"2.0\""
            )
        }
        val method = root.string("method")
            ?: return AiMcpJsonRpc.error(
                id,
                AiMcpJsonRpc.INVALID_REQUEST,
                "Invalid Request: method must be a string"
            )
        val params = when (val value = root["params"]) {
            null -> JsonObject(emptyMap())
            is JsonObject -> value
            else -> return AiMcpJsonRpc.error(
                id,
                AiMcpJsonRpc.INVALID_PARAMS,
                "Invalid params: params must be an object"
            )
        }

        return try {
            when (method) {
                "initialize" -> initialize(id, params)
                "ping" -> AiMcpJsonRpc.result(id, buildJsonObject { })
                "tools/list" -> toolsList(id, params, scopes)
                "tools/call" -> toolsCall(id, params, userId, scopes, executor)
                else -> AiMcpJsonRpc.error(
                    id,
                    AiMcpJsonRpc.METHOD_NOT_FOUND,
                    "Method not found: $method"
                )
            }
        } catch (_: Throwable) {
            AiMcpJsonRpc.error(id, AiMcpJsonRpc.INTERNAL_ERROR, "Internal error")
        }
    }

    private fun initialize(id: JsonElement, params: JsonObject): JsonObject {
        val protocolVersion = params.string("protocolVersion")
            ?: return AiMcpJsonRpc.error(
                id,
                AiMcpJsonRpc.INVALID_PARAMS,
                "Invalid params: protocolVersion is required"
            )
        if (protocolVersion.isBlank()) {
            return AiMcpJsonRpc.error(
                id,
                AiMcpJsonRpc.INVALID_PARAMS,
                "Invalid params: protocolVersion must not be blank"
            )
        }
        val capabilities = params["capabilities"]
        if (capabilities != null && capabilities !is JsonObject) {
            return AiMcpJsonRpc.error(
                id,
                AiMcpJsonRpc.INVALID_PARAMS,
                "Invalid params: capabilities must be an object"
            )
        }
        val clientInfo = params["clientInfo"]
        if (clientInfo != null && clientInfo !is JsonObject) {
            return AiMcpJsonRpc.error(
                id,
                AiMcpJsonRpc.INVALID_PARAMS,
                "Invalid params: clientInfo must be an object"
            )
        }
        return AiMcpJsonRpc.result(
            id,
            buildJsonObject {
                put("protocolVersion", PROTOCOL_VERSION)
                put(
                    "capabilities",
                    buildJsonObject {
                        put(
                            "tools",
                            buildJsonObject {
                                put("listChanged", false)
                            }
                        )
                    }
                )
                put(
                    "serverInfo",
                    buildJsonObject {
                        put("name", serverName)
                        put("title", serverTitle)
                        put("version", serverVersion)
                    }
                )
                put(
                    "instructions",
                    "Read-only access to the signed-in Maodouchat account. " +
                        "Message bodies are end-to-end encrypted and are not available to the server."
                )
            }
        )
    }

    private fun toolsList(id: JsonElement, params: JsonObject, scopes: Set<String>): JsonObject {
        val cursor = params["cursor"]
        if (cursor != null && (cursor !is JsonPrimitive || !cursor.isString)) {
            return AiMcpJsonRpc.error(
                id,
                AiMcpJsonRpc.INVALID_PARAMS,
                "Invalid params: cursor must be a string"
            )
        }
        val visible = AiMcpReadScopeGate.visibleTools(tools, scopes)
        return AiMcpJsonRpc.result(
            id,
            buildJsonObject {
                put(
                    "tools",
                    buildJsonArray {
                        visible.forEach { add(it.toJson()) }
                    }
                )
                // No pagination: an explicit empty cursor tells clients the list is complete.
                put("nextCursor", "")
            }
        )
    }

    private suspend fun toolsCall(
        id: JsonElement,
        params: JsonObject,
        userId: String,
        scopes: Set<String>,
        executor: AiMcpExecutor
    ): JsonObject {
        val name = params.string("name")
            ?: return AiMcpJsonRpc.error(
                id,
                AiMcpJsonRpc.INVALID_PARAMS,
                "Invalid params: name is required"
            )
        val tool = tools.firstOrNull { it.name == name }
            ?: return AiMcpJsonRpc.error(
                id,
                AiMcpJsonRpc.METHOD_NOT_FOUND,
                "Unknown tool: $name"
            )
        if (!AiMcpReadScopeGate.allows(scopes, tool.requiredScope)) {
            return AiMcpJsonRpc.result(
                id,
                toolResult("Error: insufficient scope; $name requires ${tool.requiredScope}")
            )
        }
        val arguments = when (val value = params["arguments"]) {
            null -> JsonObject(emptyMap())
            is JsonObject -> value
            else -> return AiMcpJsonRpc.error(
                id,
                AiMcpJsonRpc.INVALID_PARAMS,
                "Invalid params: arguments must be an object"
            )
        }
        val schemaError = AiMcpSchemaValidator.validate(arguments, tool.inputSchema)
        if (schemaError != null) {
            return AiMcpJsonRpc.error(
                id,
                AiMcpJsonRpc.INVALID_PARAMS,
                "Invalid params: $schemaError"
            )
        }

        val text = try {
            executor.executeRead(name, arguments, userId)
        } catch (error: Exception) {
            AiMcpHostPolicy.fail(error)
        }
        return AiMcpJsonRpc.result(id, toolResult(text.ifBlank { AiMcpHostPolicy.noResult() }))
    }

    private fun toolResult(text: String): JsonObject = buildJsonObject {
        put(
            "content",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("type", "text")
                        put("text", text)
                    }
                )
            }
        )
        put("isError", text.startsWith(AiMcpHostPolicy.ERROR_PREFIX))
    }

    private fun AiMcpExternalTool.toJson(): JsonObject = buildJsonObject {
        put("name", name)
        put("title", title)
        put("description", description)
        put("inputSchema", inputSchema)
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content

    private fun isValidJsonRpcVersion(root: JsonObject): Boolean =
        (root["jsonrpc"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content == "2.0"

    private fun isValidId(id: JsonElement): Boolean {
        if (id !is JsonPrimitive || id is JsonNull) return false
        if (id.isString) return true
        return id.content.toLongOrNull() != null || id.content.toDoubleOrNull() != null
    }

    companion object {
        const val PROTOCOL_VERSION: String = "2025-06-18"
    }
}

/** 只读工具的执行端口：实现方负责把工具名映射到服务端仓库查询。 */
fun interface AiMcpExecutor {
    suspend fun executeRead(name: String, arguments: JsonObject, userId: String): String
}

object AiMcpHostPolicy {
    const val ERROR_PREFIX: String = "Error:"

    fun fail(error: Throwable): String =
        "Error: tool execution failed (${error::class.simpleName ?: "unknown"})"

    fun missingArgument(name: String): String = "Error: missing required argument $name"

    fun unknownTool(name: String): String = "Error: unknown tool $name"

    fun noResult(): String = "Error: no result"
}
