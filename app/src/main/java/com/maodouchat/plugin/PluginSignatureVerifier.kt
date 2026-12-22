package com.maodouchat.plugin

import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * 插件清单签名校验结果。
 */
sealed interface SignatureVerdict {
    /** 清单未携带 `signature` 字段。 */
    data object Unsigned : SignatureVerdict

    /** 清单携带合法 `ecdsa-p256-sha256` 签名且通过验签。 */
    data object Verified : SignatureVerdict

    /** 签名格式非法、算法不支持、验签失败或与已固定公钥不一致。 */
    data class Invalid(val reason: String) : SignatureVerdict

    /** 已固定公钥但出现未预期/未知密钥状态的占位分支。 */
    data class UnknownKey(val pinnedPublicKey: String) : SignatureVerdict
}

/**
 * 声明式插件清单 ECDSA P-256（SHA256withECDSA）签名校验器。
 *
 * Canonical payload 定义：
 * `PluginManifestCodec.encode(manifest.copy(signature = null)).toByteArray(Charsets.UTF_8)`。
 * 由于 [PluginManifestCodec.encode] 使用 `buildJsonObject` 按固定字段顺序序列化，天然确定性。
 */
object PluginSignatureVerifier {
    const val ALGO_ECDSA_P256_SHA256 = "ecdsa-p256-sha256"

    const val MIN_SIG_BYTES = 8
    const val MAX_SIG_BYTES = 80
    private const val MAX_SPKI_BYTES = 512
    private const val FINGERPRINT_BYTES = 8
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    const val ERROR_UNSUPPORTED_ALGO = "PLUGIN_SIGNATURE_UNSUPPORTED_ALGO"
    const val ERROR_INVALID_KEY = "PLUGIN_SIGNATURE_INVALID_KEY"
    const val ERROR_INVALID_BYTES = "PLUGIN_SIGNATURE_INVALID_BYTES"
    const val ERROR_MISMATCH = "PLUGIN_SIGNATURE_MISMATCH"
    const val ERROR_VERIFY_ERROR = "PLUGIN_SIGNATURE_VERIFY_ERROR"
    const val ERROR_KEY_MISMATCH = "PLUGIN_SIGNATURE_KEY_MISMATCH"
    const val ERROR_SIGNATURE_REQUIRED = "PLUGIN_SIGNATURE_REQUIRED"

    // NIST P-256 (secp256r1 / prime256v1) domain parameters
    private val P256_P = BigInteger("FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF", 16)
    private val P256_A = BigInteger("FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFC", 16)
    private val P256_B = BigInteger("5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B", 16)
    private val P256_N = BigInteger("FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551", 16)
    private const val P256_H = 1

    /**
     * 生成待签名 / 待校验的规范化字节载荷。
     */
    fun canonicalPayload(manifest: PluginManifest): ByteArray =
        PluginManifestCodec.encode(manifest.copy(signature = null)).toByteArray(Charsets.UTF_8)

    /**
     * 校验 `signature` 字段结构（算法、标准 Base64、P-256 SPKI 公钥、DER 签名长度 8..80）。
     * 合法返回 `null`，非法返回错误码。不抛出异常。
     */
    fun validateSignature(signature: PluginSignature): String? =
        when (val parsed = parseMaterial(signature)) {
            is MaterialResult.Ok -> null
            is MaterialResult.Err -> parsed.reason
        }

    /**
     * 验证插件清单签名（不含 TOFU 固定比较）。所有异常一律转为 [SignatureVerdict.Invalid]，绝不抛出。
     */
    fun verify(manifest: PluginManifest): SignatureVerdict {
        val signature = manifest.signature ?: return SignatureVerdict.Unsigned
        val material = when (val parsed = parseMaterial(signature)) {
            is MaterialResult.Ok -> parsed
            is MaterialResult.Err -> return SignatureVerdict.Invalid(parsed.reason)
        }
        return try {
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(material.publicKey)
            verifier.update(canonicalPayload(manifest))
            if (verifier.verify(material.signatureBytes)) {
                SignatureVerdict.Verified
            } else {
                SignatureVerdict.Invalid(ERROR_MISMATCH)
            }
        } catch (_: Exception) {
            SignatureVerdict.Invalid(ERROR_VERIFY_ERROR)
        }
    }

    /**
     * 验证签名并比对已固定公钥（TOFU）：
     * - 未签名直接返回 [SignatureVerdict.Unsigned]（降级拒绝由安装路径返回 [ERROR_SIGNATURE_REQUIRED]）；
     * - 验签通过但与 [pinnedPublicKey] 不一致时返回 [SignatureVerdict.Invalid]（[ERROR_KEY_MISMATCH]）。
     */
    fun verifyWithPin(manifest: PluginManifest, pinnedPublicKey: String?): SignatureVerdict {
        val verdict = verify(manifest)
        if (verdict is SignatureVerdict.Verified && pinnedPublicKey != null) {
            val incomingKey = manifest.signature?.publicKey
            if (incomingKey == null || !samePublicKey(pinnedPublicKey, incomingKey)) {
                return SignatureVerdict.Invalid(ERROR_KEY_MISMATCH)
            }
        }
        return verdict
    }

    /**
     * 常量时间比对两个 Base64 X.509 SPKI 公钥是否代表同一组字节。
     */
    fun samePublicKey(aBase64: String, bBase64: String): Boolean {
        val aBytes = decodeCanonicalBase64(aBase64) ?: return false
        val bBytes = decodeCanonicalBase64(bBase64) ?: return false
        return MessageDigest.isEqual(aBytes, bBytes)
    }

    /**
     * 对 Base64 编码的 X.509 SPKI DER 公钥字节计算 SHA-256，返回 32 字节摘要（64 位小写 hex）的前 16 位小写 hex
     * （例如 `a1b2c3d4e5f60718`）。非法、空串、含空白或非规范 Base64 输入返回 `null`。
     *
     * 指纹只用于人工核对，不是安全边界。
     */
    fun keyFingerprint(publicKeyBase64: String): String? {
        val spkiBytes = decodeCanonicalBase64(publicKeyBase64) ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(spkiBytes)
        val chars = CharArray(FINGERPRINT_BYTES * 2)
        for (i in 0 until FINGERPRINT_BYTES) {
            val v = digest[i].toInt() and 0xFF
            chars[i * 2] = HEX_CHARS[v ushr 4]
            chars[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(chars)
    }

    /**
     * 严格标准 Base64 解码：拒绝空串、空白字符与非规范编码。
     */
    internal fun decodeCanonicalBase64(value: String): ByteArray? {
        if (value.isEmpty() || value.any { it.isWhitespace() }) return null
        return try {
            val decoded = Base64.getDecoder().decode(value)
            if (decoded.isEmpty()) return null
            if (Base64.getEncoder().encodeToString(decoded) != value) return null
            decoded
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    internal fun parseP256PublicKey(base64: String): ECPublicKey? {
        val bytes = decodeCanonicalBase64(base64) ?: return null
        if (bytes.size > MAX_SPKI_BYTES) return null
        return try {
            val keySpec = X509EncodedKeySpec(bytes)
            val keyFactory = KeyFactory.getInstance("EC")
            val key = keyFactory.generatePublic(keySpec) as? ECPublicKey ?: return null
            if (!isP256Curve(key)) return null
            key
        } catch (_: Exception) {
            null
        }
    }

    private fun isP256Curve(key: ECPublicKey): Boolean {
        val params = key.params ?: return false
        val field = params.curve?.field as? ECFieldFp ?: return false
        return field.p == P256_P &&
            params.curve.a == P256_A &&
            params.curve.b == P256_B &&
            params.order == P256_N &&
            params.cofactor == P256_H
    }

    private sealed interface MaterialResult {
        data class Ok(
            val publicKey: ECPublicKey,
            val signatureBytes: ByteArray,
        ) : MaterialResult

        data class Err(val reason: String) : MaterialResult
    }

    private fun parseMaterial(signature: PluginSignature): MaterialResult {
        if (signature.algo != ALGO_ECDSA_P256_SHA256) {
            return MaterialResult.Err(ERROR_UNSUPPORTED_ALGO)
        }
        val pubKey = parseP256PublicKey(signature.publicKey)
            ?: return MaterialResult.Err(ERROR_INVALID_KEY)
        val sigBytes = decodeCanonicalBase64(signature.sig)
            ?: return MaterialResult.Err(ERROR_INVALID_BYTES)
        if (sigBytes.size !in MIN_SIG_BYTES..MAX_SIG_BYTES) {
            return MaterialResult.Err(ERROR_INVALID_BYTES)
        }
        return MaterialResult.Ok(publicKey = pubKey, signatureBytes = sigBytes)
    }
}
