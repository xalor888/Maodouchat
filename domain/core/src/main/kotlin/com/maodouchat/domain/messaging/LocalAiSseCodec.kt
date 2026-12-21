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
    return runCatching { ssePartsFor(JSONObject(data)) }.getOrNull()
}

/**
 * 按事件来源分派：
 * - Chat Completions：`choices[0].delta`（保持原样）
 * - Anthropic Messages：`content_block_start/delta` 的 text/thinking/tool_use
 * - OpenAI Responses：`response.output_text.delta` / `function_call_arguments.*`
 *
 * 未知形状仍走旧的嵌套 delta 文本回落，避免既有网关的兼容分支回归。
 */
private fun ssePartsFor(obj: JSONObject): SseDeltaParts {
    if (obj.has("choices")) {
        val choiceDelta = obj.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("delta")
        val visible = sseDeltaParts(choiceDelta)
        return if (visible.content.isEmpty() && visible.reasoning.isEmpty() && visible.toolCallDeltas.isEmpty()) {
            SseDeltaParts(content = sseFallbackText(obj))
        } else {
            visible
        }
    }
    anthropicSseParts(obj)?.let { return it }
    responsesSseParts(obj)?.let { return it }
    return SseDeltaParts(content = sseFallbackText(obj))
}

private fun anthropicSseParts(obj: JSONObject): SseDeltaParts? =
    when (obj.optString("type")) {
        "content_block_start" -> anthropicBlockStart(obj)
        "content_block_delta" -> anthropicBlockDelta(obj)
        "content_block_stop", "message_start", "message_delta", "message_stop", "ping" ->
            SseDeltaParts()
        else -> null
    }

private fun anthropicBlockStart(obj: JSONObject): SseDeltaParts {
    val block = obj.optJSONObject("content_block") ?: return SseDeltaParts()
    return when (block.optString("type")) {
        "tool_use" -> {
            val input = block.opt("input")
            val arguments = when (input) {
                is JSONObject -> input.takeIf { it.length() > 0 }?.toString()
                is JSONArray -> input.takeIf { it.length() > 0 }?.toString()
                is String -> input.takeIf { it.isNotBlank() }
                else -> null
            }
            SseDeltaParts(
                toolCallDeltas = listOf(
                    SseToolCallDelta(
                        index = obj.optInt("index", 0),
                        id = block.optString("id").takeIf { it.isNotBlank() },
                        name = block.optString("name").takeIf { it.isNotBlank() },
                        arguments = arguments,
                        replaceArguments = arguments != null
                    )
                )
            )
        }
        "text" -> SseDeltaParts(content = block.opt("text") as? String ?: "")
        "thinking" -> SseDeltaParts(reasoning = block.opt("thinking") as? String ?: "")
        else -> SseDeltaParts()
    }
}

private fun anthropicBlockDelta(obj: JSONObject): SseDeltaParts {
    val delta = obj.optJSONObject("delta") ?: return SseDeltaParts()
    val index = obj.optInt("index", 0)
    return when (delta.optString("type")) {
        "text_delta" -> SseDeltaParts(content = delta.opt("text") as? String ?: "")
        "thinking_delta" -> SseDeltaParts(reasoning = delta.opt("thinking") as? String ?: "")
        "input_json_delta" -> {
            val partial = delta.opt("partial_json") as? String ?: ""
            SseDeltaParts(
                toolCallDeltas = if (partial.isEmpty()) {
                    emptyList()
                } else {
                    listOf(SseToolCallDelta(index = index, arguments = partial))
                }
            )
        }
        // 事件缺 delta.type 时按字段名回退。
        else -> SseDeltaParts(
            content = delta.opt("text") as? String ?: "",
            reasoning = delta.opt("thinking") as? String ?: "",
            toolCallDeltas = (delta.opt("partial_json") as? String)
                ?.takeIf { it.isNotEmpty() }
                ?.let { listOf(SseToolCallDelta(index = index, arguments = it)) }
                .orEmpty()
        )
    }
}

private fun responsesSseParts(obj: JSONObject): SseDeltaParts? {
    val type = obj.optString("type")
    if (!type.startsWith("response.")) return null
    return when (type) {
        "response.output_text.delta" ->
            SseDeltaParts(content = obj.opt("delta") as? String ?: "")
        "response.function_call_arguments.delta" ->
            SseDeltaParts(
                toolCallDeltas = (obj.opt("delta") as? String)
                    ?.takeIf { it.isNotEmpty() }
                    ?.let {
                        listOf(
                            SseToolCallDelta(index = obj.optInt("output_index", 0), arguments = it)
                        )
                    }
                    .orEmpty()
            )
        "response.function_call_arguments.done" ->
            SseDeltaParts(
                toolCallDeltas = (obj.opt("arguments") as? String)
                    ?.takeIf { it.isNotBlank() }
                    ?.let {
                        listOf(
                            SseToolCallDelta(
                                index = obj.optInt("output_index", 0),
                                arguments = it,
                                replaceArguments = true
                            )
                        )
                    }
                    .orEmpty()
            )
        "response.output_item.added", "response.output_item.done" -> {
            val item = obj.optJSONObject("item") ?: return SseDeltaParts()
            responsesToolItem(
                index = obj.optInt("output_index", 0),
                item = item,
                replaceArguments = type == "response.output_item.done"
            )
        }
        // response.output_text.done / response.completed 里的整段文本只用于收尾，
        // 文本已经通过 output_text.delta 增量回调，不能再拼一遍。
        else -> SseDeltaParts()
    }
}

private fun responsesToolItem(
    index: Int,
    item: JSONObject,
    replaceArguments: Boolean
): SseDeltaParts {
    if (item.optString("type") !in setOf("function_call", "tool_call")) return SseDeltaParts()
    val arguments = (item.opt("arguments") as? String)?.takeIf { it.isNotBlank() }
    return SseDeltaParts(
        toolCallDeltas = listOf(
            SseToolCallDelta(
                index = index,
                id = (item.opt("call_id") as? String)?.takeIf { it.isNotBlank() }
                    ?: (item.opt("id") as? String)?.takeIf { it.isNotBlank() },
                name = (item.opt("name") as? String)?.takeIf { it.isNotBlank() }
                    ?: (item.optJSONObject("function")?.opt("name") as? String)
                        ?.takeIf { it.isNotBlank() },
                arguments = arguments,
                replaceArguments = replaceArguments && arguments != null
            )
        )
    )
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
        val parsed = ssePartsFor(obj)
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
        delta.arguments?.let {
            if (delta.replaceArguments) builder.arguments.clear()
            builder.arguments.append(it)
        }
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
    val error = obj.optJSONObject("error")
        ?: obj.optJSONObject("response")?.optJSONObject("error")
        ?: return null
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
