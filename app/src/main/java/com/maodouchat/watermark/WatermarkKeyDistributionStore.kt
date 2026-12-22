package com.maodouchat.watermark

import android.content.Context
import android.content.SharedPreferences

/**
 * 记录本机活跃水印 `kid` 是否已通过 `kw/1` 帧分发到指定会话（`(chatId, kid) -> true`）。
 *
 * ## 设计与性能约束
 * - 仅保存非秘密的布尔标记（不包含任何 HMAC 密钥字节），因此复用普通 `MODE_PRIVATE`
 *   [SharedPreferences]（与 `TextWatermarkPreferences` 同口径），避免在装配或首次发送前
 *   引入额外的 Android Keystore / `EncryptedSharedPreferences` 同步 I/O。
 * - 存储键使用 `chatId` 长度前缀编码（`d_${chatId.length}_${chatId}_$keyId`），
 *   避免 `chatId` 或 `keyId` 含分隔符时发生键碰撞。
 * - 每个 `(chatId, kid)` 仅在首次出站文本/Markdown 消息末尾追加 `kw/1` 帧；
 *   一旦标记为已分发，后续消息不再重复携带以控制体积膨胀。
 */
class WatermarkKeyDistributionStore internal constructor(
    private val prefsProvider: () -> SharedPreferences,
) {
    private val lock = Any()

    /** 查询 [keyId] 是否已向 [chatId] 分发过 `kw/1` 帧。参数为空或存储不可用时返回 `false`。 */
    fun isDistributed(chatId: String, keyId: String): Boolean = synchronized(lock) {
        if (chatId.isBlank() || keyId.isBlank()) return false
        val prefs = readPrefs() ?: return false
        return runCatching { prefs.getBoolean(entryKey(chatId, keyId), false) }.getOrDefault(false)
    }

    /** 将 `(chatId, keyId)` 标记为已分发；返回是否成功持久化。 */
    fun markDistributed(chatId: String, keyId: String): Boolean = synchronized(lock) {
        if (chatId.isBlank() || keyId.isBlank()) return false
        val prefs = readPrefs() ?: return false
        return runCatching {
            prefs.edit().putBoolean(entryKey(chatId, keyId), true).commit()
        }.getOrDefault(false)
    }

    /** 清空全部已分发记录（供测试或重置使用）。 */
    fun clear(): Boolean = synchronized(lock) {
        val prefs = readPrefs() ?: return false
        return runCatching {
            prefs.edit().clear().commit()
        }.getOrDefault(false)
    }

    private fun readPrefs(): SharedPreferences? = runCatching { prefsProvider() }.getOrNull()

    private fun entryKey(chatId: String, keyId: String): String =
        "d_${chatId.length}_${chatId}_$keyId"

    companion object {
        const val PREFS_NAME: String = "watermark_key_distribution_prefs"

        /**
         * 构造由应用私有 `SharedPreferences` 背书的默认实例。
         * `SharedPreferences` 对象本身推迟到首次读写时才打开。
         */
        fun create(context: Context): WatermarkKeyDistributionStore {
            val appContext = context.applicationContext
            val prefs by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
                appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return WatermarkKeyDistributionStore(prefsProvider = { prefs })
        }
    }
}
