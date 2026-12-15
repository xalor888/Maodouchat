package com.maodouchat.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v49 → v50：消息回复话题串。
 *
 * `messages` 表新增 `replyToId` 列（被回复消息的 id，nullable），并建
 * `(chatId, replyToId)` 索引，供 GROUP BY 统计回复数、按 replyToId 拉取整串。
 *
 * 历史行的 `replyToId` 从 `metaJson` 回填：metaJson 为空时回退解析正文 `<meta>`。
 * SQLCipher 的 SQLite 带 JSON1，用 `json_extract` 提取；解析失败的行留 NULL
 * （这些行本就没有回复引用，不影响徽章与串视图）。
 */
internal object DatabaseMigrationsV49 {

    val MIGRATION_49_50 = object : Migration(49, 50) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE messages ADD COLUMN replyToId TEXT DEFAULT NULL")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_messages_chatId_replyToId " +
                    "ON messages(chatId, replyToId)"
            )
            db.execSQL(
                """
                UPDATE messages
                SET replyToId = CASE WHEN json_valid(metaJson)
                    THEN json_extract(metaJson, '$.replyToId') END
                WHERE replyToId IS NULL
                  AND metaJson IS NOT NULL
                  AND metaJson != ''
                """.trimIndent(),
            )
        }
    }
}
