package com.maodouchat.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.maodouchat.data.local.entity.SendIdempotencyEntity

@Dao
interface SendIdempotencyDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(row: SendIdempotencyEntity): Long

    @Query(
        """
        SELECT * FROM send_idempotency
        WHERE ownerUserId = :ownerUserId AND idempotencyKey = :idempotencyKey
        LIMIT 1
        """,
    )
    suspend fun get(ownerUserId: String, idempotencyKey: String): SendIdempotencyEntity?

    @Query(
        """
        DELETE FROM send_idempotency
        WHERE ownerUserId = :ownerUserId AND idempotencyKey = :idempotencyKey
        """,
    )
    suspend fun release(ownerUserId: String, idempotencyKey: String): Int

    @Query(
        """
        DELETE FROM send_idempotency
        WHERE ownerUserId = :ownerUserId
          AND idempotencyKey NOT IN (
            SELECT idempotencyKey FROM send_idempotency
            WHERE ownerUserId = :ownerUserId
            ORDER BY createdAt DESC
            LIMIT :keep
          )
        """,
    )
    suspend fun prune(ownerUserId: String, keep: Int): Int
}
