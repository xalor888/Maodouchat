package com.maodouchat.domain.messaging

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Streamable HTTP 传输：每个 JSON-RPC 消息 POST 到 MCP endpoint，响应体即一条 JSON。
 *
 * 这是 MCP 2025-03-26 起的 `streamable-http` 形态；服务端若返回 SSE 单帧，
 * 这里取其中最后一条 `data:` 行的 JSON，兼容两种实现。
 */
class McpHttpTransport(
    private val endpoint: String,
    private val httpClient: OkHttpClient,
    private val headers: Map<String, String> = emptyMap()
) : McpTransport {

    /**
     * Streamable HTTP 的会话握手：`initialize` 响应头会下发 `Mcp-Session-Id`，
     * 之后每个请求都必须回传，否则真实的 MCP server（官方 SDK 实现）一律 400。
     */
    @Volatile
    private var sessionId: String? = null

    override suspend fun exchange(requestJson: String): String = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(endpoint)
            .addHeader("Content-Type", JSON_MEDIA)
            .addHeader("Accept", "application/json, text/event-stream")
            .post(requestJson.toRequestBody(JSON_MEDIA_TYPE))
        headers.forEach { (name, value) -> builder.addHeader(name, value) }
        sessionId?.let { builder.addHeader(SESSION_HEADER, it) }
        httpClient.newCall(builder.build()).execute().use { response ->
            response.header(SESSION_HEADER)?.takeIf { it.isNotBlank() }?.let { sessionId = it }
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                error("MCP HTTP ${response.code}: ${body.take(200)}")
            }
            extractJson(body)
        }
    }

    private fun extractJson(body: String): String {
        val trimmed = body.trim()
        if (trimmed.startsWith("{")) return trimmed
        // SSE：取最后一条 data: 负载。
        return trimmed.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("data:") }
            .map { it.removePrefix("data:").trim() }
            .lastOrNull { it.startsWith("{") }
            ?: error("MCP HTTP 响应既不是 JSON 也不是 SSE")
    }

    companion object {
        private const val JSON_MEDIA = "application/json"
        private const val SESSION_HEADER = "Mcp-Session-Id"
        private val JSON_MEDIA_TYPE = JSON_MEDIA.toMediaType()
    }
}
