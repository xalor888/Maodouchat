package com.maodouchat.server.plugins

/**
 * 按配置装配联邦子系统（B1 第十八片）。
 *
 * 只做**组装**：给齐依赖就返回门面，`enabled = false` 就返回 `null`——调用方据此把
 * `inboxProcessor` 传 `null`，路由维持 501（与今天行为一致）。
 *
 * 之所以把组装单独抽出来：这样「开/关」与「依赖顺序」都能被单测覆盖，
 * 而不必在 `AuthRoutesAssembly` 里靠读代码确认。
 */
internal object ActivityPubFederationFactory {

    /**
     * @param enabled 是否装配（来自 `ServerConfig.federationInboundEnabled`）
     * @param actorSeed 用于派生 actor Ed25519 私钥的 32 字节种子
     * @param baseUrl 本实例基址（用于 `localBaseUrl` 与 `keyId`）
     * @param queue 队列（生产传 DB 实现，测试传内存实现）
     * @param httpGet 取远端 actor 文档（返回 状态码 to body）
     * @param httpPost 发送已签名请求（返回状态码）
     */
    fun build(
        enabled: Boolean,
        actorSeed: ByteArray,
        baseUrl: String,
        queue: ActivityPubDeliveryQueue,
        httpGet: suspend (uri: String) -> Pair<Int, String>,
        httpPost: suspend (uri: String, headers: Map<String, String>, body: ByteArray) -> Int,
        clock: () -> Long = System::currentTimeMillis,
    ): ActivityPubFederationService? {
        if (!enabled) return null
        val normalizedBase = baseUrl.trimEnd('/')
        if (normalizedBase.isBlank() || actorSeed.size != ED25519_SEED_BYTES) return null

        val keyPair = FederationActorKey.deriveKeyPairFromSeed(actorSeed)
        val keyId = "$normalizedBase/ap/channels/self#main-key"
        val sender = ActivityPubHttpSender(
            keyId = keyId,
            privateKey = { keyPair.private },
            hostFor = { uri -> runCatching { java.net.URI(uri).host }.getOrNull() },
            dateHeader = {
                java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME
                    .format(java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC))
            },
            post = httpPost,
        )
        val worker = ActivityPubDeliveryWorker(queue = queue, sender = sender.sender(), clock = clock)
        val keyResolver = ActivityPubRemoteKeyResolver(
            fetch = ActivityPubKeyFetcher(get = httpGet).fetcher(),
            clock = clock,
        )
        val inbox = ActivityPubInboxProcessor(
            localBaseUrl = normalizedBase,
            resolveKey = keyResolver::resolve,
            // 跨实例去重：用数据库票据（进程内实现在多节点下会各算一次，保护减半）
            replayGuard = com.maodouchat.server.db.DbActivityPubReplayGuard(clock = clock),
            clock = clock,
        )
        return ActivityPubFederationService(
            queue = queue,
            deliveryWorker = worker,
            inboxProcessor = inbox,
            actorInboxResolver = { actorUri ->
                httpGet(actorUri).takeIf { it.first in 200..299 }
                    ?.let { (_, body) -> ActivityPubActivities.parseActorInbox(body) }
            },
            clock = clock,
        )
    }

    /** RFC 8032 Ed25519 种子长度。 */
    const val ED25519_SEED_BYTES: Int = 32
}
