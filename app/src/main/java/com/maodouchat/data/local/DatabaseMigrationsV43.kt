package com.maodouchat.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v42 → v43：AI 工具读审计表（只存元数据，不存正文）。 */
internal object DatabaseMigrationsV43 {

    val MIGRATION_42_43 = object : Migration(42, 43) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS agent_tool_audit (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    ownerUserId TEXT NOT NULL,
                    toolName TEXT NOT NULL,
                    chatId TEXT,
                    resultCount INTEGER NOT NULL,
                    createdAt INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_tool_audit_ownerUserId ON agent_tool_audit(ownerUserId)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_tool_audit_chatId ON agent_tool_audit(chatId)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_tool_audit_createdAt ON agent_tool_audit(createdAt)")
        }
    }

    /** v43 → v44：审计行补 AI 会话归属，删除会话时可级联清理。 */
    val MIGRATION_43_44 = object : Migration(43, 44) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE agent_tool_audit ADD COLUMN sessionId TEXT")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_tool_audit_sessionId ON agent_tool_audit(sessionId)")
        }
    }
}
