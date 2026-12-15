package com.maodouchat.server.service

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * P1-SRV-15：应用停止时必须显式关闭 BotWebhookService.fallbackScope 与 AiGatewayService.HttpClient，
 * 避免进程退出后协程/连接池资源泄漏。
 *
 * 修复前 ApplicationStopped 钩子没有这两个调用，本测试红；补齐后绿。
 */
class ApplicationShutdownLifecycleTest {

    @Test
    fun `application stopped hook cancels fallback scope and closes ai gateway client`() {
        val applicationSource = locate("src/main/kotlin/com/maodouchat/server/Application.kt").readText()
        val aiGatewaySource = locate("src/main/kotlin/com/maodouchat/server/service/AiGatewayService.kt").readText()

        assertTrue(
            "BotWebhookService.fallbackScope.cancel()" in applicationSource,
            "ApplicationStopped 必须显式取消 BotWebhookService.fallbackScope",
        )
        assertTrue(
            "aiGateway.close()" in applicationSource,
            "ApplicationStopped 必须显式关闭 AiGatewayService",
        )
        assertTrue(
            Regex("""fun\s+close\s*\(\s*\)""").containsMatchIn(aiGatewaySource),
            "AiGatewayService 必须提供 close() 以释放 HttpClient",
        )
    }

    private fun locate(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf(File::isFile)?.let { return it }
            File(dir, "server/$relative").takeIf(File::isFile)?.let { return it }
            dir = dir.parentFile
        }
        error("找不到 $relative（从 user.dir=${System.getProperty("user.dir")} 向上查找均失败）")
    }
}
