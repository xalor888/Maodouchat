package com.maodouchat.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v44 → v45：待审批卡落库；审计表补拒绝/过期原因。 */
internal object DatabaseMigrationsV45 {

    val MIGRATION_44_45 = object : Migration(44, 45) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS agent_pending_approvals (
                    id TEXT NOT NULL,
                    ownerUserId TEXT NOT NULL,
                    sessionId TEXT NOT NULL,
                    toolName TEXT NOT NULL,
                    argsJson TEXT NOT NULL,
                    createdAt INTEGER NOT NULL,
                    expiresAt INTEGER NOT NULL,
                    PRIMARY KEY(ownerUserId, id)
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_agent_pending_approvals_ownerUserId " +
                    "ON agent_pending_approvals(ownerUserId)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_agent_pending_approvals_ownerUserId_sessionId " +
                    "ON agent_pending_approvals(ownerUserId, sessionId)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_agent_pending_approvals_ownerUserId_expiresAt " +
                    "ON agent_pending_approvals(ownerUserId, expiresAt)"
            )
            db.execSQL("ALTER TABLE agent_tool_audit ADD COLUMN reason TEXT")
        }
    }
}
