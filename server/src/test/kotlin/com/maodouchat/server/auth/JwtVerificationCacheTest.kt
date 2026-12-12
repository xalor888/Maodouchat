package com.maodouchat.server.auth

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.maodouchat.server.config.ServerConfig
import java.util.Date
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * 验签结果缓存（回归守卫，同时守住安全边界）。
 *
 * 缓存命中的前提只有一条：同一个 token 原文、且离 exp 还有 >1s。过期/篡改/签名错误的
 * token 永远不进缓存；吊销与封禁不在缓存层判断（仍走 `isAccessTokenAllowed` 查库）。
 */
class JwtVerificationCacheTest {

    init {
        // 与其它服务端测试共用同一把测试密钥：JwtConfig 是进程单例，密钥只在首次初始化时读取。
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
    }

    @Test
    fun `repeated verification of the same token is served from cache`() {
        val token = JwtConfig.generateAccessToken("u1", 0, "session").token
        val before = JwtSignatureVerifications.count()

        val first = JwtConfig.verifyToken(token)
        val second = JwtConfig.verifyToken(token)

        assertSame(first, second, "同一个 token 必须命中缓存并返回同一个 DecodedJWT")
        assertEquals(1L, JwtSignatureVerifications.count() - before, "第二次验签不得再做 HMAC")
    }

    @Test
    fun `tampered tokens are never cached`() {
        val token = JwtConfig.generateAccessToken("u1", 0, "session").token
        // 签名段首字符占用完整的 6 bit；只改末尾字符时，base64url 末位有 2 个 padding bit，
        // 换成另一个字符仍可能解码出**相同**签名字节（假阴性：token 其实没被篡改）。
        val parts = token.split('.')
        val signature = parts.last()
        val tamperedSignature = (if (signature.first() == 'A') "B" else "A") + signature.drop(1)
        val tampered = (parts.dropLast(1) + tamperedSignature).joinToString(".")
        val before = JwtSignatureVerifications.count()

        assertNull(JwtConfig.verifyToken(tampered))
        assertNull(JwtConfig.verifyToken(tampered))

        assertEquals(2L, JwtSignatureVerifications.count() - before, "篡改 token 每次都必须真正验签")
    }

    @Test
    fun `expired tokens are never cached`() {
        val expired = JWT.create()
            .withIssuer("maodouchat")
            .withSubject("u1")
            .withJWTId(UUID.randomUUID().toString())
            .withClaim("token_version", 0L)
            .withIssuedAt(Date(System.currentTimeMillis() - 120_000))
            .withExpiresAt(Date(System.currentTimeMillis() - 60_000))
            .sign(Algorithm.HMAC256(ServerConfig.jwtSecret))
        val before = JwtSignatureVerifications.count()

        assertNull(JwtConfig.verifyToken(expired))
        assertNull(JwtConfig.verifyToken(expired))

        assertEquals(2L, JwtSignatureVerifications.count() - before, "过期 token 不得进入缓存")
    }

    @Test
    fun `cached token keeps its claims`() {
        val token = JwtConfig.generateAccessToken("u42", 7, "session-42").token
        repeat(3) { JwtConfig.verifyToken(token) }
        val decoded = JwtConfig.verifyToken(token)!!

        assertEquals("u42", decoded.subject)
        assertEquals(7L, JwtConfig.tokenVersion(decoded))
        assertEquals("session-42", JwtConfig.authSessionId(decoded))
        assertTrue(decoded.expiresAt.time > System.currentTimeMillis())
    }
}
