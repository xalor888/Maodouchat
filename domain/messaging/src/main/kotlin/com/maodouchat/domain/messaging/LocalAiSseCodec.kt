package com.maodouchat.domain.messaging

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

// SSE 流式解析簇。
//
// 增量读取与整段回落共用同一个 SseChatAccumulator：流式分支每读一行
// `data:` 就喂一次 SseChatAccumulator.acceptLine，`parseSseChat(payload)`
// 只是把一个完整 payload 按行拆开喂给同一个累加器，避免两套解析漂移。

object LocalAiSseCodec {

fun parseSseChat(payload: String, onDelta: (String) -> Unit): LocalAiCompletion =
    SseChatAccumulator(onDelta).use { accumulator ->
        payload.lineSequence().forEach { accumulator.acceptLine(it) }
        accumulator.result()
    }

/**
 * 单行增量入口：只认 `data:` 行，返回该行解析出的内容/推理/工具增量。
 * 非 data 行、`[DONE]`、空白与坏 JSON 都返回 null 或空值，不抛异常。
 */
fun parseSseLine(line: String): SseDeltaParts? {
    val trimmed = line.trim()
    if (!trimmed.startsWith("data:")) return null
    val data = trimmed.removePrefix("data:").trim()
    if (data == "[DONE]" || data.isBlank()) return null
    return runCatching {
        val obj = JSONObject(data)
        val choiceDelta = obj.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("delta")
        val visible = sseDeltaParts(choiceDelta)
        if (visible.content.isEmpty() && visible.reasoning.isEmpty() && visible.toolCallDeltas.isEmpty()) {
            SseDeltaParts(content = sseFallbackText(obj))
        } else {
            visible
        }
    }.getOrNull()
}

private fun sseFallbackText(obj: JSONObject): String =
    obj.optJSONArray("delta")
        ?.optJSONObject(0)
        ?.optJSONObject("text")
        ?.optString("text")
        .orEmpty()
        .ifEmpty {
            obj.optJSONObject("delta")
                ?.optJSONArray("text")
                ?.optJSONObject(0)
                ?.optString("text")
                .orEmpty()
        }

private fun sseToolCallDeltas(delta: JSONObject?): List<SseToolCallDelta> {
    val array = delta?.optJSONArray("tool_calls") ?: return emptyList()
    if (array.length() == 0) return emptyList()
    return buildList {
        for (i in 0 until array.length()) {
            val entry = array.optJSONObject(i) ?: continue
            val function = entry.optJSONObject("function")
            val index = entry.opt("index").let { if (it is Int) it else i }
            add(
                SseToolCallDelta(
                    index = index,
                    id = entry.opt("id") as? String,
                    name = function?.opt("name") as? String,
                    arguments = function?.let { fn ->
                        when (val args = fn.opt("arguments")) {
                            is String -> args
                            is JSONObject, is JSONArray -> args.toString()
                            else -> null
                        }
                    }
                )
            )
        }
    }
}

/** 把同一条流里的 content/reasoning/tool_calls 增量拼接成最终结果。 */
internal class SseChatAccumulator(
    private val onDelta: (String) -> Unit,
) : AutoCloseable {
    private val contentBuilder = StringBuilder()
    private val reasoningBuilder = StringBuilder()
    private val toolCalls = linkedMapOf<Int, ToolCallBuilder>()
    private var streamError: String? = null

    fun acceptLine(line: String): SseDeltaParts? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("data:")) return null
        val data = trimmed.removePrefix("data:").trim()
        if (data == "[DONE]" || data.isBlank()) return null
        val obj = runCatching { JSONObject(data) }.getOrNull() ?: return null
        sseErrorMessage(obj)?.let { message ->
            streamError = message
            return SseDeltaParts()
        }
        val parsed = parseSseLine(line) ?: return null
        if (parsed.content.isNotEmpty()) {
            contentBuilder.append(parsed.content)
            onDelta(parsed.content)
        } else if (parsed.reasoning.isNotEmpty() && contentBuilder.isEmpty()) {
            reasoningBuilder.append(parsed.reasoning)
        }
        parsed.toolCallDeltas.forEach { mergeToolCallDelta(it) }
        return parsed
    }

    private fun mergeToolCallDelta(delta: SseToolCallDelta) {
        val builder = toolCalls.getOrPut(delta.index) { ToolCallBuilder() }
        delta.id?.takeIf { it.isNotBlank() }?.let { builder.id = it }
        delta.name?.takeIf { it.isNotBlank() }?.let { builder.name = it }
        delta.arguments?.let { builder.arguments.append(it) }
    }

    fun result(): LocalAiCompletion {
        streamError?.let { message ->
            val partial = contentBuilder.toString().ifBlank { reasoningBuilder.toString() }
            return LocalAiCompletion.Error(
                if (partial.isBlank()) message else "$message\n（已输出部分内容：${partial.take(200)}）"
            )
        }
        if (toolCalls.isNotEmpty()) {
            val calls = toolCalls.entries
                .sortedBy { it.key }
                .mapNotNull { (_, builder) ->
                    if (builder.name.isNullOrBlank()) return@mapNotNull null
                    AgentToolCall(
                        id = builder.id?.takeIf { it.isNotBlank() }
                            ?: "call_${UUID.randomUUID()}",
                        name = builder.name.orEmpty(),
                        argumentsJson = builder.arguments.toString()
                    )
                }
            if (calls.isNotEmpty()) {
                return LocalAiCompletion.Tools(calls, contentBuilder.toString())
            }
        }
        val text = contentBuilder.toString().ifBlank { reasoningBuilder.toString() }
        if (text.isBlank()) return LocalAiCompletion.Error("empty stream")
        if (contentBuilder.isBlank() && reasoningBuilder.isNotBlank()) {
            onDelta(text)
        }
        return LocalAiCompletion.Text(text)
    }

    override fun close() = Unit

    private class ToolCallBuilder {
        var id: String? = null
        var name: String? = null
        val arguments = StringBuilder()
    }
}

/** 从 SSE 帧里取上游错误原因；没有错误返回 null。 */
private fun sseErrorMessage(obj: JSONObject): String? {
    val error = obj.optJSONObject("error") ?: return null
    val message = error.optString("message").ifBlank {
        error.optString("type").ifBlank { error.toString() }
    }
    return message
}

/**
 * Split Chat Completions SSE deltas. OpenCode zen (and similar gateways)
 * stream `reasoning_content` first. [JSONObject.optString] returns "" for a
 * missing key, which must not mask later fallbacks or look like empty content.
 */

internal fun sseDeltaParts(delta: JSONObject?): SseDeltaParts {
    if (delta == null) return SseDeltaParts()
    val content = delta.opt("content")
    val reasoning = delta.opt("reasoning_content")
    return SseDeltaParts(
        content = if (content is String) content else "",
        reasoning = if (reasoning is String) reasoning else "",
        toolCallDeltas = sseToolCallDeltas(delta)
    )
}

internal fun sseVisibleText(delta: JSONObject?): String {
    val parts = sseDeltaParts(delta)
    return parts.content.ifEmpty { parts.reasoning }
}

}
