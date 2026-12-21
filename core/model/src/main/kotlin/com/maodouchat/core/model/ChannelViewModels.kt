package com.maodouchat.core.model

import kotlinx.serialization.Serializable

/** 频道消息阅读数统计响应（POST/GET /api/channels/{chatId}/messages/{messageId}/views）。 */
@Serializable
data class ChannelViewCountDto(
    val ok: Boolean = false,
    val count: Long = 0L,
)
