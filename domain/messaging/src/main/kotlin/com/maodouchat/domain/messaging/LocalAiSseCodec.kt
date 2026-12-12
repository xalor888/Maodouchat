package com.maodouchat.domain.messaging

import org.json.JSONObject

// SSE 流式解析簇。

object LocalAiSseCodec {

fun parseSseChat(payload: String, onDelta: (String) -> Unit): LocalAiCompletion {
    val contentBuilder = StringBuilder()
    val reasoningBuilder = StringBuilder()
    var streamError: String? = null
    payload.lineSequence().forEach { line ->
        val trimmed = line.trim()
        if (!trimmed.startsWith("data:")) return@forEach
        val data = trimmed.removePrefix("data:").trim()
        if (data == "[DONE]" || data.isBlank()) return@forEach
        val parsed = runCatching {
            val obj = JSONObject(data)
            // 上游可以在流中途（或第一条）发错误帧：Anthropic 是
            // {"type":"error","error":{...}}，OpenAI 兼容网关是 {"error":{...}}。
            sseErrorMessage(obj)?.let { message ->
                streamError = message
                return@runCatching SseDeltaParts()
            }
            val choiceDelta = obj.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("delta")
            val visible = sseDeltaParts(choiceDelta)
            if (visible.content.isEmpty() && visible.reasoning.isEmpty()) {
                val fallback = obj.optJSONArray("delta")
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
                SseDeltaParts(content = fallback)
            } else {
                visible
            }
        }.getOrNull() ?: SseDeltaParts()
        if (parsed.content.isNotEmpty()) {
            contentBuilder.append(parsed.content)
            onDelta(parsed.content)
        } else if (parsed.reasoning.isNotEmpty() && contentBuilder.isEmpty()) {
            reasoningBuilder.append(parsed.reasoning)
        }
    }
    // 中途出错：已经流出的内容照常保留在界面上，但这一轮必须判失败，
    // 否则用户会把半截回答当成完整回答，重试分类也拿不到上游原因。
    streamError?.let { message ->
        val partial = contentBuilder.toString().ifBlank { reasoningBuilder.toString() }
        return LocalAiCompletion.Error(
            if (partial.isBlank()) message else "$message\n（已输出部分内容：${partial.take(200)}）"
        )
    }
    val text = contentBuilder.toString().ifBlank { reasoningBuilder.toString() }
    if (text.isBlank()) return LocalAiCompletion.Error("empty stream")
    if (contentBuilder.isBlank() && reasoningBuilder.isNotBlank()) {
        onDelta(text)
    }
    return LocalAiCompletion.Text(text)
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
        reasoning = if (reasoning is String) reasoning else ""
    )
}

internal fun sseVisibleText(delta: JSONObject?): String {
    val parts = sseDeltaParts(delta)
    return parts.content.ifEmpty { parts.reasoning }
}

}
