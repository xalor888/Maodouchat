package com.maodouchat.server.plugins

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.plugins.ActivityPubFederationService
import com.maodouchat.server.repository.ChannelSubscriptionRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.UserRepository
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
private data class FollowRemoteActorRequest(val actorUri: String = "")

/**
 * 频道侧**主动联邦关注**入口（B1 收尾，补上 `followRemote` 的生产调用方）。
 *
 * ## 为什么需要这个入口
 * `ActivityPubFederationService.followRemote` 从 B1 第二十六片起就实现了，但**没有任何生产调用方**——
 * 也就是说"频道能主动关注对端频道"这件事在代码里存在、在运行时不可达。本路由把它接出来。
 *
 * ## 权限与前置
 * - 仅**频道主**（`isChannelOwner`，含 ADMIN 角色）可操作：主动关注会在对端留下本频道的身份痕迹，
 *   不该由普通成员代劳；
 * - 频道必须已设置 `@username`：本端 actor URI 是 `${baseUrl}/ap/channels/{username}`，
 *   没有 username 就**没有可宣告的身份**，直接 409 而不是猜一个；
 * - 联邦必须已开启（`FEDERATION_INBOUND_ENABLED`），否则 503——关闭态下 `pumpDeliveries` 不会运行，
 *   入队等于永远不发。
 *
 * ## 返回
 * - `202` + `{ok:true, activityId}`：已入队（**不代表对端已接受**，对端的 `Accept` 会走入站流水线）；
 * - `400` 地址非法 / `403` 非频道主 / `404` 频道不存在 / `409` 未设置 username / `503` 联邦未开启。
 */
internal fun Route.configureChannelFederationRoutes(
    userRepo: UserRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    channelSubscriptionRepo: ChannelSubscriptionRepository,
    federationService: ActivityPubFederationService?,
    baseUrlProvider: () -> String = { ServerConfig.baseUrl.trimEnd('/') },
) {
    authenticate("auth-jwt") {
        post("/api/channels/{chatId}/federation-follow") {
            // 顺序很重要：**先鉴权与授权，再看功能开关**。
            // 若把 503 放在最前面，非成员探测这个端点会拿到 503 而不是 403——
            // 既是信息泄露（暴露"这个实例装了联邦代码"），也会让"非成员不可达"的门禁失效。
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@post
            val chatId = call.requirePathParamOr400("chatId", "缺少频道 ID") ?: return@post
            if (!conversationParticipantRepo.isChannelOwner(chatId, userId)) {
                return@post call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("需要频道主权限", code = "CHANNEL_OWNER_REQUIRED"),
                )
            }
            val service = federationService
                ?: return@post call.respond(
                    HttpStatusCode.ServiceUnavailable,
                    ErrorResponse("联邦未开启", code = "FEDERATION_DISABLED"),
                )
            val body = call.receiveJsonOr400<FollowRemoteActorRequest>() ?: return@post
            val remoteActorUri = body.actorUri.trim()
            if (!remoteActorUri.startsWith("https://") || remoteActorUri.length > MAX_ACTOR_URI_LENGTH) {
                return@post call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("actorUri 必须是 https 绝对地址", code = "INVALID_ACTOR_URI"),
                )
            }
            // 没有 @username 就没有可宣告的本端身份：直接拒绝，不去猜一个 actor URI。
            val username = channelSubscriptionRepo.findChannelUsername(chatId)
                ?: return@post call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse("频道未设置 @username，无法作为联邦 actor", code = "CHANNEL_USERNAME_REQUIRED"),
                )
            val base = baseUrlProvider().trimEnd('/')
            val followId = "$base/ap/follow/${java.util.UUID.randomUUID()}"
            val queued = service.followRemote(
                remoteActorUri = remoteActorUri,
                ourActorUri = "$base/ap/channels/$username",
                followId = followId,
            )
            if (!queued) {
                return@post call.respond(
                    HttpStatusCode.BadGateway,
                    ErrorResponse("无法解析对端 inbox，未入队", code = "REMOTE_INBOX_UNRESOLVED"),
                )
            }
            call.respond(
                HttpStatusCode.Accepted,
                buildJsonObject {
                    put("ok", true)
                    put("activityId", followId)
                },
            )
        }
    }
}

private const val MAX_ACTOR_URI_LENGTH = 512
