package com.maodouchat.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v47 → v48：待发送已读回执水印独立落库，与本地 READ 投影解耦。 */
internal object DatabaseMigrationsV47 {

    val MIGRATION_47_48 = object : Migration(47, 48) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS pending_read_receipts (
                    ownerUserId TEXT NOT NULL,
                    chatId TEXT NOT NULL,
                    watermarkMessageId TEXT NOT NULL,
                    watermarkTimestamp INTEGER NOT NULL,
                    groupRevision INTEGER,
                    updatedAt INTEGER NOT NULL,
                    PRIMARY KEY(ownerUserId, chatId)
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_pending_read_receipts_ownerUserId " +
                    "ON pending_read_receipts(ownerUserId)"
            )
        }
    }
}
