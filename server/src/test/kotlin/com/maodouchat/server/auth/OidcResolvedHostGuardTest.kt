package com.maodouchat.server.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

/**
 * 出站 SSRF 的**第二道**防线：域名解析结果校验。
 *
 * 复核意见原文：「`isDisallowedLiteralIp` 仅匹配 IPv4/IPv6 字面量，**域名不会解析校验**，
 * 随后由 HttpClient 独立 DNS 解析；解析到回环、私网、链路本地或 CGNAT 的域名可绕过检查。」
 *
 * 修复加了 `JdkOidcHttpTransport.validateResolvedHost`，但此前**没有任何测试覆盖它**——
 * 既有的私网用例（`169.254.169.254` / `10.0.0.5` / `192.168.1.10`）走的都是**字面量**分支。
 * 也就是说：把那两处 `validateResolvedHost(uri)` 调用删掉，测试仍会全绿。
 *
 * 本用例用 **`localhost`**（一个域名，不是 IP 字面量；在 macOS/Linux 上必然解析到 127.0.0.1）
 * 走真实传输层，证明"域名 → 解析 → 命中回环 → 拒绝"这条链真的接上了。
 *
 * 注意 `allowLoopbackHttp = false`：若为 true，`validateOidcUrl` 会因"测试模式允许回环"提前放行，
 * 那样就测不到解析这条路径了。
 */
class OidcResolvedHostGuardTest {

    @Test
    fun `hostname resolving to loopback is rejected before any request is sent`() {
        val transport = JdkOidcHttpTransport(allowLoopbackHttp = false)
        val error = assertFailsWith<IllegalArgumentException> {
            transport.get("https://localhost/.well-known/openid-configuration")
        }
        val message = error.message.orEmpty()
        assertTrue(
            message.contains("resolved to a disallowed address"),
            "必须因**解析结果**被拒（而不是别的理由）：$message",
        )
    }

    @Test
    fun `hostname resolving to loopback is rejected for form posts too`() {
        val transport = JdkOidcHttpTransport(allowLoopbackHttp = false)
        val error = assertFailsWith<IllegalArgumentException> {
            transport.postForm("https://localhost/token", mapOf("grant_type" to "authorization_code"))
        }
        assertTrue(
            error.message.orEmpty().contains("resolved to a disallowed address"),
            "POST 路径同样要过解析校验：${error.message}",
        )
    }

    @Test
    fun `literal private ip is rejected even earlier at url validation`() {
        // 字面量分支仍然生效（两道防线都要在），错误文案与解析分支不同，这里钉住它。
        val transport = JdkOidcHttpTransport(allowLoopbackHttp = false)
        val error = assertFailsWith<IllegalArgumentException> {
            transport.get("https://169.254.169.254/latest/meta-data/")
        }
        assertTrue(
            error.message.orEmpty().contains("private, loopback, or link-local"),
            "字面量私网 IP 应由 URL 校验拦下：${error.message}",
        )
    }

    @Test
    fun `dotless trailing dot host still resolves the same way`() {
        // `localhost.`（带尾点）是合法 FQDN 写法，解析结果一致；防止有人按字符串等于 "localhost" 做特判。
        val transport = JdkOidcHttpTransport(allowLoopbackHttp = false)
        val error = assertFailsWith<IllegalArgumentException> {
            transport.get("https://localhost./.well-known/openid-configuration")
        }
        assertEquals(
            true,
            error.message.orEmpty().contains("disallowed"),
            "带尾点的回环域名同样必须被拒：${error.message}",
        )
    }
}
