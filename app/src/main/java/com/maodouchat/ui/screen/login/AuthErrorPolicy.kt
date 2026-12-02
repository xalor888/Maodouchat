package com.maodouchat.ui.screen.login

import com.maodouchat.core.model.ApiException

/** 登录/注册/找回密码失败分类；UI 只按分类取当前语言的文案。 */
internal enum class AuthFailureKind {
    RATE_LIMITED,
    INVALID_CREDENTIALS,
    ACCOUNT_LOCKED,
    VERIFICATION_CODE_INVALID,
    EMAIL_REGISTERED,
    PASSWORD_TOO_SHORT,
    EMAIL_INVALID,
    EMAIL_DOMAIN_BLOCKED,
    TOTP_REQUIRED,
    TOTP_INVALID,
    MAINTENANCE,
}

/**
 * 服务端错误 → 分类。
 *
 * 服务端并非所有错误都带 `code`（限流、验证码无效等只回中文 message）。这里先按
 * code，再按已知 message，最后按 HTTP status 归类；都不认识才返回 null，让调用方
 * 回退显示服务端原文。
 */
internal object AuthErrorPolicy {

    private val codeInvalidMessages = setOf(
        "验证码无效或已过期",
        "验证码错误",
        "验证码已过期",
        "验证码错误或已过期",
        "验证码错误，请重试",
    )

    private val rateLimitedMessages = setOf(
        "登录过于频繁，请稍后再试",
        "该账号尝试过于频繁，请稍后再试",
        "操作过于频繁，请稍后再试",
        "该账号操作过于频繁，请稍后再试",
        "注册过于频繁，请稍后再试",
        "发送过于频繁，请稍后再试",
        "该网络发送验证码次数过多，请稍后再试",
        "请求过于频繁，请稍后再试",
        "请求过于频繁",
    )

    private val invalidCredentialMessages = setOf(
        "invalid credentials",
        "邮箱或密码错误",
        "账号或密码错误",
    )

    private val accountLockedMessages = setOf(
        "该账号已被临时锁定，请稍后再试",
    )

    private val emailRegisteredMessages = setOf(
        "邮箱已注册",
        "该邮箱已注册，请直接登录或找回密码",
    )

    private val domainBlockedMessages = setOf(
        "该邮箱域名已被禁止注册",
    )

    fun classify(error: Throwable?): AuthFailureKind? {
        val api = error as? ApiException ?: return null
        return classify(api.statusCode, api.serverCode, api.serverMessage)
    }

    fun classify(statusCode: Int?, serverCode: String?, serverMessage: String?): AuthFailureKind? {
        when (serverCode?.trim()?.uppercase()) {
            "AUTH_INVALID" -> return AuthFailureKind.INVALID_CREDENTIALS
            "ACCOUNT_LOCKED" -> return AuthFailureKind.ACCOUNT_LOCKED
            "EMAIL_DOMAIN_BLOCKED" -> return AuthFailureKind.EMAIL_DOMAIN_BLOCKED
            "TOTP_REQUIRED" -> return AuthFailureKind.TOTP_REQUIRED
            "TOTP_INVALID" -> return AuthFailureKind.TOTP_INVALID
            "RATE_LIMITED", "TOO_MANY_REQUESTS" -> return AuthFailureKind.RATE_LIMITED
            "EMAIL_CODE_INVALID", "INVALID_CODE", "CODE_INVALID",
            "VERIFICATION_CODE_INVALID" -> return AuthFailureKind.VERIFICATION_CODE_INVALID
            "EMAIL_REGISTERED", "EMAIL_ALREADY_REGISTERED", "ACCOUNT_EXISTS" ->
                return AuthFailureKind.EMAIL_REGISTERED
            "PASSWORD_TOO_SHORT" -> return AuthFailureKind.PASSWORD_TOO_SHORT
            "EMAIL_INVALID" -> return AuthFailureKind.EMAIL_INVALID
        }

        val message = serverMessage?.trim().orEmpty()
        when {
            message in codeInvalidMessages -> return AuthFailureKind.VERIFICATION_CODE_INVALID
            message in rateLimitedMessages -> return AuthFailureKind.RATE_LIMITED
            message in invalidCredentialMessages -> return AuthFailureKind.INVALID_CREDENTIALS
            message in accountLockedMessages -> return AuthFailureKind.ACCOUNT_LOCKED
            message in emailRegisteredMessages -> return AuthFailureKind.EMAIL_REGISTERED
            message in domainBlockedMessages -> return AuthFailureKind.EMAIL_DOMAIN_BLOCKED
            message.equals("invalid credentials", ignoreCase = true) -> return AuthFailureKind.INVALID_CREDENTIALS
        }

        return when (statusCode) {
            409 -> AuthFailureKind.EMAIL_REGISTERED
            429 -> AuthFailureKind.RATE_LIMITED
            503 -> AuthFailureKind.MAINTENANCE
            else -> null
        }
    }
}
