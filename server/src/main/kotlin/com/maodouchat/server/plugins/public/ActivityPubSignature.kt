package com.maodouchat.server.plugins

import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * ActivityPub **入站 HTTP Signature** 解析与验签（B1 第一片）。
 *
 * 只做三件纯计算的事，不做网络、不碰数据库：
 * 1. 解析 `Signature` 头（cavage-12 风格 `key="value"` 列表）；
 * 2. 按 `headers` 列表拼出**签名串**（`(request-target)` 特例为 `method path`）；
 * 3. 用 Ed25519 公钥（X.509 SPKI，DER 或 PEM）验签。
 *
 * ## 严格性
 * - 缺少 `keyId` / `signature` → 解析失败；
 * - 签名串里任一被引用头缺失（值为 null）→ **验签失败**（不允许"跳过头"式宽松）；
 * - `headers` 缺省为 `(request-target) host date`（与 Mastodon 一致）；
 * - 任何解析/验签异常一律返回 false（fail-closed）。
 *
 * ## 边界（诚实标注）
 * 本文件**不**做：`keyId` 的远程取钥（需要网络与缓存）、`digest` 头对 body 的校验、
 * 时钟偏移检查、重放防护。这些属于后续批次；因此**不要**仅凭本片就宣称 inbox 已安全。
 */
internal object ActivityPubSignature {

    /** 缺省参与签名的头（cavage 规范里的常见最小集）。 */
    const val DEFAULT_HEADERS: String = "(request-target) host date"

    /** `Signature` 头里的必需字段。 */
    private val REQUIRED_FIELDS = listOf("keyId", "signature")

    /** 解析 `Signature` 头；格式非法或缺必需字段返回 null。 */
    fun parseHeader(header: String?): Map<String, String>? {
        if (header.isNullOrBlank()) return null
        val fields = linkedMapOf<String, String>()
        var index = 0
        while (index < header.length) {
            val eq = header.indexOf('=', index)
            if (eq <= index) return null
            val name = header.substring(index, eq).trim()
            if (name.isEmpty()) return null
            var valueStart = eq + 1
            while (valueStart < header.length && header[valueStart] == ' ') valueStart++
            if (valueStart >= header.length || header[valueStart] != '"') return null
            val valueEnd = header.indexOf('"', valueStart + 1)
            if (valueEnd < 0) return null
            fields[name] = header.substring(valueStart + 1, valueEnd)
            index = valueEnd + 1
            while (index < header.length && (header[index] == ',' || header[index] == ' ')) index++
        }
        if (REQUIRED_FIELDS.any { fields[it].isNullOrBlank() }) return null
        return fields
    }

    /** 取 `headers` 字段（逗号/空格分隔），缺省为 [DEFAULT_HEADERS]。 */
    fun headerNames(fields: Map<String, String>): List<String> {
        val raw = fields["headers"]?.takeIf { it.isNotBlank() } ?: DEFAULT_HEADERS
        return raw.split(' ').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    }

    /**
     * 拼签名串。`headerValue` 用于取具体头的值；`(request-target)` 由调用方传入
     * （通常为 `"post /ap/channels/x/inbox"`）。
     *
     * 任一被引用头的值为 null 时返回 null —— 调用方据此直接判失败。
     */
    fun buildSigningString(
        headerNames: List<String>,
        headerValue: (String) -> String?,
    ): String? {
        if (headerNames.isEmpty()) return null
        val lines = ArrayList<String>(headerNames.size)
        for (name in headerNames) {
            val value = headerValue(name) ?: return null
            lines += "$name: $value"
        }
        return lines.joinToString("\n")
    }

    /**
     * 用 Ed25519 公钥验签。`publicKeyDer` 为 X.509 SPKI DER 或 PEM 文本；
     * `signatureBase64` 为 `Signature` 头里的 `signature` 值。
     */
    fun verify(publicKeyDer: String, signingString: String, signatureBase64: String): Boolean {
        if (publicKeyDer.isBlank() || signingString.isEmpty() || signatureBase64.isBlank()) return false
        return runCatching {
            val keyBytes = decodeKey(publicKeyDer) ?: return false
            val key: PublicKey = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(keyBytes))
            val signatureBytes = Base64.getDecoder().decode(signatureBase64)
            if (signatureBytes.size != ED25519_SIGNATURE_BYTES) return false
            val verifier = Signature.getInstance("Ed25519")
            verifier.initVerify(key)
            verifier.update(signingString.toByteArray(Charsets.UTF_8))
            verifier.verify(signatureBytes)
        }.getOrDefault(false)
    }

    private const val ED25519_SIGNATURE_BYTES = 64

    /** 接受 BASE64(DER) 或 PEM；PEM 去掉头尾与换行。 */
    private fun decodeKey(raw: String): ByteArray? {
        val trimmed = raw.trim()
        val base64 = if (trimmed.startsWith(PEM_BEGIN)) {
            trimmed.removePrefix(PEM_BEGIN).removeSuffix(PEM_END)
                .replace("\r", "")
                .replace("\n", "")
                .trim()
        } else {
            trimmed
        }
        return runCatching { Base64.getDecoder().decode(base64) }.getOrNull()
    }

    private const val PEM_BEGIN = "-----BEGIN PUBLIC KEY-----"
    private const val PEM_END = "-----END PUBLIC KEY-----"
}
