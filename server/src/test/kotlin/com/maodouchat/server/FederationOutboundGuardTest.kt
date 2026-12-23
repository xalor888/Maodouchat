package com.maodouchat.server

import com.maodouchat.server.common.FederationOutboundGuard
import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 联邦出站 SSRF 校验（B1 第二十九片）。
 *
 * 背景：`followRemote` 接到 HTTP 端点之后，**目标主机名由用户输入决定**。
 * `ActivityPubKeyFetcher` 早先的注释「不做 DNS/私网校验」在"服务端自选对端"时成立，
 * 现在不成立了。
 */
class FederationOutboundGuardTest {

    private fun resolveTo(vararg ips: String): (String) -> List<InetAddress> =
        { _ -> ips.map { InetAddress.getByName(it) } }

    @Test
    fun `public https target is allowed`() {
        assertNull(FederationOutboundGuard.rejectReason("https://b.test/users/bob", resolveTo("93.184.216.34")))
    }

    @Test
    fun `http is rejected even for a public address`() {
        assertEquals("https required", FederationOutboundGuard.rejectReason("http://b.test/u/bob", resolveTo("93.184.216.34")))
    }

    @Test
    fun `loopback private link-local and cgnat are rejected after DNS resolution`() {
        val targets = listOf(
            "127.0.0.1" to "loopback",
            "10.1.2.3" to "private 10/8",
            "192.168.1.10" to "private 192.168/16",
            "172.20.0.5" to "private 172.16/12",
            "169.254.169.254" to "link-local metadata",
            "100.64.1.1" to "CGNAT",
            "0.0.0.0" to "any-local",
        )
        targets.forEach { (ip, label) ->
            assertEquals(
                "resolved to disallowed address",
                FederationOutboundGuard.rejectReason("https://evil.test/u", resolveTo(ip)),
                "$label 必须被拒绝",
            )
        }
    }

    @Test
    fun `one bad record among many is enough to reject`() {
        assertEquals(
            "resolved to disallowed address",
            FederationOutboundGuard.rejectReason("https://mixed.test/u", resolveTo("93.184.216.34", "10.0.0.7")),
            "多条 A 记录里只要有一条落到私网就必须拒绝（DNS 轮询不能成为绕过手段）",
        )
    }

    @Test
    fun `localhost alias and unresolvable host are rejected`() {
        assertEquals("loopback host", FederationOutboundGuard.rejectReason("https://localhost/u", resolveTo("93.184.216.34")))
        assertEquals(
            "host unresolved",
            FederationOutboundGuard.rejectReason("https://nope.test/u") { emptyList() },
        )
    }

    @Test
    fun `unparsable uri is rejected`() {
        assertTrue(FederationOutboundGuard.rejectReason("not a uri") != null)
        assertTrue(FederationOutboundGuard.rejectReason("https://") != null)
    }
}
