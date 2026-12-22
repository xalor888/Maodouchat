package com.maodouchat.util

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.session.CurrentSession
import java.security.SecureRandom

/**
 * 出站文本消息溯源水印（`mw/1`）开关偏好：按账号隔离；**默认关闭**；未登录时视为关闭。
 *
 * 密钥保留语义：
 * - [setEnabled] 置为 `false` 时**不会**删除本机水印密钥或活跃 `keyId`。
 * - `keyId` 与 `WatermarkKeyStore` 中的 HMAC 密钥是本机长期身份；重新开启后继续沿用同一 `keyId`。
 * - 此处仅保存非秘密的开关状态与公开 `keyId`（`w1-<hex>`，本就会随 `mw/1` 帧明文载荷发出）；
 *   32 字节 HMAC 密钥本体仍只存放在 Android Keystore 背书的 `WatermarkKeyStore` 中。
 */
object TextWatermarkPreferences {
    private const val PREFS_NAME = "chat_display_settings"
    private const val KEY_ENABLED = "text_watermark_enabled"
    private const val KEY_ACTIVE_KEY_ID = "text_watermark_active_key_id"
    private const val KEY_ID_PREFIX = "w1-"
    private const val KEY_ID_RANDOM_BYTES = 4

    private val secureRandom = SecureRandom()

    /** 内存版本号：每次 setEnabled 递增，供 Compose remember 或缓存层感知变化。 */
    @Volatile
    var version: Int = 0
        private set

    fun isEnabled(context: Context): Boolean {
        val userId = CurrentSession.ownerUserId().takeIf { it.isNotBlank() } ?: return false
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(key(userId), false)
    }

    /**
     * 更新当前账号的水印开关状态。
     *
     * 关闭（`enabled = false`）时不会删除 `active_key_id` 或 `WatermarkKeyStore` 中的 HMAC 密钥。
     */
    fun setEnabled(context: Context, enabled: Boolean) {
        val userId = CurrentSession.ownerUserId().takeIf { it.isNotBlank() } ?: return
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit {
                putBoolean(key(userId), enabled)
            }
        version++
    }

    /**
     * 读取当前账号已持久化的公开 `keyId`；未登录或尚未生成时返回空串（不触发创建）。
     */
    internal fun getActiveKeyId(context: Context): String {
        val userId = CurrentSession.ownerUserId().takeIf { it.isNotBlank() } ?: return ""
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(activeKeyIdKey(userId), null)?.takeIf { it.isNotBlank() }.orEmpty()
    }

    /**
     * 同步更新当前账号的公开活跃 `keyId`（供密钥轮换/撤销后与 [WatermarkKeyStore] 对齐），
     * 并递增 [version] 触发发送门面缓存重建。
     */
    internal fun setActiveKeyId(context: Context, keyId: String) {
        val userId = CurrentSession.ownerUserId().takeIf { it.isNotBlank() } ?: return
        if (keyId.isBlank()) return
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit {
                putString(activeKeyIdKey(userId), keyId)
            }
        version++
    }

    /**
     * 获取或创建当前账号稳定的公开 `keyId`（格式 `w1-<8位小写十六进制>`）。
     *
     * 存放在普通 `SharedPreferences`，避免在主线程装配网关时触发 Android Keystore 同步 I/O；
     * 未登录时返回空串。关闭水印开关不会清除此值。
     */
    internal fun getOrCreateActiveKeyId(context: Context): String {
        val userId = CurrentSession.ownerUserId().takeIf { it.isNotBlank() } ?: return ""
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val storageKey = activeKeyIdKey(userId)
        val existing = prefs.getString(storageKey, null)?.takeIf { it.isNotBlank() }
        if (existing != null) return existing
        val generated = generateKeyId()
        prefs.edit { putString(storageKey, generated) }
        return generated
    }

    private fun generateKeyId(): String {
        val bytes = ByteArray(KEY_ID_RANDOM_BYTES)
        secureRandom.nextBytes(bytes)
        val hex = bytes.joinToString(separator = "") { b -> "%02x".format(b) }
        return "$KEY_ID_PREFIX$hex"
    }

    private fun key(userId: String): String = "${KEY_ENABLED}_$userId"

    private fun activeKeyIdKey(userId: String): String = "${KEY_ACTIVE_KEY_ID}_$userId"
}
