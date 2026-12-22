package com.maodouchat.watermark

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.maodouchat.core.watermark.TextWatermarkKeyDistribution
import java.security.SecureRandom
import java.util.Base64

/**
 * 消息级文本水印（`mw/1`）的本机与对端 HMAC 密钥存储。
 *
 * ## 存储方案
 * 复用仓库既有安全存储设施：`EncryptedSharedPreferences` + Android Keystore 背书的
 * `MasterKey(AES256_GCM)`（`AES256_SIV` 键加密、`AES256_GCM` 值加密），与
 * `DatabasePassphraseProvider`、`TokenManager`、`LocalAiStorePrefs` 同级。
 * - **本机命名空间**（`key_b64_<kid>`）：每个本机 `keyId` 独立对应一把 `SecureRandom` 生成的
 *   32 字节密钥，以标准 Base64 写入加密 prefs；用于**签发**与自校验。
 * - **对端命名空间**（`peer_key_b64_<kid>`）：保存从已解密 E2EE 消息 `kw/1` 帧收到的对端公钥材料
 *   （详见 [TextWatermarkKeyDistribution]）。**对端 key 只用于接收侧验签，绝不用于签发出站水印。**
 *   - [getOrCreateKey] 仅访问本机命名空间，永不返回对端密钥；
 *   - [putPeerKey] 拒绝覆盖或遮蔽已存在的本机 `keyId`；
 *   - [getKey] 先查本机命名空间，未命中再查对端命名空间（也可通过 [getPeerKey] 单独读取对端键）。
 * - **严禁**将明文密钥或 Base64 密文写入日志。
 * - 首次需要时才惰性打开 Keystore / prefs，避免在 Application 冷启动主线程触发同步 I/O。
 *
 * ## 威胁模型与已知局限
 * - 本机密钥静态存储受 Android Keystore 保护；对端密钥由 E2EE 传输层认证的 `kw/1` 帧导入，
 *   **不得**接受来自明文通道的 `kw/1` 帧。
 * - 未做密钥轮换或撤销机制；群聊中会话内的 `kw/1` 密钥对所有群成员可见。
 * - 若设备被 root、系统 Keystore 被绕过或进程内存被 dump，攻击者仍可能获取密钥。
 * - 零宽字符隐写不承诺抗主动裁剪；若需不可抵赖的跨设备归属，后续应改为非对称签名体系。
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
     * 只读查询 [keyId] 对应的密钥（用于接收侧/自校验验签）：**先查本机命名空间，未命中再查对端命名空间**。
     * 缺失、空串或损坏时返回 `null`，不会触发新密钥生成。
     * 注意：此方法返回的对端密钥仅用于验签，**绝不可用于签发出站水印**；签发必须使用 [getOrCreateKey]。
     */
    fun getKey(keyId: String): ByteArray? = synchronized(lock) {
        if (keyId.isBlank()) return null
        val prefs = readPrefs() ?: return null
        return readDecodedKey(prefs, entryKey(keyId))
            ?: readDecodedKey(prefs, peerEntryKey(keyId))
    }

    /**
     * 将从已解密 E2EE 消息 `kw/1` 帧提取的对端密钥写入**独立的对端命名空间**（`peer_key_b64_<kid>`）。
     *
     * 安全约束：
     * - **对端 key 只用于验签，绝不用于签发**（[getOrCreateKey] 不访问此命名空间）；
     * - 仅接受符合 [TextWatermarkKeyDistribution.isValidKeyId] 且长度恰为 [KEY_BYTES]（32 字节）的密钥；
     * - 若 [keyId] 与本机命名空间已存在的密钥冲突，拒绝写入并返回 `false`，防止对端遮蔽本机密钥；
     * - 对端命名空间按 `keyId` 采用首次写入语义（TOFU）：若该 `keyId` 已存有密钥，则幂等返回 `false`
     *   且不覆盖（避免群聊中其他成员覆盖已记录的 `kid`；密钥轮换应使用新的 `kid`）。
     *
     * @return 成功新写入对端密钥时返回 `true`；校验失败、与本机冲突、已存在该 `keyId` 或持久化失败返回 `false`。
     */
    fun putPeerKey(keyId: String, key: ByteArray): Boolean = synchronized(lock) {
        if (!TextWatermarkKeyDistribution.isValidKeyId(keyId) || key.size != KEY_BYTES) return false
        val prefs = readPrefs() ?: return false
        if (readDecodedKey(prefs, entryKey(keyId)) != null) return false
        val storageKey = peerEntryKey(keyId)
        if (readDecodedKey(prefs, storageKey) != null) return false
        val encoded = Base64.getEncoder().encodeToString(key)
        return runCatching {
            prefs.edit().putString(storageKey, encoded).commit()
        }.getOrDefault(false)
    }

    /**
     * 仅从对端命名空间读取 [keyId] 对应的密钥（返回防御性副本）；不存在或损坏时返回 `null`。
     * **对端 key 只用于验签，绝不用于签发。**
     */
    fun getPeerKey(keyId: String): ByteArray? = synchronized(lock) {
        if (keyId.isBlank()) return null
        val prefs = readPrefs() ?: return null
        return readDecodedKey(prefs, peerEntryKey(keyId))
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

    private fun peerEntryKey(keyId: String): String = "$PEER_KEY_ENTRY_PREFIX$keyId"

    companion object {
        const val PREFS_NAME: String = "secure_watermark_key_prefs"
        const val KEY_BYTES: Int = 32
        private const val KEY_ACTIVE_ID = "active_key_id"
        private const val KEY_ENTRY_PREFIX = "key_b64_"
        private const val PEER_KEY_ENTRY_PREFIX = "peer_key_b64_"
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
