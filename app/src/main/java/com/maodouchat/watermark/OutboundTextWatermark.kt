package com.maodouchat.watermark

import com.maodouchat.core.model.MessageType
import com.maodouchat.core.watermark.ReversiblePayload
import com.maodouchat.core.watermark.TextWatermarkEncoder

/**
 * 出站纯文本消息水印（`mw/1` 模式 A）策略对象。
 *
 * 设计约束：
 * - **默认关闭**（[enabled] 默认 `false`）：嵌入零宽字符会改变出站载荷字节，必须显式开启。
 * - 仅对 [MessageType.TEXT] 与 [MessageType.MARKDOWN] 生效；其他类型原样返回。
 * - 开关关闭、密钥缺失（`null` 或空字节）、`senderId`/`keyId` 为空，或嵌入/取密钥抛异常时，
 *   一律**吞掉异常并返回原文**，绝不得阻塞或破坏消息发送。
 * - 本策略仅作用于发给对端的出站 `payload.body`，不应污染本地数据库展示/检索文本。
 *
 * 局限性（见 `TextWatermarkFormat`）：零宽隐写不承诺抗主动裁剪；模式 A 载荷仅做 HMAC 认证、
 * 不提供机密性；最大载荷受 128 字节 UTF-8 JSON 上限约束（超长时嵌入抛异常并自动回退原文）。
 */
class OutboundTextWatermarkPolicy(
    val enabled: Boolean = false,
    val keyProvider: () -> ByteArray?,
    val keyId: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /**
     * 按当前策略尝试为 [body] 嵌入 `mw/1` 可逆水印。
     * 任何未满足条件或异常场景均返回原始 [body]，不抛异常。
     */
    fun embed(body: String, type: MessageType, senderId: String): String {
        if (!enabled) return body
        if (type != MessageType.TEXT && type != MessageType.MARKDOWN) return body
        if (senderId.isBlank() || keyId.isBlank()) return body
        return try {
            val key = keyProvider()?.takeIf { it.isNotEmpty() } ?: return body
            val payload = ReversiblePayload(
                senderId = senderId,
                timestampMs = clock().coerceAtLeast(0L),
                keyId = keyId,
            )
            TextWatermarkEncoder.embedReversible(body, payload, key)
        } catch (_: Exception) {
            body
        }
    }

    companion object {
        /** 默认关闭的空策略：不读取密钥，不修改任何消息正文。 */
        val Disabled: OutboundTextWatermarkPolicy = OutboundTextWatermarkPolicy(
            enabled = false,
            keyProvider = { null },
            keyId = "",
        )
    }
}
