package com.maodouchat.watermark

import android.content.SharedPreferences
import android.util.Log
import com.maodouchat.core.watermark.WatermarkSignature
import java.util.Base64

/**
 * 接收侧**对端签名公钥**仓库（B5，TOFU）。
 *
 * ## 作用
 *
 * `sw/1` 帧里的签名要用发送方的公钥验。公钥来源有两条路：
 * 1. 帧内**自带**（发送方首次向该会话发送时携带，见 `OutboundTextWatermarkPolicy`）；
 * 2. 之前见过并已记住（后续消息只带签名，不带公钥）。
 *
 * 本仓库负责第 2 条：按 `kid` 记住 SPKI 公钥。语义是 **TOFU（Trust On First Use）**——
 * 首次见到的公钥即被记住，之后**同一 `kid` 若出现不同公钥，判定为冲突并拒绝自动替换**
 * （调用方据此把徽标降级为「验签失败」，而不是静默信任新公钥）。
 *
 * ## 为什么按 `kid` 而不是按发送者 id
 *
 * `sw/1` 的 `kid` 与会话密钥 `kid` 相同（同一发送方在同一会话内保持一致），比 `senderId`
 * 更细粒度：换设备/换密钥会换 `kid`，不会影响旧 `kid` 的既有信任记录。
 *
 * ## 诚实边界
 *
 * 记住公钥**不等于**认证身份：如果攻击者能在你第一次收到某 `kid` 的消息前塞入自己的公钥，
 * 就会被记住（这正是 TOFU 的固有弱点）。真正的身份绑定应由 E2EE 信道或带外指纹核对完成；
 * UI 层应展示 [WatermarkSignature.keyFingerprint] 便于人工比对。
 */
class WatermarkPeerKeyStore internal constructor(
    private val prefsProvider: () -> SharedPreferences,
    private val logWarn: (String) -> Unit = { message -> runCatching { Log.w(TAG, message) } },
) {
    private val lock = Any()

    /** 已记住的 `kid` 对应的公钥；未记住返回 `null`。 */
    fun getKey(kid: String): ByteArray? = synchronized(lock) {
        if (kid.isBlank()) return null
        val prefs = readPrefs() ?: return null
        val stored = runCatching { prefs.getString(entryKey(kid), null) }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: return null
        runCatching { Base64.getDecoder().decode(stored) }.getOrNull()
    }

    /**
     * 记住 `kid` 的公钥。
     *
     * @return `true` 表示「已记住且与既有记录一致（或首次记住）」；`false` 表示持久化失败，
     *   **或该 `kid` 已有不同的公钥**（冲突，绝不覆盖）。
     */
    fun remember(kid: String, publicKeyDer: ByteArray): Boolean = synchronized(lock) {
        if (kid.isBlank()) return false
        if (publicKeyDer.isEmpty() || publicKeyDer.size > WatermarkSignature.MAX_PUBLIC_KEY_BYTES) return false
        val prefs = readPrefs() ?: return false
        val existing = getKey(kid)
        if (existing != null) {
            if (existing.contentEquals(publicKeyDer)) return true
            logWarn("watermark peer key conflict for kid=$kid; keeping the first trusted key")
            return false
        }
        val saved = runCatching {
            prefs.commitEdit {
                putString(entryKey(kid), Base64.getEncoder().encodeToString(publicKeyDer))
            }
        }.getOrDefault(false)
        if (!saved) logWarn("watermark peer key persist failed for kid=$kid")
        saved
    }

    /** 清空全部记录（测试 / 重置本机信任使用）。 */
    fun clear(): Boolean = synchronized(lock) {
        val prefs = readPrefs() ?: return false
        runCatching {
            prefs.commitEdit {
                prefs.all.keys.filter { it.startsWith(PREFIX) }.forEach { remove(it) }
            }
        }.getOrDefault(false)
    }

    private fun readPrefs(): SharedPreferences? = runCatching { prefsProvider() }.getOrNull()

    private fun entryKey(kid: String): String = "$PREFIX$kid"

    companion object {
        private const val TAG = "WatermarkPeerKeyStore"
        private const val PREFIX = "peer_key_"
        const val PREFS_NAME = "watermark_peer_keys"

        /** 生产构造：与其余水印仓库一致，使用 AES256 主密钥加密的 prefs。 */
        fun create(context: android.content.Context): WatermarkPeerKeyStore {
            val appContext = context.applicationContext
            val prefs by lazy {
                val masterKey = androidx.security.crypto.MasterKey.Builder(appContext)
                    .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                    .build()
                androidx.security.crypto.EncryptedSharedPreferences.create(
                    appContext,
                    PREFS_NAME,
                    masterKey,
                    androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            }
            return WatermarkPeerKeyStore(prefsProvider = { prefs })
        }
    }
}
