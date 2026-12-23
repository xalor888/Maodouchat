package com.maodouchat.watermark

import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * 接收侧 `mw/1` 文本水印徽标解析器（带线程安全内存缓存）。
 *
 * ## 线程与性能约束
 * - **仅应在后台线程调用**（如 `Dispatchers.Default`），不得在 Compose 组合期或主线程直接调用；
 * - 方法本身不加锁、不做 I/O 阻塞（底层 `keyResolver` 若访问加密存储，仍由调用方保证运行于后台）；
 * - 内部使用 [ConcurrentHashMap] 按 `(messageId, contentSha256)` 缓存解析结果；
 *   解析失败 / 无水印 / 密钥缺失同样缓存空结果哨兵 [EMPTY_ENTRY]，避免对同一条消息反复解码验签；
 * - 使用 SHA-256 摘要作为内容键，避免 `String.hashCode()` 碰撞导致内容变更后误命中旧缓存；
 * - 容量上限 [MAX_CACHE_ENTRIES]（2048）：超出时采用**整体清空**策略（无锁、O(1)、无 LRU 队列维护开销；
 *   并发写入瞬间可能略微越界后再清空，对只读验证缓存可接受）。
 */
class InboundWatermarkBadgeResolver(
    private val inspector: InboundTextWatermarkInspector,
) {
    /** 徽标精简模型，[keyIdShort] 为 `keyId` 前 6 个字符（不足 6 位则原样返回）。 */
    data class Badge(
        val keyIdShort: String,
        /** 非对称签名结论（B5）；旧调用方不传时按 [WatermarkSignatureStatus.UNSIGNED] 处理。 */
        val signatureStatus: WatermarkSignatureStatus = WatermarkSignatureStatus.UNSIGNED,
        /** 验签所用公钥指纹；未验签为 `null`。 */
        val signerKeyFingerprint: String? = null,
    )

    private data class CacheKey(
        val messageId: String,
        val contentHash: String,
    )

    private class CacheEntry(
        val inspection: WatermarkInspection?,
        val badge: Badge?,
    )

    private val cache = ConcurrentHashMap<CacheKey, CacheEntry>()

    /**
     * 解析 [messageId] + [content] 是否携带可验证的 `mw/1` 溯源水印徽标。
     * 未命中水印、密钥缺失或验签失败时返回 `null`，并缓存该 `null` 结果。
     */
    fun resolve(messageId: String, content: String): Badge? =
        resolveEntry(messageId, content).badge

    /**
     * 返回与 [resolve] 共享同一份缓存的完整验签元数据（供详情弹窗展示发送方、时间戳与完整 `keyId`）。
     * 未命中或验签失败时返回 `null`，并缓存该 `null` 结果。
     */
    fun resolveInspection(messageId: String, content: String): WatermarkInspection? =
        resolveEntry(messageId, content).inspection

    /** 清空全部缓存（例如密钥导入/轮换或插件状态变更后调用以触发重新验签）。 */
    fun clear() {
        cache.clear()
    }

    /** 当前缓存条目数（供测试与诊断使用）。 */
    internal val cachedSize: Int
        get() = cache.size

    private fun resolveEntry(messageId: String, content: String): CacheEntry {
        val key = CacheKey(
            messageId = messageId,
            contentHash = sha256Hex(content),
        )
        cache[key]?.let { return it }

        val inspection = inspector.inspect(content)
        val entry = if (inspection == null) {
            EMPTY_ENTRY
        } else {
            CacheEntry(
                inspection = inspection,
                badge = Badge(
                    keyIdShort = inspection.keyId.take(KEY_ID_SHORT_LENGTH),
                    signatureStatus = inspection.signatureStatus,
                    signerKeyFingerprint = inspection.signerKeyFingerprint,
                ),
            )
        }
        if (cache.size >= MAX_CACHE_ENTRIES) {
            cache.clear()
        }
        cache[key] = entry
        return entry
    }

    private fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val chars = CharArray(digest.size * 2)
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            chars[i * 2] = HEX_CHARS[v ushr 4]
            chars[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(chars)
    }

    companion object {
        const val MAX_CACHE_ENTRIES: Int = 2048
        const val KEY_ID_SHORT_LENGTH: Int = 6
        private val EMPTY_ENTRY = CacheEntry(inspection = null, badge = null)
        private val HEX_CHARS = "0123456789abcdef".toCharArray()

        private val _peerKeyUpdates = MutableSharedFlow<Unit>(
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

        /**
         * 当新的对端水印密钥通过 `kw/1` 写入 [WatermarkKeyStore] 时发出信号，
         * 供已订阅的解析器调用 [clear] 清空负缓存并重验既有消息。
         */
        val peerKeyUpdates: SharedFlow<Unit> = _peerKeyUpdates.asSharedFlow()

        /** 通知所有活跃解析器：对端密钥库已有新增，需清空缓存并重算徽标。 */
        fun notifyPeerKeyStored() {
            _peerKeyUpdates.tryEmit(Unit)
        }
    }
}
