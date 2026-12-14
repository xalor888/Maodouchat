package com.maodouchat.server.service

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * P1-SRV-15：MailboxRetentionService 必须由 MaintenanceRunner 托管，
 * 不能在 Application.kt 里裸起 `CoroutineScope(...).launch`。
 *
 * 修复前 Application.kt 直接裸起协程、MaintenanceRunner 不接收 MailboxRetentionService，
 * 本测试红；迁移后两个断言都绿，且停止语义复用 MaintenanceRunner.stop 的同步收敛。
 */
class MailboxRetentionLifecycleTest {

    @Test
    fun `mailbox retention is managed by MaintenanceRunner and not launched bare in Application`() {
        val applicationSource = locate("src/main/kotlin/com/maodouchat/server/Application.kt").readText()
        val runnerSource = locate("src/main/kotlin/com/maodouchat/server/service/MaintenanceRunner.kt").readText()

        assertFalse(
            Regex("""CoroutineScope\s*\(\s*Dispatchers\.IO\s*\+\s*SupervisorJob\s*\(\s*\)\s*\)\s*\.\s*launch""")
                .containsMatchIn(applicationSource),
            "Application.kt 不得再裸起 mailbox retention 协程",
        )
        assertTrue(
            "MailboxRetentionService" in runnerSource,
            "MaintenanceRunner 必须接收并托管 MailboxRetentionService",
        )
        assertTrue(
            "mailboxRetention" in runnerSource,
            "MaintenanceRunner 必须把 mailbox retention 注册为受租约和健康探针追踪的任务",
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
