package com.maodouchat.plugin

import android.content.Context
import androidx.core.content.edit

/**
 * 插件签名公钥 TOFU（Trust On First Use）信任存储。
 *
 * - SharedPreferences 持久化：键为 `plugin.id`，值为规范化标准 Base64 编码的 X.509 SPKI 公钥；
 * - 进程内加锁串行化读写；
 * - 卸载插件**不会**清除固定公钥，防止后续升级/重装时更换公钥或降级为无签名；
 * - 如需更换已固定公钥，调用方必须显式调用 [repin]（本切片不提供 UI 重固定入口）。
 */
class PluginSignatureTrustStore(
    private val prefsName: String = PREFS_NAME,
) {
    private val lock = Any()

    private fun prefs(ctx: Context) =
        (ctx.applicationContext ?: ctx).getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    /**
     * 读取指定插件 ID 已固定的公钥 Base64，未固定返回 `null`。
     */
    fun pinnedKey(ctx: Context, id: String): String? = synchronized(lock) {
        prefs(ctx).getString(id, null)?.takeIf { it.isNotBlank() }
    }

    /**
     * 首次固定公钥（TOFU）。
     * - 若未固定：写入 [publicKeyBase64] 并返回 `true`；
     * - 若已固定且公钥字节一致：返回 `true`（幂等）；
     * - 若已固定但公钥不同：不覆盖，返回 `false`。
     */
    fun pin(ctx: Context, id: String, publicKeyBase64: String): Boolean = synchronized(lock) {
        require(publicKeyBase64.isNotBlank()) { "publicKeyBase64 must not be blank" }
        val sp = prefs(ctx)
        val existing = sp.getString(id, null)?.takeIf { it.isNotBlank() }
        if (existing != null) {
            return PluginSignatureVerifier.samePublicKey(existing, publicKeyBase64)
        }
        sp.edit(commit = true) {
            putString(id, publicKeyBase64)
        }
        true
    }

    /**
     * 显式重固定指定插件 ID 的公钥（API 预留；当前无 UI 入口）。
     */
    fun repin(ctx: Context, id: String, publicKeyBase64: String) = synchronized(lock) {
        require(publicKeyBase64.isNotBlank()) { "publicKeyBase64 must not be blank" }
        prefs(ctx).edit(commit = true) {
            putString(id, publicKeyBase64)
        }
    }

    /**
     * 清空所有已固定的公钥记录（主要供测试使用）。
     */
    fun clear(ctx: Context) = synchronized(lock) {
        prefs(ctx).edit(commit = true) {
            clear()
        }
    }

    companion object {
        const val PREFS_NAME = "maodou_plugin_signature_trust"
    }
}
