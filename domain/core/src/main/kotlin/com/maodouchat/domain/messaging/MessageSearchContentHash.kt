package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageType

/** 搜索文档内容哈希与可索引类型（原 app 侧 MessageSearchRepository 私有逻辑，逐字平移）。 */
object MessageSearchContentHash {

    // 可建索引的消息类型；SYSTEM/REVOKED/SK_DIST 不进索引。
    val SEARCHABLE_TYPES = setOf(
        MessageType.TEXT,
        MessageType.MARKDOWN,
        MessageType.VOICE,
        MessageType.LOCATION,
        MessageType.NUDGE,
        MessageType.IMAGE,
        MessageType.GIF,
        MessageType.STICKER,
        MessageType.VIDEO,
        MessageType.FILE
    )

    fun contentHash(chatId: String, senderId: String, timestamp: Long, text: String): String {
        val bytes = "$chatId\u0000$senderId\u0000$timestamp\u0000$text".toByteArray(Charsets.UTF_8)
        return bytes.sha256Hex()
    }
}
