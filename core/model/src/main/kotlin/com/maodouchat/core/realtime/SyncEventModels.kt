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

    /**
     * 频道帖子收到新评论（B7）。
     *
     * 服务端只写给频道 OWNER/ADMIN（排除评论作者），`conversationId` = 频道 id、
     * `payloadRef` = 评论 id。客户端据此在频道会话上提示「有新评论」。
     */
    const val CHANNEL_COMMENT = "CHANNEL_COMMENT"

    /**
     * 当前用户某频道的发布者署名设置变更。
     *
     * 仅写给设置所属用户本人，`conversationId` = 频道 id、`payloadRef` = 最新单调版本号字符串。
     */
    const val CHANNEL_PUBLISHER_SETTINGS = "CHANNEL_PUBLISHER_SETTINGS"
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

/**
 * 统一用户事件 `payloadRef` 子类型常量（与服务端 `com.maodouchat.server.repository.UserEventPayloadRef`
 * 逐字对齐；由 `scripts/check-event-kind-alignment.py` 强制校验，改名会在 CI 直接失败）。
 *
 * 客户端目前**没有**按这些子类型分支处理（只把 `CONVERSATION` 事件当作「快照需失效」的轻量信号），
 * 常量在此是**契约声明**：将来若要区分「成员变更 / 元数据变更 / 会话新建」去做不同 UI，
 * 直接引用这些常量即可，不要写字符串字面量。
 */
object SyncPayloadRef {
    const val MEMBERSHIP_CHANGED = "membership_changed"
    const val METADATA_CHANGED = "metadata_changed"
    const val PRESENCE = "presence"
    const val CREATED = "created"
}
