package com.maodouchat.server.plugins

import com.maodouchat.server.messaging.v2.MessagingV2Repository
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.UserSyncAckRequest
import com.maodouchat.server.repository.UserSyncAckResponse
import com.maodouchat.server.repository.UserSyncRepository
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Phase 4 统一事件流同步路由簇（挂在 `/api/v2` 下）：
 * - `GET /api/v2/sync?since=<pts>&limit=<n>&conversationId=<id>`：增量拉取该用户可见的事件指针流。
 *   未传 `since` 时默认从该设备在 `user_sync_points` 记录的游标继续。
 *   返回事件包括该用户专属事件（`MESSAGE`、`PRESENCE`、个人/私聊 `CONVERSATION`），
 *   以及该用户当前所在群/频道的共享哨兵事件（`GROUP_MESSAGE`、`CONVERSATION`）。
 *   传入 `conversationId` 时仅返回该会话事件（不含 `conversationId = null` 的 `PRESENCE` 事件），
 *   且非群成员无法读取该群的共享哨兵事件。
 * - `POST /api/v2/sync/ack` body `{pts}`：单调推进该设备的同步游标（只增不减）。
 *
 * 与 `/api/v2/inbox` 的关系：
 * - `inbox` 是设备级密文信箱（逐信封 ACK，负责可靠送达 E2EE 密文）；
 * - `sync` 是用户级统一事件流与游标（per-user `pts` + per-device 已消费水位，仅返回事件指针）。
 */
internal fun Route.configureUserSyncRoutes(
    messagingV2Repository: MessagingV2Repository,
    userSyncRepository: UserSyncRepository,
) {
    get("/sync") {
        val binding = withContext(Dispatchers.IO) { call.deviceSessionBinding(messagingV2Repository) }
        if (binding == null) {
            call.respond(
                HttpStatusCode.Conflict,
                ErrorResponse("当前登录会话尚未绑定已确认设备", "DEVICE_NOT_READY"),
            )
            return@get
        }
        val rawSince = call.request.queryParameters["since"]
        val sincePts = if (rawSince == null) {
            userSyncRepository.syncPoint(binding.userId, binding.deviceId)
        } else {
            val parsed = rawSince.toLongOrNull()
            if (parsed == null || parsed < 0L) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("同步游标无效", "INVALID_SYNC_CURSOR"),
                )
                return@get
            }
            parsed
        }
        val conversationFilter = call.request.queryParameters["conversationId"]?.takeIf { it.isNotBlank() }
        if (conversationFilter != null && !conversationIdV2.matches(conversationFilter)) {
            call.respond(
                HttpStatusCode.BadRequest,
                ErrorResponse("会话 ID 无效", "INVALID_CONVERSATION_ID"),
            )
            return@get
        }
        val limit = parseAdminListLimit(
            call.request.queryParameters,
            defaultLimit = UserSyncRepository.DEFAULT_SYNC_LIMIT,
            maxLimit = UserSyncRepository.MAX_SYNC_LIMIT,
        )
        val page = userSyncRepository.eventsSince(
            userId = binding.userId,
            deviceId = binding.deviceId,
            sincePts = sincePts,
            limit = limit,
            conversationFilter = conversationFilter,
        )
        call.respond(page)
    }

    post("/sync/ack") {
        val binding = withContext(Dispatchers.IO) { call.deviceSessionBinding(messagingV2Repository) }
        if (binding == null) {
            call.respond(
                HttpStatusCode.Conflict,
                ErrorResponse("当前登录会话尚未绑定已确认设备", "DEVICE_NOT_READY"),
            )
            return@post
        }
        val request = runCatching {
            val body = call.receiveBoundedText(maxChars = 4_096) ?: return@runCatching null
            messagingV2Json.decodeFromString<UserSyncAckRequest>(body)
        }.getOrNull()
        if (request == null || request.pts < 0L) {
            call.respond(
                HttpStatusCode.BadRequest,
                ErrorResponse("同步 ACK 参数无效", "INVALID_SYNC_ACK"),
            )
            return@post
        }
        val updatedPts = userSyncRepository.advanceSyncPoint(
            userId = binding.userId,
            deviceId = binding.deviceId,
            pts = request.pts,
        )
        call.respond(UserSyncAckResponse(pts = updatedPts))
    }
}
