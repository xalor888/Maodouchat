package com.maodouchat.watermark

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.SecureRandom
import java.util.Base64

/**
 * 消息级文本水印（`mw/1`）的本机 HMAC 密钥存储。
 *
 * ## 存储方案
 * 复用仓库既有安全存储设施：`EncryptedSharedPreferences` + Android Keystore 背书的
 * `MasterKey(AES256_GCM)`（`AES256_SIV` 键加密、`AES256_GCM` 值加密），与
 * `DatabasePassphraseProvider`、`TokenManager`、`LocalAiStorePrefs` 同级。
 * - 每个 `keyId` 独立对应一把 `SecureRandom` 生成的 32 字节密钥，以标准 Base64 写入加密 prefs。
 * - **严禁**将明文密钥或 Base64 密文写入日志。
 * - 首次需要时才惰性打开 Keystore / prefs，避免在 Application 冷启动主线程触发同步 I/O。
 *
 * ## 威胁模型与已知局限
 * - 这是**本地设备密钥**，仅用于本机生成与自校验水印；静态存储受 Android Keystore 保护。
 * - 在尚未接入服务端密钥分发或设备间密钥协商前，接收端**无法**用自己的本地密钥验签对端发出的
 *   水印 HMAC（[getKey] 对未知 `keyId` 返回 `null`）。
 * - 若设备被 root、系统 Keystore 被绕过或进程内存被 dump，攻击者仍可能获取本机密钥。
 * - 零宽字符隐写不承诺抗主动裁剪；若需跨设备不可伪造归属，后续应改为服务端/非对称密钥体系。
 */
class WatermarkKeyStore internal constructor(
    private val prefsProvider: () -> SharedPreferences,
    private val secureRandom: SecureRandom = SecureRandom(),
) {
    private val lock = Any()

    /**
     * 读取当前已持久化的活跃 `keyId`；尚未创建或存储不可用时返回 `null`。
     */
    fun getActiveKeyId(): String? = synchronized(lock) {
        readPrefs()?.getString(KEY_ACTIVE_ID, null)?.takeIf { it.isNotBlank() }
    }

    /**
     * 返回稳定的活跃 `keyId`：首次调用时随机生成（如 `w1-a1b2c3d4`）并同步持久化，
     * 后续调用始终返回同一值。存储不可用或持久化失败时返回 `null`。
     */
    fun getOrCreateActiveKeyId(): String? = synchronized(lock) {
        val prefs = readPrefs() ?: return null
        val existing = prefs.getString(KEY_ACTIVE_ID, null)?.takeIf { it.isNotBlank() }
        if (existing != null) return existing
        val generated = generateKeyId()
        val saved = runCatching {
            prefs.edit().putString(KEY_ACTIVE_ID, generated).commit()
        }.getOrDefault(false)
        if (saved) generated else null
    }

    /**
     * 获取 [keyId] 对应的 32 字节 HMAC 密钥；不存在时用 [SecureRandom] 新建并同步持久化。
     * 同一 `keyId` 重复调用返回等价字节（返回防御性副本，调用方修改不会污染存储）；
     * 不同 `keyId` 各自独立生成不同密钥。失败或 `keyId` 为空时返回 `null`。
     */
    fun getOrCreateKey(keyId: String): ByteArray? = synchronized(lock) {
        if (keyId.isBlank()) return null
        val prefs = readPrefs() ?: return null
        val storageKey = entryKey(keyId)
        readDecodedKey(prefs, storageKey)?.let { return it }

        val raw = ByteArray(KEY_BYTES)
        secureRandom.nextBytes(raw)
        val encoded = Base64.getEncoder().encodeToString(raw)
        val saved = runCatching {
            prefs.edit().putString(storageKey, encoded).commit()
        }.getOrDefault(false)
        if (!saved) {
            raw.fill(0)
            return null
        }
        return raw.copyOf()
    }

    /**
     * 只读查询 [keyId] 对应的密钥（用于接收侧/自校验验签）；缺失、空串或损坏时返回 `null`，
     * 不会触发新密钥生成。
     */
    fun getKey(keyId: String): ByteArray? = synchronized(lock) {
        if (keyId.isBlank()) return null
        val prefs = readPrefs() ?: return null
        return readDecodedKey(prefs, entryKey(keyId))
    }

    private fun readPrefs(): SharedPreferences? = runCatching { prefsProvider() }.getOrNull()

    private fun readDecodedKey(prefs: SharedPreferences, storageKey: String): ByteArray? {
        val encoded = runCatching { prefs.getString(storageKey, null) }.getOrNull() ?: return null
        if (encoded.isBlank()) return null
        val decoded = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull() ?: return null
        return if (decoded.size == KEY_BYTES) decoded.copyOf() else null
    }

    private fun generateKeyId(): String {
        val bytes = ByteArray(KEY_ID_RANDOM_BYTES)
        secureRandom.nextBytes(bytes)
        val hex = bytes.joinToString(separator = "") { b -> "%02x".format(b) }
        return "$KEY_ID_PREFIX$hex"
    }

    private fun entryKey(keyId: String): String = "$KEY_ENTRY_PREFIX$keyId"

    companion object {
        const val PREFS_NAME: String = "secure_watermark_key_prefs"
        const val KEY_BYTES: Int = 32
        private const val KEY_ACTIVE_ID = "active_key_id"
        private const val KEY_ENTRY_PREFIX = "key_b64_"
        private const val KEY_ID_PREFIX = "w1-"
        private const val KEY_ID_RANDOM_BYTES = 4

        /**
         * 构造由 Android Keystore + `EncryptedSharedPreferences` 背书的默认实例。
         * `MasterKey` 与 prefs 初始化被推迟到首次读写时执行。
         */
        fun create(context: Context): WatermarkKeyStore {
            val appContext = context.applicationContext
            val prefs by lazy {
                val masterKey = MasterKey.Builder(appContext)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    appContext,
                    PREFS_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            }
            return WatermarkKeyStore(prefsProvider = { prefs })
        }
    }
}
