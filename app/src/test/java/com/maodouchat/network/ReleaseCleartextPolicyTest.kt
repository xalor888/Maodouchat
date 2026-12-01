package com.maodouchat.network

import com.maodouchat.core.session.ServerUrlPolicy
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 发布版自托管契约：`ServerUrlPolicy` 在 release 下放行 localhost / 私有网段的明文 HTTP，
 * 但 Android 的 network-security-config 不支持 CIDR/IP 段，无法按网段开洞，
 * 因此 release 配置只能整体允许 cleartext——安全门禁由 `ServerUrlPolicy` 在
 * API/WS 地址唯一入口上执行（公网 http 在 release 下被拒绝）。
 * 否则「保存服务器地址」在 release 包里永远失败（v1.5.8 真机复现：
 * http://10.0.2.2:8080 测连报 Connection failed）。
 *
 * 这个测试把两份配置钉死：策略放行 ⇒ 网络安全配置也放行；公网域名仍禁明文。
 */
class ReleaseCleartextPolicyTest {

    private fun releaseConfig(): String =
        File("src/release/res/xml/network_security_config.xml").readText()

    @Test
    fun releaseConfigPermitsCleartextForPrivateSelfHosting() {
        val config = releaseConfig()
        assertTrue(
            "release 必须允许 cleartext，否则私有网段自托管永远连不上",
            config.contains("cleartextTrafficPermitted=\"true\""),
        )
        assertEquals(
            "只应有一个 base-config（避免重复配置互相覆盖）",
            1,
            Regex("<base-config").findAll(config).count(),
        )
    }

    @Test
    fun publicHostsRemainHTTPSOnly() {
        // 策略层同样禁止 release 用公网明文。
        assertTrue(ServerUrlPolicy.validate("http://example.com", isDebug = false) != null)
        assertTrue(ServerUrlPolicy.validate("http://8.8.8.8", isDebug = false) != null)
        assertTrue(ServerUrlPolicy.validate("http://chat.mdou.me", isDebug = false) != null)
    }

    @Test
    fun privateHttpStaysAvailableInRelease() {
        listOf(
            "http://10.0.2.2:8080",
            "http://192.168.1.10:8080",
            "http://172.16.0.5:8080",
            "http://localhost:8080",
        ).forEach { url ->
            assertTrue("$url 应被 release 策略接受", ServerUrlPolicy.validate(url, isDebug = false) == null)
        }
    }
}
