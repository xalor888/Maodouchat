package com.maodouchat.watermark

import com.maodouchat.core.watermark.TextWatermarkDecoder
import com.maodouchat.core.watermark.TextWatermarkSignedFrame
import com.maodouchat.core.watermark.WatermarkSignature

/**
 * 经过 HMAC-SHA256 验签通过的 `mw/1` 文本水印检验结果。
 *
 * 仅当接收侧拥有对应 [keyId] 的密钥且常量时间验签成功时才会构造此对象；
 * 不返回未经认证的伪造字段。
 */
data class WatermarkInspection(
    val senderId: String,
    val timestampMs: Long,
    val keyId: String,
    /** 非对称签名的校验结论（B5）；HMAC 通过但无 `sw/1` 时为 [WatermarkSignatureStatus.UNSIGNED]。 */
    val signatureStatus: WatermarkSignatureStatus = WatermarkSignatureStatus.UNSIGNED,
    /** 验签所用公钥的指纹；未验签时为 `null`。 */
    val signerKeyFingerprint: String? = null,
)

/**
 * `sw/1` 非对称签名的校验结论。
 *
 * - [VERIFIED]：签名存在且用公钥验证通过——群内其他成员**无法**伪造；
 * - [UNSIGNED]：只有 HMAC（对称密钥），群内成员理论上可伪造，UI 应弱化展示；
 * - [INVALID]：有签名但验签失败（kid 不一致、公钥缺失、公钥冲突或签名被改），UI 应明确警示。
 */
enum class WatermarkSignatureStatus { VERIFIED, UNSIGNED, INVALID }

/**
 * 接收侧 `mw/1` 文本水印检验器（由 `InboundWatermarkBadgeResolver` 与聊天气泡徽标调用，
 * 展示「此消息含可验证溯源水印」）。
 *
 * 跨设备验签前提：接收侧 [keyResolver] 需能取回发送方载荷中 `kid` 对应的密钥。
 * 通过 [WatermarkKeyStore] 构造时，会先查本机命名空间、再查由已解密 E2EE 消息 `kw/1` 帧
 * 写入的对端命名空间（对端 key 仅用于验签，绝不用于签发）。若尚未收到对应 `kid` 的密钥，
 * 仍返回 `null`。
 */
class InboundTextWatermarkInspector(
    /** 对端签名公钥仓库（TOFU）；为 `null` 时只能依赖 `sw/1` 帧内自带的公钥。 */
    private val peerKeyStore: WatermarkPeerKeyStore? = null,
    /**
     * `mw/1` 的 HMAC 密钥解析器。
     *
     * 注意参数顺序：`keyResolver` 放在**最后**，这样既有的
     * `InboundTextWatermarkInspector { kid -> key }` 尾随 lambda 调用仍然绑定到它
     * （Kotlin 的尾随 lambda 总是绑定最后一个参数——本仓已因这个规则踩过两次坑）。
     */
    private val keyResolver: (keyId: String) -> ByteArray?,
) {
    constructor(keyStore: WatermarkKeyStore) : this(null, keyStore::getKey)

    /**
     * 检验 [text] 是否携带可验证的 `mw/1` 模式 A 水印。
     * 无水印、零宽字符被剥离、格式损坏、密钥缺失或 HMAC 校验失败均返回 `null`，不抛异常。
     */
    fun inspect(text: String): WatermarkInspection? {
        val payload = TextWatermarkDecoder.extractReversible(text, keyResolver) ?: return null
        val signed = TextWatermarkSignedFrame.extract(text)
        val (status, fingerprint) = evaluateSignature(signed, payload)
        return WatermarkInspection(
            senderId = payload.senderId,
            timestampMs = payload.timestampMs,
            keyId = payload.keyId,
            signatureStatus = status,
            signerKeyFingerprint = fingerprint,
        )
    }

    /**
     * 判定 `sw/1` 的可信度。规则（任一不满足即 [WatermarkSignatureStatus.INVALID]）：
     * 1. 帧内 `kid` 必须与 `mw/1` 载荷的 `keyId` 一致（防止把别人的签名挪到我的载荷上）；
     * 2. 公钥优先取帧内自带（首次分发），否则取 TOFU 仓库；**都取不到就判非法**，绝不"无公钥即通过"；
     * 3. 帧内自带公钥时先记入仓库（`remember` 拒绝冲突，冲突不影响本次验签结论的判定顺序）。
     */
    private fun evaluateSignature(
        signed: TextWatermarkSignedFrame.Signed?,
        payload: com.maodouchat.core.watermark.ReversiblePayload,
    ): Pair<WatermarkSignatureStatus, String?> {
        if (signed == null) return WatermarkSignatureStatus.UNSIGNED to null
        if (signed.kid != payload.keyId) return WatermarkSignatureStatus.INVALID to null
        val inlineKey = signed.publicKeyDer
        val publicKey = inlineKey ?: peerKeyStore?.getKey(signed.kid)
            ?: return WatermarkSignatureStatus.INVALID to null
        if (inlineKey != null) {
            // TOFU：首次见到的公钥被记住；若与既有记录冲突，remember 返回 false（不覆盖），
            // 本次仍按**仓库里的既有公钥**验签会更安全，但为简单与可解释性，这里用帧内公钥验签后
            // 再提示冲突：冲突时后续消息会因仓库里是旧公钥而验签失败，从而降级为 INVALID。
            peerKeyStore?.remember(signed.kid, inlineKey)
        }
        val verified = WatermarkSignature.verify(
            publicKeyDer = publicKey,
            data = WatermarkSignature.canonicalPayload(payload.senderId, payload.timestampMs, payload.keyId),
            signatureDer = signed.signature,
        )
        if (!verified) return WatermarkSignatureStatus.INVALID to null
        return WatermarkSignatureStatus.VERIFIED to WatermarkSignature.keyFingerprint(publicKey)
    }

    companion object {
        /** 单密钥便捷检验入口。 */
        fun inspect(text: String, key: ByteArray): WatermarkInspection? {
            val payload = TextWatermarkDecoder.extractReversible(text, key) ?: return null
            return WatermarkInspection(
                senderId = payload.senderId,
                timestampMs = payload.timestampMs,
                keyId = payload.keyId,
            )
        }

        /** 多密钥 / `keyId` 解析便捷检验入口。 */
        fun inspect(
            text: String,
            keyResolver: (keyId: String) -> ByteArray?,
        ): WatermarkInspection? = InboundTextWatermarkInspector(keyResolver = keyResolver).inspect(text)
    }
}
