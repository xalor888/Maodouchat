package com.maodouchat.server.plugins

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫客户端地址解析：限流/审计只需要 IP，不得在请求路径上做反向 DNS。
 *
 * Ktor 的 `RequestConnectionPoint.remoteHost` 内部是 `InetSocketAddress.getHostName()`，
 * 会触发 `InetAddress.getHostByAddr`（反向 DNS）。它在 Netty 事件循环线程上同步执行：
 * 没有 PTR 记录或 DNS 慢时会卡住该循环上的所有连接。压测 thread dump 实测多个
 * `eventLoopGroupProxy` 线程停在 `getHostByAddr`。
 *
 * `remoteAddress` 只返回地址字面量（IPv4/IPv6），无任何解析。
 */
class ClientAddressResolutionTest {

    @Test
    fun `route layer never resolves remote hostnames`() {
        val root = locateDirectory("src/main/kotlin/com/maodouchat/server")
        val offenders = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { file -> file.readText().contains("local.remoteHost") }
            .map { it.relativeTo(root).path }
            .toList()
        assertEquals(
            emptyList(),
            offenders,
            "请求路径只能用 request.local.remoteAddress（IP 字面量）；remoteHost 会做反向 DNS，" +
                "在 Netty 事件循环上同步阻塞。",
        )
    }

    @Test
    fun `client address helper uses the address literal`() {
        val code = locateFile("src/main/kotlin/com/maodouchat/server/plugins/RoutingAuthHelpers.kt").readText()
        assertTrue(
            code.contains("directAddress = request.local.remoteAddress"),
            "remoteHost() 必须把远端 IP 字面量交给 resolveClientAddress。",
        )
        assertFalse(
            code.contains("request.local.remoteHost"),
            "remoteHost() 不得退回 request.local.remoteHost（反向 DNS）。",
        )
    }

    @Test
    fun `proxy headers win and direct address is preserved`() {
        // 与既有语义保持一致：可信代理头优先，其次 XFF 最后一段，最后才是直连地址。
        assertEquals("203.0.113.9", resolveClientAddress(true, "203.0.113.9", null, "10.0.0.1"))
        assertEquals("198.51.100.7", resolveClientAddress(true, null, "1.1.1.1, 198.51.100.7", "10.0.0.1"))
        assertEquals("10.0.0.1", resolveClientAddress(false, "203.0.113.9", "198.51.100.7", "10.0.0.1"))
        assertEquals("::1", resolveClientAddress(false, null, null, "::1"))
        assertEquals("unknown", resolveClientAddress(false, null, null, null))
        assertEquals("unknown", resolveClientAddress(false, null, null, "   "))
        // 非法字符的代理头被忽略，回落到直连地址。
        assertEquals("10.0.0.1", resolveClientAddress(true, "evil host", "bad<xff>", "10.0.0.1"))
    }

    private fun locateFile(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf { it.isFile }?.let { return it }
            File(dir, "server/$relative").takeIf { it.isFile }?.let { return it }
            dir = dir.parentFile
        }
        fail("找不到源码文件 $relative（从 user.dir=${System.getProperty("user.dir")} 向上查找均失败）")
    }

    private fun locateDirectory(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf { it.isDirectory }?.let { return it }
            File(dir, "server/$relative").takeIf { it.isDirectory }?.let { return it }
            dir = dir.parentFile
        }
        fail("找不到源码目录 $relative（从 user.dir=${System.getProperty("user.dir")} 向上查找均失败）")
    }
}
