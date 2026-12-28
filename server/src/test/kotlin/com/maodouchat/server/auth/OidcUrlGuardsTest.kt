package com.maodouchat.server.auth

import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OidcUrlGuardsTest {

    @Test
    fun `validateOidcUrl rejects malformed non-https and disallowed structural urls`() {
        val rejected = listOf(
            " " to false,
            "http://[invalid" to false,
            "/relative/path" to false,
            "urn:example:oidc" to false,
            "https:///missing-host" to false,
            "https://user:pass@idp.example.com/auth" to false,
            "https://idp.example.com/auth#frag" to false,
            "https://idp.example.com?foo=bar" to false,
            "http://idp.example.com/auth" to false,
            "http://idp.example.com/auth" to true,
        )
        for ((raw, allowQuery) in rejected) {
            val result = validateOidcUrl(
                raw = raw,
                field = "issuer",
                allowLoopbackHttp = raw.contains("idp.example.com") && raw.startsWith("http://"),
                allowQuery = allowQuery,
            )
            val invalid = assertIs<UrlValidation.Invalid>(result, "Expected rejection for $raw")
            assertEquals("issuer", invalid.error.field)
        }
    }

    @Test
    fun `validateOidcUrl normalizes scheme and permits query when allowed`() {
        val result = assertIs<UrlValidation.Valid>(
            validateOidcUrl(
                raw = "  HTTPS://idp.example.com/oauth2/authorize?tenant=main ",
                field = "authorization_endpoint",
                allowLoopbackHttp = false,
                allowQuery = true,
            ),
        )
        assertEquals("https://idp.example.com/oauth2/authorize?tenant=main", result.normalized)
    }

    @Test
    fun `validateOidcUrl enforces SSRF literal ip boundaries across IPv4 CGNAT IPv6 ULA and mapped addresses`() {
        val blocked = listOf(
            "https://127.0.0.1/oidc",
            "https://[::1]/oidc",
            "https://0.0.0.0/oidc",
            "https://[::]/oidc",
            "https://10.0.0.1/oidc",
            "https://172.16.0.1/oidc",
            "https://192.168.1.1/oidc",
            "https://169.254.169.254/latest/meta-data/",
            "https://100.64.0.1/oidc",
            "https://100.127.255.254/oidc",
            "https://224.0.0.1/oidc",
            "https://[fc00::1]/oidc",
            "https://[fdff::1]/oidc",
            "https://[fe80::1]/oidc",
            "https://[::ffff:127.0.0.1]/oidc",
            "https://[::ffff:169.254.169.254]/oidc",
            "https://[::ffff:100.64.0.1]/oidc",
        )
        for (url in blocked) {
            val result = validateOidcUrl(url, field = "jwks_uri", allowLoopbackHttp = false, allowQuery = true)
            assertIs<UrlValidation.Invalid>(result, "Expected SSRF rejection for $url")
        }

        assertTrue(isDisallowedLiteralIp("[not-an-ip:value]"))
        assertFalse(isDisallowedLiteralIp("100.63.255.254"))
        assertFalse(isDisallowedLiteralIp("100.128.0.1"))

        val loopbackAllowed = validateOidcUrl(
            raw = "http://[::1]:8080/oidc",
            field = "issuer",
            allowLoopbackHttp = true,
            allowQuery = false,
        )
        assertIs<UrlValidation.Valid>(loopbackAllowed)

        val privateStillBlocked = validateOidcUrl(
            raw = "https://100.64.0.1/oidc",
            field = "issuer",
            allowLoopbackHttp = true,
            allowQuery = false,
        )
        assertIs<UrlValidation.Invalid>(privateStillBlocked)
    }

    @Test
    fun `validateResolvedOidcHost rejects mixed private records empty results and resolver errors`() {
        val publicIp = InetAddress.getByAddress(byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34.toByte()))
        val cgnatIp = InetAddress.getByAddress(byteArrayOf(100.toByte(), 64.toByte(), 0.toByte(), 1.toByte()))
        val ulaIp = InetAddress.getByAddress(ByteArray(16).apply { this[0] = 0xfd.toByte(); this[15] = 1 })
        val target = URI("https://idp.example.com/jwks")

        validateResolvedOidcHost(target, allowLoopbackHttp = false) { listOf(publicIp) }

        for (badRecords in listOf(listOf(publicIp, cgnatIp), listOf(publicIp, ulaIp), emptyList())) {
            val error = assertFailsWith<IllegalArgumentException> {
                validateResolvedOidcHost(target, allowLoopbackHttp = false) { badRecords }
            }
            assertTrue(error.message.orEmpty().contains("disallowed address"))
        }

        val unresolvedError = assertFailsWith<IllegalArgumentException> {
            validateResolvedOidcHost(target, allowLoopbackHttp = false) {
                throw UnknownHostException("nxdomain")
            }
        }
        assertTrue(unresolvedError.message.orEmpty().contains("could not be resolved"))

        var invoked = false
        validateResolvedOidcHost(URI("http://localhost:8080/jwks"), allowLoopbackHttp = true) {
            invoked = true
            listOf(cgnatIp)
        }
        assertFalse(invoked, "Loopback host bypasses DNS lookup only when allowLoopbackHttp is enabled")
    }
}
