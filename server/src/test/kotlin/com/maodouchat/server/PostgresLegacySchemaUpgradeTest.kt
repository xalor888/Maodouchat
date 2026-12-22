package com.maodouchat.server

import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.ClientPrefs
import com.maodouchat.server.db.FriendRequests
import com.maodouchat.server.db.Reports
import com.maodouchat.server.db.SignalingMessages
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.db.migration.appliedMigrationVersion
import com.maodouchat.server.db.migration.expectedMigrationVersion
import com.maodouchat.server.db.migration.runDatabaseMigrations
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 旧版本 schema 带存量数据 时跑 v1..v8 的真实升级。
 *
 * 为什么另起一个文件：`PostgresUpgradeDataPreservationTest` 的「旧库」是用当前表定义
 * 跑前 3 个迁移造出来的，它自己的断言就写着「基线 schema 应已含 epoch 列」。也就是说那个
 * 库的列比真实旧库更全，`ADD COLUMN` / 列宽从没在缺列的库上执行过。
 *
 * 这里先用当前定义建表、灌数据，再把 schema 倒回旧形状（删掉后来新增的列、把文本列改窄、
 * 删掉后来才加的索引），然后按生产启动路径 `runDatabaseMigrations()` 升级。覆盖三种在
 * 存量数据上最容易炸的 DDL：
 *
 * 1. 加 NOT NULL 列（v4 的 signaling epoch/seq_no/idempotency_key、v7 的 identity_mismatch_count）；
 * 2. 改列类型加宽（client_prefs / friend_requests / reports / risk_events / moderation_audit_log）；
 * 3. 在既有数据上加唯一索引（reports 的 OPEN 去重、friend_requests 的 PENDING 去重）：
 *    旧数据里存在重复行时，`CREATE UNIQUE INDEX` 会让整个 v1 失败、服务起不来。
 */
@Tag("postgres")
class PostgresLegacySchemaUpgradeTest {

    private fun newScopedDatabase(): String {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        require(baseUrl.startsWith("jdbc:postgresql://")) { "PostgreSQL integration URL required" }

        val schema = "maodou_ls_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        require(schema.matches(Regex("^maodou_ls_[a-f0-9]{12}$")))

        DriverManager.getConnection(baseUrl).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        val scopedUrl = baseUrl + if ('?' in baseUrl) "&currentSchema=$schema" else "?currentSchema=$schema"
        Database.connect(scopedUrl, driver = "org.postgresql.Driver")
        return schema
    }

    private fun exec(sql: String) {
        transaction { TransactionManager.current().exec(sql) }
    }

    private fun count(table: String): Long = transaction {
        TransactionManager.current().exec("SELECT COUNT(*) FROM $table") { rs ->
            rs.next()
            rs.getLong(1)
        } ?: 0L
    }

    private fun scalar(sql: String): String? = runCatching {
        transaction {
            TransactionManager.current().exec(sql) { rs -> if (rs.next()) rs.getString(1) else "" } ?: ""
        }
    }.getOrNull()

    /** 整表内容哈希：行序无关（按行文本排序后聚合），列集合相同才可比。 */
    private fun contentHash(table: String): String? =
        scalar("SELECT md5(COALESCE(string_agg(t::text, '|' ORDER BY t::text), '')) FROM $table t")

    /**
     * 把「当前定义建出来的库」倒回旧版本形状。
     *
     * 这不是拍脑袋：每一行都对应一条真实历史变更（版本化迁移或 widen* 函数存在的原因）。
     */
    private fun rewindToLegacySchema() {
        // 后来才加的列（v4/v7/v8），旧库根本没有。
        exec("ALTER TABLE signaling_messages DROP COLUMN epoch")
        exec("ALTER TABLE signaling_messages DROP COLUMN seq_no")
        exec("ALTER TABLE signaling_messages DROP COLUMN idempotency_key")
        exec("ALTER TABLE auth_sessions DROP COLUMN identity_mismatch_count")
        exec("ALTER TABLE chats DROP COLUMN member_limit")
        // 后来才加宽的文本列（9.144 / 9.154），旧库是窄的。
        exec("ALTER TABLE client_prefs ALTER COLUMN writing_style_custom TYPE VARCHAR(100)")
        exec("ALTER TABLE friend_requests ALTER COLUMN message TYPE VARCHAR(100)")
        exec("ALTER TABLE reports ALTER COLUMN reason TYPE VARCHAR(60)")
        exec("ALTER TABLE reports ALTER COLUMN description TYPE VARCHAR(500)")
        exec("ALTER TABLE reports ALTER COLUMN resolution_note TYPE VARCHAR(500)")
        exec("ALTER TABLE risk_events ALTER COLUMN \"matched\" TYPE VARCHAR(100)")
        exec("ALTER TABLE moderation_audit_log ALTER COLUMN detail TYPE VARCHAR(500)")
        // 后来才加的唯一索引（8.27），旧库没有，升级时才第一次面对存量数据。
        exec("DROP INDEX IF EXISTS uidx_reports_open_dedup")
        exec("DROP INDEX IF EXISTS uidx_friend_requests_pending")
    }

    private fun seedLegacyData() {
        val now = System.currentTimeMillis()
        transaction {
            listOf("u_old1", "u_old2", "u_old3").forEach { id ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = "Legacy $id"
                    it[Users.email] = "$id@legacy.test"
                    it[passwordHash] = "bcrypt-$id"
                    it[Users.status] = "老用户"
                }
            }
            Chats.insert {
                it[Chats.id] = "chat_legacy"
                it[isGroup] = true
                it[chatType] = "GROUP"
                it[groupName] = "Legacy Group"
            }
            ChatParticipants.insert {
                it[joinedAt] = System.currentTimeMillis()
                it[chatId] = "chat_legacy"
                it[userId] = "u_old1"
                it[role] = "OWNER"
            }
            AuthSessions.insert {
                it[AuthSessions.id] = "sess_legacy"
                it[userId] = "u_old1"
                it[signalDeviceId] = 1
                it[createdAt] = now - 60_000
                it[updatedAt] = now - 60_000
            }
            SignalingMessages.insert {
                it[id] = "sig_legacy"
                it[fromUserId] = "u_old1"
                it[toUserId] = "u_old2"
                it[type] = "offer"
                it[payload] = "legacy-sdp"
                it[timestamp] = now - 60_000
            }
            // 旧宽度的长文本：放入 90 字符（旧列能装，新上限也装得下，升级不许截断）。
            ClientPrefs.insert {
                it[userId] = "u_old1"
                it[writingStyleCustom] = "风".repeat(90)
            }
            // 三条同键 OPEN 举报：旧代码的 24h 去重不是数据库约束，存量里可能重复。
            listOf("rep_1", "rep_2", "rep_3").forEachIndexed { index, id ->
                Reports.insert {
                    it[Reports.id] = id
                    it[reporterId] = "u_old3"
                    it[targetType] = "POST"
                    it[targetId] = "post_dup"
                    it[reason] = "重复举报"
                    it[description] = "旧库描述".repeat(20).take(120)
                    it[status] = "OPEN"
                    it[createdAt] = now - 10_000L + index
                }
            }
            // 另一条不同目标的 OPEN 举报：升级后必须仍是 OPEN。
            Reports.insert {
                it[Reports.id] = "rep_other"
                it[reporterId] = "u_old3"
                it[targetType] = "POST"
                it[targetId] = "post_other"
                it[reason] = "独立举报"
                it[status] = "OPEN"
                it[createdAt] = now - 9_000
            }
            // 两条同键 PENDING 好友申请：旧路径没有部分唯一索引回退。
            listOf("fr_1", "fr_2").forEachIndexed { index, id ->
                FriendRequests.insert {
                    it[FriendRequests.id] = id
                    it[fromUserId] = "u_old1"
                    it[toUserId] = "u_old2"
                    it[message] = "旧申请".repeat(10).take(40)
                    it[status] = "PENDING"
                    it[createdAt] = now - 5_000L + index
                    it[updatedAt] = now - 5_000L + index
                }
            }
            // 已拒绝的历史申请：同键但非 PENDING，升级不许动它。
            FriendRequests.insert {
                it[FriendRequests.id] = "fr_rejected"
                it[fromUserId] = "u_old1"
                it[toUserId] = "u_old2"
                it[message] = "已经拒过"
                it[status] = "REJECTED"
                it[createdAt] = now - 4_000
                it[updatedAt] = now - 4_000
            }
        }
    }

    @Test
    fun `legacy schema with duplicate open reports and pending requests upgrades without losing rows`() {
        newScopedDatabase()
        initDatabase()
        seedLegacyData()

        val reportsBefore = count("reports")
        val requestsBefore = count("friend_requests")
        val usersBefore = count("users")
        val prefsTextBefore = scalar("SELECT writing_style_custom FROM client_prefs WHERE user_id = 'u_old1'")
        assertEquals(4L, reportsBefore, "正对照：举报必须真的在库里")
        assertEquals(3L, requestsBefore, "正对照：好友申请必须真的在库里")

        rewindToLegacySchema()

        // 生产启动路径：旧库 schema_migrations 为空，因此会从 v1 跑到最新。
        assertEquals(
            (1..expectedMigrationVersion()).toList(),
            runDatabaseMigrations(),
            "旧库升级应当应用全部版本",
        )
        assertEquals(expectedMigrationVersion(), appliedMigrationVersion())

        // 数据行一条不少（唯一索引去重只能改状态，不能删行）
        assertEquals(usersBefore, count("users"), "升级丢了用户")
        assertEquals(reportsBefore, count("reports"), "升级删除了举报行")
        assertEquals(requestsBefore, count("friend_requests"), "升级删除了好友申请行")
        assertEquals(prefsTextBefore, scalar("SELECT writing_style_custom FROM client_prefs WHERE user_id = 'u_old1'"))

        // 同键 OPEN 举报只留一条 OPEN，其余转终态；不同目标的举报不受影响
        assertEquals(
            1L,
            count("reports WHERE status = 'OPEN' AND reporter_id = 'u_old3' AND target_id = 'post_dup'"),
            "同一举报人对同一目标只允许一条 OPEN",
        )
        assertEquals(
            0L,
            count(
                "(SELECT reporter_id, target_type, target_id FROM reports " +
                    "WHERE status = 'OPEN' GROUP BY 1, 2, 3 HAVING COUNT(*) > 1) duplicate_open_groups",
            ),
            "OPEN 去重后不得再有重复组",
        )
        assertEquals(
            1L,
            count("reports WHERE id = 'rep_other' AND status = 'OPEN'"),
            "不同目标的 OPEN 举报不许被改状态",
        )
        assertEquals(3L, count("reports WHERE target_id = 'post_dup'"), "去重不许删举报行")

        // 同键 PENDING 申请只留一条，其余 CANCELLED；历史 REJECTED 不动
        assertEquals(
            1L,
            count("friend_requests WHERE status = 'PENDING' AND from_user_id = 'u_old1' AND to_user_id = 'u_old2'"),
            "同一对用户只允许一条 PENDING 申请",
        )
        assertEquals(
            "REJECTED",
            scalar("SELECT status FROM friend_requests WHERE id = 'fr_rejected'"),
            "非 PENDING 的历史申请不许被改写",
        )

        // 唯一索引必须真的建出来（不是靠跳过来「不炸」）
        assertEquals(
            1L,
            count("pg_indexes WHERE schemaname = CURRENT_SCHEMA AND indexname = 'uidx_reports_open_dedup'"),
            "reports OPEN 去重索引必须存在",
        )
        assertEquals(
            1L,
            count("pg_indexes WHERE schemaname = CURRENT_SCHEMA AND indexname = 'uidx_friend_requests_pending'"),
            "friend_requests PENDING 去重索引必须存在",
        )

        // 加宽后的列真的能装下新上限
        exec("UPDATE client_prefs SET writing_style_custom = '${"长".repeat(320)}' WHERE user_id = 'u_old1'")
        exec("UPDATE friend_requests SET message = '${"m".repeat(300)}' WHERE id = 'fr_1'")
        exec("UPDATE reports SET description = '${"d".repeat(800)}' WHERE id = 'rep_1'")
        exec("UPDATE reports SET resolution_note = '${"r".repeat(800)}' WHERE id = 'rep_1'")
        assertEquals(320, scalar("SELECT length(writing_style_custom) FROM client_prefs WHERE user_id = 'u_old1'")?.toInt())
        assertEquals(300, scalar("SELECT length(message) FROM friend_requests WHERE id = 'fr_1'")?.toInt())
        assertEquals(800, scalar("SELECT length(description) FROM reports WHERE id = 'rep_1'")?.toInt())
    }

    @Test
    fun `legacy schema missing versioned columns gains defaults and rerun is a no-op`() {
        newScopedDatabase()
        initDatabase()
        seedLegacyData()
        rewindToLegacySchema()

        assertEquals((1..expectedMigrationVersion()).toList(), runDatabaseMigrations())

        // v4：NOT NULL 列落在有数据的旧行上，必须回默认值而不是失败/置 NULL。
        assertEquals("0", scalar("SELECT epoch FROM signaling_messages WHERE id = 'sig_legacy'"))
        assertEquals("0", scalar("SELECT seq_no FROM signaling_messages WHERE id = 'sig_legacy'"))
        assertEquals("", scalar("SELECT idempotency_key FROM signaling_messages WHERE id = 'sig_legacy'"))
        // v7：老会话行 identity_mismatch_count = 0，且新写入可以递增。
        assertEquals("0", scalar("SELECT identity_mismatch_count FROM auth_sessions WHERE id = 'sess_legacy'"))
        exec("UPDATE auth_sessions SET identity_mismatch_count = identity_mismatch_count + 1 WHERE id = 'sess_legacy'")
        assertEquals("1", scalar("SELECT identity_mismatch_count FROM auth_sessions WHERE id = 'sess_legacy'"))
        // v8：可空列。
        assertEquals(0L, count("chats WHERE member_limit IS NOT NULL"))

        // 幂等：第二次跑必须零版本，且整表内容哈希不变。
        val tables = listOf(
            "users", "chats", "chat_participants", "auth_sessions", "signaling_messages",
            "reports", "friend_requests", "client_prefs", "schema_migrations",
        )
        val hashesBefore = tables.associateWith { assertNotNull(contentHash(it), "表 $it 哈希为空") }
        assertEquals(emptyList(), runDatabaseMigrations(), "第二次迁移必须是 no-op")
        tables.forEach { table ->
            assertEquals(hashesBefore[table], contentHash(table), "重复迁移改动了表 $table 的内容")
        }
    }

    @Test
    fun `rewound legacy schema is truly missing the columns the migrations add`() {
        newScopedDatabase()
        initDatabase()
        seedLegacyData()
        rewindToLegacySchema()

        // 正对照：先证明这个库确实「旧」，否则上面两个测试可能只是空转。
        assertEquals(0L, count("information_schema.columns WHERE table_schema = CURRENT_SCHEMA AND table_name = 'signaling_messages' AND column_name = 'epoch'"))
        assertEquals(0L, count("information_schema.columns WHERE table_schema = CURRENT_SCHEMA AND table_name = 'chats' AND column_name = 'member_limit'"))
        assertEquals(
            "character varying",
            scalar("SELECT data_type FROM information_schema.columns WHERE table_schema = CURRENT_SCHEMA AND table_name = 'client_prefs' AND column_name = 'writing_style_custom'"),
        )
        assertEquals(
            "100",
            scalar("SELECT character_maximum_length::text FROM information_schema.columns WHERE table_schema = CURRENT_SCHEMA AND table_name = 'client_prefs' AND column_name = 'writing_style_custom'"),
        )
        assertEquals(3L, count("reports WHERE status = 'OPEN' AND target_id = 'post_dup'"), "旧库必须真的带重复数据")
        assertEquals(2L, count("friend_requests WHERE status = 'PENDING'"), "旧库必须真的带重复申请")
        assertTrue(true)
    }

    /**
     * 「每条迁移配一条测试」：在一个真实旧库形状上逐版本断言可观察效果，
     * 而不是只看 `runDatabaseMigrations()` 返回了版本号。
     */
    @Test
    fun `each versioned migration has an observable effect on a legacy database`() {
        newScopedDatabase()
        initDatabase()

        val now = System.currentTimeMillis()
        transaction {
            listOf("u_a", "u_b", "bot_legacy").forEach { id ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = id
                    it[Users.email] = "$id@legacy.test"
                    it[passwordHash] = "hash-$id"
                    it[Users.status] = "在线"
                }
            }
            // v3 的输入：一个 2 人 1:1 会话，旧库里还没有 direct_chat_pairs 映射。
            Chats.insert {
                it[Chats.id] = "c_direct"
                it[isGroup] = false
                it[chatType] = "DIRECT"
            }
            listOf("u_a", "u_b").forEach { id ->
                ChatParticipants.insert {
                    it[joinedAt] = System.currentTimeMillis()
                    it[chatId] = "c_direct"
                    it[userId] = id
                    it[role] = "MEMBER"
                }
            }
            // v5 的输入：只有密钥、没有 signal_devices 行。
            com.maodouchat.server.db.SignalKeys.insert {
                it[id] = "k_legacy_b3"
                it[userId] = "u_a"
                it[deviceId] = 3
                it[keyType] = "identity_key"
                it[keyData] = "base64"
                it[createdAt] = now
            }
            // v7 的输入：一个已有会话（旧库没有 identity_mismatch_count 列）。
            AuthSessions.insert {
                it[AuthSessions.id] = "sess_v7"
                it[userId] = "u_a"
                it[signalDeviceId] = 1
                it[createdAt] = now
                it[updatedAt] = now
            }
            SignalingMessages.insert {
                it[id] = "sig_v4"
                it[fromUserId] = "u_a"
                it[toUserId] = "u_b"
                it[type] = "offer"
                it[payload] = "sdp"
                it[timestamp] = now
            }
        }
        // v2 的输入：旧明文消息表里只有 bot 行（人类行按契约会阻断迁移，不在这里造）。
        exec(
            """
            CREATE TABLE messages (
                id VARCHAR(100) PRIMARY KEY,
                chat_id VARCHAR(50) NOT NULL,
                sender_id VARCHAR(50) NOT NULL,
                content TEXT NOT NULL,
                "type" VARCHAR(20) NOT NULL,
                "timestamp" BIGINT NOT NULL,
                edited_at BIGINT
            )
            """.trimIndent(),
        )
        exec(
            """
            INSERT INTO messages (id, chat_id, sender_id, content, "type", "timestamp")
            VALUES ('legacy_bot_msg', 'c_direct', 'bot_legacy', 'bot says hi', 'TEXT', $now)
            """.trimIndent(),
        )

        rewindToLegacySchema()
        assertEquals((1..expectedMigrationVersion()).toList(), runDatabaseMigrations())

        // v1：窄列加宽 + 唯一索引（另一条用例已细测，这里只钉「确实发生了」）。
        assertEquals(
            "320",
            scalar("SELECT character_maximum_length::text FROM information_schema.columns WHERE table_schema = CURRENT_SCHEMA AND table_name = 'client_prefs' AND column_name = 'writing_style_custom'"),
        )
        // v2：旧消息表退役，bot 行迁入 service_messages。
        assertEquals(
            0L,
            count("information_schema.tables WHERE table_schema = CURRENT_SCHEMA AND table_name = 'messages'"),
            "v2 必须删除旧明文 messages 表",
        )
        assertEquals(1L, count("service_messages WHERE id = 'legacy_bot_msg'"), "v2 必须把 bot 行迁入 service_messages")
        // v3：1:1 会话补出 direct_chat_pairs 映射。
        assertEquals(
            "c_direct",
            scalar("SELECT chat_id FROM direct_chat_pairs WHERE pair_key = 'u_a:u_b'"),
            "v3 必须按排序后的 pair_key 回填 direct_chat_pairs",
        )
        // v4：信令新列落默认值。
        assertEquals("0", scalar("SELECT epoch FROM signaling_messages WHERE id = 'sig_v4'"))
        assertEquals("0", scalar("SELECT seq_no FROM signaling_messages WHERE id = 'sig_v4'"))
        assertEquals("", scalar("SELECT idempotency_key FROM signaling_messages WHERE id = 'sig_v4'"))
        // v5：缺设备行的密钥补出 CONFIRMED 设备行。
        assertEquals(
            "CONFIRMED",
            scalar("SELECT status FROM signal_devices WHERE user_id = 'u_a' AND device_id = 3"),
            "v5 必须为只有密钥的设备补出 CONFIRMED 行",
        )
        // v6：watermarks 表存在且可写（主键 + 外键）。
        exec("INSERT INTO signaling_watermarks (from_user_id, call_id, max_epoch, max_sequence, updated_at) VALUES ('u_a', 'call_v6', 2, 9, $now)")
        assertEquals("9", scalar("SELECT max_sequence FROM signaling_watermarks WHERE from_user_id = 'u_a' AND call_id = 'call_v6'"))
        // v7：老会话补列并回默认 0。
        assertEquals("0", scalar("SELECT identity_mismatch_count FROM auth_sessions WHERE id = 'sess_v7'"))
        // v8：member_limit 可空列存在。
        assertEquals(
            1L,
            count("information_schema.columns WHERE table_schema = CURRENT_SCHEMA AND table_name = 'chats' AND column_name = 'member_limit'"),
            "v8 必须给 chats 补 member_limit 列",
        )
    }
}
