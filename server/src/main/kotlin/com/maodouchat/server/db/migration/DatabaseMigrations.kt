package com.maodouchat.server.db.migration

import com.maodouchat.server.db.addSignalingEpochSequenceColumns
import com.maodouchat.server.db.addAuthSessionIdentityMismatchCountColumn
import com.maodouchat.server.db.addChatChannelUsernameColumn
import com.maodouchat.server.db.addChatFolderRuleColumns
import com.maodouchat.server.db.addChatMemberLimitColumn
import com.maodouchat.server.db.applyBaselineSchemaMigration
import com.maodouchat.server.db.backfillDirectChatPairs
import com.maodouchat.server.db.backfillMissingSignalDevices
import com.maodouchat.server.db.backfillSignalDeviceConfirmation
import com.maodouchat.server.db.backfillSignalKeyDeviceIds
import com.maodouchat.server.db.retireLegacyMessagingTables
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction

/** Explicit entry point for startup/deployment orchestration after Exposed connects to the database. */
fun runDatabaseMigrations(): List<Int> = MigrationRunner(DatabaseMigrations.all).run()

/**
 * 就绪探针，最新已应用迁移版本。
 * 表不存在（测试/直接建表环境）或为空时返回 null，由调用方按「未走迁移」判定。
 */
fun appliedMigrationVersion(): Int? = runCatching {
    transaction {
        TransactionManager.current().exec(
            "SELECT version FROM schema_migrations"
        ) { rs ->
            buildList {
                while (rs.next()) add(rs.getInt(1))
            }
        }.orEmpty().maxOrNull()
    }
}.getOrNull()

/** 就绪探针，期望的最新迁移版本。 */
fun expectedMigrationVersion(): Int = DatabaseMigrations.all.last().version

internal object DatabaseMigrations {
    val all: List<DatabaseMigration> = listOf(
        object : DatabaseMigration {
            override val version = 1
            override val description = "Baseline schema and historical corrective changes"

            override fun apply() {
                applyBaselineSchemaMigration()
            }
        },
        object : DatabaseMigration {
            override val version = 2
            override val description = "Retire legacy plaintext messaging tables after human-data guard"

            override fun apply() {
                retireLegacyMessagingTables()
            }
        },
        object : DatabaseMigration {
            override val version = 3
            override val description = "Backfill direct_chat_pairs mapping for existing 1:1 chats"

            override fun apply() {
                backfillDirectChatPairs()
            }
        },
        object : DatabaseMigration {
            override val version = 4
            override val description = "Add signaling epoch/seq_no/idempotency_key columns"

            override fun apply() {
                addSignalingEpochSequenceColumns()
            }
        },
        object : DatabaseMigration {
            override val version = 5
            override val description = "Backfill signal device_id/status and missing signal_devices rows"

            override fun apply() {
                backfillSignalKeyDeviceIds()
                backfillSignalDeviceConfirmation()
                backfillMissingSignalDevices()
            }
        },
        object : DatabaseMigration {
            override val version = 6
            override val description = "Add signaling_watermarks so monotonic admission survives queue consumption"

            override fun apply() {
                // 用裸 SQL 而不是 SchemaUtils：MigrationRunner 把整个 run 放在一个事务里，
                // SchemaUtils 的 DDL 会绕过这个事务提前提交，导致 v99 失败时版本表留下 v6。
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS signaling_watermarks (
                        from_user_id VARCHAR(50) NOT NULL,
                        call_id VARCHAR(100) NOT NULL,
                        max_epoch BIGINT NOT NULL DEFAULT 0,
                        max_sequence BIGINT NOT NULL DEFAULT 0,
                        updated_at BIGINT NOT NULL,
                        CONSTRAINT pk_signaling_watermarks PRIMARY KEY (from_user_id, call_id),
                        CONSTRAINT fk_signaling_watermarks_from_user
                            FOREIGN KEY (from_user_id) REFERENCES users(id)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_signaling_watermarks_updated " +
                        "ON signaling_watermarks (updated_at)"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 7
            override val description = "Add auth_sessions.identity_mismatch_count for identity mismatch escalation"

            override fun apply() {
                // 既有库不会重跑 v1，因此给 auth_sessions 加新列必须走版本化迁移
                // （否则线上既有库缺列 → 每次成功的密钥包上传都会撞 SQL 错误）。
                addAuthSessionIdentityMismatchCountColumn()
            }
        },
        object : DatabaseMigration {
            override val version = 8
            override val description = "Add chats.member_limit for per-group member caps"

            override fun apply() {
                // 既有群聊 NULL = 继续使用全局 max_group_size；新实例由 Chats 表定义直接建列。
                addChatMemberLimitColumn()
            }
        },
        object : DatabaseMigration {
            override val version = 9
            override val description = "Add ai_user_settings for non-secret AI settings sync"

            override fun apply() {
                // 裸 SQL：MigrationRunner 把整个 run 放在一个事务里，SchemaUtils 的 DDL
                // 会绕过事务提前提交。新实例仍由 AiUserSettings 表定义直接建表。
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS ai_user_settings (
                        user_id VARCHAR(50) NOT NULL,
                        model VARCHAR(200) NOT NULL DEFAULT '',
                        temperature DOUBLE PRECISION NULL,
                        top_p DOUBLE PRECISION NULL,
                        max_tokens INTEGER NOT NULL DEFAULT 4096,
                        system_prompt TEXT NOT NULL DEFAULT '',
                        updated_at BIGINT NOT NULL DEFAULT 0,
                        CONSTRAINT pk_ai_user_settings PRIMARY KEY (user_id)
                    )
                    """.trimIndent()
                )
            }
        },
        object : DatabaseMigration {
            override val version = 10
            override val description = "Scope signaling watermarks by recipient (from_user_id, call_id, to_user_id)"

            override fun apply() {
                // 新库由 v1 的基线表定义直接带 to_user_id 与三列主键；旧库（v6 建的两列主键）才需要重建主键。
                // 极简夹具库可能只有 schema_migrations 而没有 signaling_watermarks（表由 v1 基线建），此时无事可做。
                val hasTable = TransactionManager.current().exec(
                    "SELECT COUNT(*) FROM information_schema.tables " +
                        "WHERE table_schema = CURRENT_SCHEMA " +
                        "AND LOWER(table_name) = 'signaling_watermarks'",
                ) { rs ->
                    rs.next()
                    rs.getInt(1)
                } ?: 0
                if (hasTable == 0) return
                val hasColumn = TransactionManager.current().exec(
                    "SELECT COUNT(*) FROM information_schema.columns " +
                        "WHERE table_schema = CURRENT_SCHEMA " +
                        "AND LOWER(table_name) = 'signaling_watermarks' " +
                        "AND LOWER(column_name) = 'to_user_id'",
                ) { rs ->
                    rs.next()
                    rs.getInt(1)
                } ?: 0
                if (hasColumn > 0) return
                // 保留旧行（to_user_id 默认空串，不再匹配任何真实收件人，随 TTL 清扫），避免升级期间丢审计数据。
                TransactionManager.current().exec(
                    "ALTER TABLE signaling_watermarks DROP CONSTRAINT pk_signaling_watermarks"
                )
                TransactionManager.current().exec(
                    "ALTER TABLE signaling_watermarks ADD COLUMN to_user_id VARCHAR(50) NOT NULL DEFAULT ''"
                )
                TransactionManager.current().exec(
                    "ALTER TABLE signaling_watermarks ADD CONSTRAINT pk_signaling_watermarks " +
                        "PRIMARY KEY (from_user_id, call_id, to_user_id)"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 11
            override val description = "Add account_deletion_jobs for retryable account deletion cleanup"

            override fun apply() {
                // 新库由 v1 基线建表时已包含该表（createSchemaTables），这里只给既有库补表。
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS account_deletion_jobs (
                        user_id VARCHAR(50) NOT NULL,
                        deleted_at BIGINT NOT NULL,
                        payload TEXT NOT NULL,
                        status VARCHAR(20) NOT NULL DEFAULT 'pending',
                        attempts INTEGER NOT NULL DEFAULT 0,
                        last_error TEXT NULL,
                        next_attempt_at BIGINT NOT NULL,
                        created_at BIGINT NOT NULL,
                        updated_at BIGINT NOT NULL,
                        CONSTRAINT pk_account_deletion_jobs PRIMARY KEY (user_id)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_account_deletion_jobs_due " +
                        "ON account_deletion_jobs (status, next_attempt_at)"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 12
            override val description = "Add chats.channel_username column and unique index for public channel discovery"

            override fun apply() {
                addChatChannelUsernameColumn()
            }
        },
        object : DatabaseMigration {
            override val version = 13
            override val description = "Add presence_exceptions for Telegram-style online visibility exceptions"

            override fun apply() {
                // 裸 SQL：MigrationRunner 把整个 run 放在一个事务里，SchemaUtils 的 DDL
                // 会绕过事务提前提交。新库由 v1 基线建表时已包含该表（createSchemaTables），这里只给既有库补表。
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS presence_exceptions (
                        owner_id VARCHAR(50) NOT NULL,
                        target_id VARCHAR(50) NOT NULL,
                        kind VARCHAR(10) NOT NULL,
                        updated_at BIGINT NOT NULL,
                        CONSTRAINT pk_presence_exceptions PRIMARY KEY (owner_id, target_id)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_presence_exceptions_owner " +
                        "ON presence_exceptions (owner_id)"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 14
            override val description = "Add channel_message_views for deduplicated channel message view counts"

            override fun apply() {
                // 裸 SQL：MigrationRunner 把整个 run 放在一个事务里，SchemaUtils 的 DDL
                // 会绕过事务提前提交。新库由 v1 基线建表时已包含该表（createSchemaTables），这里只给既有库补表。
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS channel_message_views (
                        chat_id VARCHAR(50) NOT NULL,
                        message_id VARCHAR(100) NOT NULL,
                        viewer_id VARCHAR(50) NOT NULL,
                        viewed_at BIGINT NOT NULL,
                        CONSTRAINT pk_channel_message_views PRIMARY KEY (chat_id, message_id, viewer_id)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_channel_message_views_chat_message " +
                        "ON channel_message_views (chat_id, message_id)"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 15
            override val description = "Add oidc_login_states and oauth_identities for OIDC login and identity linking"

            override fun apply() {
                // 裸 SQL：MigrationRunner 把整个 run 放在一个事务里，SchemaUtils 的 DDL
                // 会绕过事务提前提交。新库由 v1 基线建表时已包含这两张表（createSchemaTables），这里只给既有库补表。
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS oidc_login_states (
                        state_hash VARCHAR(64) NOT NULL,
                        code_verifier_enc TEXT NOT NULL,
                        nonce_hash VARCHAR(64) NOT NULL,
                        mode VARCHAR(16) NOT NULL,
                        link_user_id VARCHAR(50) NULL,
                        redirect_to VARCHAR(512) NULL,
                        created_at BIGINT NOT NULL,
                        expires_at BIGINT NOT NULL,
                        CONSTRAINT pk_oidc_login_states PRIMARY KEY (state_hash)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_oidc_login_states_expires_at " +
                        "ON oidc_login_states (expires_at)"
                )
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS oauth_identities (
                        provider VARCHAR(64) NOT NULL,
                        subject VARCHAR(255) NOT NULL,
                        user_id VARCHAR(50) NOT NULL,
                        email VARCHAR(255) NULL,
                        created_at BIGINT NOT NULL,
                        CONSTRAINT pk_oauth_identities PRIMARY KEY (provider, subject),
                        CONSTRAINT uq_oauth_identities_provider_user UNIQUE (provider, user_id)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_oauth_identities_user_id " +
                        "ON oauth_identities (user_id)"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 16
            override val description = "Add oidc_exchange_codes for single-use OIDC callback exchange codes"

            override fun apply() {
                // 裸 SQL：MigrationRunner 把整个 run 放在一个事务里，SchemaUtils 的 DDL
                // 会绕过事务提前提交。新库由 v1 基线建表时已包含该表（createSchemaTables），这里只给既有库补表。
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS oidc_exchange_codes (
                        code_hash VARCHAR(64) NOT NULL,
                        user_id VARCHAR(50) NOT NULL,
                        created_at BIGINT NOT NULL,
                        expires_at BIGINT NOT NULL,
                        CONSTRAINT pk_oidc_exchange_codes PRIMARY KEY (code_hash)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_oidc_exchange_codes_expires_at " +
                        "ON oidc_exchange_codes (expires_at)"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 17
            override val description = "Add user_sync_points and user_events for unified per-user sync cursor"

            override fun apply() {
                // 裸 SQL：MigrationRunner 把整个 run 放在一个事务里，SchemaUtils 的 DDL
                // 会绕过事务提前提交。新库由 v1 基线建表时已包含这两张表（createSchemaTables），这里只给既有库补表。
                // 使用 GENERATED BY DEFAULT AS IDENTITY 兼容 H2 2.x（默认与 PostgreSQL 模式）及 PostgreSQL 10+。
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS user_sync_points (
                        user_id VARCHAR(50) NOT NULL,
                        device_id INTEGER NOT NULL,
                        pts BIGINT NOT NULL DEFAULT 0,
                        updated_at BIGINT NOT NULL,
                        CONSTRAINT pk_user_sync_points PRIMARY KEY (user_id, device_id)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS user_events (
                        id BIGINT GENERATED BY DEFAULT AS IDENTITY NOT NULL,
                        user_id VARCHAR(50) NOT NULL,
                        kind VARCHAR(32) NOT NULL,
                        conversation_id VARCHAR(50) NULL,
                        payload_ref VARCHAR(100) NULL,
                        created_at BIGINT NOT NULL,
                        CONSTRAINT pk_user_events PRIMARY KEY (id)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_user_events_user_id_id " +
                        "ON user_events (user_id, id)"
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_user_events_user_conversation_id " +
                        "ON user_events (user_id, conversation_id, id)"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 18
            override val description = "Add created_at index on user_events for retention purge"

            override fun apply() {
                // 裸 SQL：MigrationRunner 把整个 run 放在一个事务里，SchemaUtils 的 DDL
                // 会绕过事务提前提交。新库由 v1 基线建表时已包含该索引（UserEvents.init），这里只给既有库补索引。
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_user_events_created_at " +
                        "ON user_events (created_at, id)"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 19
            override val description = "Add channel_discussion_links for channel-to-discussion-group binding"

            override fun apply() {
                // 裸 SQL：MigrationRunner 把整个 run 放在一个事务里，SchemaUtils 的 DDL
                // 会绕过事务提前提交。新库由 Exposed 建表（createSchemaTables），这里只补既有库。
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS channel_discussion_links (
                        channel_id VARCHAR(50) NOT NULL,
                        group_id VARCHAR(50) NOT NULL,
                        bound_by VARCHAR(50) NOT NULL,
                        bound_at BIGINT NOT NULL,
                        CONSTRAINT pk_channel_discussion_links PRIMARY KEY (channel_id)
                    )
                    """.trimIndent()
                )
            }
        },
        object : DatabaseMigration {
            override val version = 20
            override val description = "Add channel_post_comments for independent channel post comment storage"

            override fun apply() {
                // 裸 SQL：MigrationRunner 把整个 run 放在一个事务里，SchemaUtils 的 DDL
                // 会绕过事务提前提交。新库由 Exposed 建表（createSchemaTables），这里只补既有库。
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS channel_post_comments (
                        id VARCHAR(64) NOT NULL,
                        channel_id VARCHAR(50) NOT NULL,
                        post_id VARCHAR(64) NOT NULL,
                        author_id VARCHAR(50) NOT NULL,
                        content TEXT NOT NULL,
                        created_at BIGINT NOT NULL,
                        deleted_at BIGINT NULL,
                        CONSTRAINT pk_channel_post_comments PRIMARY KEY (id)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_channel_post_comments_post_page " +
                        "ON channel_post_comments (channel_id, post_id, created_at, id)"
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_channel_post_comments_author_time " +
                        "ON channel_post_comments (author_id, created_at)"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 21
            override val description = "Add edited_at column on channel_post_comments for persisted edit timestamps"

            override fun apply() {
                // 裸 SQL：MigrationRunner 把整个 run 放在一个事务里，SchemaUtils 的 DDL
                // 会绕过事务提前提交。新库由 Exposed 建表（ChannelPostComments），v21 只补既有库。
                TransactionManager.current().exec(
                    "ALTER TABLE channel_post_comments ADD COLUMN IF NOT EXISTS edited_at BIGINT NULL"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 22
            override val description = "Add web_app_url column on bot_apps for Mini App entry URL"

            override fun apply() {
                // 新库由 Exposed 建表（BotApps 已含 webAppUrl），v22 只补既有库。
                // 与 v10 同样的守卫：极简夹具库（只建了 auth_sessions / signaling_watermarks 等）
                // 没有 bot_apps，直接 ALTER 会抛 "Table BOT_APPS not found"。表不存在 = 无事可做
                //（真库的 bot_apps 由 v1 基线建，必然存在）。
                val hasTable = TransactionManager.current().exec(
                    "SELECT COUNT(*) FROM information_schema.tables " +
                        "WHERE table_schema = CURRENT_SCHEMA " +
                        "AND LOWER(table_name) = 'bot_apps'",
                ) { rs ->
                    rs.next()
                    rs.getInt(1)
                } ?: 0
                if (hasTable == 0) return
                TransactionManager.current().exec(
                    "ALTER TABLE bot_apps ADD COLUMN IF NOT EXISTS web_app_url VARCHAR(500) NULL"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 23
            override val description = "Add stories, story_views, and story_close_friends tables for cross-device Stories"

            override fun apply() {
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS stories (
                        id VARCHAR(64) NOT NULL,
                        author_id VARCHAR(50) NOT NULL,
                        text TEXT NOT NULL,
                        caption VARCHAR(120) NOT NULL DEFAULT '',
                        background_preset_id VARCHAR(32) NOT NULL DEFAULT 'ocean',
                        privacy VARCHAR(20) NOT NULL DEFAULT 'CONTACTS',
                        created_at BIGINT NOT NULL,
                        expires_at BIGINT NOT NULL,
                        CONSTRAINT pk_stories PRIMARY KEY (id)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_stories_expires_created " +
                        "ON stories (expires_at, created_at, id)"
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_stories_author_expires " +
                        "ON stories (author_id, expires_at, created_at)"
                )
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS story_views (
                        story_id VARCHAR(64) NOT NULL,
                        viewer_id VARCHAR(50) NOT NULL,
                        viewed_at BIGINT NOT NULL,
                        CONSTRAINT pk_story_views PRIMARY KEY (story_id, viewer_id)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_story_views_viewer_viewed " +
                        "ON story_views (viewer_id, viewed_at)"
                )
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS story_close_friends (
                        owner_id VARCHAR(50) NOT NULL,
                        friend_id VARCHAR(50) NOT NULL,
                        updated_at BIGINT NOT NULL,
                        CONSTRAINT pk_story_close_friends PRIMARY KEY (owner_id, friend_id)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_story_close_friends_owner " +
                        "ON story_close_friends (owner_id)"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 24
            override val description = "Add chat_topics and chat_topic_messages metadata tables for group Topics sync"

            override fun apply() {
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS chat_topics (
                        id VARCHAR(64) NOT NULL,
                        chat_id VARCHAR(50) NOT NULL,
                        title VARCHAR(64) NOT NULL,
                        title_normalized VARCHAR(64) NOT NULL,
                        icon_emoji VARCHAR(32) NOT NULL DEFAULT '💬',
                        is_pinned BOOLEAN NOT NULL DEFAULT FALSE,
                        is_closed BOOLEAN NOT NULL DEFAULT FALSE,
                        created_by VARCHAR(50) NOT NULL,
                        created_at BIGINT NOT NULL,
                        updated_at BIGINT NOT NULL,
                        CONSTRAINT pk_chat_topics PRIMARY KEY (id)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE UNIQUE INDEX IF NOT EXISTS uidx_chat_topics_chat_title " +
                        "ON chat_topics (chat_id, title_normalized)"
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_chat_topics_chat_sort " +
                        "ON chat_topics (chat_id, is_pinned, updated_at, id)"
                )
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS chat_topic_messages (
                        chat_id VARCHAR(50) NOT NULL,
                        message_id VARCHAR(100) NOT NULL,
                        topic_id VARCHAR(64) NOT NULL,
                        assigned_by VARCHAR(50) NOT NULL,
                        assigned_at BIGINT NOT NULL,
                        CONSTRAINT pk_chat_topic_messages PRIMARY KEY (chat_id, message_id)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_chat_topic_messages_topic " +
                        "ON chat_topic_messages (chat_id, topic_id, assigned_at, message_id)"
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_chat_topic_messages_message " +
                        "ON chat_topic_messages (message_id)"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 25
            override val description = "Add chat_topic_read_states table for per-user topic read cursors and cross-device unread sync"

            override fun apply() {
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS chat_topic_read_states (
                        chat_id VARCHAR(50) NOT NULL,
                        topic_id VARCHAR(64) NOT NULL,
                        user_id VARCHAR(50) NOT NULL,
                        last_read_message_id VARCHAR(100) NULL,
                        last_read_timestamp BIGINT NOT NULL DEFAULT 0,
                        marked_unread BOOLEAN NOT NULL DEFAULT FALSE,
                        updated_at BIGINT NOT NULL DEFAULT 0,
                        CONSTRAINT pk_chat_topic_read_states PRIMARY KEY (chat_id, topic_id, user_id)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_chat_topic_read_states_user_chat " +
                        "ON chat_topic_read_states (user_id, chat_id)"
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_chat_topic_read_states_chat_topic " +
                        "ON chat_topic_read_states (chat_id, topic_id)"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 26
            override val description = "Add optional media columns and unique filename index on stories for image Stories"

            override fun apply() {
                val hasTable = TransactionManager.current().exec(
                    "SELECT COUNT(*) FROM information_schema.tables " +
                        "WHERE table_schema = CURRENT_SCHEMA " +
                        "AND LOWER(table_name) = 'stories'",
                ) { rs ->
                    rs.next()
                    rs.getInt(1)
                } ?: 0
                if (hasTable == 0) return
                TransactionManager.current().exec(
                    "ALTER TABLE stories ADD COLUMN IF NOT EXISTS media_type VARCHAR(16) NULL"
                )
                TransactionManager.current().exec(
                    "ALTER TABLE stories ADD COLUMN IF NOT EXISTS media_url VARCHAR(512) NULL"
                )
                TransactionManager.current().exec(
                    "ALTER TABLE stories ADD COLUMN IF NOT EXISTS media_filename VARCHAR(160) NULL"
                )
                TransactionManager.current().exec(
                    "ALTER TABLE stories ADD COLUMN IF NOT EXISTS media_width INTEGER NULL"
                )
                TransactionManager.current().exec(
                    "ALTER TABLE stories ADD COLUMN IF NOT EXISTS media_height INTEGER NULL"
                )
                TransactionManager.current().exec(
                    "CREATE UNIQUE INDEX IF NOT EXISTS uidx_stories_media_filename " +
                        "ON stories (media_filename)"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 27
            override val description = "Add story_reactions table for Story emoji reactions and cross-device sync"

            override fun apply() {
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS story_reactions (
                        story_id VARCHAR(64) NOT NULL,
                        viewer_id VARCHAR(50) NOT NULL,
                        emoji VARCHAR(16) NOT NULL,
                        reacted_at BIGINT NOT NULL,
                        CONSTRAINT pk_story_reactions PRIMARY KEY (story_id, viewer_id)
                    )
                    """.trimIndent()
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_story_reactions_story_reacted " +
                        "ON story_reactions (story_id, reacted_at, viewer_id)"
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_story_reactions_viewer_reacted " +
                        "ON story_reactions (viewer_id, reacted_at)"
                )
            }
        },
        object : DatabaseMigration {
            override val version = 28
            override val description = "Add rule_json and rule_updated_at columns on chat_folders for cross-device rule sync"

            override fun apply() {
                addChatFolderRuleColumns()
            }
        },
        object : DatabaseMigration {
            override val version = 29
            override val description = "Add channel_publisher_settings table for cross-device per-user channel signature sync"

            override fun apply() {
                TransactionManager.current().exec(
                    """
                    CREATE TABLE IF NOT EXISTS channel_publisher_settings (
                        channel_id VARCHAR(50) NOT NULL,
                        user_id VARCHAR(50) NOT NULL,
                        sign_messages BOOLEAN NOT NULL DEFAULT FALSE,
                        include_custom_title BOOLEAN NOT NULL DEFAULT TRUE,
                        version BIGINT NOT NULL DEFAULT 0,
                        updated_at BIGINT NOT NULL DEFAULT 0,
                        CONSTRAINT pk_channel_publisher_settings PRIMARY KEY (channel_id, user_id)
                    )
                    """.trimIndent(),
                )
                TransactionManager.current().exec(
                    "CREATE INDEX IF NOT EXISTS idx_channel_publisher_settings_user_updated " +
                        "ON channel_publisher_settings (user_id, updated_at)",
                )
            }
        },
        object : DatabaseMigration {
            override val version = 30
            override val description = "Add optional media_duration_ms column on stories for voice Stories"

            override fun apply() {
                val hasTable = TransactionManager.current().exec(
                    "SELECT COUNT(*) FROM information_schema.tables " +
                        "WHERE table_schema = CURRENT_SCHEMA " +
                        "AND LOWER(table_name) = 'stories'",
                ) { rs ->
                    rs.next()
                    rs.getInt(1)
                } ?: 0
                if (hasTable == 0) return
                TransactionManager.current().exec(
                    "ALTER TABLE stories ADD COLUMN IF NOT EXISTS media_duration_ms BIGINT NULL",
                )
            }
        },
    )
}
