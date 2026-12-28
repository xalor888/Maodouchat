package com.maodouchat.server.db

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class ActivityPubPersistenceTransactionModeTest {

    @Test
    fun `activity pub persistence classes use suspend serverTransaction without blocking transactions`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/db/DbActivityPubDeliveryQueue.kt",
                entries = listOf(
                    """override\s+suspend\s+fun\s+enqueue\(""",
                    """override\s+suspend\s+fun\s+due\(""",
                    """override\s+suspend\s+fun\s+recordFailure\(""",
                    """override\s+suspend\s+fun\s+recordSuccess\(""",
                    """override\s+suspend\s+fun\s+size\(""",
                ),
                expectedServerTransactions = 6,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/db/DbActivityPubReplayGuard.kt",
                entries = listOf(
                    """override\s+suspend\s+fun\s+accept\(""",
                    """suspend\s+fun\s+size\(""",
                ),
                expectedServerTransactions = 2,
            ),
        )
        targets.forEach(::assertTarget)

        val queueSource = stripComments(locate("src/main/kotlin/com/maodouchat/server/db/DbActivityPubDeliveryQueue.kt").readText())
        assertTrue("withSerializationRetrySuspend" in queueSource, "DbActivityPubDeliveryQueue 应使用 withSerializationRetrySuspend 处理瞬态串行化失败")
        assertTrue(".forUpdate()" in queueSource, "recordFailure 必须使用 forUpdate 防止并发丢失重试计数")
        assertTrue("FederationDeliveryQueue.upsert(" in queueSource, "PG enqueue 应走单语句 upsert")
        val onUpdateBlock = queueSource.substringAfter("onUpdate = listOf(", missingDelimiterValue = "").substringBefore(")")
        assertTrue(onUpdateBlock.isNotBlank(), "enqueue upsert 应显式指定 onUpdate 列")
        assertFalse("createdAt" in onUpdateBlock, "enqueue upsert 不得覆盖 createdAt")
        assertTrue("if (limit <= 0) return emptyList()" in queueSource, "due 应在非正 limit 下跳过事务")
        assertFalse(
            Regex("""enqueue[\s\S]*?FederationDeliveryQueue\.selectAll\(\)""").containsMatchIn(
                queueSource.substringBefore("override suspend fun due("),
            ),
            "enqueue 不得再先做 selectAll().any() 重复查询",
        )

        val guardSource = stripComments(locate("src/main/kotlin/com/maodouchat/server/db/DbActivityPubReplayGuard.kt").readText())
        assertTrue("withSerializationRetrySuspend" in guardSource, "DbActivityPubReplayGuard 应使用 withSerializationRetrySuspend 处理瞬态串行化失败")
        assertTrue("FederationReplayKeys.insertIgnore" in guardSource, "accept 应使用 insertIgnore 原子去重")
        assertTrue("guardKey.take(MAX_GUARD_KEY_LENGTH)" in guardSource, "accept 应统一截断 guardKey")
        assertTrue("isUniqueViolation" in guardSource, "H2 并发冲突应在事务外仅捕获唯一约束异常")
        assertFalse("runCatching" in guardSource, "accept 不得用 runCatching 吞掉非唯一冲突的数据库异常")
        assertFalse(
            "FederationReplayKeys.selectAll()" in guardSource.substringBefore("suspend fun size("),
            "accept 不得再做 selectAll() 全列查询",
        )
        assertEquals(
            1,
            Regex("""FederationReplayKeys\s*\.select\(""").findAll(guardSource).count(),
            "仅 H2 分支允许先做单列存在性检查",
        )
        assertTrue(
            Regex("""\}\s*else\s*\{\s*FederationReplayKeys\.insertIgnore\s*\{[\s\S]*?\}\.insertedCount\s*>\s*0""")
                .containsMatchIn(guardSource),
            "PG 分支应直接执行 insertIgnore，不得先做重复 SELECT",
        )
    }

    @Test
    fun `activity pub interfaces and service expose suspend APIs without Synchronized on suspend methods`() {
        val queueInterface = stripComments(locate("src/main/kotlin/com/maodouchat/server/plugins/public/ActivityPubDeliveryQueue.kt").readText())
        listOf(
            """suspend\s+fun\s+enqueue\(""",
            """suspend\s+fun\s+due\(""",
            """suspend\s+fun\s+recordFailure\(""",
            """suspend\s+fun\s+recordSuccess\(""",
            """suspend\s+fun\s+size\(""",
        ).forEach { pattern ->
            assertTrue(Regex(pattern).containsMatchIn(queueInterface), "ActivityPubDeliveryQueue 缺少 $pattern")
        }
        assertFalse("@Synchronized" in queueInterface, "InMemoryActivityPubDeliveryQueue 应使用显式 lock 而非 @Synchronized 修饰 suspend fun")

        val replayInterface = stripComments(locate("src/main/kotlin/com/maodouchat/server/plugins/public/ActivityPubReplayGuard.kt").readText())
        assertTrue(Regex("""suspend\s+fun\s+accept\(""").containsMatchIn(replayInterface), "ReplayGuard.accept 必须为 suspend fun")
        assertFalse("@Synchronized" in replayInterface, "ActivityPubReplayGuard 应统一使用显式 lock")

        val serviceSource = stripComments(locate("src/main/kotlin/com/maodouchat/server/plugins/public/ActivityPubFederationService.kt").readText())
        assertTrue(Regex("""suspend\s+fun\s+enqueueFollowAccept\(""").containsMatchIn(serviceSource), "enqueueFollowAccept 必须为 suspend fun")
        assertTrue(Regex("""suspend\s+fun\s+backlog\(""").containsMatchIn(serviceSource), "backlog 必须为 suspend fun")
    }

    private fun assertTarget(spec: TargetSpec) {
        val source = stripComments(locate(spec.relative).readText())
        assertEquals(0, BLOCKING_TX.findAll(source).count(), "${spec.relative} 不得再出现阻塞 transaction {")
        assertEquals(
            spec.expectedServerTransactions,
            SERVER_TX.findAll(source).count(),
            "${spec.relative} serverTransaction 数量不符合预期",
        )
        spec.entries.forEach { pattern ->
            assertTrue(Regex(pattern).containsMatchIn(source), "${spec.relative} 缺少签名 $pattern")
        }
    }

    private fun stripComments(text: String): String {
        val out = StringBuilder(text.length)
        var state = 0
        var index = 0
        while (index < text.length) {
            val current = text[index]
            val next = if (index + 1 < text.length) text[index + 1] else ' '
            when (state) {
                0 -> when {
                    current == '/' && next == '/' -> { state = 1; index++ }
                    current == '/' && next == '*' -> { state = 2; index++ }
                    current == '"' -> { state = 3; out.append(current) }
                    current == '\'' -> { state = 4; out.append(current) }
                    else -> out.append(current)
                }
                1 -> if (current == '\n') { state = 0; out.append(current) }
                2 -> if (current == '*' && next == '/') { state = 0; index++ }
                3 -> {
                    out.append(current)
                    if (current == '\\') { out.append(next); index++ } else if (current == '"') state = 0
                }
                4 -> {
                    out.append(current)
                    if (current == '\\') { out.append(next); index++ } else if (current == '\'') state = 0
                }
            }
            index++
        }
        return out.toString()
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

    private data class TargetSpec(
        val relative: String,
        val entries: List<String>,
        val expectedServerTransactions: Int,
    )

    private companion object {
        val BLOCKING_TX = Regex("""\btransaction[ \t]*\{""")
        val SERVER_TX = Regex("""\bserverTransaction[ \t]*\{""")
    }
}
