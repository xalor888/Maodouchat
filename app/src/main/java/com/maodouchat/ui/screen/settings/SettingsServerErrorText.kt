package com.maodouchat.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.maodouchat.R

/**
 * 设置二级页的服务端错误文案。
 *
 * 服务端多数错误只回中文 message（`ApiException` 直接把 `serverMessage` 当
 * `Exception.message`），客户端此前原样展示 `error.message`，于是英文界面出现中文。
 * 这里把已知 message 映射到当前语言的文案；认不出的 message 若含中日韩字符就回退到
 * 本地化的通用文案（含中文的原文不外泄），不含中文的原文原样保留。
 *
 * 与 [com.maodouchat.ui.screen.login.AuthErrorPolicy] 同一策略：已知 code/message 走
 * 映射表，未知才回退原文——区别只在于这里的原文是**服务端 message**（无 code 可用）。
 */
internal object SettingsServerErrorText {

    private val knownMessageIds: Map<String, Int> = mapOf(
        "附件不存在" to R.string.settings_server_error_attachment_missing,
        "附件已过期" to R.string.settings_server_error_attachment_expired,
        "附件保存失败" to R.string.settings_server_error_attachment_save_failed,
        "请求过于频繁" to R.string.settings_server_error_rate_limited,
        "请求过于频繁，请稍后再试" to R.string.settings_server_error_rate_limited,
        "账号状态异常" to R.string.settings_server_error_account_state,
        "该账号已被临时锁定，请稍后再试" to R.string.settings_server_error_account_locked,
    )

    /**
     * @param raw 服务端/异常原文，可能为空。
     * @param fallbackId 认不出原文时使用的本地化文案。
     * @param getString 本地化取串函数（当前语言）。
     */
    fun localize(raw: String?, fallbackId: Int, getString: (Int) -> String): String {
        return localize(raw, getString(fallbackId), getString)
    }

    /**
     * @param raw 服务端/异常原文，可能为空。
     * @param fallback 认不出原文时使用的本地化文案（已按当前语言取好）。
     * @param getString 本地化取串函数（当前语言）。
     */
    fun localize(raw: String?, fallback: String, getString: (Int) -> String): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return fallback
        knownMessageIds[trimmed]?.let { return getString(it) }
        return fallbackOrRaw(trimmed, fallback)
    }

    /**
     * Compose 侧入口：已知文案由 [rememberSettingsServerErrorStrings] 用
     * `stringResource` 预先解析，避免在组合作用域里用 `Context.getString` 取资源
     * （lint `LocalContextGetResourceValueCall`）。
     *
     * @param raw 服务端/异常原文，可能为空。
     * @param fallback 认不出原文时使用的本地化文案（已按当前语言取好）。
     * @param knownStrings 已知服务端原文 → 当前语言文案。
     */
    fun localize(raw: String?, fallback: String, knownStrings: Map<Int, String>): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return fallback
        knownMessageIds[trimmed]?.let { id -> knownStrings[id]?.let { return it } }
        return fallbackOrRaw(trimmed, fallback)
    }

    private fun fallbackOrRaw(trimmed: String, fallback: String): String {
        // 兜底文案本身是按当前语言取的：它含中文说明界面就是中文，此时保留服务端中文
        // 原文（信息更具体）；英文界面则把中文原文换成本地化的通用文案，不外泄中文。
        val chineseUi = fallback.any { it.isCjk() }
        return if (!chineseUi && trimmed.any { it.isCjk() }) fallback else trimmed
    }

    private fun Char.isCjk(): Boolean =
        code in 0x4E00..0x9FFF || code in 0x3000..0x303F || code in 0xFF00..0xFFEF
}

/**
 * 已知服务端错误在当前语言下的文案，供 [SettingsServerErrorText.localize] 的
 * Compose 侧重载使用（`stringResource` 本身带缓存，比 `Context.getString` 更稳）。
 */
@Composable
internal fun rememberSettingsServerErrorStrings(): Map<Int, String> {
    val attachmentMissing = stringResource(R.string.settings_server_error_attachment_missing)
    val attachmentExpired = stringResource(R.string.settings_server_error_attachment_expired)
    val attachmentSaveFailed = stringResource(R.string.settings_server_error_attachment_save_failed)
    val rateLimited = stringResource(R.string.settings_server_error_rate_limited)
    val accountState = stringResource(R.string.settings_server_error_account_state)
    val accountLocked = stringResource(R.string.settings_server_error_account_locked)
    return remember(
        attachmentMissing,
        attachmentExpired,
        attachmentSaveFailed,
        rateLimited,
        accountState,
        accountLocked,
    ) {
        mapOf(
            R.string.settings_server_error_attachment_missing to attachmentMissing,
            R.string.settings_server_error_attachment_expired to attachmentExpired,
            R.string.settings_server_error_attachment_save_failed to attachmentSaveFailed,
            R.string.settings_server_error_rate_limited to rateLimited,
            R.string.settings_server_error_account_state to accountState,
            R.string.settings_server_error_account_locked to accountLocked,
        )
    }
}
