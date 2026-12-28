package com.maodouchat.server.plugins

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.model.*
import com.maodouchat.server.repository.*
import com.maodouchat.server.service.AiGateway
import com.maodouchat.server.service.isMaintenanceMode
import com.maodouchat.server.service.AiGatewayService
import com.maodouchat.server.service.TurnCredentialService
import com.maodouchat.server.service.CallInviteRateLimiter
import com.maodouchat.server.service.DeveloperAnalyticsService
import com.maodouchat.server.service.BotWebhookService
import com.maodouchat.server.service.shutdown
import com.maodouchat.server.service.start
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.http.content.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.util.AttributeKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.put
import com.maodouchat.server.db.DbActivityPubDeliveryQueue
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText

// attachmentChunkPathRegex 现居 RateLimitConfig.kt（internal，同包共享）。
private val RoutingInstalledKey = AttributeKey<Unit>("MaodouchatRoutingInstalled")


fun Application.configureRouting(
    userRepo: UserRepository,
    postRepo: PostRepository,
    aiGateway: AiGateway = AiGatewayService(),
    notificationPreferenceRepo: NotificationPreferenceRepository = NotificationPreferenceRepository(),
    pushTokenRepo: PushTokenRepository = PushTokenRepository(),
    signalingRepo: SignalingRepository = SignalingRepository(),
    callInviteRateLimiter: CallInviteRateLimiter = CallInviteRateLimiter(),
    messagingV2Repository: com.maodouchat.server.messaging.v2.MessagingV2Repository = com.maodouchat.server.messaging.v2.MessagingV2Repository(),
    turnCredentialService: TurnCredentialService = TurnCredentialService(
        turnUrls = ServerConfig.turnUrls,
        sharedSecret = ServerConfig.turnSharedSecret,
        ttlSeconds = ServerConfig.turnCredentialTtlSeconds,
    ),
    developerAnalyticsService: DeveloperAnalyticsService = DeveloperAnalyticsService(),
) {
    if (attributes.contains(RoutingInstalledKey)) return
    attributes.put(RoutingInstalledKey, Unit)
    // 请求级可观测性：trace id + 结构化访问日志 + 慢请求告警。
    configureRequestObservability()
    val services = buildRoutingServiceAssembly(
        postRepo = postRepo,
        messagingV2Repository = messagingV2Repository,
        pushTokenRepo = pushTokenRepo,
    )
    val aiSummaryCleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val json = Json { ignoreUnknownKeys = true }
    // 注销清理重试编排器（维护循环按退避重试失败/崩溃遗留的清理作业）。
    val accountDeletionOrchestrator = com.maodouchat.server.service.AccountDeletionOrchestrator(
        sessionService = services.sessionService,
        encryptedAttachmentRepo = services.encryptedAttachmentRepo,
        postRepo = postRepo,
        groupMediaReferenceRepo = services.groupMediaReferenceRepo,
        disconnectSessions = { id, reason -> disconnectUserSessions(id, reason, userRepo) },
        broadcastGroupRevision = { actorId, chatId, recipientIds ->
            notifyGroupRevisionChanged(
                queryRepository = services.conversationQueryRepo,
                participantRepository = services.conversationParticipantRepo,
                json = json,
                chatId = chatId,
                reason = "MEMBER_REMOVED",
                actorId = actorId,
                targetUserId = actorId,
                recipientIds = recipientIds,
            )
        },
    )
    // 周期维护循环本体在 MaintenanceRunner，路由只做装配与启停。
    val maintenanceRunner = com.maodouchat.server.service.MaintenanceRunner(
        orphanGcJob = services.orphanGcJob,
        aiRepo = services.aiRepo,
        friendRepo = services.friendRepo,
        groupAuditRepo = services.groupAuditRepo,
        signalKeyRepo = services.signalKeyRepo,
        postRepo = postRepo,
        reportRepo = services.reportRepo,
        authTokenRepo = services.authTokenRepo,
        mailboxRetention = com.maodouchat.server.messaging.retention.MailboxRetentionService(),
        accountDeletionOrchestrator = accountDeletionOrchestrator,
        storyRepo = services.storyRepo,
    )
    val maintenanceJobs = maintenanceRunner.start(aiSummaryCleanupScope)
    val (cacheService, cacheLifecycleId) =
        com.maodouchat.server.service.CacheService.acquireLifecycle()
    val webhookLifecycleId = BotWebhookService.start()
    environment.monitor.subscribe(ApplicationStopped) {
        // 维护循环必须先同步收敛：cancel() 只是请求取消，遗留协程会把清理 SQL
        // 打到下一个测试方法刚 connect 的库上（CI 偶发 1632/1633）。
        runBlocking { maintenanceRunner.stop(maintenanceJobs) }
        aiSummaryCleanupScope.cancel()
        BotWebhookService.shutdown(webhookLifecycleId)
        cacheService.shutdown(cacheLifecycleId)
        shutdownFederationHttpClient()
    }
    val limiters = buildRateLimiterAssembly()
    // 1-on-1 聊天创建锁：防止同一对用户并发创建多个聊天

    // SERVER_PROFILE=lite：轻量自托管不暴露管理后台/开发者/机器人路由面；默认 full 保持全量。
    if (ServerConfig.isFullProfile) {
        // 管理后台路由（/admin/*），首个「明确未完成」模块落地
        configureAdminRouting(userRepo, postRepo, services)

        // 开发者路由（/api/developer/*、/api/developer-account/*）：authTokenRepo 与
        // participantRepo 取装配好的同一实例，不再读 DeveloperSessionAuth 顶层单例。
        configureDeveloperRouting(
            developerAnalyticsService = developerAnalyticsService,
            userRepo = userRepo,
            authTokenRepo = services.authTokenRepo,
            participantRepo = services.conversationParticipantRepo,
            loginGate = limiters.loginGate,
        )
    }

    routing {
        // AI 设置云同步：挂在 configureRouting 内，测试装配（直接调本函数）与生产装配
        // 走同一棵路由树，避免只在 Application.module 里安装导致运行时空洞。
        configureAiSettingsRoutes()
        // 插件 WASM 沙箱的干跑入口（仅管理员）——沙箱内核的第一个生产消费方。
        this@configureRouting.configurePluginWasmDryRunRoutes()
        // 全局请求体大小拦截：JSON/普通 API 限 5MB；一次性附件上传与分块上传有各自上限
        intercept(ApplicationCallPipeline.Plugins) {
            val path = call.request.path()
            if (path.startsWith("/api/bot/") &&
                call.request.headers["X-Bot-Token"].isNullOrBlank() &&
                call.request.headers[HttpHeaders.Authorization] != null &&
                call.request.headers[HttpHeaders.Authorization].bearerTokenOrNull() == null
            ) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("invalid bot authorization header"))
                finish()
                return@intercept
            }
            val method = call.request.httpMethod.value
            // 维护模式全局写拦截：**在唯一入口拦一次**，而不是逐个路由补 `rejectIfMaintenance()`。
            // 之前只有 18 处路由自己检查，而全仓 143 条写路由——打开维护模式后发动态/建会话照样成功。
            // 放行清单见 `MaintenanceGate`：admin（要能关掉它）、auth（要先登录）、health、internal、ap。
            if (MaintenanceGate.shouldBlock(
                    method = method,
                    path = path,
                    maintenanceOn = { com.maodouchat.server.service.RuntimeConfigService.isMaintenanceMode() },
                )
            ) {
                call.respond(
                    HttpStatusCode.ServiceUnavailable,
                    ErrorResponse(
                        com.maodouchat.server.service.RuntimeConfigService
                            .get(com.maodouchat.server.service.RuntimeConfigService.KEY_MAINTENANCE_MESSAGE)
                            .ifBlank { "System under maintenance" },
                        code = "MAINTENANCE",
                    ),
                )
                finish()
                return@intercept
            }
            if (method == "POST" || method == "PUT" || method == "PATCH") {
                val isAttachmentUpload = path == "/api/attachments" ||
                    path.startsWith("/api/attachment-uploads") ||
                    path.matches(attachmentChunkPathRegex)
                val isAppUpdateUpload = path == "/api/internal/app-update"
                val isStoryVideoUpload = path == "/api/stories/videos"
                val maxBytes = when {
                    isAttachmentUpload -> MAX_ATTACHMENT_CIPHER_BYTES
                    isAppUpdateUpload -> com.maodouchat.server.update.AppUpdatePublishPolicy.MAX_APK_BYTES
                    isStoryVideoUpload -> com.maodouchat.server.repository.StoryRepository.MAX_VIDEO_BYTES.toLong()
                    else -> MAX_GLOBAL_BODY_BYTES
                }
                val contentLength = call.request.header(HttpHeaders.ContentLength)?.toLongOrNull()
                if (contentLength != null && contentLength > maxBytes) {
                    val errorBody = if (isStoryVideoUpload) {
                        ErrorResponse("动态视频过大", code = "STORY_VIDEO_TOO_LARGE")
                    } else {
                        ErrorResponse("请求体过大")
                    }
                    call.respond(HttpStatusCode(413, "Request Entity Too Large"), errorBody)
                    finish()
                }
            }
        }
        configureConversationRoutes(
            userRepo = userRepo,
            commandService = services.conversationCommandService,
            participantRepository = services.conversationParticipantRepo,
            queryService = services.conversationQueryService,
            invitationService = services.groupInvitationService,
            createRateLimiter = limiters.createChatRateLimiter,
            json = json,
        )
        configureGroupInvitationRoutes(
            userRepo = userRepo,
            membershipService = services.groupMembershipService,
            invitationService = services.groupInvitationService,
            queryRepository = services.conversationQueryRepo,
            participantRepository = services.conversationParticipantRepo,
            json = json,
        )
        configureChannelViewRoutes(
            userRepo = userRepo,
            channelViewRepo = services.channelViewRepo,
        )
        configureChannelPublisherSettingsRoutes(
            userRepo = userRepo,
            channelPublisherSettingsRepo = services.channelPublisherSettingsRepo,
        )
        configureChannelStatisticsRoutes(
            channelStatisticsRepo = services.channelStatisticsRepo,
        )
        // **频道讨论群 / 评论不在 lite 的裁剪范围内**：它们是**用户功能**，不是管理/开发者/机器人面。
        // 早先这两条被误放进 `isFullProfile` 里，导致 lite 自托管上"频道评论"整块 404——
        // 而 `deploy/docker-compose.lite.yml` 明确承诺 lite「仅保留核心 IM/E2EE/**频道**/隐私/OIDC/附件」。
        // 与目标里的「零功能削减」也冲突，故移出 gate；`LiteProfileSurfaceTest` 钉住这一契约。
        configureChannelDiscussionRoutes(
            userRepo = userRepo,
            channelDiscussionRepo = services.channelDiscussionRepo,
        )
        configureChannelPostCommentRoutes(
            userRepo = userRepo,
            channelPostCommentRepo = services.channelPostCommentRepo,
        )
        configureFriendRoutes(
            userRepository = userRepo,
            friendRepository = services.friendRepo,
            requestRateLimiter = limiters.friendRequestRateLimiter,
            json = json,
        )
        configureClientSyncRoutes(
            chatFolderRepository = services.chatFolderRepo,
            clientPrefsRepository = services.clientPrefsRepo,
        )
        configureStoryRoutes(
            userRepo = userRepo,
            storyRepo = services.storyRepo,
        )
        configureChatTopicRoutes(
            userRepo = userRepo,
            chatTopicRepo = services.chatTopicRepo,
        )
        configureGroupAdminRoutes(
            userRepo = userRepo,
            groupMembershipService = services.groupMembershipService,
            groupProfileRepo = services.groupProfileRepo,
            groupModerationRepo = services.groupModerationRepo,
            groupInvitationService = services.groupInvitationService,
            conversationQueryRepo = services.conversationQueryRepo,
            conversationParticipantRepo = services.conversationParticipantRepo,
            avatarRateLimiter = limiters.avatarRateLimiter,
            groupAuditRepo = services.groupAuditRepo,
            signalKeyRepo = services.signalKeyRepo,
            senderKeyDistributionRepo = services.senderKeyDistributionRepo,
            json = json,
        )
        configureSignalCallRoutes(
            userRepo = userRepo,
            signalKeyRepository = services.signalKeyRepo,
            conversationQueryRepository = services.conversationQueryRepo,
            preKeyFetchLimiter = limiters.preKeyFetchTracker,
            signalingRepo = signalingRepo,
            callInviteRateLimiter = callInviteRateLimiter,
            turnCredentialService = turnCredentialService,
            json = json,
            accountSecurityActionGate = limiters.accountSecurityActionGate,
        )
        if (ServerConfig.isFullProfile) {
            configureBotRoutes(
                userRepo = userRepo,
                starMessageRepo = services.starMessageRepo,
                pinnedMessageRepo = services.pinnedMessageRepo,
                serviceMessageRepo = services.serviceMessageRepo,
                groupMembershipService = services.groupMembershipService,
                groupProfileRepo = services.groupProfileRepo,
                groupModerationRepo = services.groupModerationRepo,
                groupInvitationService = services.groupInvitationService,
                conversationCommandService = services.conversationCommandService,
                conversationParticipantRepo = services.conversationParticipantRepo,
                conversationQueryRepo = services.conversationQueryRepo,
                botSendRateLimiter = limiters.botSendRateLimiter,
                json = json,
                messagingV2Repository = messagingV2Repository,
            )
        }

        // 联邦门面：默认关闭时工厂返回 null（inbox 继续 501），此时不占用任何后台资源。
        val federationService = if (ServerConfig.federationInboundEnabled) {
            ActivityPubFederationFactory.build(
                enabled = true,
                actorSeed = FederationActorKey.deriveSeed(ServerConfig.jwtSecret),
                baseUrl = ServerConfig.baseUrl,
                queue = DbActivityPubDeliveryQueue(),
                httpGet = { uri -> federationHttpGet(uri) },
                httpPost = { uri, headers, body -> federationHttpPost(uri, headers, body) },
            )
        } else {
            null
        }
        // 出站投递循环：与维护循环共用同一 scope，ApplicationStopped 时随之一并取消。
        // 每轮异常只记日志、不退出循环——单次投递失败会由队列自己按退避重排。
        federationService?.let { service ->
            aiSummaryCleanupScope.launch {
                while (isActive) {
                    runCatching { service.pumpDeliveries() }
                        .onSuccess { result ->
                            // **只有"放弃"值得 warn**：重试是正常的退避过程，逐条打日志会把日志淹掉。
                            // 但"放弃"意味着这条活动**永远送不出去了**（连续 10 次失败），
                            // 不记就等于静默丢弃——联邦关系会停留在"本端以为关注了、对端没收到"。
                            if (result.givenUp > 0) {
                                federationLog.warn(
                                    "federation delivery gave up: {} of {} activities exceeded retry budget",
                                    result.givenUp,
                                    result.attempted,
                                )
                            }
                        }
                        .onFailure { federationLog.warn("federation delivery pump failed", it) }
                    delay(FEDERATION_PUMP_INTERVAL_MS)
                }
            }
        }

        // 频道侧主动联邦关注入口（B1 收尾）：把 followRemote 接出来，否则它没有生产调用方。
        // 放在 federationService 创建之后；lite 档同样可用（联邦开关本身决定是否 503）。
        configureChannelFederationRoutes(
            userRepo = userRepo,
            conversationParticipantRepo = services.conversationParticipantRepo,
            channelSubscriptionRepo = services.channelSubscriptionRepo,
            federationService = federationService,
            // 独立配额：本端点每次会**发起出站请求**，与"写一条评论"的开销不同量级。
            rateLimiter = limiters.federationFollowRateLimiter,
        )

        // Authentication and public identity routes.
        configureAuthRoutes(
            cacheService = cacheService,
            userRepo = userRepo,
            authTokenRepo = services.authTokenRepo,
            pushTokenRepo = pushTokenRepo,
            loginIpRateLimiter = limiters.loginIpRateLimiter,
            loginEmailRateLimiter = limiters.loginEmailRateLimiter,
            sendCodeRateLimiter = limiters.sendCodeRateLimiter,
            sendCodeIpRateLimiter = limiters.sendCodeIpRateLimiter,
            publicProfileRateLimiter = limiters.publicProfileRateLimiter,
            loginGate = limiters.loginGate,
            sessionService = services.sessionService,
            oidcStartRateLimiter = limiters.oidcStartRateLimiter,
            oidcCallbackRateLimiter = limiters.oidcCallbackRateLimiter,
            oidcExchangeRateLimiter = limiters.oidcExchangeRateLimiter,
            federationService = federationService,
        )

        // 官网静态页面（无需认证）

        configurePublicSiteRoutes()
        configureAttachmentRoutes(
            userRepo = userRepo,
            encryptedAttachmentRepo = services.encryptedAttachmentRepo,
            conversationParticipantRepo = services.conversationParticipantRepo,
            conversationQueryRepo = services.conversationQueryRepo,
            rateLimiter = limiters.aiRateLimiter,
            messagingV2Repository = messagingV2Repository,
        )
        configureAuthSessionRoutes(
            mfaService = com.maodouchat.server.service.MfaService(),
            sessionService = services.sessionService,
            totpManageRateLimiter = limiters.totpManageRateLimiter,
        )
        configureAccountRoutes(
            userRepo = userRepo,
            postRepo = postRepo,
            authTokenRepo = services.authTokenRepo,
            pushTokenRepo = pushTokenRepo,
            sessionService = services.sessionService,
            notificationPreferenceRepo = notificationPreferenceRepo,
            nearbyRepo = services.nearbyRepo,
            cacheService = cacheService,
            groupMediaReferenceRepo = services.groupMediaReferenceRepo,
            encryptedAttachmentRepo = services.encryptedAttachmentRepo,
            conversationParticipantRepo = services.conversationParticipantRepo,
            conversationQueryRepo = services.conversationQueryRepo,
            userSearchRateLimiter = limiters.userSearchRateLimiter,
            nearbyUpdateRateLimiter = limiters.nearbyUpdateRateLimiter,
            nearbyQueryRateLimiter = limiters.nearbyQueryRateLimiter,
            avatarRateLimiter = limiters.avatarRateLimiter,
            json = json,
            accountSecurityActionGate = limiters.accountSecurityActionGate,
        )
        configurePollLegacyRoutes(
            userRepo = userRepo,
            conversationParticipantRepo = services.conversationParticipantRepo,
            conversationQueryRepo = services.conversationQueryRepo,
            json = json,
        )
        // 用户侧 Bot Inline Query / WebApp initData 路由：在 full 与 lite 档位下均注册，避免 lite 档缺失用户入口。
        configureBotUserFeatureTableRoutes(
            specs = BOT_USER_FEATURE_TABLE,
            userRepo = userRepo,
            conversationParticipantRepo = services.conversationParticipantRepo,
            rateLimiter = limiters.botCreateRateLimiter,
        )
        if (ServerConfig.isFullProfile) {
            configureBotUserRoutes(
                userRepo = userRepo,
                conversationParticipantRepo = services.conversationParticipantRepo,
                commandService = services.conversationCommandService,
                conversationQueryRepo = services.conversationQueryRepo,
                groupMembershipService = services.groupMembershipService,
                botCreateRateLimiter = limiters.botCreateRateLimiter,
                botTokenRateLimiter = limiters.botTokenRateLimiter,
                createChatRateLimiter = limiters.createChatRateLimiter,
                json = json,
            )
        }
        configureReportModerationRoutes(
            userRepo = userRepo,
            postRepo = postRepo,
            reportRepo = services.reportRepo,
            moderationRuleRepo = services.moderationRuleRepo,
            authTokenRepo = services.authTokenRepo,
            pushTokenRepo = pushTokenRepo,
            sessionService = services.sessionService,
            conversationParticipantRepo = services.conversationParticipantRepo,
            reportRateLimiter = limiters.reportRateLimiter,
            json = json,
            messagingV2Repository = messagingV2Repository,
            storyRepo = services.storyRepo,
        )
        configureSocialPostRoutes(
            userRepo = userRepo,
            postRepo = postRepo,
            moderationRuleRepo = services.moderationRuleRepo,
            aiGateway = aiGateway,
            conversationParticipantRepo = services.conversationParticipantRepo,
            conversationQueryRepo = services.conversationQueryRepo,
            starMessageRepo = services.starMessageRepo,
            pinnedMessageRepo = services.pinnedMessageRepo,
            postRateLimiter = limiters.postRateLimiter,
            postImageRateLimiter = limiters.postImageRateLimiter,
            commentRateLimiter = limiters.commentRateLimiter,
            postLikeRateLimiter = limiters.postLikeRateLimiter,
            commentLikeRateLimiter = limiters.commentLikeRateLimiter,
            json = json,
        )
    }
}

private val federationLog = org.slf4j.LoggerFactory.getLogger("com.maodouchat.server.plugins.Federation")

/** 联邦出站投递循环的间隔：30 秒。取太短会空转扫表，太长会让退避最早的 30 秒失去意义。 */
private const val FEDERATION_PUMP_INTERVAL_MS: Long = 30_000L

/**
 * 联邦出站/取键用的 HTTP 客户端。**懒创建**：联邦关闭时永远不会被实例化，
 * 因此不改变既有的启动开销与线程数。
 */
private val federationClientLock = Any()
private var federationHttpClientOrNull: io.ktor.client.HttpClient? = null

/**
 * 取联邦 HTTP 客户端（**按需创建、可重建**）。
 *
 * 为什么不用 `by lazy`：CIO 引擎会拉起自己的 selector/dispatcher 线程，
 * 而 `ApplicationStopped` 里必须把它关掉（测试里每个 `testApplication` 都会跑一次，
 * 不关就跨测试累积线程）。但 `lazy` 关掉后就再也不重建，第二次启动会拿到已关闭的实例、
 * 所有请求都抛 `Client already closed`——**比线程泄漏更难查**。
 * 所以用「可空 + 加锁重建」：关的时候置空，下次用到再建。
 */
private fun federationHttpClient(): io.ktor.client.HttpClient = synchronized(federationClientLock) {
    federationHttpClientOrNull ?: io.ktor.client.HttpClient(io.ktor.client.engine.cio.CIO)
        .also { federationHttpClientOrNull = it }
}

/** 关闭并按需清空；未创建过则什么都不做。 */
private fun shutdownFederationHttpClient() {
    synchronized(federationClientLock) {
        federationHttpClientOrNull?.let { runCatching { it.close() } }
        federationHttpClientOrNull = null
    }
}

/**
 * 取远端 actor 文档：返回 (状态码, body)。
 *
 * **出站前先过 SSRF 校验**（[com.maodouchat.server.common.FederationOutboundGuard]）：
 * 自从 `followRemote` 被接到用户可调用的端点后，目标主机名就由**用户输入**决定，
 * 不能再假设"对端是我们自己挑的公开地址"。
 */
private suspend fun federationHttpGet(uri: String): Pair<Int, String> {
    com.maodouchat.server.common.FederationOutboundGuard.rejectReason(uri)?.let { reason ->
        federationLog.warn("federation outbound blocked: {} ({})", uri, reason)
        return 0 to ""
    }
    val response = federationHttpClient().get(uri)
    return response.status.value to response.bodyAsText()
}

/** 发送已签名请求：返回状态码。 */
private suspend fun federationHttpPost(
    uri: String,
    headers: Map<String, String>,
    body: ByteArray,
): Int {
    com.maodouchat.server.common.FederationOutboundGuard.rejectReason(uri)?.let { reason ->
        federationLog.warn("federation outbound blocked: {} ({})", uri, reason)
        return 0
    }
    return federationHttpClient().post(uri) {
        headers.forEach { (name, value) -> header(name, value) }
        setBody(body)
    }.status.value
}

