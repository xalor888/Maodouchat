package com.maodouchat.server.repository

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// bot webhook SSRF 守卫：IPv4 字面量拦截 + 主机拦截（纯函数簇）。
class BotWebhookSsrfGuardsFuzzTest {

    @Test
    fun `ipv4 literal well known ranges`() {
        val blocked = listOf(
            "0.0.0.0", "0.1.2.3", "10.0.0.1", "10.255.255.255", "127.0.0.1", "127.1.2.3",
            "224.0.0.1", "255.255.255.255", "100.64.0.1", "100.127.255.255",
            "169.254.0.1", "172.16.0.1", "172.31.255.255", "192.168.0.1",
            "198.18.0.1", "198.19.255.255", "192.0.0.1", "192.0.2.1",
            "192.31.196.1", "192.52.193.1", "192.88.99.1", "192.175.48.1",
            "198.51.100.1", "203.0.113.1", "168.63.129.16",
        )
        for (h in blocked) assertTrue(BotRepository.isBlockedIpv4Literal(h), h)
        val open = listOf(
            "8.8.8.8", "1.1.1.1", "9.9.9.9", "100.128.0.1", "101.0.0.1", "172.15.0.1",
            "172.32.0.1", "192.169.0.1", "198.17.0.1", "198.20.0.1", "192.0.1.1",
            "192.0.3.1", "192.31.197.1", "203.0.114.1", "11.0.0.1", "126.0.0.1",
            "223.255.255.255", "168.63.129.17",
        )
        for (h in open) assertFalse(BotRepository.isBlockedIpv4Literal(h), h)
    }

    @Test
    fun `ipv4 literal malformed and short forms`() {
        // 畸形/短写一律按拦截处理（生产行为：短写数字段也算字面量）。
        val blocked = listOf(
            "0x7f000001", "0xAB", "0X7F000001", "0x", "0xg",
            "01.2.3.4", "1.02.3.4", "1.2.03.4", "00.1.2.3",
            "1.2.3.256", "1.2.3.999", "1.2.3.-1", "1.2.3.40000000000000000000",
            "1.2.3", "1.2", "1", "0", "1..2.3", ".1.2.3", "1.2.3.",
            " 1.2.3.4", "1.2.3.4 ", " ", "",
        )
        for (h in blocked) assertTrue(BotRepository.isBlockedIpv4Literal(h), h)
        // 5 段直接放行（生产行为：段数不在 1..4 直接 return false）。
        assertFalse(BotRepository.isBlockedIpv4Literal("1.2.3.4.5"))
        assertFalse(BotRepository.isBlockedIpv4Literal("...."))
        // 带正号的数字段能解析，不是拦截。
        assertFalse(BotRepository.isBlockedIpv4Literal("+1.2.3.4"))
        assertFalse(BotRepository.isBlockedIpv4Literal("1.2.3.+4"))
        // 非数字短写不是字面量。
        assertFalse(BotRepository.isBlockedIpv4Literal("example"))
        assertFalse(BotRepository.isBlockedIpv4Literal("1.2.x"))
    }

    @Test
    fun `ssrf host well known blocks`() {
        val blocked = listOf(
            "localhost", "LOCALHOST", "localhost.", "foo.localhost", "foo.localhost.",
            "metadata.google.internal", "METADATA.GOOGLE.INTERNAL", "metadata.google.internal.",
            "169.254.169.254", "169.254.169.254.", "10.0.0.1", "192.168.1.1", "127.0.0.1",
            "[::1]", "[127.0.0.1]", "[::1",
        )
        for (h in blocked) assertTrue(BotRepository.isBlockedSsrfHost(h), h)
        val open = listOf(
            "8.8.8.8", "example.com", "example.com.", "localhostx", "notlocalhost",
            "xmetadata.google.internal", "[8.8.8.8]",
        )
        for (h in open) assertFalse(BotRepository.isBlockedSsrfHost(h), h)
    }

    @Test
    fun `ssrf host ipv6 literals`() {
        val blocked = listOf(
            "::1", "0:0:0:0:0:0:0:1", "::", "1::2",
            "fc00::1", "fd12:3456::1", "fe80::1", "fe9f::1", "febf::1", "fec0::1",
            "2001:db8::1", "2001::1", "2002::1", "3fff::1",
            "::ffff:8.8.8.8", "::ffff:10.0.0.1",
        )
        for (h in blocked) assertTrue(BotRepository.isBlockedSsrfHost(h), h)
        val open = listOf(
            "2001:4860:4860::8888", "2606:4700:4700::1111", "2001:db9::1",
        )
        for (h in open) assertFalse(BotRepository.isBlockedSsrfHost(h), h)
    }
}
