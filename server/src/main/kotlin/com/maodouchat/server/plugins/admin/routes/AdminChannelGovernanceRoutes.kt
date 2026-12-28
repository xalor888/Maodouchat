package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.AdminChannelGovernanceItem
import com.maodouchat.server.repository.ChannelGovernanceUpdateResult
import com.maodouchat.server.service.ChannelDirectoryService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
private data class UpdateChannelGovernanceRequest(
    val state: String? = null,
    val reason: String? = null,
)

private fun AdminChannelGovernanceItem.toJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("username", username)
    put("name", name)
    put("description", description)
    put("avatar", avatar)
    put("subscriberCount", subscriberCount)
    put("visibility", visibility.name)
    put("effectivePublic", effectivePublic)
    put("ownerSuspended", ownerSuspended)
    put("reason", reason)
    put("updatedAt", updatedAt)
    put("updatedBy", updatedBy)
}

private fun parseOptionalTrueFlag(raw: String?): Boolean =
    raw?.trim()?.lowercase() in setOf("1", "true", "yes", "on")

/** 管理后台公开频道目录治理路由：列表筛选与隐藏/封禁/恢复状态变更。 */
internal fun Route.configureAdminChannelGovernanceRoutes(
    channelDirectoryService: ChannelDirectoryService = ChannelDirectoryService(),
) {
    get("/channels") {
        if (!call.isAdminUser()) return@get call.respond(HttpStatusCode.Forbidden, ErrorResponse("需要管理员权限"))
        val limit = parseAdminListLimit(call.request.queryParameters)
        val offset = parseAdminListOffset(call.request.queryParameters)
        val query = channelDirectoryService.normalizeQuery(call.request.queryParameters["q"])
            ?: return@get call.respond(HttpStatusCode.BadRequest, ErrorResponse("搜索关键词无效"))
        val rawState = call.request.queryParameters["state"]
        if (!channelDirectoryService.isValidAdminStateFilter(rawState)) {
            return@get call.respond(
                HttpStatusCode.BadRequest,
                ErrorResponse("状态筛选无效", code = "INVALID_VISIBILITY_STATE"),
            )
        }
        val stateFilter = channelDirectoryService.parseAdminStateFilter(rawState)
        val publicOnly = parseOptionalTrueFlag(call.request.queryParameters["publicOnly"])
        val page = channelDirectoryService.listAdminChannels(
            query = query,
            stateFilter = stateFilter,
            publicOnly = publicOnly,
            limit = limit,
            offset = offset.toInt(),
        )
        call.respond(
            buildJsonObject {
                put("ok", true)
                put("channels", buildJsonArray {
                    page.channels.forEach { add(it.toJson()) }
                })
                put("total", page.total)
                put("limit", page.limit)
                put("offset", page.offset)
            }
        )
    }

    put("/channels/{chatId}/governance") {
        if (!call.isAdminUser()) return@put call.respond(HttpStatusCode.Forbidden, ErrorResponse("需要管理员权限"))
        val actorId = call.requireUserId()
        val chatId = call.requirePathParamOr400("chatId", "缺少频道 ID") ?: return@put
        if (chatId.length > 50) {
            return@put call.respond(HttpStatusCode.BadRequest, ErrorResponse("频道 ID 无效"))
        }
        val req = call.receiveAdminJson<UpdateChannelGovernanceRequest>()
            ?: return@put call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
        val targetState = channelDirectoryService.parseVisibilityState(req.state)
            ?: return@put call.respond(
                HttpStatusCode.BadRequest,
                ErrorResponse("治理状态仅支持 PUBLIC / HIDDEN / BANNED", code = "INVALID_VISIBILITY_STATE"),
            )
        when (val result = channelDirectoryService.updateChannelGovernance(chatId, actorId, targetState, req.reason)) {
            is ChannelGovernanceUpdateResult.Updated -> call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("channel", result.item.toJson())
                }
            )
            ChannelGovernanceUpdateResult.ChannelNotFound,
            ChannelGovernanceUpdateResult.NotChannel ->
                call.respond(HttpStatusCode.NotFound, ErrorResponse("频道不存在", code = "CHANNEL_NOT_FOUND"))
        }
    }
}
