package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

// fuzz 第二百二十七块：MessageTerminalStore 的终态落盘扇出。四个回调
// 全是注入的，测的是“空 id 直接跳过、失败也跑完其余回调、先失败者抛出”。

private class TerminalStoreHarness227(
    private val failMask: Int,
) {
    val mediaCalls = mutableListOf<String>()
    val searchCalls = mutableListOf<String>()
    val localCalls = mutableListOf<String>()
    val upsertCalls = mutableListOf<Message>()

    val store = MessageTerminalStore(
        deleteCachedMedia = { id ->
            mediaCalls += id
            if (failMask and 1 != 0) throw RuntimeException("media")
        },
        deleteSearchDocument = { id ->
            searchCalls += id
            if (failMask and 2 != 0) throw RuntimeException("search")
        },
        deleteLocalMessage = { id ->
            localCalls += id
            if (failMask and 4 != 0) throw RuntimeException("local")
        },
        upsertLocalMessage = { message ->
            upsertCalls += message
            if (failMask and 8 != 0) throw RuntimeException("upsert")
        },
    )
}

private fun sampleMessage227(id: String) = Message(
    id = id,
    chatId = "c1",
    senderId = "u1",
    content = "revoked body",
)

class MessageTerminalStoreFuzzTest {

    @Test
    fun randomCases() = runTest {
        val r = Random(227201)
        repeat(300) { i ->
            val failMask = r.nextInt(16)
            val blankId = r.nextInt(5) == 0
            val id = if (blankId) listOf("", " ", "\t").random(r) else "m$i"
            val revoked = r.nextBoolean()
            val message = if (r.nextBoolean()) sampleMessage227(id) else null
            val harness = TerminalStoreHarness227(failMask)
            var thrown: RuntimeException? = null
            try {
                if (revoked) harness.store.persistRevoked(id, message)
                else harness.store.persistDeleted(id)
            } catch (error: RuntimeException) {
                thrown = error
            }
            if (id.isBlank()) {
                assertTrue(
                    harness.mediaCalls.isEmpty() && harness.searchCalls.isEmpty() &&
                        harness.localCalls.isEmpty() && harness.upsertCalls.isEmpty(),
                    "case=$i blank id must be a no-op",
                )
                assertEquals(null, thrown, "case=$i blank id never throws")
                return@repeat
            }
            // 每个回调恰好跑一次，哪怕前面的已经抛了。
            assertEquals(listOf(id), harness.mediaCalls, "case=$i media calls")
            assertEquals(listOf(id), harness.searchCalls, "case=$i search calls")
            if (revoked) {
                assertTrue(harness.localCalls.isEmpty(), "case=$i revoked never deletes local")
                assertEquals(
                    if (message == null) emptyList() else listOf(message),
                    harness.upsertCalls,
                    "case=$i upsert calls",
                )
            } else {
                assertEquals(listOf(id), harness.localCalls, "case=$i local calls")
                assertTrue(harness.upsertCalls.isEmpty(), "case=$i deleted never upserts")
            }
            // revoked 且消息为 null 时生产代码跳过 upsert（if (revokedMessage != null)），
            // mask 第 4 位此时永远不会抛；oracle 须把 upsert 排除在失败集之外。
            val opNames = if (revoked) {
                if (message == null) listOf("media", "search") else listOf("media", "search", "upsert")
            } else {
                listOf("media", "search", "local")
            }
            // revoked 时 upsert 是第 4 个回调（mask 第 4 位），deleted 时 local 是第 3 个。
            val maskBits = if (revoked) {
                if (message == null) listOf(1, 2) else listOf(1, 2, 8)
            } else {
                listOf(1, 2, 4)
            }
            val failing = opNames.filterIndexed { index, _ -> failMask and maskBits[index] != 0 }
            if (failing.isEmpty()) {
                assertEquals(null, thrown, "case=$i no failure expected")
            } else {
                val error = thrown ?: fail("case=$i expected ${failing.first()} to throw")
                assertEquals(failing.first(), error.message, "case=$i first failure wins")
                assertEquals(
                    failing.drop(1),
                    error.suppressed.map { it.message },
                    "case=$i later failures are suppressed in order",
                )
            }
        }
    }

    @Test
    fun boundaryCases() = runTest {
        // 16 种失败掩码 × 删/撤两种路径，回调顺序与抛出身份全覆盖。
        for (failMask in 0 until 16) {
            for (revoked in listOf(false, true)) {
                val harness = TerminalStoreHarness227(failMask)
                val message = sampleMessage227("m1")
                var thrown: RuntimeException? = null
                try {
                    if (revoked) harness.store.persistRevoked("m1", message)
                    else harness.store.persistDeleted("m1")
                } catch (error: RuntimeException) {
                    thrown = error
                }
                assertEquals(listOf("m1"), harness.mediaCalls, "mask=$failMask revoked=$revoked media")
                assertEquals(listOf("m1"), harness.searchCalls, "mask=$failMask revoked=$revoked search")
                val opNames = if (revoked) listOf("media", "search", "upsert") else listOf("media", "search", "local")
                val maskBits = if (revoked) listOf(1, 2, 8) else listOf(1, 2, 4)
                val failing = opNames.filterIndexed { index, _ -> failMask and maskBits[index] != 0 }
                assertEquals(
                    failing.isEmpty(),
                    thrown == null,
                    "mask=$failMask revoked=$revoked throw state",
                )
                if (failing.isNotEmpty()) {
                    assertEquals(failing.first(), thrown?.message, "mask=$failMask revoked=$revoked first failure")
                }
            }
        }
        // 空 id 全是 no-op：空串、空格、制表符、换行。
        for (blank in listOf("", " ", "\t", "\n", "  \t ")) {
            val harness = TerminalStoreHarness227(15)
            harness.store.persistDeleted(blank)
            harness.store.persistRevoked(blank, sampleMessage227(blank))
            assertTrue(
                harness.mediaCalls.isEmpty() && harness.searchCalls.isEmpty() &&
                    harness.localCalls.isEmpty() && harness.upsertCalls.isEmpty(),
                "blank=<$blank> must be a no-op",
            )
        }
    }

    @Test
    fun pinnedCases() = runTest {
        // 撤回 null 消息不走 upsert；带消息则原样写回。
        val noUpsert = TerminalStoreHarness227(0)
        noUpsert.store.persistRevoked("m1", null)
        assertEquals(listOf("m1"), noUpsert.mediaCalls, "revoked null media")
        assertEquals(listOf("m1"), noUpsert.searchCalls, "revoked null search")
        assertTrue(noUpsert.upsertCalls.isEmpty(), "revoked null never upserts")
        val withMessage = TerminalStoreHarness227(0)
        val message = sampleMessage227("m1")
        withMessage.store.persistRevoked("m1", message)
        assertEquals(listOf(message), withMessage.upsertCalls, "revoked message is upserted as-is")
        // 删除路径的回调顺序：media → search → local。
        val order = TerminalStoreHarness227(0)
        val seen = mutableListOf<String>()
        val ordered = MessageTerminalStore(
            deleteCachedMedia = { seen += "media" },
            deleteSearchDocument = { seen += "search" },
            deleteLocalMessage = { seen += "local" },
            upsertLocalMessage = { seen += "upsert" },
        )
        ordered.persistDeleted("m1")
        assertEquals(listOf("media", "search", "local"), seen, "deleted call order")
        seen.clear()
        ordered.persistRevoked("m1", message)
        assertEquals(listOf("media", "search", "upsert"), seen, "revoked call order")
        // 三处全失败：抛 media，search/local 以 suppressed 顺序挂在后面。
        val allFail = TerminalStoreHarness227(7)
        var thrown: RuntimeException? = null
        try {
            allFail.store.persistDeleted("m1")
        } catch (error: RuntimeException) {
            thrown = error
        }
        assertEquals("media", thrown?.message, "first failure is media")
        assertEquals(
            listOf("search", "local"),
            thrown?.suppressed?.map { it.message },
            "suppressed in call order",
        )
    }
}
