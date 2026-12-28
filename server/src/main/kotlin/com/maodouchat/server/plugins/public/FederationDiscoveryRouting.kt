package com.maodouchat.server.plugins

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.service.ChannelSubscriptionService
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isChannelsEnabled
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

private val JRD_CONTENT_TYPE = ContentType("application", "jrd+json")
private val ACTIVITY_JSON_CONTENT_TYPE = ContentType("application", "activity+json")

private data class AcctResource(val username: String, val host: String)

private fun parseAcctResource(raw: String?): AcctResource? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    if (!trimmed.lowercase().startsWith("acct:")) return null
    val account = trimmed.substring(5)
    val atIndex = account.indexOf('@')
    if (atIndex <= 0 || atIndex != account.lastIndexOf('@') || atIndex == account.lastIndex) {
        return null
    }
    val username = account.substring(0, atIndex).trim().lowercase()
    val host = account.substring(atIndex + 1).trim().lowercase()
    if (username.isEmpty() || host.isEmpty()) return null
    if (host.any { it.isWhitespace() || it == '/' || it == '?' || it == '#' || it == '@' }) {
        return null
    }
    return AcctResource(username = username, host = host)
}

/**
 * 联邦**发现层 + 入站**路由表面：
 * 1. `GET /.well-known/webfinger?resource=acct:<username>@<host>`（`application/jrd+json`）
 * 2. `GET /ap/channels/{username}`（ActivityPub `Group` actor，`application/activity+json`）
 * 3. `POST /ap/channels/{username}/inbox`（**已实现**：签名/Digest/时钟/取钥/重放/解析全链）
 * 4. `GET /ap/channels/{username}/outbox`（恒空——E2EE 下服务端无明文，见该路由注释）
 * 5. `GET /ap/channels/{username}/followers`（读 `federation_followers` 表，返回真实远端订阅者）
 *
 * ## 这份 KDoc 此前写错了三处（都已改正，留作教训）
 * - 说"**仅只读发现，不做 S2S 投递**"——入站处理与出站签名/队列/worker 都已落地；
 * - 说 inbox "**固定返回 501，S2S inbox 尚未实现**"——只在**未注入处理器**时才是 501
 *   （那是个刻意的诚实降级），注入后走完整验签流水线；
 * - 说 inbox "对存在和不存在的频道统一返回 501"——**它根本不检查频道是否存在**，
 *   所以没有 `404`/`501` 的差异可言。这条"隐私说明"描述的是一个不存在的行为。
 *
 * 公钥派生说明：actor 的 `publicKeyPem` 通过 [FederationActorKey] 从 [ServerConfig.jwtSecret]
 * 经 `HKDF-SHA256(salt="maodou-federation", info="actor-ed25519-seed")` 派生而来，
 * **派生而非独立轮换，轮换 JWT_SECRET 会改变 actor 公钥**。
 *
 * 隐私说明（可核实的三条）：
 * 1. 四条读路由在查库前都先做用户名格式校验，**格式非法根本不触库**；
 * 2. 频道不存在时返回 `404`，与"存在但无内容"（outbox/followers 空集合）**可区分**——
 *    这是刻意的：ACtivityPub 客户端需要知道 actor 是否存在；
 * 3. **没有"私有频道"这一档**：`findPublicChannel` 只按 `chatType=CHANNEL` + `@username` 过滤，
 *    因此**任何设置了 @username 的频道都可被联邦发现**。这是设计现状，不是漏洞，但运营方
 *    需要知道——想不公开就不要设 @username。
 */
/** `followers` 集合的单页条数。与 `MAX_FOLLOWERS_PER_CHANNEL` 独立：前者是显示粒度，后者是存储上限。 */
private const val FOLLOWERS_PAGE_SIZE = 200

internal fun Route.configureFederationDiscoveryRoutes(
    rateLimiter: BoundedRateLimiter,
    channelSubscriptionService: ChannelSubscriptionService = ChannelSubscriptionService(),
    baseUrlProvider: () -> String = { ServerConfig.baseUrl.trimEnd('/') },
    secretProvider: () -> String = { ServerConfig.jwtSecret },
    /**
     * 入站联邦处理器（B1 第九片）。为 `null` 时 `inbox` 仍返回 **501**——
     * 这是刻意的默认：没有取钥传输层时"假装接收"比"明确未实现"更糟。
     */
    inboxProcessor: ActivityPubInboxProcessor? = null,
    /**
     * `Follow` 通过校验后的**回调**（B1 第二十二片）：用于回 `Accept`。
     *
     * 为 `null` 时只回 202、不回 Accept——此时对方收不到 Accept，联邦关系不会建立；
     * 这是刻意的降级：没有取对方 inbox 的能力时，"假装接受了但发不出回执" 比 "什么都不做" 更难排查。
     */
    onFollowAccepted: (suspend (follow: ActivityPubActivities.FollowActivity, username: String, baseUrl: String) -> Unit)? = null,
) {
    get("/.well-known/webfinger") {
        if (!rateLimiter.acquire("webfinger:${call.remoteHost()}", maxPerMinute = 60)) {
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("请求过于频繁，请稍后再试"))
            return@get
        }
        if (!RuntimeConfigService.isChannelsEnabled()) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("not found"))
            return@get
        }
        val acct = parseAcctResource(call.request.queryParameters["resource"])
        if (acct == null || !channelSubscriptionService.isValidUsername(acct.username)) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid resource"))
            return@get
        }
        val channel = channelSubscriptionService.findPublicChannel(acct.username)
        if (channel == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("not found"))
            return@get
        }
        val base = baseUrlProvider().trimEnd('/')
        val payload = buildJsonObject {
            put("subject", "acct:${channel.username}@${acct.host}")
            put("links", buildJsonArray {
                add(buildJsonObject {
                    put("rel", "self")
                    put("type", "application/activity+json")
                    put("href", "$base/ap/channels/${channel.username}")
                })
            })
        }
        call.respondText(payload.toString(), JRD_CONTENT_TYPE, HttpStatusCode.OK)
    }

    get("/ap/channels/{username}") {
        if (!rateLimiter.acquire("ap_actor:${call.remoteHost()}", maxPerMinute = 60)) {
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("请求过于频繁，请稍后再试"))
            return@get
        }
        if (!RuntimeConfigService.isChannelsEnabled()) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("not found"))
            return@get
        }
        val username = parseProfileUsername(call.parameters, "username")
        if (!channelSubscriptionService.isValidUsername(username)) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("not found"))
            return@get
        }
        val channel = channelSubscriptionService.findPublicChannel(username)
        if (channel == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("not found"))
            return@get
        }
        val base = baseUrlProvider().trimEnd('/')
        val actorId = "$base/ap/channels/${channel.username}"
        val publicKeyPem = FederationActorKey.derivePublicKeyPem(secretProvider())
        val payload = buildJsonObject {
            put("@context", buildJsonArray {
                add("https://www.w3.org/ns/activitystreams")
                add("https://w3id.org/security/v1")
            })
            put("id", actorId)
            put("type", "Group")
            put("preferredUsername", channel.username)
            put("name", channel.name)
            put("summary", channel.description)
            put("inbox", "$actorId/inbox")
            put("outbox", "$actorId/outbox")
            put("followers", "$actorId/followers")
            put("publicKey", buildJsonObject {
                put("id", "$actorId#main-key")
                put("owner", actorId)
                put("publicKeyPem", publicKeyPem)
            })
        }
        call.respondText(payload.toString(), ACTIVITY_JSON_CONTENT_TYPE, HttpStatusCode.OK)
    }

    // ActivityPub 发现层的 outbox 集合：固定返回空 OrderedCollection（totalItems=0）。
    //
    // **原因只有一个，而且它没变**：频道消息走 E2EE，服务端只存每设备一份的 `ciphertext`
    // （`MessagingV2Envelopes`），**没有任何可公开投递的明文条目**。所以"空"是内容模型的
    // 必然结果，不是没实现。
    //
    // 这条注释此前把原因写成"联邦投递（delivery/Follow/签名）尚未实现"——**那句现在是假的**：
    // 签名、队列、worker、Follow/Accept、重放票据都已落地并有双实例回路测试。
    // 若照旧读，会让人以为"把投递补上 outbox 就有内容了"，而实际补上之后仍然是空的。
    get("/ap/channels/{username}/outbox") {
        if (!rateLimiter.acquire("ap_outbox:${call.remoteHost()}", maxPerMinute = 60)) {
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("请求过于频繁，请稍后再试"))
            return@get
        }
        if (!RuntimeConfigService.isChannelsEnabled()) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("not found"))
            return@get
        }
        val username = parseProfileUsername(call.parameters, "username")
        if (!channelSubscriptionService.isValidUsername(username)) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("not found"))
            return@get
        }
        if (channelSubscriptionService.findPublicChannel(username) == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("not found"))
            return@get
        }
        val base = baseUrlProvider().trimEnd('/')
        val actorId = "$base/ap/channels/$username"
        call.respondText(
            text = buildJsonObject {
                putJsonArray("@context") {
                    add("https://www.w3.org/ns/activitystreams")
                }
                put("id", "$actorId/outbox")
                put("type", "OrderedCollection")
                put("totalItems", 0)
                putJsonArray("orderedItems") { }
            }.toString(),
            contentType = ACTIVITY_JSON_CONTENT_TYPE,
            status = HttpStatusCode.OK,
        )
    }

    // followers 集合：**返回真实的远端订阅者**。
    // 这条注释此前写的是"联邦投递未实现前没有任何跟随者，因此如实返回空"——那句在
    // `federation_followers` 落地之后就成了**假话**：我们确实记下了订阅关系，
    // 却仍然对任何来查的实例回 `totalItems: 0`。现在改成读表。
    // 注意：集合里放的是**对端 actor URI**（远端实例上的身份），不是本实例的用户。
    //
    // ## 隐私取舍（显式记录，不是疏忽）
    // 读表之后，任何能访问本实例的人都能看到"这个频道被哪些**远端身份**关注了"。
    // 这是 ActivityPub 的常规语义（followers 集合默认公开），但对聊天产品确实是信息暴露。
    // 三道约束把它收在可接受范围：
    // 1. **只对设置了 @username 的频道生效**——没设的频道整个 AP 表面都是 404，
    //    所以"要不要被联邦发现"仍由运营方用 @username 决定；
    // 2. 集合里只有**对端 actor URI**，不含我们本地订阅者的任何信息（本地订阅在 `ChatParticipants`，
    //    这条路由根本不碰它）；
    // 3. 每频道行数有上限（`MAX_FOLLOWERS_PER_CHANNEL`），不会因被反复查询而放大。
    get("/ap/channels/{username}/followers") {
        if (!rateLimiter.acquire("ap_followers:${call.remoteHost()}", maxPerMinute = 60)) {
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("请求过于频繁，请稍后再试"))
            return@get
        }
        if (!RuntimeConfigService.isChannelsEnabled()) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("not found"))
            return@get
        }
        val username = parseProfileUsername(call.parameters, "username")
        if (!channelSubscriptionService.isValidUsername(username)) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("not found"))
            return@get
        }
        if (channelSubscriptionService.findPublicChannel(username) == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("not found"))
            return@get
        }
        val base = baseUrlProvider().trimEnd('/')
        val actorId = "$base/ap/channels/$username"
        // 读表要切 IO：Exposed 的 `serverTransaction` 是阻塞 JDBC。
        val repo = com.maodouchat.server.repository.FederationFollowerRepository()
        // 分页：`totalItems` 是真实总数（上限 10000），单页最多 `FOLLOWERS_PAGE_SIZE` 条。
        // **两者不能只有前者**——「说总数 5000、却只给 200 条且不给下一页」是接口层的不一致：
        // 客户端会以为这就是全部。`first` / `next` 就是那个"还有"的指针。
        val pageParam = call.request.queryParameters["page"]?.toIntOrNull()
        val page = (pageParam ?: 1).coerceIn(1, 10_000)
        val offset = (page - 1) * FOLLOWERS_PAGE_SIZE
        val (followers, total) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            repo.listPage(actorId, offset = offset, limit = FOLLOWERS_PAGE_SIZE) to repo.count(actorId)
        }
        val hasMore = offset + followers.size < total
        call.respondText(
            text = buildJsonObject {
                putJsonArray("@context") {
                    add("https://www.w3.org/ns/activitystreams")
                }
                if (pageParam == null) {
                    // 集合入口：给总数 + 第一页指针（ActivityPub 的常规形态）
                    put("id", "$actorId/followers")
                    put("type", "OrderedCollection")
                    put("totalItems", total)
                    put("first", "$actorId/followers?page=1")
                } else {
                    // 页：给自己的 id、`partOf` 回指集合、必要时给 `next`
                    put("id", "$actorId/followers?page=$page")
                    put("type", "OrderedCollectionPage")
                    put("partOf", "$actorId/followers")
                    put("totalItems", total)
                    if (hasMore) put("next", "$actorId/followers?page=${page + 1}")
                }
                putJsonArray("orderedItems") {
                    followers.forEach { add(it.actorUri) }
                }
            }.toString(),
            contentType = ACTIVITY_JSON_CONTENT_TYPE,
            status = HttpStatusCode.OK,
        )
    }

    post("/ap/channels/{username}/inbox") {
        if (!rateLimiter.acquire("ap_inbox:${call.remoteHost()}", maxPerMinute = 60)) {
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("请求过于频繁，请稍后再试"))
            return@post
        }
        // 未注入处理器时保持「诚实 501」：既不假装接收，也不暴露频道是否存在。
        val processor = inboxProcessor
        if (processor == null) {
            call.respond(
                HttpStatusCode.NotImplemented,
                ErrorResponse(
                    error = "federation inbox not implemented",
                    code = "FEDERATION_NOT_IMPLEMENTED",
                ),
            )
            return@post
        }
        val username = call.parameters["username"].orEmpty()
        val body = call.receiveBoundedTextOrEmpty().toByteArray()
        val headers = call.request.headers.entries()
            .associate { (k, v) -> k.lowercase() to v.first() }
        // **必须切到 IO 调度器**：入站流水线里的重放票据是 `DbActivityPubReplayGuard`
        // （B1 第二十五片为跨实例去重换成落库实现），它的 `accept()` 里是**阻塞 JDBC 事务**。
        // 直接在路由处理器里跑会占住事件循环线程——本仓有同类先例（`docs/server-event-loop-jdbc.md`）。
        val outcome = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            processor.process(
                method = call.request.local.method.value,
                path = "/ap/channels/$username/inbox",
                headers = headers,
                body = body,
            )
        }
        when (outcome) {
            is ActivityPubInboxProcessor.Outcome.Accepted -> {
                // 回执失败不影响入站结果：已经验签通过的 Follow 不该因为一次 enqueue 失败而重投。
                val follow = outcome.follow
                // **`object` 必须正好是"收件路径上那个频道"**。`parseFollow` 只校验
                // "指向本实例的某个频道"，不校验是不是这一个——于是"发给 A、投到 B 的收件箱"
                // 会被记成 B 的订阅者（我们按路径里的 username 落库）。
                // 这种不一致不会让攻击者多得到什么（他本来就能正常关注 B），但会让
                // `followers` 集合与对端真实关系对不上，排查时是一团迷雾。
                if (follow != null && follow.objectUri != "${baseUrlProvider().trimEnd('/')}/ap/channels/$username") {
                    return@post call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorResponse(error = "follow object does not match this inbox", code = "OBJECT_MISMATCH"),
                    )
                }
                if (follow != null && onFollowAccepted != null) {
                    // 把**路由自己解析出的 base** 传给回调，而不是让回调去读 ServerConfig：
                    // 测试里 baseUrlProvider 常被换成随机端口，读 ServerConfig 会生成
                    // 指向错误主机的 actor URI（Accept 会投到不存在的地址）。
                    // 回执失败不影响入站结果（Follow 已验签通过），但**必须留痕**：
                    // 全静默的 runCatching 会让"对端永远收不到 Accept"变成一条查不出来的悬案。
                    // **同样要在 IO 上跑**：回调最终落在 `ActivityPubFederationService.acceptFollow`，
                    // 那里的 `queue.enqueue` 是 `DbActivityPubDeliveryQueue` 的**阻塞 JDBC 事务**。
                    // 只把 `processor.process` 包进 IO 是不够的——回执这一半也会占住事件循环。
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        // **跨实例身份映射**：把这段订阅关系落库（此前只回 Accept 就忘掉了）。
                        // 放在**路由层**而不是 `ActivityPubFederationService`：service 是纯装配门面、
                        // 单测里不建库，把 DB 写入塞进去会让那些用例等在事务上直接挂住
                        // （本轮就是先这么写、`ActivityPubFederationServiceTest` 挂死才发现）。
                        val recorded = runCatching {
                            com.maodouchat.server.repository.FederationFollowerRepository().record(
                                channelActorUri = "${baseUrlProvider().trimEnd('/')}/ap/channels/$username",
                                actorUri = follow.actorUri,
                            )
                        }.onFailure { error ->
                            org.slf4j.LoggerFactory.getLogger("com.maodouchat.server.plugins.Federation")
                                .warn("federation follower record failed for $username", error)
                        }.getOrDefault(true)
                        // **返回 false 必须留痕**：它表示"到了每频道订阅上限、这条没登记"。
                        // 而对端**仍然会收到 Accept**（下方照常回执），于是双方认知不一致：
                        // 对端以为订阅成功，我们的 followers 集合里却没有它。
                        // 静默吞掉会让这种不一致在排查时完全不可见——所以是 warn 而非 debug。
                        if (!recorded) {
                            org.slf4j.LoggerFactory.getLogger("com.maodouchat.server.plugins.Federation")
                                .warn(
                                    "federation follower not recorded for {}: per-channel cap reached (actor={})",
                                    username,
                                    follow.actorUri,
                                )
                        }
                        runCatching { onFollowAccepted.invoke(follow, username, baseUrlProvider().trimEnd('/')) }
                            .onFailure { error ->
                                org.slf4j.LoggerFactory.getLogger("com.maodouchat.server.plugins.Federation")
                                    .warn("federation accept enqueue failed for $username", error)
                            }
                    }
                }
                // **Undo 要真的解绑**：此前 `undo` 只出现在响应的 `type` 字段里，
                // 关系表里那一行永远留着——运营方会看到一个已经退订的 actor 挂在订阅列表上。
                // 与被撤销的 `Follow` 对称：`followObjectUri` 就是本实例频道 actor。
                val undo = outcome.undo
                // **与 `Follow` 对称：撤销的目标必须是收件路径上那个频道**。
                // 否则"发给 A 的撤销、投到 B 的收件箱"会去解绑 A 的订阅关系——
                // 跨频道写别人的状态，和上面 `Follow` 的 `OBJECT_MISMATCH` 是同一类问题。
                if (undo != null && undo.followObjectUri != "${baseUrlProvider().trimEnd('/')}/ap/channels/$username") {
                    return@post call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorResponse(error = "undo target does not match this inbox", code = "OBJECT_MISMATCH"),
                    )
                }
                if (undo != null) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching {
                            com.maodouchat.server.repository.FederationFollowerRepository().remove(
                                // 用路径上的频道（已校验与 `followObjectUri` 相同），语义上更明确：
                                // 解绑的是"这个收件箱所属频道"的关系，不是 body 里声称的那个。
                                channelActorUri = "${baseUrlProvider().trimEnd('/')}/ap/channels/$username",
                                actorUri = undo.actorUri,
                            )
                        }.onFailure { error ->
                            org.slf4j.LoggerFactory.getLogger("com.maodouchat.server.plugins.Federation")
                                .warn("federation follower unbind failed for $username", error)
                        }
                    }
                }
                // **入站 `Accept`：把出站关系置为已接受**。
                // 此前 `parseAccept` 能通过、`type` 字段也会回 "Accept"，但**没有任何落库动作**
                // （`grep outcome.accept` 为 0）：运营方主动关注对端后，永远不知道对端到底接受了没有。
                val accept = outcome.accept
                if (accept != null) {
                    val marked = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching {
                            com.maodouchat.server.repository.FederationFollowingRepository().markAccepted(
                                // `followerUri` 是「被接受的 Follow 的 actor」，即**本实例的频道 actor**
                                // （`parseAccept` 已校验它的 host 与本实例一致）。
                                channelActorUri = accept.followerUri,
                                // `actorUri` 是发 Accept 的对端，也就是我们关注的那个 actor。
                                actorUri = accept.actorUri,
                            )
                        }.onFailure { error ->
                            org.slf4j.LoggerFactory.getLogger("com.maodouchat.server.plugins.Federation")
                                .warn("federation following accept failed for $username", error)
                        }.getOrDefault(false)
                    }
                    // **没有对应记录必须留痕**：可能是本实例重启前发出的关注，也可能是对端
                    // 在回一个我们从未发出过的 Accept。静默忽略会让"关系状态对不上"无法排查。
                    if (!marked) {
                        org.slf4j.LoggerFactory.getLogger("com.maodouchat.server.plugins.Federation")
                            .warn(
                                "federation accept without matching pending follow (channel={}, actor={})",
                                accept.followerUri,
                                accept.actorUri,
                            )
                    }
                }
                call.respond(
                    HttpStatusCode.Accepted,
                    buildJsonObject {
                        put("ok", true)
                        put(
                            "type",
                            when {
                                follow != null -> "Follow"
                                outcome.undo != null -> "Undo"
                                else -> "Accept"
                            },
                        )
                    },
                )
            }
            is ActivityPubInboxProcessor.Outcome.Rejected -> call.respond(
                HttpStatusCode.Unauthorized,
                ErrorResponse(error = "invalid federation request", code = outcome.reason.name),
            )
        }
    }
}
