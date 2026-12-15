package com.maodouchat.server.service

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 验证码行为契约（B02「可共享 store」迁移门）。
 *
 * `EmailService` 当前为进程内存储；未来迁 Redis/DB 共享存储时，
 * 以下语义必须原样保留（多实例、防重放、防跨用途复用）。
 * 开发模式（无 SMTP 环境变量）下运行，无网络依赖。
 */
class EmailVerificationCodeContractTest {

    @Test
    fun `register and reset codes are isolated`() {
        // 6 位码约 1/900k 碰撞；撞上时跨用途校验因码值相同而通过，与隔离语义无关。
        // 同邮箱重发会复用旧码（9.139），所以换邮箱重发，保证两码不同再断言。
        var email = "iso-${System.nanoTime()}@example.com"
        var registerCode = EmailService.sendVerificationCode(email, EmailService.PURPOSE_REGISTER)
        var resetCode = EmailService.sendVerificationCode(email, EmailService.PURPOSE_RESET)
        while (registerCode == resetCode) {
            email = "iso-${System.nanoTime()}@example.com"
            registerCode = EmailService.sendVerificationCode(email, EmailService.PURPOSE_REGISTER)
            resetCode = EmailService.sendVerificationCode(email, EmailService.PURPOSE_RESET)
        }
        // 跨用途复用必须失败，且不得消耗正确用途的码。
        assertFalse(EmailService.verifyCode(email, registerCode, EmailService.PURPOSE_RESET))
        assertFalse(EmailService.verifyCode(email, resetCode, EmailService.PURPOSE_REGISTER))
        assertTrue(EmailService.verifyCode(email, registerCode, EmailService.PURPOSE_REGISTER))
        assertTrue(EmailService.verifyCode(email, resetCode, EmailService.PURPOSE_RESET))
    }

    @Test
    fun `five wrong attempts lock the code even for the right one`() {
        val email = "lock-${System.nanoTime()}@example.com"
        val code = EmailService.sendVerificationCode(email, EmailService.PURPOSE_REGISTER)
        repeat(4) {
            assertFalse(EmailService.verifyCode(email, "000000", EmailService.PURPOSE_REGISTER))
        }
        // 阈值下正确码仍可用。
        val email2 = "lock-ok-${System.nanoTime()}@example.com"
        val code2 = EmailService.sendVerificationCode(email2, EmailService.PURPOSE_REGISTER)
        repeat(4) {
            assertFalse(EmailService.verifyCode(email2, "000000", EmailService.PURPOSE_REGISTER))
        }
        assertTrue(EmailService.verifyCode(email2, code2, EmailService.PURPOSE_REGISTER))
        // 第 5 次错误后锁定：正确码也不再接受。
        assertFalse(EmailService.verifyCode(email, "000000", EmailService.PURPOSE_REGISTER))
        assertFalse(
            EmailService.verifyCode(email, code, EmailService.PURPOSE_REGISTER),
            "locked code must reject even the correct value",
        )
    }

    @Test
    fun `unknown email and blank code never verify`() {
        val email = "ghost-${System.nanoTime()}@example.com"
        assertFalse(EmailService.verifyCode(email, "123456", EmailService.PURPOSE_REGISTER))
        assertFalse(EmailService.verifyCode(email, "", EmailService.PURPOSE_REGISTER))
    }

    @Test
    fun `resend reusing existing code preserves attempt counter and TTL`() {
        // P1-SRV-05 缺口1：重发旧验证码复用同码，却清零 attemptCounter 并延长 TTL，
        // 攻击者可无限重发把锁定计数清零，防爆破形同虚设。
        val email = "resend-${System.nanoTime()}@example.com"
        val code = EmailService.sendVerificationCode(email, EmailService.PURPOSE_REGISTER)
        val cacheKey = EmailService.cacheKey(EmailService.PURPOSE_REGISTER, email)
        // 制造 3 次错误尝试（未达锁定阈值 MAX_ATTEMPTS=5）
        repeat(3) {
            assertFalse(EmailService.verifyCode(email, "000000", EmailService.PURPOSE_REGISTER))
        }
        assertEquals(3, EmailService.attemptCounter[cacheKey], "3 次错误后计数应为 3")
        val expireBefore = EmailService.codeCache[cacheKey]?.second
        assertNotNull(expireBefore)
        // 重发：复用旧码（9.139 语义）
        val resent = EmailService.sendVerificationCode(email, EmailService.PURPOSE_REGISTER)
        assertEquals(code, resent, "重发应复用旧码，不生成新码")
        // 新语义：attemptCounter 不被重置
        assertEquals(3, EmailService.attemptCounter[cacheKey], "重发不得清零失败计数")
        // 新语义：TTL 不被延长
        val expireAfter = EmailService.codeCache[cacheKey]?.second
        assertEquals(expireBefore, expireAfter, "重发不得延长 TTL")
    }
}
