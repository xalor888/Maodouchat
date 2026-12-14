package com.maodouchat.domain.messaging

enum class TotpCodeStatus {
    COMPLETE,
    INCOMPLETE,
}

/**
 * P1-SEC-03：TOTP 输入与服务端动作的纯策略。
 *
 * UI 层不再裸判断 `code.length == 6`：统一过滤非数字、截断 6 位后再判定，
 * 禁用 2FA 的敏感门禁顺序也由 [TotpSettingsController] 统一编排。
 */
object TotpActionPolicy {
    const val CODE_LENGTH: Int = 6

    fun normalizeCode(raw: String): String =
        raw.filter(Char::isDigit).take(CODE_LENGTH)

    fun codeStatus(raw: String): TotpCodeStatus =
        if (normalizeCode(raw).length == CODE_LENGTH) TotpCodeStatus.COMPLETE else TotpCodeStatus.INCOMPLETE
}
