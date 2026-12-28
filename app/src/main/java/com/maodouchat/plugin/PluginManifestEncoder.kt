package com.maodouchat.plugin

import com.maodouchat.domain.messaging.ThemeFileColorPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object PluginManifestEncoder {
    internal val json: Json = Json { prettyPrint = true }

    fun encode(manifest: PluginManifest): String =
        json.encodeToString(JsonObject.serializer(), toJsonObject(manifest))

    fun toJsonObject(manifest: PluginManifest): JsonObject = buildJsonObject {
        put("format", PluginManifestCodec.FORMAT_V1)
        put("id", manifest.id)
        put("name", manifest.name)
        put("version", manifest.version)
        put("author", manifest.author)
        put("description", manifest.description)
        put("kind", manifest.kind.name)
        manifest.theme?.takeIf { !it.isEmpty }?.let { theme ->
            put("theme", buildThemeJsonObject(theme))
        }
        manifest.ui?.takeIf { !it.isEmpty }?.let { ui ->
            put("ui", buildUiJsonObject(ui))
        }
        manifest.signature?.let { sig ->
            put("signature", buildSignatureJsonObject(sig))
        }
    }

    private fun buildThemeJsonObject(theme: PluginTheme): JsonObject = buildJsonObject {
        put("light", buildSlotJsonObject(theme.light))
        put("dark", buildSlotJsonObject(theme.dark))
    }

    private fun buildSlotJsonObject(slots: Map<String, Int>): JsonObject = buildJsonObject {
        ThemeFileColorPolicy.SLOTS.forEach { slot ->
            val argb = slots[slot] ?: return@forEach
            put(slot, ThemeFileColorPolicy.formatArgb(argb))
        }
    }

    private fun buildUiJsonObject(ui: PluginUiSpec): JsonObject = buildJsonObject {
        put(
            "messageDecorations",
            buildJsonArray {
                ui.messageDecorations.forEach { rule ->
                    add(buildDecorationRuleJsonObject(rule))
                }
            },
        )
    }

    private fun buildDecorationRuleJsonObject(rule: MessageDecorationRule): JsonObject = buildJsonObject {
        put("id", rule.id)
        put(
            "match",
            buildJsonObject {
                rule.match.type?.let { put("type", it) }
                rule.match.textContains?.let { put("textContains", it) }
            },
        )
        rule.badge?.let { badge ->
            put(
                "badge",
                buildJsonObject {
                    put("text", badge.text)
                    badge.color?.let {
                        put("color", ThemeFileColorPolicy.formatArgb(it))
                    }
                },
            )
        }
    }

    private fun buildSignatureJsonObject(signature: PluginSignature): JsonObject = buildJsonObject {
        put("algo", signature.algo)
        put("publicKey", signature.publicKey)
        put("sig", signature.sig)
    }
}
