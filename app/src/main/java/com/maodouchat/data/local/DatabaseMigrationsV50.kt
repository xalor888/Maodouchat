package com.maodouchat.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v50 → v51：messaging_v2_inbox HoL 分区复合索引。
 *
 * 匹配 MessagingV2InboxDao.nextProcessableInbox 的 NOT EXISTS 分区键：
 * (ownerUserId, deviceId, conversationId, senderUserId, senderDeviceId, state, sequence)，
 * 避免信箱积压时相关子查询退化为大范围扫描。
 */
internal object DatabaseMigrationsV50 {

    val MIGRATION_50_51 = object : Migration(50, 51) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS " +
                    "index_messaging_v2_inbox_ownerUserId_deviceId_conversationId_senderUserId_senderDeviceId_state_sequence " +
                    "ON messaging_v2_inbox(ownerUserId, deviceId, conversationId, senderUserId, senderDeviceId, state, sequence)",
            )
        }
    }
}
