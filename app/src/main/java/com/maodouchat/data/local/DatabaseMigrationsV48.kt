package com.maodouchat.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v48 → v49：发送幂等台账落库，按账号 + idempotencyKey 唯一。 */
internal object DatabaseMigrationsV48 {

    val MIGRATION_48_49 = object : Migration(48, 49) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS send_idempotency (
                    ownerUserId TEXT NOT NULL,
                    idempotencyKey TEXT NOT NULL,
                    localMessageId TEXT NOT NULL,
                    conversationId TEXT NOT NULL,
                    body TEXT NOT NULL,
                    type TEXT NOT NULL,
                    createdAt INTEGER NOT NULL,
                    PRIMARY KEY(ownerUserId, idempotencyKey)
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_send_idempotency_ownerUserId_createdAt " +
                    "ON send_idempotency(ownerUserId, createdAt)",
            )
        }
    }
}
