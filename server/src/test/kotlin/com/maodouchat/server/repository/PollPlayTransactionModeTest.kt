package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 守卫群投票域的事务模式：公开入口必须是 `suspend` + `serverTransaction {`。
 *
 * `/api/polls`、`/api/polls/sync`、bot 投票接口都在 Netty 事件循环上直接调用这些函数；
 * 阻塞式 `transaction {` 会把 SQL 压回事件循环线程（与点赞域 / 管理导出域同一条债）。
 */
class PollPlayTransactionModeTest {

    @Test
    fun `poll repository entries use suspended IO transactions`() {
        val guards = source("PollGuards.kt")
        listOf("memberIds", "isGroupChat", "isMember", "isMuted").forEach { name ->
            assertTrue(
                guards.contains("suspend fun PollRepository.$name("),
                "PollGuards.$name 必须是 suspend 函数。",
            )
        }
        assertEquals(0, blocking(guards), "PollGuards 不得再有阻塞事务")

        val queries = source("PollQueries.kt")
        listOf("listChatPollSnapshots", "listChatPolls", "getPoll").forEach { name ->
            assertTrue(
                queries.contains("suspend fun PollRepository.$name("),
                "PollQueries.$name 必须是 suspend 函数。",
            )
        }
        assertEquals(0, blocking(queries), "PollQueries 不得再有阻塞事务")

        val creation = source("PollCreation.kt")
        assertTrue(
            creation.contains("suspend fun PollRepository.createPoll("),
            "createPoll 必须是 suspend 函数。",
        )
        assertEquals(0, blocking(creation), "PollCreation 不得再有阻塞事务")

        val voting = source("PollVoting.kt")
        listOf("vote", "closePoll").forEach { name ->
            assertTrue(
                voting.contains("suspend fun PollRepository.$name("),
                "PollVoting.$name 必须是 suspend 函数。",
            )
        }
        assertEquals(0, blocking(voting), "PollVoting 不得再有阻塞事务")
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
