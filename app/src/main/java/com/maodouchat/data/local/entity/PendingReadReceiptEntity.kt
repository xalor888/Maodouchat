package com.maodouchat.data.local.entity

import androidx.room.Entity
import androidx.room.Index

/**
 * 待发送的已读回执水印，按账号与会话隔离。
 *
 * 与消息表的 READ 投影解耦：消息已本地标已读不代表回执已入队，
 * 入队失败后这一行保留，下一次进入会话或时间线更新时重试。
 */
@Entity(
    tableName = "pending_read_receipts",
    primaryKeys = ["ownerUserId", "chatId"],
    indices = [Index(value = ["ownerUserId"])],
)
data class PendingReadReceiptEntity(
    val ownerUserId: String,
    val chatId: String,
    val watermarkMessageId: String,
    val watermarkTimestamp: Long,
    val groupRevision: Long?,
    val updatedAt: Long = System.currentTimeMillis(),
)
