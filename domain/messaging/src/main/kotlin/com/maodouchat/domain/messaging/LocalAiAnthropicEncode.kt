package com.maodouchat.domain.messaging

import org.json.JSONArray
import org.json.JSONObject

// Anthropic Messages 请求编码簇。

object LocalAiAnthropicEncode {

    fun anthropicBody(
        provider: LocalAiProvider,
        messages: List<AgentChatMessage>,
        tools: List<Map<String, Any?>>?,
        stream: Boolean
    ): JSONObject {
        val system = messages.filter { it.role == "system" }.joinToString("\n") { it.content }.trim()
        val body = JSONObject()
            .put("model", provider.model)
            .put("max_tokens", provider.clampedMaxTokens())
            .put("stream", stream && tools.isNullOrEmpty())
            .put("messages", encodeAnthropicMessages(messages))
        if (system.isNotBlank()) body.put("system", system)
        provider.temperature?.let { body.put("temperature", it.coerceIn(0.0, 1.0)) }
        provider.topP?.let { body.put("top_p", it.coerceIn(0.0, 1.0)) }
        if (!tools.isNullOrEmpty()) {
            body.put("tools", encodeAnthropicTools(tools))
            body.put("stream", false)
        }
        return body
    }

    /**
     * Anthropic Messages 要求 user/assistant 严格交替；连续同角色会 400。
     * 历史里两条连续 user（上一轮失败后又发一句）在这里合并成一条 user 消息，
     * 连续 assistant 同理合并——不丢任何文本，只是并进同一轮。
     */
    private fun encodeAnthropicMessages(messages: List<AgentChatMessage>): JSONArray {
        val array = JSONArray()
        var pendingToolResults = JSONArray()

        fun flushTools() {
            if (pendingToolResults.length() == 0) return
            appendTurn(array, "user", pendingToolResults)
            pendingToolResults = JSONArray()
        }

        messages.filter { it.role != "system" }.forEach { m ->
            when (m.role) {
                "tool" -> {
                    pendingToolResults.put(
                        JSONObject()
                            .put("type", "tool_result")
                            .put("tool_use_id", m.toolCallId.orEmpty())
                            .put("content", m.content)
                    )
                }
                "assistant" -> {
                    flushTools()
                    val content = JSONArray()
                    if (m.content.isNotBlank()) {
                        content.put(JSONObject().put("type", "text").put("text", m.content))
                    }
                    m.toolCalls.forEach { call ->
                        val input = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }
                            .getOrElse { JSONObject() }
                        content.put(
                            JSONObject()
                                .put("type", "tool_use")
                                .put("id", call.id)
                                .put("name", call.name)
                                .put("input", input)
                        )
                    }
                    if (content.length() == 0) {
                        content.put(JSONObject().put("type", "text").put("text", ""))
                    }
                    appendTurn(array, "assistant", content)
                }
                else -> {
                    flushTools()
                    appendTurn(
                        array,
                        "user",
                        JSONArray().put(JSONObject().put("type", "text").put("text", m.content))
                    )
                }
            }
        }
        flushTools()
        return array
    }

    /**
     * 同角色相邻时并入上一条，保证 user/assistant 交替。
     * 纯文本块仍编码成普通字符串（与改动前逐字一致），只有混入 tool_result /
     * tool_use 时才用块数组。
     */
    private fun appendTurn(array: JSONArray, role: String, blocks: JSONArray) {
        val last = array.optJSONObject(array.length() - 1)
        if (last != null && last.optString("role") == role) {
            val merged = existingBlocks(last.opt("content")) + blocks.toBlockList()
            last.put("content", encodeBlocks(merged))
            return
        }
        array.put(JSONObject().put("role", role).put("content", encodeBlocks(blocks.toBlockList())))
    }

    private fun existingBlocks(content: Any?): List<JSONObject> = when (content) {
        is JSONArray -> content.toBlockList()
        is String -> if (content.isEmpty()) {
            listOf(JSONObject().put("type", "text").put("text", content))
        } else {
            listOf(JSONObject().put("type", "text").put("text", content))
        }
        else -> emptyList()
    }

    private fun JSONArray.toBlockList(): List<JSONObject> =
        (0 until length()).mapNotNull { optJSONObject(it) }

    private fun encodeBlocks(blocks: List<JSONObject>): Any {
        // 单块且非空时保持改动前的普通字符串编码（逐字不变）；其余用块数组。
        if (blocks.size == 1 && blocks[0].optString("type") == "text") {
            val text = blocks[0].optString("text")
            if (text.isNotEmpty()) return text
        }
        if (blocks.isNotEmpty() && blocks.all { it.optString("type") == "text" } &&
            blocks.any { it.optString("text").isEmpty() }
        ) {
            val array = JSONArray()
            blocks.forEach { array.put(it) }
            return array
        }
        if (blocks.all { it.optString("type") == "text" }) {
            return blocks.joinToString("\n") { it.optString("text") }
        }
        val array = JSONArray()
        blocks.forEach { array.put(it) }
        return array
    }

    private fun encodeAnthropicTools(tools: List<Map<String, Any?>>): JSONArray {
        val array = JSONArray()
        tools.forEach { spec ->
            val fn = spec["function"] as? Map<*, *> ?: return@forEach
            array.put(
                JSONObject()
                    .put("name", fn["name"])
                    .put("description", fn["description"])
                    .put("input_schema", LocalAiProtocolCodec.toJson(fn["parameters"]))
            )
        }
        return array
    }
}
