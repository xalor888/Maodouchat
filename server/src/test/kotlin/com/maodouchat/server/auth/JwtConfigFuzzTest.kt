package com.maodouchat.server.auth

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.maodouchat.server.config.ServerConfig
import kotlin.random.Random
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// 用全仓库统一的测试密钥：JwtConfig 的签名算法在对象首次加载时就按当时
// 的 JWT_SECRET 固化，其他测试类也都先设同一个值再碰 JwtConfig。
private const val TEST_JWT_SECRET = "test-secret-12345678901234567890"

// access token 的 exp-iat：issuedAt 与 expiresAt 各自取 Date()，秒级截断后
// 差值落在 [899_000, 900_000]；admin token 的 issuedAtMs 由调用方指定，
// exp-iat 恰为 300_000。
private const val ACCESS_WINDOW_LO = 890_000L
private const val ACCESS_WINDOW_HI = 900_000L

internal fun randomUserId242(r: Random): String {
    val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_."
    val n = r.nextInt(1, 24)
    val sb = StringBuilder()
    repeat(n) { sb.append(alphabet[r.nextInt(alphabet.length)]) }
    return when (r.nextInt(10)) {
        0 -> sb.toString() + "用户"
        1 -> sb.toString() + "😀"
        else -> sb.toString()
    }
}

internal fun randomSessionId242(r: Random): String? {
    return when (r.nextInt(5)) {
        0 -> null
        1 -> ""
        2 -> "   "
        else -> "sess-" + Random(r.nextLong()).nextInt(1_000_000).toString()
    }
}

internal fun flipOneBase64UrlChar242(token: String, segment: Int, r: Random): String {
    val parts = token.split(".")
    if (parts.size != 3) return token
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    val seg = parts[segment]
    if (seg.length < 2) return token
    // 末字符可能只有填充位，翻它不一定改变解码值；只翻非末位置。
    val pos = r.nextInt(seg.length - 1)
    val replacement = alphabet.filter { it != seg[pos] }[r.nextInt(alphabet.length - 1)]
    val mutated = seg.substring(0, pos) + replacement + seg.substring(pos + 1)
    return when (segment) {
        0 -> mutated + "." + parts[1] + "." + parts[2]
        1 -> parts[0] + "." + mutated + "." + parts[2]
        else -> parts[0] + "." + parts[1] + "." + mutated
    }
}

class JwtConfigFuzzTest {

    @BeforeTest
    fun setTestSecret() {
        System.setProperty("JWT_SECRET", TEST_JWT_SECRET)
    }

    @Test
    fun `random access tokens round-trip with claims intact`() {
        val r = Random(24201)
        repeat(200) {
            val userId = randomUserId242(r)
            val version = r.nextLong()
            val session = randomSessionId242(r)
            val access = JwtConfig.generateAccessToken(userId, version, session)
            val decoded = assertNotNull(JwtConfig.verifyToken(access.token))
            assertEquals(userId, decoded.subject)
            assertEquals(version, JwtConfig.tokenVersion(decoded))
            assertEquals(session?.takeIf { it.isNotBlank() }, JwtConfig.authSessionId(decoded))
            assertFalse(JwtConfig.isAdminSession(decoded))
            assertEquals(userId, JwtConfig.getUserIdFromToken(access.token))
            // JWT 的 exp 是秒级数值日期，解码后会截掉毫秒部分。
            assertTrue(decoded.expiresAt.time in access.expiresAtMs - 999..access.expiresAtMs)
            val window = decoded.expiresAt.time - decoded.issuedAt.time
            assertTrue(window in ACCESS_WINDOW_LO..ACCESS_WINDOW_HI, "exp-iat=$window")
            // generateToken 是无 session 的简写，同样往返。
            val plain = JwtConfig.generateToken(userId, version)
            val plainDecoded = assertNotNull(JwtConfig.verifyToken(plain))
            assertEquals(userId, plainDecoded.subject)
            assertEquals(version, JwtConfig.tokenVersion(plainDecoded))
            assertNull(JwtConfig.authSessionId(plainDecoded))
        }
    }

    @Test
    fun `random admin tokens carry the admin claim`() {
        val r = Random(24202)
        repeat(100) {
            val userId = randomUserId242(r)
            val version = r.nextLong()
            val issuedAt = System.currentTimeMillis()
            val token = JwtConfig.generateAdminToken(userId, version, issuedAt)
            val decoded = assertNotNull(JwtConfig.verifyToken(token))
            assertTrue(JwtConfig.isAdminSession(decoded))
            assertEquals(userId, decoded.subject)
            assertEquals(version, JwtConfig.tokenVersion(decoded))
            assertEquals(issuedAt + 300_000L, JwtConfig.adminTokenExpiresAt(issuedAt))
            assertEquals(300_000L, decoded.expiresAt.time - decoded.issuedAt.time)
            assertEquals(userId, JwtConfig.getUserIdFromToken(token))
        }
        assertEquals(1_300_000L, JwtConfig.adminTokenExpiresAt(1_000_000L))
    }

    @Test
    fun `tampered expired and forged tokens do not verify`() {
        val r = Random(24203)
        repeat(100) {
            val userId = randomUserId242(r)
            val token = JwtConfig.generateToken(userId, r.nextLong())
            assertNull(JwtConfig.verifyToken(flipOneBase64UrlChar242(token, 2, r)))
            assertNull(JwtConfig.verifyToken(flipOneBase64UrlChar242(token, 1, r)))
            assertNull(JwtConfig.getUserIdFromToken(flipOneBase64UrlChar242(token, 2, r)))
            // 十分钟前签发的管理 token 已过期 5 分钟。
            val expired = JwtConfig.generateAdminToken(
                userId, r.nextLong(), System.currentTimeMillis() - 600_000L
            )
            assertNull(JwtConfig.verifyToken(expired))
            // 换一个签发方 / 换一把密钥，都验不过。
            val wrongIssuer = JWT.create()
                .withIssuer("other-issuer")
                .withSubject(userId)
                .sign(Algorithm.HMAC256(ServerConfig.jwtSecret))
            assertNull(JwtConfig.verifyToken(wrongIssuer))
            val wrongSecret = JWT.create()
                .withIssuer("maodouchat")
                .withSubject(userId)
                .sign(Algorithm.HMAC256("wrong-secret-12345678901234567890"))
            assertNull(JwtConfig.verifyToken(wrongSecret))
        }
        assertNull(JwtConfig.verifyToken(""))
        assertNull(JwtConfig.verifyToken("not-a-jwt"))
        assertNull(JwtConfig.verifyToken("a.b"))
        assertNull(JwtConfig.verifyToken("a.b.c.d"))
        assertNull(JwtConfig.verifyToken("!!!.!!!.!!!"))
    }

    @Test
    fun `token version and session id defaults`() {
        val r = Random(24204)
        repeat(50) {
            val userId = randomUserId242(r)
            val noArgs = JwtConfig.generateAccessToken(userId)
            val decoded = assertNotNull(JwtConfig.verifyToken(noArgs.token))
            assertEquals(0L, JwtConfig.tokenVersion(decoded))
            assertNull(JwtConfig.authSessionId(decoded))
            assertEquals(userId, decoded.subject)
            val blankSession = JwtConfig.generateAccessToken(userId, 5L, "   ")
            assertNull(JwtConfig.authSessionId(assertNotNull(JwtConfig.verifyToken(blankSession.token))))
            val withSession = JwtConfig.generateAccessToken(userId, 5L, "s-1")
            assertEquals("s-1", JwtConfig.authSessionId(assertNotNull(JwtConfig.verifyToken(withSession.token))))
        }
        val before = System.currentTimeMillis()
        val expiresAt = JwtConfig.accessTokenExpiresAt()
        assertTrue(expiresAt in before..before + 900_000L)
    }
}
