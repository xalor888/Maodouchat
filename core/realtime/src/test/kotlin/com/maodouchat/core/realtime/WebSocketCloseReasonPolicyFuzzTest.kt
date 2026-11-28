package com.maodouchat.core.realtime

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// ---------- oracle ----------

// 生产侧两路分类的独立转录：先 lowercase，再对固定词表做子串匹配。
private val AUTH_DEATH_NEEDLES219 = listOf(
    "会话已失效", "已退出", "密码已修改", "账号已注销", "封禁",
    "已被移除", "被移除", "unauth", "revoked",
)

private val EXPIRY_NEEDLES219 = listOf(
    "过期", "expired", "expires", "token",
)

// 逐码点小写：与 String.lowercase() 在大小写安全字母表上一致；
// 生成器只用 ASCII 字母 + 中文 + 数字 + 标点，不碰 İ/ß/词尾 sigma 这类映射会膨胀的字符。
private fun lowercaseOracle219(s: String): String {
    val sb = StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
        val cp = s.codePointAt(i)
        sb.append(Character.toChars(Character.toLowerCase(cp)))
        i += Character.charCount(cp)
    }
    return sb.toString()
}

// 手写子串查找，不调 contains()。
private fun containsOracle219(s: String, needle: String): Boolean {
    if (needle.isEmpty()) return true
    if (needle.length > s.length) return false
    for (i in 0..s.length - needle.length) {
        var ok = true
        for (j in needle.indices) {
            if (s[i + j] != needle[j]) {
                ok = false
                break
            }
        }
        if (ok) return true
    }
    return false
}

private fun isAuthDeathOracle219(reason: String?): Boolean {
    val r = lowercaseOracle219(reason ?: "")
    return AUTH_DEATH_NEEDLES219.any { containsOracle219(r, it) }
}

private fun isRecoverableExpiryOracle219(reason: String?): Boolean {
    val r = lowercaseOracle219(reason ?: "")
    return EXPIRY_NEEDLES219.any { containsOracle219(r, it) }
}

// ---------- generators ----------

private const val ALPHABET219 =
    "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 .,;:!?-_()[]/" +
        "会话已失效退出密码修改账号注销封禁移除过期令牌错误网络连接超限请重新登录设备"

private fun randomCaseAscii219(r: Random, s: String): String {
    val sb = StringBuilder(s.length)
    for (c in s) {
        if (c in 'a'..'z' || c in 'A'..'Z') {
            sb.append(if (r.nextBoolean()) c.uppercaseChar() else c.lowercaseChar())
        } else {
            sb.append(c)
        }
    }
    return sb.toString()
}

private fun randomReason219(r: Random): String? = when (r.nextInt(10)) {
    0 -> null
    1 -> ""
    2 -> {
        // 完整词条，ASCII 词条随机大小写。
        val pool = AUTH_DEATH_NEEDLES219 + EXPIRY_NEEDLES219
        randomCaseAscii219(r, pool[r.nextInt(pool.size)])
    }
    3 -> {
        // 词条前后缀随机文本。
        val pool = AUTH_DEATH_NEEDLES219 + EXPIRY_NEEDLES219
        val needle = randomCaseAscii219(r, pool[r.nextInt(pool.size)])
        val pre = buildString { repeat(r.nextInt(4)) { append(ALPHABET219[r.nextInt(ALPHABET219.length)]) } }
        val post = buildString { repeat(r.nextInt(4)) { append(ALPHABET219[r.nextInt(ALPHABET219.length)]) } }
        pre + needle + post
    }
    4 -> {
        // 截断词条：去掉首或尾一字。
        val pool = AUTH_DEATH_NEEDLES219 + EXPIRY_NEEDLES219
        val needle = pool[r.nextInt(pool.size)]
        if (needle.length <= 1) needle else if (r.nextBoolean()) needle.drop(1) else needle.dropLast(1)
    }
    else -> buildString {
        repeat(r.nextInt(24)) { append(ALPHABET219[r.nextInt(ALPHABET219.length)]) }
    }
}

private val BOUNDARY_POOL219: List<String?> = listOf(
    null, "", " ", "会话已失效", "会话已失效，请重新登录", "账号已退出", "密码已修改",
    "账号已注销", "账号封禁", "设备已被移除", "设备被移除", "UNAUTHENTICATED",
    "Token Revoked", "token revoked", "TOKEN REVOKED", "会话已过期", "access token expired",
    "TOKEN EXPIRES SOON", "token invalid", "会话已失", "已退", "密码已修", "账号已注",
    "封", "禁", "auth", "unauthx", "unauth", "revoke", "revokedx", "expire", "expired",
    "expires", "token", "tok", "tokens", "过期", "已过期", "令牌已过期", "network error",
    "连接数超限", "会话已失效会话已过期", "Token Revoked, 会话已过期",
)

// ---------- tests ----------

class WebSocketCloseReasonPolicyFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(219101)
        repeat(300) {
            val reason = randomReason219(r)
            assertEquals(isAuthDeathOracle219(reason), WebSocketCloseReasonPolicy.isAuthDeathReason(reason))
            assertEquals(
                isRecoverableExpiryOracle219(reason),
                WebSocketCloseReasonPolicy.isRecoverableExpiryReason(reason),
            )
        }
    }

    @Test
    fun boundaryCases() {
        val r = Random(219102)
        repeat(200) {
            val reason = BOUNDARY_POOL219[r.nextInt(BOUNDARY_POOL219.size)]
            assertEquals(isAuthDeathOracle219(reason), WebSocketCloseReasonPolicy.isAuthDeathReason(reason))
            assertEquals(
                isRecoverableExpiryOracle219(reason),
                WebSocketCloseReasonPolicy.isRecoverableExpiryReason(reason),
            )
        }
        // 截断词条不命中：revoke/expire/auth  alone 都不是词条。
        assertFalse(WebSocketCloseReasonPolicy.isAuthDeathReason("revoke"))
        assertFalse(WebSocketCloseReasonPolicy.isRecoverableExpiryReason("expire"))
        assertFalse(WebSocketCloseReasonPolicy.isAuthDeathReason("auth"))
        assertFalse(WebSocketCloseReasonPolicy.isRecoverableExpiryReason("tok"))
        // 词条是子串匹配，前后缀不影响命中。
        assertTrue(WebSocketCloseReasonPolicy.isAuthDeathReason("xxunauthyy"))
        assertTrue(WebSocketCloseReasonPolicy.isRecoverableExpiryReason("xxtokenyy"))
    }

    @Test
    fun pinnedCases() {
        // 与 WebSocketCloseReasonPolicyTest 的钉住用例逐字一致。
        assertTrue(WebSocketCloseReasonPolicy.isAuthDeathReason("会话已失效，请重新登录"))
        assertTrue(WebSocketCloseReasonPolicy.isAuthDeathReason("账号已退出"))
        assertTrue(WebSocketCloseReasonPolicy.isAuthDeathReason("密码已修改"))
        assertTrue(WebSocketCloseReasonPolicy.isAuthDeathReason("账号已注销"))
        assertTrue(WebSocketCloseReasonPolicy.isAuthDeathReason("账号封禁"))
        assertTrue(WebSocketCloseReasonPolicy.isAuthDeathReason("设备已被移除"))
        assertTrue(WebSocketCloseReasonPolicy.isAuthDeathReason("设备被移除"))
        assertTrue(WebSocketCloseReasonPolicy.isAuthDeathReason("UNAUTHENTICATED"))
        assertTrue(WebSocketCloseReasonPolicy.isAuthDeathReason("Token Revoked"))
        assertFalse(WebSocketCloseReasonPolicy.isAuthDeathReason(null))
        assertFalse(WebSocketCloseReasonPolicy.isAuthDeathReason(""))
        assertFalse(WebSocketCloseReasonPolicy.isAuthDeathReason("连接数超限"))
        assertFalse(WebSocketCloseReasonPolicy.isAuthDeathReason("network error"))
        assertTrue(WebSocketCloseReasonPolicy.isRecoverableExpiryReason("会话已过期"))
        assertFalse(WebSocketCloseReasonPolicy.isAuthDeathReason("会话已过期"))
        assertTrue(WebSocketCloseReasonPolicy.isRecoverableExpiryReason("access token expired"))
        assertFalse(WebSocketCloseReasonPolicy.isAuthDeathReason("access token expired"))
        assertTrue(WebSocketCloseReasonPolicy.isRecoverableExpiryReason("token invalid"))
        assertTrue(WebSocketCloseReasonPolicy.isRecoverableExpiryReason("TOKEN EXPIRES SOON"))
        assertFalse(WebSocketCloseReasonPolicy.isRecoverableExpiryReason(null))
        assertFalse(WebSocketCloseReasonPolicy.isRecoverableExpiryReason(""))
        assertFalse(WebSocketCloseReasonPolicy.isRecoverableExpiryReason("会话已失效"))
        assertFalse(WebSocketCloseReasonPolicy.isRecoverableExpiryReason("连接数超限"))
    }

    @Test
    fun overlapCases() {
        // "Token Revoked" 同时命中两路：revoked 是 auth death，token 是可恢复过期。
        assertTrue(WebSocketCloseReasonPolicy.isAuthDeathReason("Token Revoked"))
        assertTrue(WebSocketCloseReasonPolicy.isRecoverableExpiryReason("Token Revoked"))
        // "会话已过期" 只走可恢复一路；"会话已失效" 只走 auth death 一路。
        assertTrue(WebSocketCloseReasonPolicy.isRecoverableExpiryReason("会话已过期"))
        assertFalse(WebSocketCloseReasonPolicy.isAuthDeathReason("会话已过期"))
        assertTrue(WebSocketCloseReasonPolicy.isAuthDeathReason("会话已失效"))
        assertFalse(WebSocketCloseReasonPolicy.isRecoverableExpiryReason("会话已失效"))
        // 两路都不命中的文案与空输入。
        assertFalse(WebSocketCloseReasonPolicy.isAuthDeathReason("network error"))
        assertFalse(WebSocketCloseReasonPolicy.isRecoverableExpiryReason("network error"))
        assertFalse(WebSocketCloseReasonPolicy.isAuthDeathReason(null))
        assertFalse(WebSocketCloseReasonPolicy.isRecoverableExpiryReason(null))
        // 词条表本身无交集：9 条 auth 词条里没有过期类，4 条过期词条里没有 auth 类。
        assertEquals(9, AUTH_DEATH_NEEDLES219.size)
        assertEquals(4, EXPIRY_NEEDLES219.size)
        assertTrue(AUTH_DEATH_NEEDLES219.none { it in EXPIRY_NEEDLES219 })
        // "被移除" 是 "已被移除" 的子串，两条都保留在表里不影响结果。
        assertTrue(WebSocketCloseReasonPolicy.isAuthDeathReason("已被移除"))
    }
}
