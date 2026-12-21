package com.maodouchat.core.realtime

import kotlinx.serialization.Serializable

/**
 * 统一用户事件类型常量（与服务端 `com.maodouchat.server.repository.UserEventKind` 逐字对齐）。
 */
object SyncEventKind {
    const val MESSAGE = "MESSAGE"
    const val GROUP_MESSAGE = "GROUP_MESSAGE"
    const val PRESENCE = "PRESENCE"
    const val CONVERSATION = "CONVERSATION"
}

/**
 * 统一用户事件流单条事件指针（对应服务端 `UserSyncEvent`）。
 */
@Serializable
data class SyncEvent(
    val pts: Long,
    val kind: String,
    val conversationId: String? = null,
    val payloadRef: String? = null,
    val createdAt: Long,
)

/**
 * `GET /api/v2/sync` 分页响应（对应服务端 `UserSyncEventsPage`）。
 */
@Serializable
data class SyncPage(
    val events: List<SyncEvent>,
    val nextPts: Long,
    val hasMore: Boolean,
)

/**
 * `POST /api/v2/sync/ack` 请求体（对应服务端 `UserSyncAckRequest`）。
 */
@Serializable
data class SyncAckRequest(
    val pts: Long,
)

/**
 * `POST /api/v2/sync/ack` 响应体（对应服务端 `UserSyncAckResponse`）。
 */
@Serializable
data class SyncAckResponse(
    val pts: Long,
)
