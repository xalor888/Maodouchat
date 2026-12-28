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
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonArray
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
 * - `400`（`INVALID_ACTOR_URI` 非 https / `ACTOR_URI_BLOCKED` 目标被 SSRF 策略拒绝）；
 * - `403` 非频道主 / `409` 未设置 `@username` / `503` 联邦未开启 / `502` 对端 inbox 解析不出。
 *
 * ## 校验顺序（为什么是这个顺序）
 * 1. 鉴权与频道主 → **2. 功能开关** → 3. 载荷格式 → 4. `@username` → 5. **出站目标策略** → 6. 入队。
 *
 * 几条都是踩过之后定的：
 * - **授权先于开关**：否则非成员拿到 503，等于告诉外人"这台实例装了联邦"；
 * - **`@username` 先于目标策略**：前者是本地一次查表，后者要 DNS 解析。本地就能否掉时不该去解析外部域名
 *   （否则"频道没设 username"会被报成"目标解析失败"，排查方向完全错）；
 * - **目标策略先于入队**：入队后才发现目标不可达，会留下一条注定被放弃的队列项，
 *   而"放弃"只在 10 次重试之后才告警。
 */
internal fun Route.configureChannelFederationRoutes(
    userRepo: UserRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    channelSubscriptionRepo: ChannelSubscriptionRepository,
    federationService: ActivityPubFederationService?,
    baseUrlProvider: () -> String = { ServerConfig.baseUrl.trimEnd('/') },
    /** 与评论创建同一个限流器族：本端点会**产生出站 HTTP 与队列写入**，不限流等于给出站请求开了个闸门。 */
    rateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
) {
    authenticate("auth-jwt") {
        // **跨实例身份映射的读取面**：我的频道在别的实例上被谁订阅了。
        // 与 `POST .../federation-follow` 对称：那边是"我关注对端"，这边是"对端关注我"。
        get("/api/channels/{chatId}/federation-followers") {
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@get
            val chatId = call.requirePathParamOr400("chatId", "缺少频道 ID") ?: return@get
            if (!conversationParticipantRepo.isChannelOwner(chatId, userId)) {
                return@get call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("需要频道主权限", code = "CHANNEL_OWNER_REQUIRED"),
                )
            }
            val base = baseUrlProvider().trimEnd('/')
            val username = channelSubscriptionRepo.findChannelUsername(chatId)
                ?: return@get call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse("频道未设置 @username，无法作为联邦 actor", code = "CHANNEL_USERNAME_REQUIRED"),
                )
            // 关涉数据库读取（Exposed 阻塞 JDBC），必须在 IO 上跑。
            val rows = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.maodouchat.server.repository.FederationFollowerRepository()
                    .list("$base/ap/channels/$username")
            }
            call.respond(
                buildJsonObject {
                    put("channelActorUri", "$base/ap/channels/$username")
                    put(
                        "followers",
                        buildJsonArray {
                            rows.forEach { row ->
                                add(
                                    buildJsonObject {
                                        put("id", row.id)
                                        put("actorUri", row.actorUri)
                                        row.actorName?.let { put("actorName", it) }
                                        put("followedAt", row.createdAt)
                                    },
                                )
                            }
                        },
                    )
                },
            )
        }

        // **出站方向的读取面**：我的频道关注了谁、对端接受了没有。
        // 与 `GET .../federation-followers`（对端关注我）**方向相反**，分组也相反：
        // 同一对 `(channel, actor)` 两个方向可以同时存在。
        get("/api/channels/{chatId}/federation-following") {
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@get
            val chatId = call.requirePathParamOr400("chatId", "缺少频道 ID") ?: return@get
            if (!conversationParticipantRepo.isChannelOwner(chatId, userId)) {
                return@get call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("需要频道主权限", code = "CHANNEL_OWNER_REQUIRED"),
                )
            }
            val base = baseUrlProvider().trimEnd('/')
            val username = channelSubscriptionRepo.findChannelUsername(chatId)
                ?: return@get call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse("频道未设置 @username，无法作为联邦 actor", code = "CHANNEL_USERNAME_REQUIRED"),
                )
            // 读表必须切 IO：`serverTransaction` 是阻塞 JDBC。
            val rows = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.maodouchat.server.repository.FederationFollowingRepository()
                    .list("$base/ap/channels/$username")
            }
            call.respond(
                buildJsonObject {
                    put("channelActorUri", "$base/ap/channels/$username")
                    put(
                        "following",
                        buildJsonArray {
                            rows.forEach { row ->
                                add(
                                    buildJsonObject {
                                        put("id", row.id)
                                        put("actorUri", row.actorUri)
                                        // `PENDING` = 已发出 Follow、**尚未**收到对端 Accept；
                                        // `ACCEPTED` = 对端已接受（入站 Accept 置的）。
                                        put("status", row.status)
                                        put("followedAt", row.createdAt)
                                        row.acceptedAt?.let { put("acceptedAt", it) }
                                    },
                                )
                            }
                        },
                    )
                },
            )
        }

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
            // 限流放在授权之后、开关之前：非频道主已经 403，没必要占配额；
            // 而限流本身不该依赖"联邦是否开启"（关闭时也不该被刷）。
            if (!rateLimiter.acquire("federation-follow:$userId", maxPerMinute = FEDERATION_FOLLOW_RATE_LIMIT_PER_MIN)) {
                return@post call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作过于频繁，请稍后再试", code = "RATE_LIMITED"),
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
            // 出站目标在**入队之前**就校验：传输层（`federationHttpGet`）也会拦，
            // 但那里拦下来只会变成"解析失败 → 502"，与"对端宕机"无法区分。
            // 在这里给出独立错误码，运维一眼能看出是**被策略拒绝**而不是网络问题。
            // **必须切到 IO 调度器**：这个校验会做 DNS 解析（`InetAddress.getAllByName`），
            // 是阻塞调用。直接在路由处理器里跑会占住事件循环线程——本仓有过同类先例
            // （`docs/server-event-loop-jdbc.md`：JDBC 在事件循环上跑导致 p50 翻倍）。
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.maodouchat.server.common.FederationOutboundGuard.rejectReason(remoteActorUri)
            }?.let { reason ->
                return@post call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("actorUri 目标不被允许：$reason", code = "ACTOR_URI_BLOCKED"),
                )
            }
            val base = baseUrlProvider().trimEnd('/')
            val followId = "$base/ap/follow/${java.util.UUID.randomUUID()}"
            // `queue.enqueue` 已迁移至 `suspend` + `serverTransaction`；这里保留 IO 调度器，
            // 以隔离 `followRemote` 出站取对端 actor 文档时 `federationHttpGet` 的阻塞 DNS 校验。
            val queued = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                service.followRemote(
                    remoteActorUri = remoteActorUri,
                    ourActorUri = "$base/ap/channels/$username",
                    followId = followId,
                )
            }
            if (!queued) {
                return@post call.respond(
                    HttpStatusCode.BadGateway,
                    ErrorResponse("无法解析对端 inbox，未入队", code = "REMOTE_INBOX_UNRESOLVED"),
                )
            }
            // **记下这条出站关注**：此前 `Follow` 入队后返回 202 就再无痕迹，对端回 `Accept`
            // 也没有地方可落——运营方无法回答"我关注了谁、对端到底接受了没有"。
            // 与入站方向（`federation_followers`）合并会混淆语义：同一对 `(channel, actor)`
            // 两个方向可以同时存在，含义完全相反。
            // **落库失败不能把"已入队"变成 500**：`followRemote` 已经成功、`Follow` 已在队列里，
            // 此时若让异常冒出去，客户端看到 500 会重试 → 同一条关注被反复入队。
            // 入站那边（`Accept`/`Undo`）的写库同样是 `runCatching` + warn，这里保持一致。
            val recorded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    com.maodouchat.server.repository.FederationFollowingRepository().recordPending(
                        channelActorUri = "$base/ap/channels/$username",
                        actorUri = remoteActorUri,
                    )
                }.onFailure { error ->
                    org.slf4j.LoggerFactory.getLogger("com.maodouchat.server.plugins.Federation")
                        .warn("federation following record failed for $username", error)
                }.getOrDefault(true)
            }
            if (!recorded) {
                // 上限到了：`Follow` 已经发出去了，但对端回 Accept 时我们会找不到对应记录。
                // 这种情况必须留痕，否则"对端接受了但我们认为没关注"是不可查的。
                org.slf4j.LoggerFactory.getLogger("com.maodouchat.server.plugins.Federation")
                    .warn(
                        "federation following not recorded for {}: per-channel cap reached (actor={})",
                        username,
                        remoteActorUri,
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

/** 每分钟最多发起多少个联邦关注（每个都会产生一次出站取钥 + 一条队列写入）。 */
private const val FEDERATION_FOLLOW_RATE_LIMIT_PER_MIN = 10
