package com.maodouchat.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

// 迁移簇：v35→v40 的版本迁移，从 DatabaseMigrations 纯搬移。
internal object DatabaseMigrationsRecent {
    val MIGRATION_35_36 = object : Migration(35, 36) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE messaging_v2_receipts ADD COLUMN playedAt INTEGER")
        }
    }

    val MIGRATION_36_37 = object : Migration(36, 37) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS scheduled_messages (
                    id TEXT NOT NULL PRIMARY KEY,
                    ownerUserId TEXT NOT NULL,
                    chatId TEXT NOT NULL,
                    peerUserId TEXT NOT NULL,
                    text TEXT NOT NULL,
                    sendAtMillis INTEGER NOT NULL,
                    createdAtMillis INTEGER NOT NULL,
                    isGroup INTEGER NOT NULL,
                    status TEXT NOT NULL,
                    attempt INTEGER NOT NULL,
                    repeatIntervalMs INTEGER NOT NULL,
                    repeatCount INTEGER NOT NULL,
                    occurrencesSent INTEGER NOT NULL,
                    weekdaysOnly INTEGER NOT NULL,
                    timeZoneId TEXT NOT NULL,
                    idempotencyKey TEXT NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_scheduled_messages_ownerUserId ON scheduled_messages(ownerUserId)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_scheduled_messages_chatId ON scheduled_messages(chatId)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_scheduled_messages_sendAtMillis ON scheduled_messages(sendAtMillis)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_scheduled_messages_idempotencyKey ON scheduled_messages(idempotencyKey)")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_scheduled_messages_ownerUserId_chatId " +
                    "ON scheduled_messages(ownerUserId, chatId)",
            )

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS message_reminders (
                    id TEXT NOT NULL PRIMARY KEY,
                    ownerUserId TEXT NOT NULL,
                    chatId TEXT NOT NULL,
                    messageId TEXT NOT NULL,
                    messagePreview TEXT NOT NULL,
                    remindAtMillis INTEGER NOT NULL,
                    createdAtMillis INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_message_reminders_ownerUserId ON message_reminders(ownerUserId)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_message_reminders_chatId ON message_reminders(chatId)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_message_reminders_remindAtMillis ON message_reminders(remindAtMillis)")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_message_reminders_ownerUserId_chatId " +
                    "ON message_reminders(ownerUserId, chatId)",
            )
        }
    }

    val MIGRATION_37_38 = object : Migration(37, 38) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS archive_suggestion_dismissals (
                    ownerUserId TEXT NOT NULL,
                    chatId TEXT NOT NULL,
                    dismissedAtMillis INTEGER NOT NULL,
                    PRIMARY KEY(ownerUserId, chatId)
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_archive_suggestion_dismissals_ownerUserId ON archive_suggestion_dismissals(ownerUserId)")
        }
    }

    val MIGRATION_38_39 = object : Migration(38, 39) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS voice_played (
                    ownerUserId TEXT NOT NULL,
                    messageId TEXT NOT NULL,
                    playedAtMillis INTEGER NOT NULL,
                    PRIMARY KEY(ownerUserId, messageId)
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_voice_played_ownerUserId ON voice_played(ownerUserId)")
        }
    }

    val MIGRATION_39_40 = object : Migration(39, 40) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS notification_center_items (
                    ownerUserId TEXT NOT NULL,
                    id TEXT NOT NULL,
                    type TEXT NOT NULL,
                    mergeKey TEXT NOT NULL,
                    title TEXT NOT NULL,
                    subtitle TEXT,
                    preview TEXT,
                    deeplink TEXT,
                    extraJson TEXT NOT NULL,
                    read INTEGER NOT NULL,
                    count INTEGER NOT NULL,
                    createdAt INTEGER NOT NULL,
                    updatedAt INTEGER NOT NULL,
                    PRIMARY KEY(ownerUserId, id)
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_notification_center_items_ownerUserId ON notification_center_items(ownerUserId)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_notification_center_items_ownerUserId_updatedAt ON notification_center_items(ownerUserId, updatedAt)")
        }
    }

    val MIGRATION_40_41 = object : Migration(40, 41) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS local_ai_providers (
                    ownerUserId TEXT NOT NULL,
                    id TEXT NOT NULL,
                    name TEXT NOT NULL,
                    baseUrl TEXT NOT NULL,
                    apiKey TEXT NOT NULL,
                    model TEXT NOT NULL,
                    protocol TEXT NOT NULL,
                    anthropicVersion TEXT NOT NULL,
                    organization TEXT NOT NULL,
                    extraHeadersJson TEXT NOT NULL,
                    temperature REAL,
                    topP REAL,
                    maxTokens INTEGER NOT NULL,
                    contextWindowTokens INTEGER NOT NULL,
                    historyMessageLimit INTEGER NOT NULL,
                    timeoutSeconds INTEGER NOT NULL,
                    stream INTEGER NOT NULL,
                    supportsVision INTEGER NOT NULL,
                    sortOrder INTEGER NOT NULL,
                    PRIMARY KEY(ownerUserId, id)
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_local_ai_providers_ownerUserId ON local_ai_providers(ownerUserId)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS agent_sessions (
                    ownerUserId TEXT NOT NULL,
                    id TEXT NOT NULL,
                    title TEXT NOT NULL,
                    createdAt INTEGER NOT NULL,
                    messagesJson TEXT NOT NULL,
                    sortOrder INTEGER NOT NULL,
                    PRIMARY KEY(ownerUserId, id)
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_sessions_ownerUserId ON agent_sessions(ownerUserId)")
        }
    }

    val MIGRATION_41_42 = object : Migration(41, 42) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // V2 消息正文已剥离 <meta>，元数据只能靠该列跨进程/重启保留。
            db.execSQL("ALTER TABLE messages ADD COLUMN metaJson TEXT NOT NULL DEFAULT ''")
        }
    }

    /**
     * 副作用工具回执台账：AI 会话被系统杀掉后重启，靠它判断某个工具是否已经执行过，
     * 避免 `send_text_message` 这种动作再发一遍。
     */
    val MIGRATION_42_43 = object : Migration(42, 43) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS agent_tool_receipts (
                    ownerUserId TEXT NOT NULL,
                    turnKey TEXT NOT NULL,
                    fingerprint TEXT NOT NULL,
                    callId TEXT NOT NULL,
                    toolName TEXT NOT NULL,
                    argumentsJson TEXT NOT NULL,
                    result TEXT NOT NULL,
                    state TEXT NOT NULL,
                    executedAt INTEGER NOT NULL,
                    PRIMARY KEY(ownerUserId, turnKey, fingerprint)
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_tool_receipts_ownerUserId ON agent_tool_receipts(ownerUserId)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_tool_receipts_ownerUserId_turnKey ON agent_tool_receipts(ownerUserId, turnKey)")
        }
    }

    // v47：AI 会话列表需要按最近消息排序（updatedAt），以及不破坏自动标题的重命名列。
    // 原分支占的是 v42→v43；main 的 v43 已被工具回执台账占用，合流时顺延到 v46→v47。
    val MIGRATION_46_47 = object : Migration(46, 47) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE agent_sessions ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE agent_sessions ADD COLUMN titleOverride TEXT NOT NULL DEFAULT ''")
            db.execSQL("UPDATE agent_sessions SET updatedAt = createdAt WHERE updatedAt = 0")
        }
    }

}
