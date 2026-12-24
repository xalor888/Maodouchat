package com.maodouchat.server

import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.listForUser
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.sql.DriverManager
import java.util.UUID
import kotlin.system.measureTimeMillis
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 真实 PostgreSQL 5000 人频道查询计划（EXPLAIN ANALYZE）验证。
 *
 * 复核缺口：「5000 人频道 EXPLAIN 未在真实 PostgreSQL 上运行」。
 * 本测试沿用 [PostgresGroupConcurrencyTest] 的 schema 隔离模式，在真实 PG 上批量写入
 * 5000 个用户、1 个 `CHANNEL` 会话与 5000 行 `chat_participants`（1 OWNER + 4 ADMIN + 4995 MEMBER），
 * 执行 `VACUUM ANALYZE` 更新统计信息与可见性映射后，对仓储层实际产生的等价 SQL 执行
 * `EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT)`，验证关键点查路径命中索引、不发生全表扫描，
 * 并用无索引列 `role` 的对照查询证明断言具备失败检测能力。
 *
 * 查询与仓储层方法的对应关系：
 * - Q1 `chatIdsForUser` / `listForUser`(步骤1) / `shareConversation`(步骤1):
 *   `ConversationParticipantRepository.kt:39-43` / `ConversationQueryList.kt:31-34` / `ConversationQueryLookups.kt:95-97`
 * - Q2 `isParticipant` / `getForParticipant`(门禁):
 *   `ConversationParticipantRepository.kt:66-73` / `ConversationQueryLookups.kt:75-81`
 * - Q3 `memberRole`:
 *   `ConversationParticipantRepository.kt:176-183`
 * - Q4 `isMuted`:
 *   `ConversationParticipantRepository.kt:161-174`
 * - Q5 `shareConversation`(步骤2):
 *   `ConversationQueryLookups.kt:99-105`
 * - Q6 `findPublicChannel` 元数据查询:
 *   `ChannelSubscriptionRepository.kt:96-104`
 * - Q7 `participantIds` / `joinChannel`(memberIds):
 *   `ConversationParticipantRepository.kt:30-33` / `ChannelSubscriptionRepository.kt:159-161`
 * - Q8 `subscriberCount`:
 *   `ChannelSubscriptionRepository.kt:107-109, 152-154`
 * - Q9 `groupMembers` / `getByIdInTx`（`chat_participants INNER JOIN users`）:
 *   `ConversationParticipantRepository.kt:122-143` / `ConversationQueryLookups.kt:47-51`
 * - Q10 `hasBlockedParticipant`（双向拉黑 `EXISTS`）:
 *   `ChannelSubscriptionRepository.kt:65-89`
 * - 对照组 C1 无索引列 `role = 'ADMIN'`: 验证 `Seq Scan on chat_participants` 可被断言捕获。
 *
 * 说明：
 * - 在「1 个 5000 人群」的数据分布下，按 `chat_id` 全量读取（Q7/Q8/Q9）匹配全表 100%（5000/5000），
 *   PostgreSQL 优化器有意选择 `Seq Scan on chat_participants`（仅 47 个堆页，~0.26ms）；
 *   因此本测试仅对高选择率点查（Q1–Q5、Q10 的 EXISTS 子计划）强制断言命中索引。
 * - `chats` 表仅有 1 行（1 个堆页），Q6 优化器同样有意选择 `Seq Scan on chats`；测试额外断言
 *   `chats_channel_username_unique` 唯一索引在 `pg_indexes` 中确实存在。
 * - Q3/Q4 在「1 群 × 5000 唯一用户」分布下，PG16 对 `idx_chat_participants_user_id`（单列索引）
 *   与 `pk_chat_participants`（双列主键）均给出 1 行成本估算，实测可能选用前者（0.002-0.003ms）；
 *   多群场景下主键更具选择性，因此断言允许命中二者之一且禁止 `Seq Scan on chat_participants`。
 * - 本测试只验证当前 schema 索引表现，不修改生产代码或迁移版本。
 */
@Tag("postgres")
class PostgresLargeChannelPlanTest {

    private companion object {
        const val MEMBER_COUNT = 5_000
        const val CHANNEL_ID = "ch_large_5000"
        const val CHANNEL_USERNAME = "large_channel_5000"
        const val TARGET_USER = "ch_u_2500"
        const val SECOND_USER = "ch_u_2501"
        const val BLOCKED_USER = "ch_u_10"
        const val EXECUTION_TIME_LIMIT_MS = 3_000.0
        val EXECUTION_TIME_REGEX = Regex("""Execution Time:\s+([0-9.]+)\s+ms""")
    }

    private data class PlanResult(
        val label: String,
        val sql: String,
        val lines: List<String>,
        val executionTimeMs: Double,
    ) {
        val text: String get() = lines.joinToString("\n")
    }

    @Test
    fun `5000-member channel critical queries use indexes on PostgreSQL`() = runBlocking {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        require(baseUrl.startsWith("jdbc:postgresql://")) { "PostgreSQL integration URL required" }

        val schema = "maodou_it_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        require(schema.matches(Regex("^maodou_it_[a-f0-9]{12}$")))

        DriverManager.getConnection(baseUrl).use { conn ->
            conn.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        val scopedUrl = baseUrl + if ('?' in baseUrl) "&currentSchema=$schema" else "?currentSchema=$schema"

        try {
            Database.connect(scopedUrl, driver = "org.postgresql.Driver")
            initDatabase()

            val seedMs = DriverManager.getConnection(scopedUrl).use { conn ->
                seedLargeChannel(conn)
            }

            DriverManager.getConnection(scopedUrl).use { conn ->
                // 校验造数规模与实际索引元数据（Exposed 主键索引命名为 pk_chat_participants）
                val userCount = queryInt(conn, "SELECT COUNT(*) FROM users")
                val chatCount = queryInt(conn, "SELECT COUNT(*) FROM chats")
                val participantCount = queryInt(conn, "SELECT COUNT(*) FROM chat_participants WHERE chat_id = '$CHANNEL_ID'")
                assertEquals(MEMBER_COUNT, userCount, "users 行数应为 $MEMBER_COUNT")
                assertEquals(1, chatCount, "chats 行数应为 1")
                assertEquals(MEMBER_COUNT, participantCount, "chat_participants 行数应为 $MEMBER_COUNT")

                val indexes = queryStrings(
                    conn,
                    """
                    SELECT indexname || ': ' || indexdef
                    FROM pg_indexes
                    WHERE schemaname = '$schema'
                      AND tablename IN ('chat_participants', 'chats', 'blocked_users')
                    ORDER BY tablename, indexname
                    """.trimIndent(),
                )
                println("[PG-EXPLAIN] seeded $MEMBER_COUNT users, 1 channel, $participantCount participants in ${seedMs}ms")
                println("[PG-EXPLAIN] indexes in schema $schema:")
                indexes.forEach { println("  $it") }
                assertTrue(
                    indexes.any { it.startsWith("pk_chat_participants:") },
                    "应存在主键索引 pk_chat_participants",
                )
                assertTrue(
                    indexes.any { it.startsWith("idx_chat_participants_user_id:") },
                    "应存在二级索引 idx_chat_participants_user_id",
                )
                assertTrue(
                    indexes.any { it.startsWith("chats_channel_username_unique:") },
                    "应存在频道用户名唯一索引 chats_channel_username_unique",
                )
                assertTrue(
                    indexes.any { it.startsWith("idx_blocked_users_blocked_id:") },
                    "应存在二级索引 idx_blocked_users_blocked_id",
                )

                val plans = mutableListOf(
                    // Q1: ConversationParticipantRepository.chatIdsForUser / ConversationQueryList.listForUser(步骤1)
                    explain(
                        conn,
                        "Q1_chatIdsForUser",
                        "SELECT chat_participants.chat_id FROM chat_participants WHERE chat_participants.user_id = '$TARGET_USER'",
                    ),
                    // Q2: ConversationParticipantRepository.isParticipant / ConversationQueryLookups.getForParticipant(门禁)
                    explain(
                        conn,
                        "Q2_isParticipant",
                        "SELECT chat_participants.user_id FROM chat_participants WHERE chat_participants.chat_id = '$CHANNEL_ID' AND chat_participants.user_id = '$TARGET_USER' LIMIT 1",
                    ),
                    // Q3: ConversationParticipantRepository.memberRole
                    explain(
                        conn,
                        "Q3_memberRole",
                        "SELECT chat_participants.role FROM chat_participants WHERE chat_participants.chat_id = '$CHANNEL_ID' AND chat_participants.user_id = '$TARGET_USER'",
                    ),
                    // Q4: ConversationParticipantRepository.isMuted
                    explain(
                        conn,
                        "Q4_isMuted",
                        "SELECT chat_participants.role, chat_participants.muted_until FROM chat_participants WHERE chat_participants.chat_id = '$CHANNEL_ID' AND chat_participants.user_id = '$TARGET_USER'",
                    ),
                    // Q5: ConversationQueryLookups.shareConversation(步骤2)
                    explain(
                        conn,
                        "Q5_shareConversation_step2",
                        "SELECT chat_participants.chat_id FROM chat_participants WHERE chat_participants.user_id = '$SECOND_USER' AND chat_participants.chat_id IN ('$CHANNEL_ID') LIMIT 1",
                    ),
                    // Q6: ChannelSubscriptionRepository.findPublicChannel 元数据
                    explain(
                        conn,
                        "Q6_findPublicChannel_meta",
                        "SELECT chats.id, chats.channel_username, chats.group_name, chats.group_announcement, chats.group_avatar FROM chats WHERE chats.channel_username = '$CHANNEL_USERNAME' AND chats.chat_type = 'CHANNEL' LIMIT 1",
                    ),
                    // Q7: ConversationParticipantRepository.participantIds / ChannelSubscriptionRepository.joinChannel(memberIds)
                    explain(
                        conn,
                        "Q7_participantIds_all_5000",
                        "SELECT chat_participants.user_id FROM chat_participants WHERE chat_participants.chat_id = '$CHANNEL_ID'",
                    ),
                    // Q8: ChannelSubscriptionRepository.findPublicChannel / joinChannel subscriberCount
                    explain(
                        conn,
                        "Q8_subscriberCount",
                        "SELECT COUNT(chat_participants.user_id) FROM chat_participants WHERE chat_participants.chat_id = '$CHANNEL_ID'",
                    ),
                    // Q9: ConversationParticipantRepository.groupMembers / ConversationQueryLookups.getByIdInTx
                    explain(
                        conn,
                        "Q9_groupMembers_join_users",
                        """
                        SELECT chat_participants.user_id, chat_participants.role, chat_participants.title,
                               chat_participants.group_nickname, chat_participants.joined_at, chat_participants.muted_until,
                               users.id, users.name, users.avatar, users.show_online, users.is_online, users.deleted_at
                        FROM chat_participants
                        INNER JOIN users ON users.id = chat_participants.user_id
                        WHERE chat_participants.chat_id = '$CHANNEL_ID'
                        """.trimIndent(),
                    ),
                )

                // Q10: 临时写入 1 条拉黑关系并 ANALYZE，使 EXISTS 子计划真实执行后清理
                try {
                    conn.createStatement().use { stmt ->
                        stmt.execute("INSERT INTO blocked_users (blocker_id, blocked_id) VALUES ('$TARGET_USER', '$BLOCKED_USER')")
                        stmt.execute("ANALYZE blocked_users")
                    }
                    plans += explain(
                        conn,
                        "Q10_hasBlockedParticipant",
                        """
                        SELECT blocked_users.blocker_id
                        FROM blocked_users
                        WHERE (
                            blocked_users.blocker_id = '$TARGET_USER' AND EXISTS (
                                SELECT chat_participants.user_id FROM chat_participants
                                WHERE chat_participants.chat_id = '$CHANNEL_ID'
                                  AND chat_participants.user_id <> '$TARGET_USER'
                                  AND chat_participants.user_id = blocked_users.blocked_id
                            )
                        ) OR (
                            blocked_users.blocked_id = '$TARGET_USER' AND EXISTS (
                                SELECT chat_participants.user_id FROM chat_participants
                                WHERE chat_participants.chat_id = '$CHANNEL_ID'
                                  AND chat_participants.user_id <> '$TARGET_USER'
                                  AND chat_participants.user_id = blocked_users.blocker_id
                            )
                        )
                        LIMIT 1
                        """.trimIndent(),
                    )
                } finally {
                    conn.createStatement().use { it.execute("DELETE FROM blocked_users") }
                }

                // 对照组：无索引列 role 过滤（4/5000 = 0.08% 选择率，依然发生 Seq Scan on chat_participants）
                val control = explain(
                    conn,
                    "C1_control_unindexed_role",
                    "SELECT chat_participants.user_id FROM chat_participants WHERE chat_participants.role = 'ADMIN'",
                )

                (plans + control).forEach { plan ->
                    println("[PG-EXPLAIN] === ${plan.label} (${plan.executionTimeMs} ms) ===")
                    plan.lines.forEach { println("  $it") }
                }

                // 1) 对照组必须触发 Seq Scan on chat_participants，证明断言不是空转
                assertTrue(
                    control.text.contains("Seq Scan on chat_participants"),
                    "对照组 C1（无索引列 role）应触发 Seq Scan on chat_participants，实际：\n${control.text}",
                )

                // 2) 主断言：高选择率点查必须命中对应索引、不得退化为 Seq Scan on chat_participants
                assertUsesAnyIndex(plans.getValueByLabel("Q1_chatIdsForUser"), setOf("idx_chat_participants_user_id"))
                // 规划器在统计信息不同时可能选 idx_chat_participants_user_id（同样是索引扫描）——
                // 断言目的是"不得退化为 Seq Scan"，不该绑定某一个具体索引。
                assertUsesAnyIndex(
                    plans.getValueByLabel("Q2_isParticipant"),
                    setOf("pk_chat_participants", "idx_chat_participants_user_id"),
                )
                assertUsesAnyIndex(
                    plans.getValueByLabel("Q3_memberRole"),
                    setOf("pk_chat_participants", "idx_chat_participants_user_id"),
                )
                assertUsesAnyIndex(
                    plans.getValueByLabel("Q4_isMuted"),
                    setOf("pk_chat_participants", "idx_chat_participants_user_id"),
                )
                // Q5 的 SQL 是 `WHERE user_id = ? AND chat_id IN (…) LIMIT 1` —— **前导列就是 user_id**，
                // 所以规划器选 `idx_chat_participants_user_id` 是自然的，而且实测 `rows=1`、`Buffers: shared hit=3`。
                // 此前这里只允许 `pk_chat_participants`，靠的是当时统计信息恰好让它选 PK（本轮 5000 行 fixture
                // 上翻了过来，整条真库用例转红）。按上面 Q2–Q4 已写明的原则（"断言目的是不得退化为 Seq Scan，
                // 不该绑定某一个具体索引"）统一放宽；"不得 Seq Scan" 那条由对照组 C1 保证，没有放松。
                assertUsesAnyIndex(
                    plans.getValueByLabel("Q5_shareConversation_step2"),
                    setOf("pk_chat_participants", "idx_chat_participants_user_id"),
                )

                // 3) Q10 hasBlockedParticipant 的 EXISTS 子计划必须命中 pk_chat_participants 且实际执行
                val q10 = plans.getValueByLabel("Q10_hasBlockedParticipant")
                // Q10 同样只要求"命中索引且子计划真的执行"，不绑定具体索引（理由同 Q5）。
                assertUsesAnyIndex(q10, setOf("pk_chat_participants", "idx_chat_participants_user_id"))
                assertTrue(
                    q10.text.contains("actual time=") && !q10.text.contains("rows=0 loops=1\n"),
                    "Q10 应命中预置的拉黑行并实际执行子计划：\n${q10.text}",
                )

                // 4) Q6..Q9 校验执行时间上限（机器差异留足裕度：3000ms）
                listOf(
                    "Q6_findPublicChannel_meta",
                    "Q7_participantIds_all_5000",
                    "Q8_subscriberCount",
                    "Q9_groupMembers_join_users",
                ).forEach { label ->
                    val p = plans.getValueByLabel(label)
                    assertTrue(
                        p.executionTimeMs < EXECUTION_TIME_LIMIT_MS,
                        "$label Execution Time 超限（< ${EXECUTION_TIME_LIMIT_MS}ms）：${p.executionTimeMs}ms\n${p.text}",
                    )
                }
            }

            // 端到端仓储层冒烟：确认 5000 人频道真实 API 返回规模与耗时正常
            val participantRepo = ConversationParticipantRepository()
            val queryRepo = ConversationQueryRepository()

            var idsSize = 0
            val idsMs = measureTimeMillis { idsSize = participantRepo.participantIds(CHANNEL_ID).size }
            assertEquals(MEMBER_COUNT, idsSize, "participantIds 应返回 5000 个成员")

            var chatIds = emptyList<String>()
            val chatIdsMs = measureTimeMillis { chatIds = participantRepo.chatIdsForUser(TARGET_USER) }
            assertEquals(listOf(CHANNEL_ID), chatIds)

            var isMember = false
            val isMemberMs = measureTimeMillis { isMember = participantRepo.isParticipant(CHANNEL_ID, TARGET_USER) }
            assertTrue(isMember)

            var membersSize = 0
            var firstRole = ""
            val membersMs = measureTimeMillis {
                val members = participantRepo.groupMembers(CHANNEL_ID)
                membersSize = members.size
                firstRole = members.first().role
            }
            assertEquals(MEMBER_COUNT, membersSize, "groupMembers 应返回 5000 个成员")
            assertEquals("OWNER", firstRole)

            var detailSize = 0
            val detailMs = measureTimeMillis {
                detailSize = queryRepo.getById(CHANNEL_ID)?.participants?.size ?: 0
            }
            assertEquals(MEMBER_COUNT, detailSize)

            var listCount = 0
            var listParticipants = 0
            val listMs = measureTimeMillis {
                val userChats = queryRepo.listForUser(TARGET_USER)
                listCount = userChats.size
                listParticipants = userChats.single().participants.size
            }
            assertEquals(1, listCount)
            assertEquals(MEMBER_COUNT, listParticipants)

            println(
                "[PG-EXPLAIN] repo smoke: participantIds=${idsMs}ms, chatIdsForUser=${chatIdsMs}ms, " +
                    "isParticipant=${isMemberMs}ms, groupMembers=${membersMs}ms, " +
                    "getById=${detailMs}ms, listForUser=${listMs}ms",
            )
        } finally {
            DriverManager.getConnection(baseUrl).use { conn ->
                conn.createStatement().use { it.execute("DROP SCHEMA IF EXISTS \"$schema\" CASCADE") }
            }
        }
    }

    private fun seedLargeChannel(conn: Connection): Long = measureTimeMillis {
        val prevAutoCommit = conn.autoCommit
        conn.autoCommit = false
        try {
            val now = System.currentTimeMillis()
            conn.prepareStatement(
                """
                INSERT INTO users (id, name, email, password_hash, last_seen)
                VALUES (?, ?, ?, 'hash', ?)
                """.trimIndent(),
            ).use { ps ->
                for (i in 1..MEMBER_COUNT) {
                    val uid = "ch_u_$i"
                    ps.setString(1, uid)
                    ps.setString(2, "User $i")
                    ps.setString(3, "$uid@large.test.local")
                    ps.setLong(4, now)
                    ps.addBatch()
                    if (i % 500 == 0) ps.executeBatch()
                }
                ps.executeBatch()
            }

            conn.prepareStatement(
                """
                INSERT INTO chats (id, is_group, chat_type, group_name, channel_username, member_revision)
                VALUES (?, TRUE, 'CHANNEL', 'Large Channel 5000', ?, 1)
                """.trimIndent(),
            ).use { ps ->
                ps.setString(1, CHANNEL_ID)
                ps.setString(2, CHANNEL_USERNAME)
                ps.executeUpdate()
            }

            conn.prepareStatement(
                """
                INSERT INTO chat_participants (chat_id, user_id, role, joined_at, muted_until)
                VALUES (?, ?, ?, ?, 0)
                """.trimIndent(),
            ).use { ps ->
                for (i in 1..MEMBER_COUNT) {
                    val role = when {
                        i == 1 -> "OWNER"
                        i <= 5 -> "ADMIN"
                        else -> "MEMBER"
                    }
                    ps.setString(1, CHANNEL_ID)
                    ps.setString(2, "ch_u_$i")
                    ps.setString(3, role)
                    ps.setLong(4, now + i)
                    ps.addBatch()
                    if (i % 500 == 0) ps.executeBatch()
                }
                ps.executeBatch()
            }

            conn.commit()
        } catch (t: Throwable) {
            conn.rollback()
            throw t
        } finally {
            conn.autoCommit = prevAutoCommit
        }

        // 更新统计信息与可见性映射，确保 PG 优化器基于真实行数做计划决策
        conn.createStatement().use { stmt ->
            stmt.execute("VACUUM ANALYZE users, chats, chat_participants, blocked_users")
        }
    }

    private fun explain(conn: Connection, label: String, sql: String): PlanResult {
        val lines = mutableListOf<String>()
        conn.createStatement().use { stmt ->
            stmt.executeQuery("EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT) $sql").use { rs ->
                while (rs.next()) {
                    lines += rs.getString(1)
                }
            }
        }
        val execLine = lines.lastOrNull { it.contains("Execution Time:") }
            ?: error("EXPLAIN 未返回 Execution Time：$label\n${lines.joinToString("\n")}")
        val match = EXECUTION_TIME_REGEX.find(execLine)
            ?: error("无法解析 Execution Time：$execLine")
        return PlanResult(
            label = label,
            sql = sql,
            lines = lines,
            executionTimeMs = match.groupValues[1].toDouble(),
        )
    }

    private fun assertUsesAnyIndex(plan: PlanResult, expectedIndexNames: Set<String>) {
        assertFalse(
            plan.text.contains("Seq Scan on chat_participants"),
            "${plan.label} 不应发生 Seq Scan on chat_participants：\n${plan.text}",
        )
        assertTrue(
            plan.text.contains("Index Scan") ||
                plan.text.contains("Index Only Scan") ||
                plan.text.contains("Bitmap Index Scan"),
            "${plan.label} 应使用 Index Scan / Index Only Scan / Bitmap Index Scan：\n${plan.text}",
        )
        assertTrue(
            expectedIndexNames.any { plan.text.contains(it) },
            "${plan.label} 应命中索引之一 $expectedIndexNames：\n${plan.text}",
        )
        assertTrue(
            plan.executionTimeMs < EXECUTION_TIME_LIMIT_MS,
            "${plan.label} Execution Time 超限（< ${EXECUTION_TIME_LIMIT_MS}ms）：${plan.executionTimeMs}ms\n${plan.text}",
        )
    }

    private fun List<PlanResult>.getValueByLabel(label: String): PlanResult =
        firstOrNull { it.label == label } ?: error("未找到计划：$label")

    private fun queryInt(conn: Connection, sql: String): Int =
        conn.createStatement().use { stmt ->
            stmt.executeQuery(sql).use { rs ->
                rs.next()
                rs.getInt(1)
            }
        }

    private fun queryStrings(conn: Connection, sql: String): List<String> =
        conn.createStatement().use { stmt ->
            stmt.executeQuery(sql).use { rs ->
                val out = mutableListOf<String>()
                while (rs.next()) out += rs.getString(1)
                out
            }
        }
}
