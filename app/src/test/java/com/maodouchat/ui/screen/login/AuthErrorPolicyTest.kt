package com.maodouchat.ui.screen.login

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AuthErrorPolicyTest {

    private fun api(status: Int?, code: String? = null, message: String? = null) =
        ApiException(ApiFailureKind.HTTP, statusCode = status, serverCode = code, serverMessage = message)

    @Test
    fun `rate limit with no code maps by status`() {
        assertEquals(
            AuthFailureKind.RATE_LIMITED,
            AuthErrorPolicy.classify(api(429, message = "登录过于频繁，请稍后再试"))
        )
    }

    @Test
    fun `rate limit chinese message maps even without status`() {
        assertEquals(
            AuthFailureKind.RATE_LIMITED,
            AuthErrorPolicy.classify(null, null, "该账号尝试过于频繁，请稍后再试")
        )
    }

    @Test
    fun `invalid credentials hides account existence`() {
        assertEquals(
            AuthFailureKind.INVALID_CREDENTIALS,
            AuthErrorPolicy.classify(api(401, code = "AUTH_INVALID", message = "invalid credentials"))
        )
    }

    @Test
    fun `expired verification code is recognized from message`() {
        assertEquals(
            AuthFailureKind.VERIFICATION_CODE_INVALID,
            AuthErrorPolicy.classify(api(400, message = "验证码无效或已过期"))
        )
    }

    @Test
    fun `wrong verification code is recognized from message`() {
        assertEquals(
            AuthFailureKind.VERIFICATION_CODE_INVALID,
            AuthErrorPolicy.classify(null, null, "验证码错误")
        )
    }

    @Test
    fun `account locked maps by code before status`() {
        assertEquals(
            AuthFailureKind.ACCOUNT_LOCKED,
            AuthErrorPolicy.classify(api(429, code = "ACCOUNT_LOCKED", message = "该账号已被临时锁定，请稍后再试"))
        )
    }

    @Test
    fun `short password maps by server code`() {
        assertEquals(
            AuthFailureKind.PASSWORD_TOO_SHORT,
            AuthErrorPolicy.classify(api(400, code = "PASSWORD_TOO_SHORT", message = "密码至少需要 8 位"))
        )
    }

    @Test
    fun `invalid email maps by server code`() {
        assertEquals(
            AuthFailureKind.EMAIL_INVALID,
            AuthErrorPolicy.classify(api(400, code = "EMAIL_INVALID", message = "邮件格式无效"))
        )
    }

    @Test
    fun `already registered maps by status and message`() {
        assertEquals(
            AuthFailureKind.EMAIL_REGISTERED,
            AuthErrorPolicy.classify(api(409, message = "邮箱已注册"))
        )
        assertEquals(
            AuthFailureKind.EMAIL_REGISTERED,
            AuthErrorPolicy.classify(api(409))
        )
    }

    @Test
    fun `maintenance maps by status`() {
        assertEquals(
            AuthFailureKind.MAINTENANCE,
            AuthErrorPolicy.classify(api(503))
        )
    }

    @Test
    fun `unknown error falls back`() {
        assertNull(AuthErrorPolicy.classify(api(400, message = "未知错误")))
        assertNull(AuthErrorPolicy.classify(IllegalStateException("boom")))
    }
}
