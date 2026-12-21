package com.maodouchat.domain.messaging

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Maodou 主题包纯函数模型与编解码器（`maodou-theme/1` JSON）。
 *
 * 设计约束：
 * - 严格解析：校验 `format`、字段类型、色值格式（仅 `#RRGGBB` / `#AARRGGBB`）和体积上限（64KB UTF-8）。
 * - 前向兼容：未知顶层键、未知变体键、未知槽位键、未知 `accent`/`bubbleRadius` 值一律忽略。
 * - `.attheme` 兼容：[decodeAuto] 在非 JSON 文本时复用 [ThemeFileColorPolicy.parseThemeFile]，不重复实现。
 */
data class MaodouThemePackage(
    val format: String = MaodouThemePackageCodec.FORMAT_V1,
    val name: String = "",
    val lightSlots: Map<String, Int> = emptyMap(),
    val darkSlots: Map<String, Int> = emptyMap(),
    val accent: String? = null,
    val bubbleRadius: String? = null,
) {
    val totalColorCount: Int
        get() = lightSlots.size + darkSlots.size

    val hasAnySetting: Boolean
        get() = lightSlots.isNotEmpty() || darkSlots.isNotEmpty() || accent != null || bubbleRadius != null
}

enum class ThemePackageSource {
    MAODOU_JSON,
    ATTHEME,
}

sealed interface ThemePackageError {
    data object Empty : ThemePackageError
    data object TooLarge : ThemePackageError
    data object InvalidJson : ThemePackageError
    data class UnsupportedFormat(val found: String?) : ThemePackageError
    data class InvalidField(val field: String) : ThemePackageError
    data class InvalidColor(val variant: String, val slot: String, val raw: String) : ThemePackageError
    data object NoValidColors : ThemePackageError
}

sealed interface ThemePackageDecodeResult {
    data class Success(
        val themePackage: MaodouThemePackage,
        val source: ThemePackageSource,
    ) : ThemePackageDecodeResult

    data class Failure(
        val error: ThemePackageError,
    ) : ThemePackageDecodeResult
}

object MaodouThemePackageCodec {
    const val FORMAT_V1 = "maodou-theme/1"
    const val MAX_SIZE_BYTES = 64 * 1024
    const val MAX_NAME_LENGTH = 64

    val VALID_BUBBLE_SHAPES: Set<String> = setOf("default", "tg", "round")

    private val KNOWN_SLOTS: Set<String> = ThemeFileColorPolicy.SLOTS.toSet()
    private val STRICT_HEX_REGEX = Regex("^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$")
    private val json = Json { prettyPrint = true }

    fun encode(themePackage: MaodouThemePackage): String {
        val safeName = themePackage.name.trim().take(MAX_NAME_LENGTH)
        val lightObj = buildSlotJsonObject(themePackage.lightSlots)
        val darkObj = buildSlotJsonObject(themePackage.darkSlots)
        val root = buildJsonObject {
            put("format", FORMAT_V1)
            put("name", safeName)
            put(
                "slots",
                buildJsonObject {
                    put("light", lightObj)
                    put("dark", darkObj)
                },
            )
            themePackage.accent
                ?.trim()
                ?.lowercase()
                ?.takeIf { it in ThemeAccentPolicy.VALID_ACCENTS }
                ?.let { put("accent", it) }
            themePackage.bubbleRadius
                ?.trim()
                ?.lowercase()
                ?.takeIf { it in VALID_BUBBLE_SHAPES }
                ?.let { put("bubbleRadius", it) }
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    /**
     * 严格解析 `maodou-theme/1` JSON 文本。
     */
    fun decode(text: String): ThemePackageDecodeResult {
        if (exceedsMaxSize(text)) return ThemePackageDecodeResult.Failure(ThemePackageError.TooLarge)
        val normalized = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (normalized.isBlank()) return ThemePackageDecodeResult.Failure(ThemePackageError.Empty)
        // 64KB 限制拦不住「深度嵌套的 64KB」：kotlinx.serialization 解析会递归到栈溢出
        // （StackOverflowError 不是 Exception，catch 不到）。先线性扫描括号深度再解析。
        if (exceedsJsonNestingDepth(normalized)) {
            return ThemePackageDecodeResult.Failure(ThemePackageError.InvalidJson)
        }

        val root = try {
            json.parseToJsonElement(normalized) as? JsonObject
                ?: return ThemePackageDecodeResult.Failure(ThemePackageError.InvalidJson)
        } catch (_: Exception) {
            return ThemePackageDecodeResult.Failure(ThemePackageError.InvalidJson)
        }

        val formatElem = root["format"]
        val format = (formatElem as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (format != FORMAT_V1) {
            return ThemePackageDecodeResult.Failure(ThemePackageError.UnsupportedFormat(format))
        }

        val name = when (val elem = root["name"]) {
            null, JsonNull -> ""
            is JsonPrimitive -> {
                if (!elem.isString) {
                    return ThemePackageDecodeResult.Failure(ThemePackageError.InvalidField("name"))
                }
                elem.content.trim().take(MAX_NAME_LENGTH)
            }
            else -> return ThemePackageDecodeResult.Failure(ThemePackageError.InvalidField("name"))
        }

        var lightSlots: Map<String, Int> = emptyMap()
        var darkSlots: Map<String, Int> = emptyMap()
        when (val slotsElem = root["slots"]) {
            null, JsonNull -> Unit
            is JsonObject -> {
                when (val lightResult = parseVariantSlots("light", slotsElem["light"])) {
                    is VariantParseResult.Ok -> lightSlots = lightResult.slots
                    is VariantParseResult.Err -> return ThemePackageDecodeResult.Failure(lightResult.error)
                }
                when (val darkResult = parseVariantSlots("dark", slotsElem["dark"])) {
                    is VariantParseResult.Ok -> darkSlots = darkResult.slots
                    is VariantParseResult.Err -> return ThemePackageDecodeResult.Failure(darkResult.error)
                }
            }
            else -> return ThemePackageDecodeResult.Failure(ThemePackageError.InvalidField("slots"))
        }

        val accent = when (val elem = root["accent"]) {
            null, JsonNull -> null
            is JsonPrimitive -> {
                if (!elem.isString) {
                    return ThemePackageDecodeResult.Failure(ThemePackageError.InvalidField("accent"))
                }
                elem.content.trim().lowercase().takeIf { it in ThemeAccentPolicy.VALID_ACCENTS }
            }
            else -> return ThemePackageDecodeResult.Failure(ThemePackageError.InvalidField("accent"))
        }

        val bubbleRadius = when (val elem = root["bubbleRadius"]) {
            null, JsonNull -> null
            is JsonPrimitive -> {
                if (!elem.isString) {
                    return ThemePackageDecodeResult.Failure(ThemePackageError.InvalidField("bubbleRadius"))
                }
                elem.content.trim().lowercase().takeIf { it in VALID_BUBBLE_SHAPES }
            }
            else -> return ThemePackageDecodeResult.Failure(ThemePackageError.InvalidField("bubbleRadius"))
        }

        return ThemePackageDecodeResult.Success(
            themePackage = MaodouThemePackage(
                format = FORMAT_V1,
                name = name,
                lightSlots = lightSlots,
                darkSlots = darkSlots,
                accent = accent,
                bubbleRadius = bubbleRadius,
            ),
            source = ThemePackageSource.MAODOU_JSON,
        )
    }

    /** 线性扫描 JSON 结构深度（跳过字符串与转义）；主题包合法结构不超过 4 层，64 足够宽松。 */
    private fun exceedsJsonNestingDepth(text: String, maxDepth: Int = 64): Boolean {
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

    /**
     * 自动识别导入文本：以 `{` 开头走严格 `maodou-theme/1` JSON；否则兼容 `.attheme` 文本，
     * 复用 [ThemeFileColorPolicy.parseThemeFile] 并应用到 [targetVariant]（`light`/`dark`）。
     */
    fun decodeAuto(text: String, targetVariant: String = "light"): ThemePackageDecodeResult {
        if (exceedsMaxSize(text)) return ThemePackageDecodeResult.Failure(ThemePackageError.TooLarge)
        val trimmed = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (trimmed.isBlank()) return ThemePackageDecodeResult.Failure(ThemePackageError.Empty)

        if (trimmed.startsWith("{")) {
            return decode(trimmed)
        }

        val parsed = ThemeFileColorPolicy.parseThemeFile(trimmed)
        if (parsed.isEmpty()) {
            return ThemePackageDecodeResult.Failure(ThemePackageError.NoValidColors)
        }
        val normalizedVariant = if (targetVariant == "dark") "dark" else "light"
        return ThemePackageDecodeResult.Success(
            themePackage = if (normalizedVariant == "dark") {
                MaodouThemePackage(darkSlots = parsed)
            } else {
                MaodouThemePackage(lightSlots = parsed)
            },
            source = ThemePackageSource.ATTHEME,
        )
    }

    fun parseStrictHexColor(raw: String): Int? {
        val trimmed = raw.trim()
        if (!STRICT_HEX_REGEX.matches(trimmed)) return null
        return ThemeFileColorPolicy.parseColorValue(trimmed)
    }

    private fun exceedsMaxSize(text: String): Boolean {
        if (text.length > MAX_SIZE_BYTES) return true
        return text.toByteArray(Charsets.UTF_8).size > MAX_SIZE_BYTES
    }

    private fun buildSlotJsonObject(slots: Map<String, Int>): JsonObject = buildJsonObject {
        ThemeFileColorPolicy.SLOTS.forEach { slot ->
            val argb = slots[slot] ?: return@forEach
            put(slot, ThemeFileColorPolicy.formatArgb(argb))
        }
    }

    private sealed interface VariantParseResult {
        data class Ok(val slots: Map<String, Int>) : VariantParseResult
        data class Err(val error: ThemePackageError) : VariantParseResult
    }

    private fun parseVariantSlots(variant: String, element: JsonElement?): VariantParseResult {
        if (element == null || element is JsonNull) return VariantParseResult.Ok(emptyMap())
        if (element !is JsonObject) {
            return VariantParseResult.Err(ThemePackageError.InvalidField("slots.$variant"))
        }
        val out = LinkedHashMap<String, Int>()
        for ((slotKey, rawValue) in element) {
            if (slotKey !in KNOWN_SLOTS) continue
            val primitive = rawValue as? JsonPrimitive
            if (primitive == null || !primitive.isString) {
                return VariantParseResult.Err(
                    ThemePackageError.InvalidColor(variant, slotKey, rawValue.toString())
                )
            }
            val parsed = parseStrictHexColor(primitive.content)
                ?: return VariantParseResult.Err(
                    ThemePackageError.InvalidColor(variant, slotKey, primitive.content)
                )
            out[slotKey] = parsed
        }
        return VariantParseResult.Ok(out)
    }
}
