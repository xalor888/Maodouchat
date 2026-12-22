package com.maodouchat.plugin

import com.maodouchat.domain.messaging.MaodouThemePackageCodec
import com.maodouchat.domain.messaging.ThemeFileColorPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 声明式插件类型（纯数据，不加载任何脚本或原生代码）。
 */
enum class PluginKind {
    THEME,
    DECLARATIVE_UI,
}

/**
 * 插件主题槽位覆盖（浅 / 深变体独立存储，键限定在 [ThemeFileColorPolicy.SLOTS]）。
 */
data class PluginTheme(
    val light: Map<String, Int> = emptyMap(),
    val dark: Map<String, Int> = emptyMap(),
) {
    val isEmpty: Boolean
        get() = light.isEmpty() && dark.isEmpty()

    val totalSlotCount: Int
        get() = light.size + dark.size
}

/**
 * 声明式 UI 扩展点：当前仅包含纯数据消息装饰规则，不注入视图也不执行代码。
 */
data class PluginUiSpec(
    val messageDecorations: List<MessageDecorationRule> = emptyList(),
) {
    val isEmpty: Boolean
        get() = messageDecorations.isEmpty()
}

data class MessageDecorationRule(
    val id: String,
    val match: DecorationMatch,
    val badge: DecorationBadge? = null,
)

data class DecorationMatch(
    val type: String? = null,
    val textContains: String? = null,
)

data class DecorationBadge(
    val text: String,
    val color: Int? = null,
)

/**
 * 声明式插件清单的可选数字签名（ECDSA P-256 + SHA-256）。
 *
 * - [algo] 固定为 [PluginSignatureVerifier.ALGO_ECDSA_P256_SHA256]；
 * - [publicKey] 为标准 Base64 编码的 X.509 SubjectPublicKeyInfo（P-256 公钥）；
 * - [sig] 为标准 Base64 编码的 DER ECDSA 签名（8..80 字节）。
 */
data class PluginSignature(
    val algo: String,
    val publicKey: String,
    val sig: String,
)

/**
 * 纯数据声明式插件清单（`maodou-plugin/1` JSON）。
 *
 * 安全边界：
 * - 不支持、不加载任何可执行代码 / 脚本 / WASM / 动态 dex。
 * - 解析前校验体积上限（256KB UTF-8）和 JSON 嵌套深度（防栈溢出）。
 * - 递归扫描所有对象键，出现 `script`/`code`/`eval`/`wasm` 等禁止键直接拒绝（`PLUGIN_FORBIDDEN_KEY`）。
 * - 色值校验直接复用 [MaodouThemePackageCodec.parseStrictHexColor]（仅 `#RRGGBB` / `#AARRGGBB`）。
 * - 可选 `signature` 字段用于 ECDSA P-256 签名校验与 TOFU 公钥固定。
 * - 未知字段一律忽略，保持前向兼容。
 */
data class PluginManifest(
    val format: String = PluginManifestCodec.FORMAT_V1,
    val id: String,
    val name: String,
    val version: String,
    val author: String = "",
    val description: String = "",
    val kind: PluginKind,
    val theme: PluginTheme? = null,
    val ui: PluginUiSpec? = null,
    val signature: PluginSignature? = null,
)

sealed interface PluginError {
    val reason: String

    data object Empty : PluginError {
        override val reason: String = "PLUGIN_EMPTY"
    }

    data object TooLarge : PluginError {
        override val reason: String = "PLUGIN_TOO_LARGE"
    }

    data object InvalidJson : PluginError {
        override val reason: String = "PLUGIN_INVALID_JSON"
    }

    data class ForbiddenKey(val key: String) : PluginError {
        override val reason: String = "PLUGIN_FORBIDDEN_KEY"
    }

    data class UnsupportedFormat(val found: String?) : PluginError {
        override val reason: String = "PLUGIN_UNSUPPORTED_FORMAT"
    }

    data class InvalidId(val found: String?) : PluginError {
        override val reason: String = "PLUGIN_INVALID_ID"
    }

    data class InvalidField(val field: String) : PluginError {
        override val reason: String = "PLUGIN_INVALID_FIELD"
    }

    data class InvalidColor(val location: String, val raw: String) : PluginError {
        override val reason: String = "PLUGIN_INVALID_COLOR"
    }

    data class InvalidSignature(val detail: String) : PluginError {
        override val reason: String = "PLUGIN_INVALID_SIGNATURE"
    }
}

sealed interface PluginDecodeResult {
    data class Ok(val manifest: PluginManifest) : PluginDecodeResult

    data class Failure(val error: PluginError) : PluginDecodeResult {
        val reason: String
            get() = error.reason
    }
}

object PluginManifestCodec {
    const val FORMAT_V1 = "maodou-plugin/1"
    const val MAX_SIZE_BYTES = 256 * 1024
    const val MAX_NESTING_DEPTH = 32
    const val MAX_NAME_LENGTH = 80
    const val MAX_VERSION_LENGTH = 32
    const val MAX_AUTHOR_LENGTH = 64
    const val MAX_DESCRIPTION_LENGTH = 512
    const val MAX_MATCH_TYPE_LENGTH = 64
    const val MAX_MATCH_TEXT_LENGTH = 128
    const val MAX_BADGE_TEXT_LENGTH = 32
    const val MAX_DECORATIONS = 64

    val ID_REGEX = Regex("^[a-z0-9_.-]{3,64}$")
    private val RULE_ID_REGEX = Regex("^[a-z0-9_.-]{1,64}$")
    private val KNOWN_SLOTS: Set<String> = ThemeFileColorPolicy.SLOTS.toSet()

    /**
     * 禁止出现在插件清单任意嵌套层级的键名（小写匹配），防止清单被用作代码载体。
     */
    val FORBIDDEN_KEYS: Set<String> = setOf(
        "script",
        "scripts",
        "code",
        "eval",
        "wasm",
        "javascript",
        "dex",
        "bytecode",
        "exec",
    )

    private val json = Json { prettyPrint = true }

    fun encode(manifest: PluginManifest): String {
        val root = buildJsonObject {
            put("format", FORMAT_V1)
            put("id", manifest.id)
            put("name", manifest.name)
            put("version", manifest.version)
            put("author", manifest.author)
            put("description", manifest.description)
            put("kind", manifest.kind.name)
            manifest.theme?.takeIf { !it.isEmpty }?.let { theme ->
                put(
                    "theme",
                    buildJsonObject {
                        put("light", buildSlotJsonObject(theme.light))
                        put("dark", buildSlotJsonObject(theme.dark))
                    },
                )
            }
            manifest.ui?.takeIf { !it.isEmpty }?.let { ui ->
                put(
                    "ui",
                    buildJsonObject {
                        put(
                            "messageDecorations",
                            buildJsonArray {
                                ui.messageDecorations.forEach { rule ->
                                    add(
                                        buildJsonObject {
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
                                        },
                                    )
                                }
                            },
                        )
                    },
                )
            }
            manifest.signature?.let { sig ->
                put(
                    "signature",
                    buildJsonObject {
                        put("algo", sig.algo)
                        put("publicKey", sig.publicKey)
                        put("sig", sig.sig)
                    },
                )
            }
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    fun decode(text: String): PluginDecodeResult {
        if (exceedsMaxSize(text)) {
            return PluginDecodeResult.Failure(PluginError.TooLarge)
        }
        val normalized = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (normalized.isBlank()) {
            return PluginDecodeResult.Failure(PluginError.Empty)
        }
        if (exceedsJsonNestingDepth(normalized, MAX_NESTING_DEPTH)) {
            return PluginDecodeResult.Failure(PluginError.InvalidJson)
        }
        val root = try {
            json.parseToJsonElement(normalized) as? JsonObject
                ?: return PluginDecodeResult.Failure(PluginError.InvalidJson)
        } catch (_: Exception) {
            return PluginDecodeResult.Failure(PluginError.InvalidJson)
        }

        findForbiddenKey(root)?.let { key ->
            return PluginDecodeResult.Failure(PluginError.ForbiddenKey(key))
        }

        val format = stringOrNull(root["format"])
        if (format != FORMAT_V1) {
            return PluginDecodeResult.Failure(PluginError.UnsupportedFormat(format))
        }

        val id = stringOrNull(root["id"])?.trim()
        if (id == null || !ID_REGEX.matches(id)) {
            return PluginDecodeResult.Failure(PluginError.InvalidId(id))
        }

        val name = parseRequiredString(root["name"], "name", MAX_NAME_LENGTH)
            ?: return PluginDecodeResult.Failure(PluginError.InvalidField("name"))

        val version = parseRequiredString(root["version"], "version", MAX_VERSION_LENGTH)
            ?: return PluginDecodeResult.Failure(PluginError.InvalidField("version"))

        val author = when (val result = parseOptionalString(root["author"], "author", MAX_AUTHOR_LENGTH)) {
            is OptionalStringResult.Ok -> result.value
            is OptionalStringResult.Err -> return PluginDecodeResult.Failure(result.error)
        }

        val description = when (val result = parseOptionalString(root["description"], "description", MAX_DESCRIPTION_LENGTH)) {
            is OptionalStringResult.Ok -> result.value
            is OptionalStringResult.Err -> return PluginDecodeResult.Failure(result.error)
        }

        val kindRaw = stringOrNull(root["kind"])?.trim()?.uppercase()
        val kind = when (kindRaw) {
            PluginKind.THEME.name -> PluginKind.THEME
            PluginKind.DECLARATIVE_UI.name -> PluginKind.DECLARATIVE_UI
            else -> return PluginDecodeResult.Failure(PluginError.InvalidField("kind"))
        }

        val theme = when (val result = parseTheme(root["theme"])) {
            is ThemeParseResult.Ok -> result.theme
            is ThemeParseResult.Err -> return PluginDecodeResult.Failure(result.error)
        }

        val ui = when (val result = parseUiSpec(root["ui"])) {
            is UiParseResult.Ok -> result.ui
            is UiParseResult.Err -> return PluginDecodeResult.Failure(result.error)
        }

        val signature = when (val result = parseSignature(root["signature"])) {
            is SignatureParseResult.Ok -> result.signature
            is SignatureParseResult.Err -> return PluginDecodeResult.Failure(result.error)
        }

        return PluginDecodeResult.Ok(
            PluginManifest(
                format = FORMAT_V1,
                id = id,
                name = name,
                version = version,
                author = author,
                description = description,
                kind = kind,
                theme = theme,
                ui = ui,
                signature = signature,
            ),
        )
    }

    private fun buildSlotJsonObject(slots: Map<String, Int>): JsonObject = buildJsonObject {
        ThemeFileColorPolicy.SLOTS.forEach { slot ->
            val argb = slots[slot] ?: return@forEach
            put(slot, ThemeFileColorPolicy.formatArgb(argb))
        }
    }

    private fun findForbiddenKey(element: JsonElement): String? = when (element) {
        is JsonObject -> {
            for ((key, value) in element) {
                if (key.trim().lowercase() in FORBIDDEN_KEYS) {
                    return key
                }
                findForbiddenKey(value)?.let { return it }
            }
            null
        }
        is JsonArray -> {
            for (item in element) {
                findForbiddenKey(item)?.let { return it }
            }
            null
        }
        else -> null
    }

    private fun parseRequiredString(elem: JsonElement?, field: String, maxLen: Int): String? {
        val primitive = elem as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        val value = primitive.content.trim()
        if (value.isEmpty() || value.length > maxLen) return null
        return value
    }

    private sealed interface OptionalStringResult {
        data class Ok(val value: String) : OptionalStringResult
        data class Err(val error: PluginError) : OptionalStringResult
    }

    private fun parseOptionalString(elem: JsonElement?, field: String, maxLen: Int): OptionalStringResult {
        if (elem == null || elem is JsonNull) return OptionalStringResult.Ok("")
        val primitive = elem as? JsonPrimitive
            ?: return OptionalStringResult.Err(PluginError.InvalidField(field))
        if (!primitive.isString) {
            return OptionalStringResult.Err(PluginError.InvalidField(field))
        }
        val value = primitive.content.trim()
        if (value.length > maxLen) {
            return OptionalStringResult.Err(PluginError.InvalidField(field))
        }
        return OptionalStringResult.Ok(value)
    }

    private sealed interface ThemeParseResult {
        data class Ok(val theme: PluginTheme?) : ThemeParseResult
        data class Err(val error: PluginError) : ThemeParseResult
    }

    private fun parseTheme(elem: JsonElement?): ThemeParseResult {
        if (elem == null || elem is JsonNull) return ThemeParseResult.Ok(null)
        if (elem !is JsonObject) {
            return ThemeParseResult.Err(PluginError.InvalidField("theme"))
        }

        val hasLight = elem.containsKey("light")
        val hasDark = elem.containsKey("dark")
        if (hasLight || hasDark) {
            val light = when (val res = parseSlotMap("theme.light", elem["light"])) {
                is SlotMapResult.Ok -> res.slots
                is SlotMapResult.Err -> return ThemeParseResult.Err(res.error)
            }
            val dark = when (val res = parseSlotMap("theme.dark", elem["dark"])) {
                is SlotMapResult.Ok -> res.slots
                is SlotMapResult.Err -> return ThemeParseResult.Err(res.error)
            }
            val parsed = PluginTheme(light = light, dark = dark)
            return ThemeParseResult.Ok(parsed.takeIf { !it.isEmpty })
        }

        // Flat slot-map shorthand: { "accent": "#3390EC" } applies to both light and dark.
        val flat = when (val res = parseSlotMap("theme", elem)) {
            is SlotMapResult.Ok -> res.slots
            is SlotMapResult.Err -> return ThemeParseResult.Err(res.error)
        }
        val parsed = PluginTheme(light = flat, dark = flat)
        return ThemeParseResult.Ok(parsed.takeIf { !it.isEmpty })
    }

    private sealed interface SlotMapResult {
        data class Ok(val slots: Map<String, Int>) : SlotMapResult
        data class Err(val error: PluginError) : SlotMapResult
    }

    private fun parseSlotMap(location: String, elem: JsonElement?): SlotMapResult {
        if (elem == null || elem is JsonNull) return SlotMapResult.Ok(emptyMap())
        if (elem !is JsonObject) {
            return SlotMapResult.Err(PluginError.InvalidField(location))
        }
        val out = LinkedHashMap<String, Int>()
        for ((slotKey, rawValue) in elem) {
            if (slotKey !in KNOWN_SLOTS) continue
            val primitive = rawValue as? JsonPrimitive
            if (primitive == null || !primitive.isString) {
                return SlotMapResult.Err(PluginError.InvalidColor("$location.$slotKey", rawValue.toString()))
            }
            val parsed = MaodouThemePackageCodec.parseStrictHexColor(primitive.content)
                ?: return SlotMapResult.Err(PluginError.InvalidColor("$location.$slotKey", primitive.content))
            out[slotKey] = parsed
        }
        return SlotMapResult.Ok(out)
    }

    private sealed interface UiParseResult {
        data class Ok(val ui: PluginUiSpec?) : UiParseResult
        data class Err(val error: PluginError) : UiParseResult
    }

    private fun parseUiSpec(elem: JsonElement?): UiParseResult {
        if (elem == null || elem is JsonNull) return UiParseResult.Ok(null)
        if (elem !is JsonObject) {
            return UiParseResult.Err(PluginError.InvalidField("ui"))
        }
        val decsElem = elem["messageDecorations"]
        if (decsElem == null || decsElem is JsonNull) {
            return UiParseResult.Ok(null)
        }
        if (decsElem !is JsonArray || decsElem.size > MAX_DECORATIONS) {
            return UiParseResult.Err(PluginError.InvalidField("ui.messageDecorations"))
        }
        val rules = ArrayList<MessageDecorationRule>(decsElem.size)
        val seenIds = HashSet<String>(decsElem.size)
        for (i in decsElem.indices) {
            val ruleObj = decsElem[i] as? JsonObject
                ?: return UiParseResult.Err(PluginError.InvalidField("ui.messageDecorations[$i]"))
            val ruleId = stringOrNull(ruleObj["id"])?.trim()
            if (ruleId == null || !RULE_ID_REGEX.matches(ruleId) || !seenIds.add(ruleId)) {
                return UiParseResult.Err(PluginError.InvalidField("ui.messageDecorations[$i].id"))
            }
            val matchObj = ruleObj["match"] as? JsonObject
                ?: return UiParseResult.Err(PluginError.InvalidField("ui.messageDecorations[$i].match"))

            val matchType = when (val res = parseOptionalString(matchObj["type"], "ui.messageDecorations[$i].match.type", MAX_MATCH_TYPE_LENGTH)) {
                is OptionalStringResult.Ok -> res.value.takeIf { it.isNotEmpty() }
                is OptionalStringResult.Err -> return UiParseResult.Err(res.error)
            }
            val matchTextContains = when (val res = parseOptionalString(matchObj["textContains"], "ui.messageDecorations[$i].match.textContains", MAX_MATCH_TEXT_LENGTH)) {
                is OptionalStringResult.Ok -> res.value.takeIf { it.isNotEmpty() }
                is OptionalStringResult.Err -> return UiParseResult.Err(res.error)
            }
            if (matchType == null && matchTextContains == null) {
                return UiParseResult.Err(PluginError.InvalidField("ui.messageDecorations[$i].match"))
            }

            val badgeElem = ruleObj["badge"]
            val badge = when (badgeElem) {
                null, JsonNull -> null
                is JsonObject -> {
                    val badgeText = parseRequiredString(badgeElem["text"], "ui.messageDecorations[$i].badge.text", MAX_BADGE_TEXT_LENGTH)
                        ?: return UiParseResult.Err(PluginError.InvalidField("ui.messageDecorations[$i].badge.text"))
                    val colorElem = badgeElem["color"]
                    val badgeColor = when (colorElem) {
                        null, JsonNull -> null
                        is JsonPrimitive -> {
                            if (!colorElem.isString) {
                                return UiParseResult.Err(
                                    PluginError.InvalidColor("ui.messageDecorations[$i].badge.color", colorElem.toString()),
                                )
                            }
                            MaodouThemePackageCodec.parseStrictHexColor(colorElem.content)
                                ?: return UiParseResult.Err(
                                    PluginError.InvalidColor("ui.messageDecorations[$i].badge.color", colorElem.content),
                                )
                        }
                        else -> return UiParseResult.Err(
                            PluginError.InvalidColor("ui.messageDecorations[$i].badge.color", colorElem.toString()),
                        )
                    }
                    DecorationBadge(text = badgeText, color = badgeColor)
                }
                else -> return UiParseResult.Err(PluginError.InvalidField("ui.messageDecorations[$i].badge"))
            }

            rules.add(
                MessageDecorationRule(
                    id = ruleId,
                    match = DecorationMatch(type = matchType, textContains = matchTextContains),
                    badge = badge,
                ),
            )
        }
        val spec = PluginUiSpec(messageDecorations = rules)
        return UiParseResult.Ok(spec.takeIf { !it.isEmpty })
    }

    private sealed interface SignatureParseResult {
        data class Ok(val signature: PluginSignature?) : SignatureParseResult
        data class Err(val error: PluginError) : SignatureParseResult
    }

    private fun parseSignature(elem: JsonElement?): SignatureParseResult {
        if (elem == null || elem is JsonNull) return SignatureParseResult.Ok(null)
        if (elem !is JsonObject) {
            return SignatureParseResult.Err(PluginError.InvalidSignature("signature must be an object"))
        }
        val algo = stringOrNull(elem["algo"])?.trim()
            ?: return SignatureParseResult.Err(PluginError.InvalidSignature("missing algo"))
        val publicKey = stringOrNull(elem["publicKey"])
            ?: return SignatureParseResult.Err(PluginError.InvalidSignature("missing publicKey"))
        val sig = stringOrNull(elem["sig"])
            ?: return SignatureParseResult.Err(PluginError.InvalidSignature("missing sig"))

        val candidate = PluginSignature(algo = algo, publicKey = publicKey, sig = sig)
        val invalidReason = PluginSignatureVerifier.validateSignature(candidate)
        if (invalidReason != null) {
            return SignatureParseResult.Err(PluginError.InvalidSignature(invalidReason))
        }
        return SignatureParseResult.Ok(candidate)
    }

    private fun stringOrNull(elem: JsonElement?): String? =
        (elem as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun exceedsMaxSize(text: String): Boolean {
        if (text.length > MAX_SIZE_BYTES) return true
        return text.toByteArray(Charsets.UTF_8).size > MAX_SIZE_BYTES
    }

    private fun exceedsJsonNestingDepth(text: String, maxDepth: Int): Boolean {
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
}
