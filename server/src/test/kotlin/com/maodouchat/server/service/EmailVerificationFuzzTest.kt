package com.maodouchat.server.service

import java.util.UUID
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

// 邮箱验证码核对面的 oracle：normalizePurpose / cacheKey / constantTimeEquals /
// generateCode / 邮箱严格归一化 / 缓存槽位与过期清理。生产侧见 EmailVerificationCore.kt。
// 注意：同名函数在别处也有（PinSecurity、Totp 的 oracle），这里测的是
// EmailService 接收者上的那几个，之前零 *FuzzTest* 覆盖。
private fun normalizePurposeOracle244(purpose: String): String =
    if (purpose.trim().lowercase() == EmailService.PURPOSE_RESET) EmailService.PURPOSE_RESET
    else EmailService.PURPOSE_REGISTER

private fun randomEmailLocal(random: Random): String {
    // 段内不用 '.'，段间单点连接：保证无连续点、无首尾点
    val segmentChars = "abcdefghijklmnopqrstuvwxyz0123456789_%+-"
    val segments = List(random.nextInt(1, 4)) {
        buildString {
            repeat(random.nextInt(1, 8)) { append(segmentChars[random.nextInt(segmentChars.length)]) }
        }
    }
    return segments.joinToString(".")
}

private fun randomEmailDomain(random: Random): String {
    val labels = List(random.nextInt(1, 4)) {
        buildString {
            val n = random.nextInt(1, 8)
            repeat(n) { append("abcdefghijklmnopqrstuvwxyz0123456789-"[random.nextInt(37)]) }
        }
    }
    return labels.joinToString(".")
}

private fun randomValidEmail244(random: Random): String {
    val local = randomEmailLocal(random)
    val domain = randomEmailDomain(random)
    val email = "$local@$domain"
    return if (random.nextBoolean()) email else email.uppercase()
}

private fun corruptEmail244(random: Random, base: String): Pair<String, Boolean> {
    // 返回（腐败后串，是否必定无效）：6、7 两类可能仍有效，调用方不对其断言
    return when (random.nextInt(8)) {
        0 -> (base.replaceFirst("@", " @") to true) // local 含空格
        1 -> ((if ("." in base) base.replaceFirst(".", "..") else base.replaceFirst("@", "..@")) to true) // 连续点
        2 -> ("$base@x.com" to true) // 两个 @
        3 -> ("@" + base.substringAfter("@") to true) // 缺 local；裸 domain 本身反被 Jakarta Mail 接受，不能当无效例
        4 -> (base.substringBefore("@") + "@" to true) // 缺 domain
        5 -> (base.replaceFirst("@", ".@") to true) // local 尾点
        6 -> (base.drop(1) to false) // 可能仍有效
        else -> (base + "\n" to false) // 尾部换行会被 trim 吃掉，仍有效
    }
}

class EmailVerificationFuzzTest {

    @Test
    fun `randomNormalizePurposeMatchesOracle`() {
        val random = Random(24401)
        val pool = listOf("reset", "RESET", " Reset ", "register", "REGISTER", "", "  ", "foo", "reSet", "resets", "resetx", "RESET\t", "\u00fc")
        repeat(300) {
            val purpose = if (random.nextInt(3) == 0) pool[random.nextInt(pool.size)]
            else buildString {
                repeat(random.nextInt(0, 10)) { append(('a'..'z').random(random)) }
            }
            assertEquals(normalizePurposeOracle244(purpose), EmailService.normalizePurpose(purpose))
        }
    }

    @Test
    fun `randomCacheKeyAndConstantTimeEqualsMatchOracle`() {
        val random = Random(24402)
        repeat(300) {
            val purpose = listOf("register", "reset", "foo", "")[random.nextInt(4)]
            val email = randomValidEmail244(random)
            assertEquals("$purpose|$email", EmailService.cacheKey(purpose, email))
            val a = buildString { repeat(random.nextInt(0, 12)) { append(('a'..'z').random(random)) } }
            val b = when (random.nextInt(3)) {
                0 -> a
                1 -> a + "x"
                else -> buildString { repeat(random.nextInt(0, 12)) { append(('a'..'z').random(random)) } }
            }
            assertEquals(a == b, EmailService.constantTimeEquals(a, b))
        }
        // 长度不同必 false，内容相同必 true；空串与空串相等
        assertTrue(EmailService.constantTimeEquals("", ""))
        assertFalse(EmailService.constantTimeEquals("", "a"))
        assertFalse(EmailService.constantTimeEquals("abc", "abd"))
        assertTrue(EmailService.constantTimeEquals("abc", "abc"))
    }

    @Test
    fun `generateCodeIsAlwaysSixDigitsInRange`() {
        val seen = HashSet<String>()
        repeat(200) {
            val code = EmailService.generateCode()
            assertEquals(6, code.length)
            assertTrue(code.all { it in '0'..'9' })
            val value = code.toInt()
            assertTrue(value in 100_000..999_999)
            seen += code
        }
        assertTrue(seen.size > 100)
    }

    @Test
    fun `randomEmailStrictClassificationMatchesOracle`() {
        val random = Random(24404)
        val pinnedValid = listOf("a@b.com", "A@B.COM", "  a@b.com  ", "a@b", "a@b.c", "first.last+tag@sub.domain.co", "a@[1.2.3.4]", "\"a b\"@c.com")
        val pinnedInvalid = listOf("", "a@", "@b.com", "a@b@c.com", "a..b@c.com", "a b@c.com", "a@@b.com", "a@b..com", "a\n@b.com", "a\rb.com")
        for (email in pinnedValid) assertEquals(email.trim().lowercase(), email.normalizedEmailStrict())
        for (email in pinnedInvalid) assertFailsWith<IllegalArgumentException> { email.normalizedEmailStrict() }
        repeat(200) {
            val valid = randomValidEmail244(random)
            assertEquals(valid.trim().lowercase(), valid.normalizedEmailStrict())
            val (bad, definitelyInvalid) = corruptEmail244(random, valid)
            if (definitelyInvalid) assertFailsWith<IllegalArgumentException> { bad.normalizedEmailStrict() }
        }
    }

    @Test
    fun `cacheSlotStoreSweepLockSequence`() {
        val key = "244|" + UUID.randomUUID().toString()
        val other = "244|" + UUID.randomUUID().toString()
        // reserve：首占 true、再占 false、释放后又可占；已入 codeCache 的 key 占不到
        assertTrue(EmailService.reserveCacheSlot(key))
        assertFalse(EmailService.reserveCacheSlot(key))
        EmailService.releaseCacheReservation(key)
        assertTrue(EmailService.reserveCacheSlot(key))
        EmailService.releaseCacheReservation(key)
        EmailService.attemptCounter[key] = 3
        EmailService.storeCode(key, "123456")
        assertEquals("123456", EmailService.codeCache[key]?.first)
        assertEquals(null, EmailService.attemptCounter[key])
        assertFalse(EmailService.reserveCacheSlot(key))
        // sweep：过期条目清掉、未过期留着；一分钟内第二次 sweep 是空操作
        val expired = "244|" + UUID.randomUUID().toString()
        EmailService.codeCache[expired] = "000000" to (System.currentTimeMillis() - 1_000L)
        EmailService.lastSweepTime = 0L
        EmailService.sweepExpired()
        assertEquals(null, EmailService.codeCache[expired])
        assertEquals("123456", EmailService.codeCache[key]?.first)
        val expired2 = "244|" + UUID.randomUUID().toString()
        EmailService.codeCache[expired2] = "000000" to (System.currentTimeMillis() - 1_000L)
        EmailService.sweepExpired()
        assertEquals("000000", EmailService.codeCache[expired2]?.first)
        EmailService.lastSweepTime = 0L
        EmailService.sweepExpired()
        assertEquals(null, EmailService.codeCache[expired2])
        // withCacheKeyLock：返回值透传、用完清掉锁；同 key 嵌套可重入
        val result = EmailService.withCacheKeyLock(other) {
            EmailService.withCacheKeyLock(other) { 42 }
        }
        assertEquals(42, result)
        assertEquals(null, EmailService.cacheKeyLocks[other])
        EmailService.codeCache.remove(key)
        EmailService.codeCache.remove(expired)
        EmailService.codeCache.remove(expired2)
    }
}
