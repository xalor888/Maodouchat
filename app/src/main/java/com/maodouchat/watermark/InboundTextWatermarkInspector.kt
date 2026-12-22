package com.maodouchat.watermark

import com.maodouchat.core.watermark.TextWatermarkDecoder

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
)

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
    private val keyResolver: (keyId: String) -> ByteArray?,
) {
    constructor(keyStore: WatermarkKeyStore) : this(keyStore::getKey)

    /**
     * 检验 [text] 是否携带可验证的 `mw/1` 模式 A 水印。
     * 无水印、零宽字符被剥离、格式损坏、密钥缺失或 HMAC 校验失败均返回 `null`，不抛异常。
     */
    fun inspect(text: String): WatermarkInspection? {
        val payload = TextWatermarkDecoder.extractReversible(text, keyResolver) ?: return null
        return WatermarkInspection(
            senderId = payload.senderId,
            timestampMs = payload.timestampMs,
            keyId = payload.keyId,
        )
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
        ): WatermarkInspection? = InboundTextWatermarkInspector(keyResolver).inspect(text)
    }
}
