package com.maodouchat.watermark

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.maodouchat.core.watermark.WatermarkSignature
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64

/**
 * 文本水印的**签名密钥存储**（B5）。
 *
 * 与 [WatermarkKeyStore]（对称 HMAC 密钥）分开保存：那个仓库的密钥会被 `kw/1` **分发出去**，
 * 而这个仓库里的 P-256 私钥**永不离开本机**——它只用于对 `mw/1` 载荷签名（`sw/1` 帧），
 * 对端拿到的是公钥，只能验签、不能伪造。
 *
 * ## 存储
 *
 * - 私钥 PKCS#8 DER、公钥 X.509 SPKI DER，均以 base64 存入 `watermark_signing_prefs`；
 * - 与既有仓库一致使用 `EncryptedSharedPreferences`（构造时由 `create(context)` 提供），
 *   内存中不长期持有 `PrivateKey` 实例——每次签名时反序列化，用完即丢；
 * - **首次调用才生成**（惰性），避免冷启动时做密钥生成的开销。
 *
 * ## 已知局限（诚实标注）
 *
 * - 私钥由 `EncryptedSharedPreferences` 保护，若设备被 root / Keystore 被绕过 / 进程内存被 dump，
 *   攻击者仍可能取得私钥并伪造签名；
 * - 未实现签名密钥轮换（与 `kid` 不同，签名公钥目前只有一个，轮换需要配套的「旧公钥仍可验」策略）；
 * - 公钥分发（首次随 `sw/1` 帧携带）与接收侧验签的接入在后续批次完成。
 */
class WatermarkSigningKeyStore internal constructor(
    private val prefsProvider: () -> SharedPreferences,
    /** 日志注入：默认走 `android.util.Log`，纯 JVM 单测里可替换（`Log` 在单测中未 mock 会抛异常）。 */
    private val logWarn: (String) -> Unit = { message -> runCatching { Log.w(TAG, message) } },
) {
    private val lock = Any()

    /**
     * 返回本机签名密钥对；首次调用时生成并持久化。
     *
     * 存储不可用或生成/持久化失败时返回 `null`（调用方据此**降级为不签名**，绝不伪造成功）。
     */
    fun getOrCreateSigningKey(): SigningKey? = synchronized(lock) {
        val prefs = readPrefs() ?: return null
        readKey(prefs) ?: generateAndPersist(prefs)
    }

    /** 只读取已存在的密钥（不生成），用于「是否已初始化」这类判断。 */
    fun peekSigningKey(): SigningKey? = synchronized(lock) {
        val prefs = readPrefs() ?: return null
        readKey(prefs)
    }

    /** 公钥指纹（SPKI 的 SHA-256 前 8 字节 hex）；未初始化或非法返回 `null`。 */
    fun publicKeyFingerprint(): String? = peekSigningKey()?.let {
        WatermarkSignature.keyFingerprint(it.publicKeyDer)
    }

    /** 清空本机签名密钥（测试与「重置本机身份」使用）。 */
    fun clear(): Boolean = synchronized(lock) {
        val prefs = readPrefs() ?: return false
        runCatching {
            prefs.commitEdit {
                remove(KEY_PRIVATE)
                remove(KEY_PUBLIC)
            }
        }.getOrDefault(false)
    }

    private fun readPrefs(): SharedPreferences? =
        runCatching { prefsProvider() }.getOrNull()

    private fun readKey(prefs: SharedPreferences): SigningKey? {
        val privateB64 = runCatching { prefs.getString(KEY_PRIVATE, null) }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: return null
        val publicB64 = runCatching { prefs.getString(KEY_PUBLIC, null) }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: return null
        val privateDer = decode(privateB64) ?: return null
        val publicDer = decode(publicB64) ?: return null
        val privateKey = runCatching {
            KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(privateDer))
        }.getOrNull() ?: return null
        return SigningKey(privateKey = privateKey, publicKeyDer = publicDer)
    }

    private fun generateAndPersist(prefs: SharedPreferences): SigningKey? {
        val keyPair = runCatching { WatermarkSignature.generateKeyPair() }
            .getOrNull() ?: return null
        val publicDer = keyPair.public.encoded
        val privateDer = keyPair.private.encoded
        val saved = runCatching {
            prefs.commitEdit {
                putString(KEY_PRIVATE, Base64.getEncoder().encodeToString(privateDer))
                putString(KEY_PUBLIC, Base64.getEncoder().encodeToString(publicDer))
            }
        }.getOrDefault(false)
        if (!saved) {
            logWarn("watermark signing key persist failed")
            return null
        }
        return SigningKey(privateKey = keyPair.private, publicKeyDer = publicDer)
    }

    private fun decode(value: String): ByteArray? =
        runCatching { Base64.getDecoder().decode(value) }.getOrNull()

    /**
     * 本机签名密钥。
     *
     * [toString] 不输出任何密钥字节，避免意外写进日志。
     */
    class SigningKey internal constructor(
        val privateKey: PrivateKey,
        val publicKeyDer: ByteArray,
    ) {
        override fun toString(): String =
            "SigningKey(fingerprint=${WatermarkSignature.keyFingerprint(publicKeyDer) ?: "?"})"
    }

    companion object {
        private const val TAG = "WatermarkSigningKeyStore"
        private const val KEY_PRIVATE = "signing_private_b64"
        private const val KEY_PUBLIC = "signing_public_b64"
        const val PREFS_NAME = "watermark_signing_prefs"

        /** 生产构造：与 [WatermarkKeyStore.create] 一致，使用 AES256 主密钥加密的 prefs。 */
        fun create(context: Context): WatermarkSigningKeyStore {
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
            return WatermarkSigningKeyStore(prefsProvider = { prefs })
        }
    }
}
