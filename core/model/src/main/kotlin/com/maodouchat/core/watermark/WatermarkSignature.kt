package com.maodouchat.core.watermark

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.security.KeyFactory

/**
 * 文本水印的**非对称签名**原语（B5）。
 *
 * ## 解决什么问题
 *
 * `mw/1` 的完整性由 HMAC-SHA256 保证，而 HMAC 用的是**对称密钥**：`kw/1` 帧把同一把密钥
 * 分发给接收方（群聊里会分发给全体成员）。于是**任何拿到该密钥的成员都能伪造出可验证的水印**——
 * 这在群聊场景下削弱了「溯源」的意义。
 *
 * 本原语引入 **ECDSA P-256（SHA256withECDSA）** 的**分离签名**：发送方用自己的私钥对水印载荷
 * 摘要签名，接收方只用**公钥**验签。公钥可以随意分发（`kp/1` 帧，见后续批次），而**私钥不出本机**，
 * 因此群内其他成员即便持有 HMAC 密钥，也无法产出能通过签名校验的帧。
 *
 * ## 为什么选 ECDSA P-256 而不是 Ed25519
 *
 * Android 的 `Ed25519` 支持从 API 33 才有，而 `EC`（P-256）+ `SHA256withECDSA` 在更老的系统上就可用；
 * 同时它与插件清单签名（`PluginSignatureVerifier`）使用同一套原语，减少算法面。
 *
 * ## 严格性
 *
 * - 公钥必须是合法的 **X.509 SPKI DER**，长度 ≤ [MAX_PUBLIC_KEY_BYTES]；
 * - 签名必须是 **DER**（不是 JOSE 的 r||s 拼接），长度 ∈ [MIN_SIGNATURE_BYTES, MAX_SIGNATURE_BYTES]；
 * - 待签数据长度上限 [MAX_SIGNED_BYTES]（水印载荷本身 ≤ [TextWatermarkFormat.MAX_PAYLOAD_BYTES]）；
 * - 任何解析/验签异常一律**返回 false**（fail-closed），不向上抛。
 *
 * ## 与其他帧的关系（诚实说明当前进度）
 *
 * 本文件只提供**原语**：`kp/1`（公钥分发帧）与 `sg/1`（分离签名帧）的编解码、以及客户端
 * 「首次分发 + 验签」接入尚未实现，见 `docs/rescue-roadmap.md` 的 B5 条目。
 */
object WatermarkSignature {

    /** 签名算法（与插件清单签名一致）。 */
    const val ALGORITHM: String = "SHA256withECDSA"

    /** 曲线名（P-256 / secp256r1）。 */
    const val CURVE: String = "secp256r1"

    /** X.509 SPKI 公钥最大字节数（P-256 典型 91 字节，留余量）。 */
    const val MAX_PUBLIC_KEY_BYTES: Int = 120

    /** DER 签名最大字节数（P-256 典型 70–72 字节）。 */
    const val MAX_SIGNATURE_BYTES: Int = 80

    /** DER 签名最小字节数（空/极短签名直接判非法）。 */
    const val MIN_SIGNATURE_BYTES: Int = 8

    /** 允许签名的最大数据长度（水印载荷上限，再留一点余量给帧头）。 */
    const val MAX_SIGNED_BYTES: Int = TextWatermarkFormat.MAX_PAYLOAD_BYTES

    /** 生成一对 P-256 密钥（调用方负责把私钥持久化在安全存储里）。 */
    fun generateKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec(CURVE))
        return generator.generateKeyPair()
    }

    /**
     * 用私钥对 [data] 生成 DER 签名。
     *
     * 失败返回 `null`（例如私钥算法不匹配），不抛异常。
     */
    fun sign(privateKey: PrivateKey, data: ByteArray): ByteArray? {
        if (data.isEmpty() || data.size > MAX_SIGNED_BYTES) return null
        return runCatching {
            val signer = Signature.getInstance(ALGORITHM)
            signer.initSign(privateKey)
            signer.update(data)
            signer.sign()
        }.getOrNull()?.takeIf { it.size in MIN_SIGNATURE_BYTES..MAX_SIGNATURE_BYTES }
    }

    /**
     * 用 X.509 SPKI [publicKeyDer] 校验 [data] 的 DER [signatureDer]。
     *
     * 任何不合法输入或异常都返回 `false`（fail-closed）。
     */
    fun verify(
        publicKeyDer: ByteArray,
        data: ByteArray,
        signatureDer: ByteArray,
    ): Boolean {
        if (publicKeyDer.isEmpty() || publicKeyDer.size > MAX_PUBLIC_KEY_BYTES) return false
        if (data.isEmpty() || data.size > MAX_SIGNED_BYTES) return false
        if (signatureDer.size !in MIN_SIGNATURE_BYTES..MAX_SIGNATURE_BYTES) return false
        return runCatching {
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(publicKeyDer))
            val verifier = Signature.getInstance(ALGORITHM)
            verifier.initVerify(key)
            verifier.update(data)
            verifier.verify(signatureDer)
        }.getOrDefault(false)
    }

    /**
     * 待签名的**规范化字节**：`mw/1|<senderId>|<timestampMs>|<keyId>`（UTF-8）。
     *
     * 发送方与接收方**必须**共用这一个函数——两端各写一份就会漂移（本仓已经因「两套解析逻辑」
     * 吃过一次亏，见 Round 141 的 `strip`/`extract` 记录）。接收方从 `mw/1` 载荷解出这三个字段后
     * 用同一函数重算，再验证 `sw/1` 里的签名。
     *
     * 注意：签名覆盖的是**归属声明**（谁、何时、用哪把会话密钥），不覆盖可见正文——正文完整性由
     * 外层 E2EE 负责。
     */
    fun canonicalPayload(senderId: String, timestampMs: Long, keyId: String): ByteArray =
        "mw/1|$senderId|${timestampMs.coerceAtLeast(0L)}|$keyId".toByteArray(Charsets.UTF_8)

    /**
     * 计算公钥指纹：X.509 SPKI DER 的 SHA-256 摘要前 16 位小写 hex（8 字节展示用）。
     *
     * 用于 UI 上「这把公钥是不是我上次信任的那把」的对照；不是签名本身。
     */
    fun keyFingerprint(publicKeyDer: ByteArray): String? {
        if (publicKeyDer.isEmpty() || publicKeyDer.size > MAX_PUBLIC_KEY_BYTES) return null
        return runCatching {
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(publicKeyDer)
            digest.take(8).joinToString("") { byte -> "%02x".format(byte) }
        }.getOrNull()
    }
}
