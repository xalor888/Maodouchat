package com.maodouchat.server.service

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫 bot webhook outbox 的事务模式：4 个持久化入口必须 `suspend` + `serverTransaction`，
 * 且 claimLease 的原子 WHERE 条件（PENDING + 租约过期 + 无 owner）不得被改动。
 */
class BotWebhookOutboxTransactionModeTest {

    @Test
    fun `outbox persistence entries are suspend and use serverTransaction`() {
        val source = locate("src/main/kotlin/com/maodouchat/server/service/BotWebhookOutbox.kt").readText()

        listOf("insertOutbox", "claimLease", "finalizeOutbox", "replayStalePending").forEach { name ->
            assertTrue(
                Regex("""\binternal\s+suspend\s+fun\s+BotWebhookService\.$name\b""").containsMatchIn(source),
                "$name 必须是 internal suspend fun",
            )
        }
        assertEquals(
            0,
            Regex("""\btransaction[ \t]*\{""").findAll(source).count(),
            "BotWebhookOutbox.kt 不得再有阻塞 transaction {",
        )
        assertTrue(
            Regex("""\bserverTransaction[ \t]*\{""").findAll(source).count() >= 4,
            "4 个持久化入口都应使用 serverTransaction {",
        )

        // claimLease 的原子性完全来自这三个条件，切换调度方式不得动 WHERE。
        assertTrue(
            """BotWebhookOutbox.status eq "PENDING"""" in source,
            "claimLease 必须保留 status = PENDING 条件",
        )
        assertTrue("BotWebhookOutbox.leaseUntil lessEq now" in source, "claimLease 必须保留租约过期条件")
        assertTrue("BotWebhookOutbox.leaseOwner.isNull()" in source, "claimLease 必须保留无 owner 条件")
    }

    private fun locate(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf(File::isFile)?.let { return it }
            File(dir, "server/$relative").takeIf(File::isFile)?.let { return it }
            dir = dir.parentFile
        }
        fail("找不到 $relative（从 user.dir=${System.getProperty("user.dir")} 向上查找均失败）")
    }
}
