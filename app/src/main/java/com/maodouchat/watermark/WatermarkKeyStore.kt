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
 * ## 密钥轮换与撤销策略
 * - **轮换**（[rotateActiveKey]）：生成不与当前活跃键、历史本机/对端键及已撤销列表冲突的新 `w1-<8hex>`
 *   标识与 32 字节密钥，原子切换 `active_key_id`；**旧密钥保留**，历史消息仍可正常验签。
 * - **撤销**（[revokeKey]）：先清除本机与对端命名空间中的该 `keyId` 密钥材料（fail-closed），
 *   再写入有序撤销列表 `revoked_kids`（逗号分隔、按撤销先后从旧到新排列）。
 *   - 列表容量上限为 [MAX_REVOKED_KEYS]（256）；超出上限时按 FIFO **逐出最旧条目**。
 *   - 即使最旧条目被逐出，其本机与对端密钥材料早已清除，本机仍无法验签（除非对端再次通过 `kw/1` 注入）。
 *   - 若被撤销的是当前活跃 `keyId`，会立即自动调用轮换生成新活跃密钥，保证出站仍有可用密钥。
 * - 撤销集合仅作用于本机（不做全网广播，也不提供恢复已撤销密钥入口）。
 *
 * ## 威胁模型与已知局限
 * - 本机密钥静态存储受 Android Keystore 保护；对端密钥由 E2EE 传输层认证的 `kw/1` 帧导入，
 *   **不得**接受来自明文通道的 `kw/1` 帧。
 * - 群聊中会话内的 `kw/1` 密钥对所有群成员可见；密钥撤销仅影响本机验证与后续签发。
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
     * 后续调用始终返回同一值；**绝不返回已撤销的 `keyId`**（若当前活跃 `keyId` 已被撤销，
     * 则先自动轮换出新密钥再返回）。存储不可用或持久化失败时返回 `null`。
     */
    fun getOrCreateActiveKeyId(): String? = synchronized(lock) {
        val prefs = readPrefs() ?: return null
        val existing = runCatching { prefs.getString(KEY_ACTIVE_ID, null) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
        val revoked = readRevokedList(prefs)
        if (existing != null && !revoked.contains(existing)) return existing
        if (existing != null) {
            return rotateActiveKeyLocked(prefs, revoked.toSet())
        }
        val generated = generateUniqueKeyId(prefs, revoked.toSet()) ?: return null
        val saved = runCatching {
            prefs.edit().putString(KEY_ACTIVE_ID, generated).commit()
        }.getOrDefault(false)
        if (saved) generated else null
    }

    /**
     * 轮换活跃水印密钥：生成不与当前活跃 `keyId`、历史本机/对端键及撤销列表冲突的新 `keyId`
     * （格式 `w1-<8hex>`）与 32 字节 HMAC 密钥，原子写入并设为活跃 `keyId`。
     *
     * **旧密钥保留**在存储中，历史消息仍可通过 [getKey] 正常验签。
     * 失败（存储不可用、持久化失败或候选 ID 碰撞耗尽重试次数）时返回 `null`。
     */
    fun rotateActiveKey(): String? = synchronized(lock) {
        val prefs = readPrefs() ?: return null
        rotateActiveKeyLocked(prefs, readRevokedList(prefs).toSet())
    }

    /**
     * 撤销指定 [keyId]：
     * 1. 先清除本机命名空间（`key_b64_<kid>`）与对端命名空间（`peer_key_b64_<kid>`）的密钥材料；
     * 2. 再将该 `keyId` 追加至有序撤销列表 `revoked_kids`（超过 [MAX_REVOKED_KEYS] 时按 FIFO 逐出最旧条目）；
     * 3. 若被撤销的正是当前活跃 `keyId`，立即调用轮换生成新活跃密钥，保证出站仍有可用密钥。
     *
     * 撤销仅影响本机（不做全网广播，也不提供恢复已撤销密钥入口）。
     * 若密钥材料清除或撤销列表持久化失败，则返回 `false`；
     * 若前两步已成功而自动轮换失败，仍返回 `true`（该 `keyId` 保持已撤销状态，下次 [getOrCreateActiveKeyId] 会重试轮换）。
     */
    fun revokeKey(keyId: String): Boolean = synchronized(lock) {
        if (keyId.isBlank()) return false
        val prefs = readPrefs() ?: return false
        val cleared = runCatching {
            prefs.edit()
                .remove(entryKey(keyId))
                .remove(peerEntryKey(keyId))
                .commit()
        }.getOrDefault(false)
        if (!cleared) return false

        val revoked = readRevokedList(prefs).toMutableList()
        if (!revoked.contains(keyId)) {
            revoked.add(keyId)
        }
        while (revoked.size > MAX_REVOKED_KEYS) {
            revoked.removeAt(0)
        }
        val recorded = runCatching {
            prefs.edit()
                .putString(KEY_REVOKED_IDS, revoked.joinToString(REVOKED_DELIMITER))
                .commit()
        }.getOrDefault(false)
        if (!recorded) return false

        val active = runCatching { prefs.getString(KEY_ACTIVE_ID, null) }.getOrNull()
        if (active == keyId) {
            rotateActiveKeyLocked(prefs, revoked.toSet())
        }
        return true
    }

    /**
     * 查询 [keyId] 是否位于本机持久化撤销列表 `revoked_kids` 中。
     * 空串或存储不可用时返回 `false`。
     */
    fun isRevoked(keyId: String): Boolean = synchronized(lock) {
        if (keyId.isBlank()) return false
        val prefs = readPrefs() ?: return false
        return readRevokedList(prefs).contains(keyId)
    }

    /**
     * 获取 [keyId] 对应的 32 字节 HMAC 密钥；不存在时用 [SecureRandom] 新建并同步持久化。
     * 同一 `keyId` 重复调用返回等价字节（返回防御性副本，调用方修改不会污染存储）；
     * 不同 `keyId` 各自独立生成不同密钥。失败、`keyId` 为空或已被撤销时返回 `null`。
     */
    fun getOrCreateKey(keyId: String): ByteArray? = synchronized(lock) {
        if (keyId.isBlank()) return null
        val prefs = readPrefs() ?: return null
        if (readRevokedList(prefs).contains(keyId)) return null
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
     * 缺失、空串、已撤销或损坏时返回 `null`，不会触发新密钥生成。
     * 注意：此方法返回的对端密钥仅用于验签，**绝不可用于签发出站水印**；签发必须使用 [getOrCreateKey]。
     */
    fun getKey(keyId: String): ByteArray? = synchronized(lock) {
        if (keyId.isBlank()) return null
        val prefs = readPrefs() ?: return null
        if (readRevokedList(prefs).contains(keyId)) return null
        return readDecodedKey(prefs, entryKey(keyId))
            ?: readDecodedKey(prefs, peerEntryKey(keyId))
    }

    /**
     * 将从已解密 E2EE 消息 `kw/1` 帧提取的对端密钥写入**独立的对端命名空间**（`peer_key_b64_<kid>`）。
     *
     * 安全约束：
     * - **对端 key 只用于验签，绝不用于签发**（[getOrCreateKey] 不访问此命名空间）；
     * - 仅接受符合 [TextWatermarkKeyDistribution.isValidKeyId] 且长度恰为 [KEY_BYTES]（32 字节）的密钥；
     * - 拒绝写入已被本机撤销的 `keyId`；
     * - 若 [keyId] 与本机命名空间已存在的密钥冲突，拒绝写入并返回 `false`，防止对端遮蔽本机密钥；
     * - 对端命名空间按 `keyId` 采用首次写入语义（TOFU）：若该 `keyId` 已存有密钥，则幂等返回 `false`
     *   且不覆盖（避免群聊中其他成员覆盖已记录的 `kid`；密钥轮换应使用新的 `kid`）。
     *
     * @return 成功新写入对端密钥时返回 `true`；校验失败、已撤销、与本机冲突、已存在该 `keyId` 或持久化失败返回 `false`。
     */
    fun putPeerKey(keyId: String, key: ByteArray): Boolean = synchronized(lock) {
        if (!TextWatermarkKeyDistribution.isValidKeyId(keyId) || key.size != KEY_BYTES) return false
        val prefs = readPrefs() ?: return false
        if (readRevokedList(prefs).contains(keyId)) return false
        if (readDecodedKey(prefs, entryKey(keyId)) != null) return false
        val storageKey = peerEntryKey(keyId)
        if (readDecodedKey(prefs, storageKey) != null) return false
        val encoded = Base64.getEncoder().encodeToString(key)
        return runCatching {
            prefs.edit().putString(storageKey, encoded).commit()
        }.getOrDefault(false)
    }

    /**
     * 仅从对端命名空间读取 [keyId] 对应的密钥（返回防御性副本）；不存在、已撤销或损坏时返回 `null`。
     * **对端 key 只用于验签，绝不用于签发。**
     */
    fun getPeerKey(keyId: String): ByteArray? = synchronized(lock) {
        if (keyId.isBlank()) return null
        val prefs = readPrefs() ?: return null
        if (readRevokedList(prefs).contains(keyId)) return null
        return readDecodedKey(prefs, peerEntryKey(keyId))
    }

    private fun rotateActiveKeyLocked(prefs: SharedPreferences, revoked: Set<String>): String? {
        val newKeyId = generateUniqueKeyId(prefs, revoked) ?: return null
        val raw = ByteArray(KEY_BYTES)
        secureRandom.nextBytes(raw)
        val encoded = Base64.getEncoder().encodeToString(raw)
        raw.fill(0)
        val saved = runCatching {
            prefs.edit()
                .putString(entryKey(newKeyId), encoded)
                .putString(KEY_ACTIVE_ID, newKeyId)
                .commit()
        }.getOrDefault(false)
        return if (saved) newKeyId else null
    }

    private fun readRevokedList(prefs: SharedPreferences): List<String> {
        val raw = runCatching { prefs.getString(KEY_REVOKED_IDS, null) }.getOrNull() ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return raw.split(REVOKED_DELIMITER).mapNotNull { token -> token.trim().takeIf { it.isNotEmpty() } }
    }

    private fun generateUniqueKeyId(prefs: SharedPreferences, revoked: Set<String>): String? {
        val active = runCatching { prefs.getString(KEY_ACTIVE_ID, null) }.getOrNull()
        repeat(MAX_KEY_ID_ATTEMPTS) {
            val candidate = generateKeyId()
            if (candidate != active &&
                candidate !in revoked &&
                !runCatching { prefs.contains(entryKey(candidate)) }.getOrDefault(false) &&
                !runCatching { prefs.contains(peerEntryKey(candidate)) }.getOrDefault(false)
            ) {
                return candidate
            }
        }
        return null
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
        const val MAX_REVOKED_KEYS: Int = 256
        private const val KEY_ACTIVE_ID = "active_key_id"
        private const val KEY_REVOKED_IDS = "revoked_kids"
        private const val REVOKED_DELIMITER = ","
        private const val KEY_ENTRY_PREFIX = "key_b64_"
        private const val PEER_KEY_ENTRY_PREFIX = "peer_key_b64_"
        private const val KEY_ID_PREFIX = "w1-"
        private const val KEY_ID_RANDOM_BYTES = 4
        private const val MAX_KEY_ID_ATTEMPTS = 16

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
