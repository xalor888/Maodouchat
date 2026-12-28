package com.maodouchat.plugin

import com.maodouchat.domain.messaging.ThemeFileColorPolicy
import kotlinx.serialization.json.JsonObject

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
    internal val RULE_ID_REGEX = Regex("^[a-z0-9_.-]{1,64}$")
    internal val KNOWN_SLOTS: Set<String> = ThemeFileColorPolicy.SLOTS.toSet()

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

    fun encode(manifest: PluginManifest): String =
        PluginManifestEncoder.encode(manifest)

    internal fun encodeToJsonObject(manifest: PluginManifest): JsonObject =
        PluginManifestEncoder.toJsonObject(manifest)

    fun decode(text: String): PluginDecodeResult =
        PluginManifestParser.decode(text)
}
