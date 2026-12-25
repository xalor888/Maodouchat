# B1 最后一段接线：**已应用**（保留作历史记录）

> **状态：全部三节都已落地，不要照着再写一遍。**
>
> - 装配点：`AuthRoutesAssembly.kt` 传了 `inboxProcessor = federationService?.inbox()` 与 `onFollowAccepted`；
> - 工厂与队列：`Routing.kt` 在 `FEDERATION_INBOUND_ENABLED` 为真时用 `ActivityPubFederationFactory.build(...)`
>   构造（内部含 `DbActivityPubDeliveryQueue` + `ActivityPubHttpSender` + worker）；
> - 投递循环：同文件的 `aiSummaryCleanupScope.launch { while (isActive) { service.pumpDeliveries(); delay(...) } }`。
>
> **本文此前长期标着"未应用"**，而代码早已接线完成——这会让下一个维护者照着补丁**重复实现一遍**。
> 现在改成历史记录：下面的代码片段只用于**对照现状**，不是待办。
>
> 验证方式（任选其一）：
> - `grep -n "inboxProcessor = federationService" server/src/main/kotlin/com/maodouchat/server/plugins/auth/AuthRoutesAssembly.kt`
> - `cd server && ../gradlew test --tests '*ActivityPubTwoInstanceLoopTest*'`（双实例回路：真签名、真队列、真投递）
> - `grep -n "pumpDeliveries" server/src/main/kotlin/com/maodouchat/server/plugins/Routing.kt`

## 1. 在 `AuthRoutesAssembly.kt:35` 传入处理器

现状：

```kotlin
configureFederationDiscoveryRoutes(
    rateLimiter = publicProfileRateLimiter,
)
```

改为（`federationService` 由上层传入，见第 2 节）：

```kotlin
configureFederationDiscoveryRoutes(
    rateLimiter = publicProfileRateLimiter,
    inboxProcessor = federationService?.inbox(),
)
```

`federationService` 为 `null`（即联邦关闭）时，路由维持 **501** —— 与今天行为完全一致。

## 2. 构造门面（放在应用装配处，DB 初始化之后）

> **提示**：Round 219 已把这一节的组装逻辑实现为 `ActivityPubFederationFactory.build(...)`（含开关、种子长度与 baseUrl 校验，关闭时返回 `null`）。
> 接线时只需调用它并把结果传给第 1 节的 `inboxProcessor`，无需手抄下面这段。

```kotlin
// 只有显式开启才装配：默认关闭，501 是刻意的安全默认（见 ServerConfig.federationInboundEnabled）
val federationService: ActivityPubFederationService? =
    if (ServerConfig.federationInboundEnabled) {
        val queue = DbActivityPubDeliveryQueue()
        val keyPair = FederationActorKey.deriveKeyPairFromSeed(
            // 种子派生方式与 FederationDiscoveryRouting 中一致：
            // HKDF-SHA256(salt="maodou-federation", info="actor-ed25519-seed") over JWT_SECRET
            FederationActorKey.actorSeed(ServerConfig.jwtSecret),
        )
        val http = HttpClient(CIO) { install(HttpTimeout) { requestTimeoutMillis = 10_000 } }
        val sender = ActivityPubHttpSender(
            keyId = "${ServerConfig.baseUrl.trimEnd('/')}/ap/channels/self#main-key",
            privateKey = { keyPair.private },
            hostFor = { uri -> runCatching { java.net.URI(uri).host }.getOrNull() },
            dateHeader = { java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME
                .format(java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)) },
            post = { uri, headers, body ->
                http.post(uri) {
                    headers.forEach { (k, v) -> header(k, v) }
                    setBody(body)
                }.status.value
            },
        )
        val worker = ActivityPubDeliveryWorker(queue = queue, sender = sender.sender())
        ActivityPubFederationService(queue = queue, deliveryWorker = worker, inboxProcessor = /* 见下 */ null)
    } else null
```

`inboxProcessor` 现在也**无需自己写**了（Round 217 补齐）：

```kotlin
val keyFetcher = ActivityPubKeyFetcher(get = { uri ->
    val resp = http.get(uri)
    resp.status.value to resp.bodyAsText()
})
val keyResolver = ActivityPubRemoteKeyResolver(fetch = keyFetcher.fetcher())
val inboxProcessor = ActivityPubInboxProcessor(
    localBaseUrl = ServerConfig.baseUrl.trimEnd('/'),
    resolveKey = keyResolver::resolve,
    replayGuard = ActivityPubReplayGuard(),
)
```

把上面的 `inboxProcessor = null` 换成这个实例即可。

## 3. 起周期投递循环（DB 就绪之后）

```kotlin
launch(Dispatchers.IO) {
    while (isActive) {
        runCatching { federationService?.pumpDeliveries() }
            .onFailure { log.warn("federation delivery pump failed", it) }
        delay(30_000)
    }
}
```

**硬约束**：`DbActivityPubDeliveryQueue` 每个方法各自开事务，因此循环必须在 DB 初始化完成后启动。

## 4. 验收（三步）

```bash
# 1) 编译
cd server && ../gradlew compileKotlin

# 2) route 默认行为不变（未开启联邦 → 501）
../gradlew test --tests 'com.maodouchat.server.FederationDiscoveryRouteTest'

# 3) 开启后真库投递
POSTGRES_TEST_DATABASE_URL="jdbc:postgresql://127.0.0.1:5432/maodouchat_test?user=$(whoami)" \
FEDERATION_INBOUND_ENABLED=true ../gradlew postgresIntegrationTest --tests '*DeliveryQueue*'
```

三步全绿才算接线完成；**在此之前 B1 保持"协议已就绪、未接线"的表述**。
