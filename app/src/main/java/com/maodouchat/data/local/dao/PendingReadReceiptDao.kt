package com.maodouchat.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.maodouchat.data.local.entity.PendingReadReceiptEntity

@Dao
interface PendingReadReceiptDao {
    @Query(
        """
        SELECT * FROM pending_read_receipts
        WHERE ownerUserId = :ownerUserId AND chatId = :chatId
        LIMIT 1
        """,
    )
    suspend fun get(ownerUserId: String, chatId: String): PendingReadReceiptEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(receipt: PendingReadReceiptEntity)

    @Query(
        """
        DELETE FROM pending_read_receipts
        WHERE ownerUserId = :ownerUserId AND chatId = :chatId
          AND watermarkMessageId = :watermarkMessageId
        """,
    )
    suspend fun clearIfMatches(
        ownerUserId: String,
        chatId: String,
        watermarkMessageId: String,
    ): Int
}
