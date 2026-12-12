package com.maodouchat.server.service

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 第 20 轮源码棘轮：`BotWebhookNotify.kt` 是事件循环上的 fanout 入口，
 * 不得再出现阻塞 `transaction {`；目标解析与写路径必须是 suspend + 批量。
 */
class BotFanoutTransactionModeTest {

    @Test
    fun `notify entry points contain no blocking transaction blocks`() {
        val source = locate("src/main/kotlin/com/maodouchat/server/service/BotWebhookNotify.kt").readText()

        assertEquals(
            0,
            Regex("""\btransaction[ \t]*\{""").findAll(source).count(),
            "BotWebhookNotify.kt 不得再出现阻塞 transaction {",
        )
        listOf("notifyChatEvent", "notifyBotDirect").forEach { name ->
            assertTrue(
                Regex("""\bsuspend\s+fun\s+BotWebhookService\.$name\b""").containsMatchIn(source),
                "$name 必须保持 suspend fun",
            )
        }
        // 写路径必须走批量入口，不得回到逐 bot 的阻塞 enqueueUpdate。
        assertTrue(
            Regex("""\bserverTransaction[ \t]*\{""").containsMatchIn(source),
            "目标解析必须使用 serverTransaction {（分片写入口在 repository 内另开事务）",
        )
        assertTrue("BotRepository.enqueueUpdates(" in source, "fanout inbox 写路径必须用分片批量入口")
        assertTrue("insertOutboxBatch(" in source, "webhook 写路径必须用批量入口")
        assertEquals(
            0,
            Regex("""\bBotRepository\.enqueueUpdate\(""").findAll(source).count(),
            "fanout 与 DEAD 兜底都不得再逐 bot 调用阻塞 enqueueUpdate",
        )
    }

    @Test
    fun `batch repository entries are suspend and chunked by sixteen`() {
        val batchFile = locate("src/main/kotlin/com/maodouchat/server/repository/BotInboxBatch.kt").readText()
        assertTrue(
            Regex("""\bsuspend\s+fun\s+BotRepository\.enqueueUpdates\b""").containsMatchIn(batchFile),
            "enqueueUpdates 必须是 suspend fun",
        )
        assertTrue(
            Regex("""\bserverTransaction[ \t]*\{""").containsMatchIn(batchFile),
            "批量入口的开事务点必须保留（每组一个）",
        )
        assertTrue("FANOUT_INBOX_CHUNK_SIZE = 16" in batchFile, "fanout 必须按 16-bot 分片")
        assertTrue("chunked(FANOUT_INBOX_CHUNK_SIZE)" in batchFile, "批量入口必须按分片开事务")
        assertEquals(
            0,
            Regex("""\btransaction[ \t]*\{""").findAll(batchFile).count(),
            "批量入口不得有阻塞 transaction",
        )
        assertTrue(
            "evictOldestInboxLocked(" in batchFile,
            "每个 bot 仍必须走 FIFO 淘汰（语义与逐条入队一致）",
        )
        assertTrue(
            Regex("""\.forUpdate\(\)""").containsMatchIn(batchFile),
            "每个 bot 仍必须 forUpdate() 校验 BotApps",
        )

        val outboxFile = locate("src/main/kotlin/com/maodouchat/server/service/BotWebhookOutbox.kt").readText()
        assertTrue(
            Regex("""\binternal\s+suspend\s+fun\s+BotWebhookService\.insertOutboxBatch\b""")
                .containsMatchIn(outboxFile),
            "insertOutboxBatch 必须是 internal suspend fun",
        )
        assertTrue("insertOutbox" in outboxFile, "单行 insertOutbox 仍需保留给 notifyBotDirect")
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
