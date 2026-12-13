package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 守卫群签到域的事务模式：公开入口必须是 `suspend` + `serverTransaction {`。
 *
 * `/api/chats/{id}/checkins*` 在 Netty 事件循环上直接调用这些函数；阻塞 `transaction {`
 * 会把 SQL 压回事件循环线程。6h 清理任务（purgeOldData）同样改成挂起事务，与其它
 * 维护任务一致。
 */
class CheckinTransactionModeTest {

    @Test
    fun `checkin repository entries use suspended IO transactions`() {
        val reads = source("CheckinReads.kt")
        listOf("myCheckin", "checkinForViewer", "checkinRanking").forEach { name ->
            assertTrue(
                reads.contains("suspend fun GroupCheckinRepository.$name("),
                "CheckinReads.$name 必须是 suspend 函数。",
            )
        }
        assertEquals(0, blocking(reads), "CheckinReads 不得再有阻塞事务")

        val writes = source("CheckinWrites.kt")
        assertTrue(
            writes.contains("suspend fun GroupCheckinRepository.checkIn("),
            "CheckinWrites.checkIn 必须是 suspend 函数。",
        )
        assertTrue(
            writes.contains("private suspend fun GroupCheckinRepository.checkInInTransaction("),
            "checkInInTransaction 必须是 suspend 函数。",
        )
        assertEquals(0, blocking(writes), "CheckinWrites 不得再有阻塞事务")

        val repo = source("GroupCheckinRepository.kt")
        assertTrue(
            repo.contains("suspend fun purgeOldData("),
            "purgeOldData 必须是 suspend 函数。",
        )
        assertEquals(0, blocking(repo), "GroupCheckinRepository 不得再有阻塞事务")
    }

    private fun blocking(code: String): Int = Regex("""\btransaction\s*\{""").findAll(code).count()

    private fun source(name: String): String {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "src/main/kotlin/com/maodouchat/server/repository/$name")
            if (candidate.isFile) return candidate.readText()
            dir = dir.parentFile
        }
        error("cannot locate $name")
    }
}
