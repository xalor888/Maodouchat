package com.maodouchat.server.config

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// oracle：normalizeHttpScheme 逐字复述——trim（Kotlin trim 只去码位 <= 0x20
// 的首尾字符）、去尾部 '/'、找到 "://" 后只把 scheme 部分小写，其余原样。
internal fun normalizeHttpSchemeOracle242(raw: String): String {
    val trimmed = raw.trim().trimEnd('/')
    val schemeEnd = trimmed.indexOf("://")
    if (schemeEnd <= 0) return trimmed
    return trimmed.substring(0, schemeEnd).lowercase() + trimmed.substring(schemeEnd)
}

// oracle：maskHost 逐字复述——trim 后空白串得 ""、长度 <= 4 得 "••••"、
// 否则首 2 + "••••" + 尾 2；长度与取首都按 UTF-16 码元计。
internal fun maskHostOracle242(value: String): String {
    val host = value.trim()
    if (host.isBlank()) return ""
    if (host.length <= 4) return "••••"
    return host.take(2) + "••••" + host.takeLast(2)
}

internal fun randomSchemeInput242(r: Random): String {
    val schemes = listOf("http", "HTTP", "Https", "HTTPS", "hTtP", "ftp", "FTP", "ws", "WSS", "a", "AB", "x1")
    val hosts = listOf(
        "chat.example.com", "192.168.1.10:8080", "EXAMPLE.COM/Path", "a.b", "x",
        "user:pass@host:8443/p?q=1", "host with space", "host\twith\ttab", "ünicode.example",
    )
    val scheme = schemes[r.nextInt(schemes.size)]
    val host = hosts[r.nextInt(hosts.size)]
    val lead = when (r.nextInt(4)) {
        0 -> ""
        1 -> " "
        2 -> "  \t "
        else -> "\n"
    }
    val tail = when (r.nextInt(4)) {
        0 -> ""
        1 -> "/"
        2 -> "//"
        else -> "  "
    }
    return when (r.nextInt(5)) {
        0 -> lead + scheme + "://" + host + tail
        1 -> lead + scheme + ":/" + host + tail
        2 -> lead + host + tail
        3 -> lead + "://" + host + tail
        else -> lead + scheme + "://" + host + "/" + host + tail
    }
}

internal fun randomHostInput242(r: Random): String {
    // 含 Java 空白与非空白的边界字符：\u00a0 在 Java 里不是空白、Kotlin trim
    // 也不去它；\u2003 是 Java 空白但 trim 不去它；\u001c 是 Java 空白。
    val alphabet = "abcdef0123456789.-_ \t\n\u00a0\u2003\u001c\u0085😀用户"
    val n = r.nextInt(0, 10)
    val sb = StringBuilder()
    repeat(n) { sb.append(alphabet[r.nextInt(alphabet.length)]) }
    return sb.toString()
}

class ServerConfigHelpersFuzzTest {

    @Test
    fun `random scheme normalization matches oracle`() {
        val r = Random(24211)
        repeat(300) {
            val raw = randomSchemeInput242(r)
            assertEquals(normalizeHttpSchemeOracle242(raw), normalizeHttpScheme(raw))
        }
    }

    @Test
    fun `scheme normalization pins`() {
        assertEquals("https://chat.example.com:8443", normalizeHttpScheme("HTTPS://chat.example.com:8443/"))
        assertEquals("http://192.168.1.10:8080", normalizeHttpScheme("HTTP://192.168.1.10:8080/"))
        assertEquals("https://chat.example.com", normalizeHttpScheme("  https://chat.example.com//"))
        assertEquals("://x", normalizeHttpScheme("://x"))
        assertEquals("x", normalizeHttpScheme("x"))
        assertEquals("", normalizeHttpScheme(""))
        assertEquals("", normalizeHttpScheme("   "))
        assertEquals("a://b", normalizeHttpScheme("a://b"))
        // 尾部 '/' 先被 trimEnd 吃掉，"://" 没了就原样返回。
        assertEquals("HTTP:", normalizeHttpScheme("HTTP://"))
        // 只有 scheme 小写，路径与 host 原样保留。
        assertEquals("https://EXAMPLE.COM/Path", normalizeHttpScheme("HtTpS://EXAMPLE.COM/Path"))
        assertEquals("ftp://h", normalizeHttpScheme("FTP://h///"))
    }

    @Test
    fun `random host masking matches oracle`() {
        val r = Random(24212)
        repeat(300) {
            val raw = randomHostInput242(r)
            assertEquals(maskHostOracle242(raw), ServerConfig.maskHost(raw))
        }
    }

    @Test
    fun `host masking pins`() {
        assertEquals("", ServerConfig.maskHost(""))
        assertEquals("", ServerConfig.maskHost("   "))
        assertEquals("", ServerConfig.maskHost("\u2003"))
        assertEquals("••••", ServerConfig.maskHost("ab"))
        assertEquals("••••", ServerConfig.maskHost("abcd"))
        assertEquals("ab••••de", ServerConfig.maskHost("abcde"))
        assertEquals("ab••••ef", ServerConfig.maskHost("  abcdef  "))
        // 😀 占两个 UTF-16 码元：take(2) 只取到半个代理对。
        assertEquals("😀••••😀", ServerConfig.maskHost("😀x😀"))
        assertEquals("••••", ServerConfig.maskHost("\u00a0ab"))
    }
}
