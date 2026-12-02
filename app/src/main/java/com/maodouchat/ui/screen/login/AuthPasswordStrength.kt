package com.maodouchat.ui.screen.login

import com.maodouchat.core.model.PasswordStrength
import com.maodouchat.core.model.PasswordStrengthResult
import com.maodouchat.core.model.Level

/**
 * 注册 / 找回密码页的强度展示。
 *
 * 认证页要求新口令至少 8 位；通用的 [PasswordStrength] 仍按组合打分，
 * 因此这里在展示层把低于最小长度的结果压到 Weak / Fair，避免出现
 * “7 位 Strong、但提交又被 8 位下限拒绝”的矛盾。
 */
internal fun authPasswordStrength(password: String): PasswordStrengthResult {
    val raw = PasswordStrength.evaluate(password)
    if (password.length >= 8) return raw
    return raw.copy(
        score = minOf(raw.score, 2),
        level = if (raw.level == Level.WEAK) Level.WEAK else Level.FAIR,
    )
}
