package com.maodouchat.watermark

import com.maodouchat.core.model.MessageType
import com.maodouchat.core.watermark.ReversiblePayload
import com.maodouchat.core.watermark.TextWatermarkEncoder
import com.maodouchat.core.watermark.TextWatermarkKeyDistribution
import com.maodouchat.core.watermark.TextWatermarkSignedFrame
import com.maodouchat.core.watermark.WatermarkSignature

/**
 * 出站纯文本消息水印（`mw/1` 模式 A）策略对象。
 *
 * 设计约束：
 * - **默认关闭**（[enabled] 默认 `false`）：嵌入零宽字符会改变出站载荷字节，必须显式开启。
 * - 仅对 [MessageType.TEXT] 与 [MessageType.MARKDOWN] 生效；其他类型原样返回。
 * - 开关关闭、密钥缺失（`null` 或空字节）、`senderId`/`keyId` 为空，或嵌入/取密钥抛异常时，
 *   一律**吞掉异常并返回原文**，绝不得阻塞或破坏消息发送。
 * - 当提供 [distributionStoreProvider] 且 `chatId` 非空时，若当前 `(chatId, keyId)` 尚未分发，
 *   会在 `mw/1` 帧后追加一个 `kw/1` 密钥分发帧（**仅首次**），并在成功标记后不再重复携带。
 *   `kw/1` 帧本身无 MAC，认证来自外层 E2EE 信道（详见 [TextWatermarkKeyDistribution]）。
 * - 本策略仅作用于发给对端的出站 `payload.body`，不应污染本地数据库展示/检索文本。
 *
 * 局限性（见 `TextWatermarkFormat` / `TextWatermarkKeyDistribution`）：零宽隐写不承诺抗主动裁剪；
 * 模式 A 载荷仅做 HMAC 认证、不提供机密性；最大载荷受 128 字节 UTF-8 JSON 上限约束
 * （超长时嵌入抛异常并自动回退原文，且不会标记密钥已分发）。
 */
class OutboundTextWatermarkPolicy(
    val enabled: Boolean = false,
    val keyProvider: () -> ByteArray?,
    val keyId: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val distributionStoreProvider: (() -> WatermarkKeyDistributionStore)? = null,
    /**
     * 签名密钥来源（B5）。为 `null` 时**不签名**，行为与旧版完全一致。
     *
     * 提供时会在 `mw/1`（及可能的 `kw/1`）之后追加 `sw/1` 帧，帧内是
     * [WatermarkSignature.canonicalPayload] 的 ECDSA P-256 签名；**首次**向某会话发送时
     * 额外携带公钥，之后只带签名（用 [distributionStoreProvider] 以 `sig-<fingerprint>` 记账复用（**必须是 kid 合法字符集**：该仓库按 `kid` 规则校验键，冒号会被拒绝））。
     */
    private val signingKeyProvider: (() -> WatermarkSigningKeyStore.SigningKey?)? = null,
) {
    /**
     * 出站水印嵌入结果。网关在数据库事务真正提交后才应调用 [markDistributed]，
     * 避免消息被 terminal tombstone 拒绝或事务回滚时误标为「已分发」。
     */
    internal data class OutboundWatermarkResult(
        val body: String,
        val markDistributed: () -> Unit = {},
    )

    /**
     * 按当前策略尝试为 [body] 嵌入 `mw/1` 可逆水印（不携带 `chatId`，不附加 `kw/1` 帧）。
     * 任何未满足条件或异常场景均返回原始 [body]，不抛异常。
     */
    fun embed(body: String, type: MessageType, senderId: String): String =
        embed(body, type, senderId, chatId = null)

    /**
     * 按当前策略尝试为 [body] 嵌入 `mw/1` 可逆水印；若 [chatId] 非空且当前 `(chatId, keyId)`
     * 尚未分发，则在末尾追加 `kw/1` 帧并立即标记已分发。任何异常均回退原文且不标记。
     */
    fun embed(body: String, type: MessageType, senderId: String, chatId: String?): String {
        val result = embedDeferred(body, type, senderId, chatId)
        result.markDistributed()
        return result.body
    }

    /**
     * 与 [embed] 等价，但把「标记已分发」延迟到调用方确认出站入队成功后执行。
     */
    internal fun embedDeferred(
        body: String,
        type: MessageType,
        senderId: String,
        chatId: String?,
    ): OutboundWatermarkResult {
        if (!enabled) return OutboundWatermarkResult(body)
        if (type != MessageType.TEXT && type != MessageType.MARKDOWN) return OutboundWatermarkResult(body)
        if (senderId.isBlank() || keyId.isBlank()) return OutboundWatermarkResult(body)
        return try {
            val key = keyProvider()?.takeIf { it.isNotEmpty() } ?: return OutboundWatermarkResult(body)
            val payload = ReversiblePayload(
                senderId = senderId,
                timestampMs = clock().coerceAtLeast(0L),
                keyId = keyId,
            )
            val watermarked = TextWatermarkEncoder.embedReversible(body, payload, key)
            val withDistribution = appendDistributionFrames(
                body = watermarked,
                chatId = chatId,
                keyId = keyId,
                key = key,
                senderId = senderId,
                timestampMs = payload.timestampMs,
            )
            OutboundWatermarkResult(withDistribution.body, withDistribution.markDistributed)
        } catch (_: Exception) {
            OutboundWatermarkResult(body)
        }
    }

    /**
     * 追加 `kw/1`（首次分发对称密钥）与 `sw/1`（B5 签名帧）。
     *
     * 每次追加都返回对应的「已分发」标记，供调用方在**出站入队成功后**才落账。
     * 任何一步失败都只是少一个帧，绝不影响正文。
     */
    private fun appendDistributionFrames(
        body: String,
        chatId: String?,
        keyId: String,
        key: ByteArray,
        senderId: String,
        timestampMs: Long,
    ): OutboundWatermarkResult {
        var current = body
        val marks = mutableListOf<() -> Unit>()
        val store = distributionStoreProvider?.let { provider -> runCatching { provider() }.getOrNull() }
        val targetChat = chatId?.takeIf { it.isNotBlank() }

        if (targetChat != null && store != null && !store.isDistributed(targetChat, keyId)) {
            val kwFrame = TextWatermarkKeyDistribution.encode(keyId, key)
            if (kwFrame != null) {
                current += kwFrame
                marks += { store.markDistributed(targetChat, keyId) }
            }
        }

        val signingKey = signingKeyProvider?.let { provider -> runCatching { provider() }.getOrNull() }
        if (signingKey != null) {
            val signature = WatermarkSignature.sign(
                signingKey.privateKey,
                WatermarkSignature.canonicalPayload(senderId, timestampMs, keyId),
            )
            if (signature != null) {
                val fingerprint = WatermarkSignature.keyFingerprint(signingKey.publicKeyDer)
                val distributionKey = fingerprint?.let { "sig-$it" }
                // fail-safe：**无法记账时就带上公钥**。若没有 store（或没有 chatId）却省掉公钥，
                // 接收方永远拿不到验签材料，所有签名都会降级为 INVALID——那比帧大一点更糟。
                val needsPublicKey = distributionKey != null && (
                    store == null || targetChat == null || !store.isDistributed(targetChat, distributionKey)
                    )
                val swFrame = TextWatermarkSignedFrame.encode(
                    kid = keyId,
                    signature = signature,
                    publicKeyDer = if (needsPublicKey) signingKey.publicKeyDer else null,
                )
                if (swFrame != null) {
                    current += swFrame
                    if (needsPublicKey && store != null && targetChat != null && distributionKey != null) {
                        marks += { store.markDistributed(targetChat, distributionKey) }
                    }
                }
            }
        }

        return OutboundWatermarkResult(
            body = current,
            markDistributed = { marks.forEach { it() } },
        )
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
