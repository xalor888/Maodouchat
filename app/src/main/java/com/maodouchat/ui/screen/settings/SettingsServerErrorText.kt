package com.maodouchat.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.UserFacingErrorPolicy

/**
 * 设置二级页的服务端错误文案。
 *
 * 服务端多数错误只回中文 message（`ApiException` 直接把 `serverMessage` 当
 * `Exception.message`），客户端此前原样展示 `error.message`，于是英文界面出现中文。
 *
 * 映射顺序（与 [com.maodouchat.ui.screen.login.AuthErrorPolicy] 同一策略）：
 * 1. error code（稳定、与语言无关）→ 当前语言的文案；
 * 2. 服务端原文精确匹配 → 当前语言的文案；
 * 3. 认不出的原文若含中日韩字符 → 在非中文界面回退到本地化的通用文案（不外泄中文）；
 * 4. 认不出且不含中文的原文 → 原样保留（保留服务端原始细节）。
 */
internal object SettingsServerErrorText {

    /**
     * 服务端 error code → 本地化文案。code 稳定，优先于原文匹配。
     *
     * **键一律大写，查找时也大写化**：服务端历史上对同一个语义存在两种拼写——
     * `RateLimitInstall` 等两处发 `rate_limited`，其余六处发 `RATE_LIMITED`。
     * 早先这里只写小写键、查找又区分大小写，于是**绝大多数 429 都匹配不上**，
     * 落到"按原文精确匹配"那条更脆的路径上。现在两侧都不必再关心大小写。
     */
    private val knownCodeIds: Map<String, Int> = mapOf(
        "RATE_LIMITED" to R.string.settings_server_error_rate_limited,
        "WRONG_PASSWORD" to R.string.settings_server_error_wrong_password,
        "AUTH_INVALID" to R.string.settings_server_error_wrong_password,
        "TOTP_INVALID" to R.string.settings_server_error_totp_invalid,
        "MAINTENANCE" to R.string.settings_server_error_maintenance,
    )

    /** 服务端原文 → 本地化文案（服务端没给 code 时按原文精确匹配）。 */
    private val knownMessageIds: Map<String, Int> = mapOf(
        "附件不存在" to R.string.settings_server_error_attachment_missing,
        "附件已过期" to R.string.settings_server_error_attachment_expired,
        "附件保存失败" to R.string.settings_server_error_attachment_save_failed,
        "请求过于频繁" to R.string.settings_server_error_rate_limited,
        "请求过于频繁，请稍后再试" to R.string.settings_server_error_rate_limited,
        "请求过于频繁，请稍后重试" to R.string.settings_server_error_rate_limited,
        "操作过于频繁，请稍后再试" to R.string.settings_server_error_rate_limited,
        "原密码错误" to R.string.settings_server_error_wrong_password,
        "密码错误或账号已注销" to R.string.settings_server_error_wrong_password,
        "账号状态异常" to R.string.settings_server_error_account_state,
        "该账号已被临时锁定，请稍后再试" to R.string.settings_server_error_account_locked,
    )

    /**
     * @param error 服务端/异常对象，可能为空。
     * @param fallbackId 认不出错误时使用的本地化文案。
     * @param getString 本地化取串函数（当前语言）。
     */
    fun localize(error: Throwable?, fallbackId: Int, getString: (Int) -> String): String =
        localizeInternal(error, getString(fallbackId)) { id -> getString(id) }

    /**
     * @param error 服务端/异常对象，可能为空。
     * @param fallback 认不出错误时使用的本地化文案（已按当前语言取好）。
     * @param getString 本地化取串函数（当前语言）。
     */
    fun localize(error: Throwable?, fallback: String, getString: (Int) -> String): String =
        localizeInternal(error, fallback) { id -> getString(id) }

    /**
     * Compose 侧入口：已知文案由 [rememberSettingsServerErrorStrings] 用
     * `stringResource` 预先解析，避免在组合作用域里用 `Context.getString` 取资源
     * （lint `LocalContextGetResourceValueCall`）。
     *
     * @param error 服务端/异常对象，可能为空。
     * @param fallback 认不出错误时使用的本地化文案（已按当前语言取好）。
     * @param knownStrings 已知文案 id → 当前语言文案。
     */
    fun localize(error: Throwable?, fallback: String, knownStrings: Map<Int, String>): String =
        localizeInternal(error, fallback) { id -> knownStrings[id] }

    private fun localizeInternal(
        error: Throwable?,
        fallback: String,
        knownStrings: (Int) -> String?,
    ): String {
        val api = error as? ApiException
        val code = api?.serverCode?.trim()?.uppercase().orEmpty()
        if (code.isNotEmpty()) {
            knownCodeIds[code]?.let { id -> knownStrings(id)?.let { return it } }
        }
        val raw = (api?.serverMessage ?: error?.message)?.trim().orEmpty()
        if (raw.isEmpty()) return fallback
        knownMessageIds[raw]?.let { id -> knownStrings(id)?.let { return it } }
        // 回退文案本身是按当前语言取的：它含中文说明界面就是中文，此时保留服务端中文
        // 原文（信息更具体）；英文界面则把中文原文换成本地化的通用文案，不外泄中文。
        val chineseUi = fallback.any { it.isCjk() }
        if (!chineseUi && raw.any { it.isCjk() }) return fallback
        // 语言匹配后再挡一层技术串：内部 code、异常类名、协议/堆栈片段也不该展示。
        return UserFacingErrorPolicy.sanitizeDisplayedCopy(raw, fallback)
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
    val wrongPassword = stringResource(R.string.settings_server_error_wrong_password)
    val totpInvalid = stringResource(R.string.settings_server_error_totp_invalid)
    val maintenance = stringResource(R.string.settings_server_error_maintenance)
    return remember(
        attachmentMissing,
        attachmentExpired,
        attachmentSaveFailed,
        rateLimited,
        accountState,
        accountLocked,
        wrongPassword,
        totpInvalid,
        maintenance,
    ) {
        mapOf(
            R.string.settings_server_error_attachment_missing to attachmentMissing,
            R.string.settings_server_error_attachment_expired to attachmentExpired,
            R.string.settings_server_error_attachment_save_failed to attachmentSaveFailed,
            R.string.settings_server_error_rate_limited to rateLimited,
            R.string.settings_server_error_account_state to accountState,
            R.string.settings_server_error_account_locked to accountLocked,
            R.string.settings_server_error_wrong_password to wrongPassword,
            R.string.settings_server_error_totp_invalid to totpInvalid,
            R.string.settings_server_error_maintenance to maintenance,
        )
    }
}
