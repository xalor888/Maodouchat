package com.maodouchat.server.service

import com.maodouchat.server.model.UserResponse

data class LoginResult(
    val user: UserResponse?,
    val passwordOk: Boolean,
    val totpEnabled: Boolean,
    val totpOk: Boolean,
    /** P1-SRV-05 缺口2：口令校验通过后即返回用户 ID，无论 TOTP 是否通过。
     *  开发者登录据此在返回 requiresTotp **之前**先过白名单，避免 2FA 预言机。 */
    val userId: String? = null,
)

/**
 * 管理后台换发会话前的二次确认结果。口令与第二因子分开报告，
 * 路由才能区分「口令错」与「动态码缺失/错误」并给出可操作的提示。
 */
data class AdminCredentialCheck(
    val passwordOk: Boolean,
    val secondFactorOk: Boolean,
    val totpEnabled: Boolean,
)
