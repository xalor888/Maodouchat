package com.maodouchat.core.network

import com.maodouchat.core.realtime.SyncAckResponse
import com.maodouchat.core.realtime.SyncPage

/**
 * Phase 4 统一事件流同步 API 契约（对应服务端 `GET /api/v2/sync` 与 `POST /api/v2/sync/ack`）。
 *
 * 与 [MessagingApi] 等既有契约保持一致：显式接收 JWT `token`，并返回 `Result<T>`
 * （失败时封装为 `ApiException`）。
 */
interface SyncApi {
    suspend fun fetchSync(
        token: String,
        since: Long,
        limit: Int = DEFAULT_LIMIT,
        conversationId: String? = null,
    ): Result<SyncPage>

    suspend fun ackSync(
        token: String,
        pts: Long,
    ): Result<SyncAckResponse>

    companion object {
        const val DEFAULT_LIMIT = 100
        const val MAX_LIMIT = 500
    }
}
