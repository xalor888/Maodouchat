package com.maodouchat.plugin

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.Locale

internal object PluginManifestGuard {
    fun exceedsMaxSize(
        text: String,
        maxBytes: Int = PluginManifestCodec.MAX_SIZE_BYTES,
    ): Boolean {
        if (text.length > maxBytes) return true
        return text.toByteArray(Charsets.UTF_8).size > maxBytes
    }

    fun normalize(text: String): String =
        text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')

    fun exceedsJsonNestingDepth(
        text: String,
        maxDepth: Int = PluginManifestCodec.MAX_NESTING_DEPTH,
    ): Boolean {
        var depth = 0
        var inString = false
        var escaped = false
        for (ch in text) {
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{', '[' -> {
                    depth += 1
                    if (depth > maxDepth) return true
                }
                '}', ']' -> if (depth > 0) depth -= 1
            }
        }
        return false
    }

    fun findForbiddenKey(
        element: JsonElement,
        forbiddenKeys: Set<String> = PluginManifestCodec.FORBIDDEN_KEYS,
    ): String? {
        val stack = ArrayDeque<JsonElement>()
        stack.addLast(element)
        while (stack.isNotEmpty()) {
            when (val current = stack.removeLast()) {
                is JsonObject -> {
                    val entries = current.entries.toList()
                    for ((key, _) in entries) {
                        if (key.trim().lowercase(Locale.ROOT) in forbiddenKeys) {
                            return key
                        }
                    }
                    for (index in entries.lastIndex downTo 0) {
                        val value = entries[index].value
                        if (value is JsonObject || value is JsonArray) {
                            stack.addLast(value)
                        }
                    }
                }
                is JsonArray -> {
                    for (index in current.lastIndex downTo 0) {
                        val item = current[index]
                        if (item is JsonObject || item is JsonArray) {
                            stack.addLast(item)
                        }
                    }
                }
                else -> Unit
            }
        }
        return null
    }
}
