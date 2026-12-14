package com.maodouchat.data.local.entity

import androidx.room.Entity
import androidx.room.Index

/** 发送幂等台账：`(ownerUserId, idempotencyKey)` 唯一，原子 claim 消除 TOCTOU。 */
@Entity(
    tableName = "send_idempotency",
    primaryKeys = ["ownerUserId", "idempotencyKey"],
    indices = [Index(value = ["ownerUserId", "createdAt"])],
)
data class SendIdempotencyEntity(
    val ownerUserId: String,
    val idempotencyKey: String,
    val localMessageId: String,
    val conversationId: String,
    val body: String,
    val type: String,
    val createdAt: Long,
)
