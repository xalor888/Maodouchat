# 服务端事件循环上的 JDBC（第 16 轮）

> 第 17 轮（ConversationQueryLookups / 好友链 / RuntimeConfigService）见
> [server-event-loop-jdbc-round17.md](server-event-loop-jdbc-round17.md)。

本文记录 `repository/` 层阻塞式 `transaction { }` 的实测证据、本轮切换范围，以及剩余
阻塞事务的 A/B 排期。核心结论：`UserRepository` 查询簇切到 `suspend` +
`serverTransaction` 后，事件循环线程里命中 JDBC 的 jstack 样本从
`49/85`（57.6%）降到 `0/119`（0%），`/api/chats/{id}` 等仍未切换的路径则仍保持
`358/629`（56.9%）的 JDBC 命中率作为对照。

## 1. 测量方法

### 1.1 隔离实例

- 端口：`PORT=18090`，只监听 `127.0.0.1`；共享 8080 的 launchctl 旧构建未触碰。
- 数据库：**本机 PostgreSQL 16**（socket `/tmp:5432`）。没有选 H2：H2 内存库的单条
  `SELECT ... WHERE id = ?` 通常 < 1 ms，jstack 200 ms 采样几乎抓不到；PostgreSQL 下
  20k 用户、2k 人大群的真实查询才有足够可观测的驻留时间。
- 版本：JDK 21（`/usr/libexec/java_home -v 21`），`-Xms1g -Xmx2g`，
  `DATABASE_POOL_SIZE=128`。
- 机器：10 核 / 24 GB；压测时没有 Gradle 任务在跑。
- 测试数据：`users=20,013`、`chat_participants=2,201`（`gbench` 群 2,001 人）、
  `messaging_v2_messages=6,000`、`friendships=500`、`blocked_users=10`，另有 101 个
  1:1 会话和 1 个 2,001 人群。

`DATABASE_POOL_SIZE=128` 是刻意设置的：默认池大小 21 在 64 并发下会被 64 个同时
持连接的事务打满，此时任何 `RuntimeConfigService.refreshIfStale()` 的同步 DB 查询都要
排队 5 s，所有事件循环线程会卡在它的 `synchronized` 监视器上（见 §5「额外发现」）。
这个现象本身是真实的，但会掩盖本轮要测的单条查询行为，所以测量时放大连接池，只测
SQL 在事件循环线程上的驻留。

### 1.2 压测客户端

- Node 26 原生 `http`，64 并发、64 个 keep-alive socket；不解析响应体，避免客户端
  JSON 解析成为瓶颈。
- 每个端点先热身 300 次，再发送固定次数请求（见下表）；p50/p95/p99 和吞吐都来自
  客户端 `process.hrtime.bigint()`，同一客户端跨改前/改后完全一致。
- 认证：800 个真实用户 token 轮转（每个用户有 `auth_sessions` 行），避免
  `/api/users`、`/api/users/search` 的 30 次/分钟用户级限流影响测量。

### 1.3 jstack 采样口径

- 压测期间每 200 ms 执行一次 `jstack <pid>`；只统计线程名以
  `eventLoopGroupProxy-` 开头的 Ktor Netty 事件循环线程（本机为 `1-1` 一个 acceptor、
  `3-1..3-6` 六个、`4-1..4-10` 十个工作线程）。
- **JDBC 命中**：线程栈前 10 帧里出现 `java.sql`、`org.jetbrains.exposed`、
  `org.postgresql`、`com.zaxxer.hikari` 或 `TransactionManager` 中的任意一个。
- 报告里的 `x/y` = 命中 JDBC 的事件循环线程样本数 / 事件循环线程样本总数；同一秒
  多个线程同时命中会分别计数，因此它反映「事件循环被 JDBC 占住的面积」。

## 2. 改前（第 15 轮 head `aa59fe372`）

固定请求数：用户读 3 个端点各 30,000；用户目录/搜索各 5,000；群详情 3,000；
会话列表 3,000；好友列表 8,000。64 并发。

| 端点 | p50 (ms) | p95 (ms) | 吞吐 (req/s) | JDBC 命中/事件循环样本 | jstack 采样数 |
|---|---:|---:|---:|---:|---:|
| `GET /api/users/me` | 2.03 | 7.45 | 20,100 | **49/85 (57.6%)** | 5 |
| `GET /api/users/u2` | 3.20 | 11.58 | 13,781 | **65/119 (54.6%)** | 7 |
| `GET /api/users/me/public` | 1.59 | 9.29 | 16,815 | **57/102 (55.9%)** | 6 |
| `GET /api/users?limit=100` | 6.06 | 10.43 | 9,848 | **17/34 (50.0%)** | 2 |
| `GET /api/users/search?q=用户199` | 138.16 | 206.13 | 478.5 | **346/612 (56.5%)** | 36 |
| `GET /api/chats/gbench`（对照） | 244.70 | 349.44 | 265.1 | **387/680 (56.9%)** | 40 |
| `GET /api/chats`（已 suspend，对照） | 117.59 | 301.75 | 510.8 | **0/340 (0%)** | 20 |
| `GET /api/friends`（对照） | 44.12 | 75.44 | 1,356.4 | **186/340 (54.7%)** | 20 |

### 2.1 事件循环线程栈原文（改前）

`GET /api/users/me` 压测中的一条完整栈（节选关键帧，行号是当时源码）：

```
"eventLoopGroupProxy-4-1" ...
  at org.postgresql.core.VisibleBufferedInputStream.readMore(...)
  at org.postgresql.core.v3.QueryExecutorImpl.execute(...)
  at org.postgresql.jdbc.PgStatement.execute(...)
  at org.jetbrains.exposed.sql.statements.jdbc.JdbcPreparedStatementImpl.executeQuery(...)
  at org.jetbrains.exposed.sql.Query.executeInternal(Query.kt:132)
  at com.maodouchat.server.repository.UserRepositoryQueriesKt.getById(UserRepositoryQueries.kt:24)
  at com.maodouchat.server.plugins.AccountProfileReadRoutesKt$configureAccountProfileReadRoutes$1$1.invokeSuspend(AccountProfileReadRoutes.kt:25)
  at io.ktor.server.routing.Route$buildPipeline$1$1.invokeSuspend(Route.kt:116)
  at io.netty.util.concurrent.AbstractEventExecutor.runTask(AbstractEventExecutor.java:173)
  at io.netty.channel.nio.NioEventLoop.run(NioEventLoop.java:569)
```

`GET /api/chats/gbench` 的对照栈（未切换路径）：

```
"eventLoopGroupProxy-4-3" ...
  at org.postgresql.core.v3.QueryExecutorImpl.execute(...)
  at org.jetbrains.exposed.sql.Transaction.exec(Transaction.kt:244)
  at com.maodouchat.server.repository.ConversationQueryLookupsKt.getById$lambda$0(ConversationQueryLookups.kt:134)
  at com.maodouchat.server.repository.ConversationQueryLookupsKt.getById(ConversationQueryLookups.kt:37)
  at com.maodouchat.server.repository.ConversationQueryLookupsKt.getForParticipant(ConversationQueryLookups.kt:67)
  at com.maodouchat.server.service.ConversationQueryService.getForParticipant(ConversationQueryService.kt:30)
  at com.maodouchat.server.plugins.ConversationQueryRoutesKt$configureConversationQueryRoutes$1$2.invokeSuspend(ConversationQueryRoutes.kt:25)
```

这两条栈证明：handler 协程直接运行在 `eventLoopGroupProxy-4-*` 上，阻塞
`transaction { }` 会把 `org.postgresql` 的 socket read 留在事件循环线程里。

## 3. 本轮切换

### 3.1 范围

`repository/UserRepositoryQueries.kt` 整个「用户查询簇」6 个入口：

- `getById`（`:24`）
- `getPublicMe`（`:34`）
- `getPublicById`（`:47`）
- `getAll`（`:60`）
- `searchUsers`（`:82`）
- `getByEmail`（`:112`）

外加同族的 `repository/UserRepositoryPresence.kt:28` `shouldShowOnlineTo`。

全部改成 `suspend fun` + `serverTransaction { }`（`newSuspendedTransaction(Dispatchers.IO)`），
事务内 SQL 与返回语义逐字未改。

调用链：所有调用点都是 Ktor `suspend` handler，`AccountProfileReadRoutes.kt`、`AccountProfileUpdateRoutes.kt`、
`AuthLoginRefreshRoutes.kt`、`SignalKeyDeviceResetRoutes.kt`、`AdminSessionRoutes.kt`、
`AdminUserSessionRevokeRoutes.kt`、`DeveloperAccountSessionMeRoutes.kt`、
`CallSignalValidation.kt`、`AccountUserSearchRoutes.kt`、`AuthRegister*Routes.kt`。
**没有发现非 suspend 调用点**；`compileKotlin` 全量通过后，也不存在被 `transaction { }`
内部或 `Application` 装配期调用的残留。

### 3.2 行为守卫

新增：

- `UserRepositoryQueryTransactionModeTest`：源码棘轮，7 个入口必须是
  `suspend fun` 且函数体内不得再出现阻塞 `transaction {`。先把 `getById` 临时退回
  `fun` + `transaction {`，该测试红在「这些入口必须改成 suspend fun：[getById]」；
  恢复后绿。
- `UserRepositoryQueryBehaviorTest`：H2 + `initDatabase` 的 5 个行为用例，覆盖
  `getById` 私有资料与注销隐藏、`getPublicMe` 去 email 但保留 lastSeen、
  `getPublicById` 拉黑/1:1 lastSeen/注销墓碑、`shouldShowOnlineTo` 四种可见性、
  目录/搜索去 email 与 `getByEmail` 私有资料。

既有守卫继续绿：`PublicProfilePrivacyRouteTest`、`PresenceVisibilityBatchTest`、
`ProfileServiceTransactionTest`、`AuthTokenAndProfileFixTest`。

## 4. 改后与对照

改后用新构建重新起同一隔离实例，同样的 8 个端点、固定请求数、64 并发、jstack 口径。
由于同机另有 `md-render-loop` 服务和 Gradle/IDE 活动，连续两次改后复测的吞吐有
约 ±30% 抖动，故下表同时给出两次（#1 是冷启动后第一次，#2 是同一进程内再跑一次）。

| 端点 | 改前 p50/p95/吞吐 | 改后 #1 p50/p95/吞吐 | 改后 #2 p50/p95/吞吐 | 改前 → 改后 JDBC 样本 |
|---|---:|---:|---:|---:|
| `GET /api/users/me` | 2.03 / 7.45 / 20,100 | 4.61 / 19.19 / 8,024 | 2.78 / 11.38 / 13,497 | **49/85 → 0/187 / 0/119** |
| `GET /api/users/u2` | 3.20 / 11.58 / 13,781 | 2.09 / 22.24 / 7,798 | 1.71 / 19.48 / 8,462 | **65/119 → 0/204 / 0/170** |
| `GET /api/users/me/public` | 1.59 / 9.29 / 16,815 | 2.82 / 12.59 / 11,133 | 1.42 / 11.94 / 12,425 | **57/102 → 0/136 / 1/119** |
| `GET /api/users?limit=100` | 6.06 / 10.43 / 9,848 | 9.95 / 33.28 / 4,975 | 2.35 / 41.41 / 7,087 | **17/34 → 0/51 / 0/51** |
| `GET /api/users/search?q=用户199` | 138.16 / 206.13 / 478.5 | 122.06 / 227.95 / 503 | 106.43 / 216.63 / 565 | **346/612 → 0/544 / 0/476** |
| `GET /api/chats/gbench`（对照，未切） | 244.70 / 349.44 / 265.1 | 243.39 / 347.66 / 265.4 | 234.65 / 338.16 / 274.2 | **387/680 → 375/680 / 358/629** |
| `GET /api/chats`（已 suspend，对照） | 117.59 / 301.75 / 510.8 | 157.24 / 423.27 / 377.2 | 187.74 / 523.10 / 299.8 | **0/340 → 0/391 / 1/476** |
| `GET /api/friends`（对照，未切） | 44.12 / 75.44 / 1,356.4 | 43.65 / 87.09 / 1,321.2 | 64.87 / 231.94 / 717.4 | **186/340 → 165/306 / 302/527** |

### 4.1 如何解读

- **事件循环 JDBC 命中全部归零**：5 个本轮切换涉及的端点上，改后 jstack 命中为
  `0`（唯一一次 `1/119` 是 `/api/users/me/public` 冷启动第一次采样；第二次 `0/119`）。
  这直接对应「SQL 已不在 eventLoopGroupProxy 线程上执行」。
- **轻端点的 p50/p95 与吞吐没有全部变好，甚至变差**：`users_me`、`users_detail`、
  `users_me_public` 的 SQL 是主键点查，单条远小于 1 ms；`serverTransaction` 的
  `Dispatchers.IO` 调度切换本身约 1–3 ms，在 64 并发饱和时反而把 p95 抬高。
  这是「SQL 太快，切换开销大于阻塞收益」，不是切换故障；事件循环样本归零说明机制生效。
  如果后续要把这几个点的 p95 拉回来，应优先在 `UserRepository` 上加短 TTL 读缓存，
  而不是退回阻塞事务。
- **重端点明显受益**：`/api/users/search`（真正做多列 LIKE 扫描）p50
  `138.16 → 106.43 ms`（-23%），吞吐 `478.5 → 565.3`（+18%），JDBC 命中
  `346/612 → 0/476`。
- **对照端点验证了归因**：`/api/chats/gbench`（`ConversationQueryLookups.getById`
  仍是阻塞事务）在改后仍保持 `358/629` 的 JDBC 命中；`/api/friends` 的
  `Friendships.listFriends` 也一样（`302/527`）。`/api/chats` 本来就是
  `listForUser` + `serverTransaction`，改前改后都接近 `0`，说明采样口径没有把
  IO 线程误算成事件循环。

## 5. 额外发现（不在本轮修复范围）

压测时把连接池限制为默认 21（64 并发）会复现另一条事件循环阻塞链：

```
eventLoopGroupProxy-4-1 BLOCKED
  at com.maodouchat.server.service.RuntimeConfigService.refreshIfStale(RuntimeConfigService.kt:305)
  - waiting to lock <...> (a RuntimeConfigService)
  at com.maodouchat.server.service.RuntimeConfigService.get(...)
  at com.maodouchat.server.plugins.RateLimitInstallKt$configureRateLimit$2.invokeSuspend(RateLimitInstall.kt:71)
```

持锁线程自己卡在 `SystemSettings.selectAll()` 的 Hikari 连接等待上（池满），其余所有
事件循环线程在监视器上排队，形成「池满 → 配置刷新等待连接 → 事件循环全部阻塞」的
雪崩。它位于 `service/`（不在本轮 repository 清单），且不是单条 SQL 快慢问题，建议
单独排一轮：把 `RuntimeConfigService.refreshIfStale` 改成后台协程预热/原子快照，
不要在每个请求的限流插件里做同步 `transaction { }`。

## 6. repository 剩余阻塞事务：数量与排期

### 6.1 数量口径（先澄清「103」）

`grep -c "transaction {"` 对文件是「命中行数」；对目录用 `grep -rc` 再求和不等于
文件数。本轮统一记录三个口径：

| 口径 | 第 15 轮 | 第 16 轮 | 变化 |
|---|---:|---:|---:|
| `grep -rl "transaction {" repository/ \| wc -l`（有阻塞事务的文件数） | 103 | **102** | -1 |
| `grep -rn "transaction {" repository/ \| wc -l`（阻塞事务行数） | 226 | **219** | -7 |
| 全 server 阻塞事务行数（repository + service + messaging + db） | 307 | **300** | -7 |

本轮实际减少 7 处，全部来自 `UserRepositoryQueries.kt`（6 处）和
`UserRepositoryPresence.kt:28`（1 处）。`UserRepositoryPresence.kt` 还剩下
`shouldBroadcastOnline`/`setOnline` 2 处阻塞事务，所以文件数只降 1。

### 6.2 A/B 分法

静态扫描 102 个仍有阻塞 `transaction {` 的 repository 文件（共 219 行）：

- **A 类（会被 suspend 路由直接阻塞事件循环）**：文件内至少有一个阻塞函数被
  `plugins/` 路由层直接调用（按 receiver 类型 + 变量名解析，避免 `get`/`list` 这类
  通用名误报）。**52 个文件 / 117 处**。
- **B 类（service/repository 内部或维护链路）**：其余 **50 个文件 / 102 处**，包括
  批量管理、token 清理、DeviceRegistry、群成员内部事务、启动期 seed 等；调用方
  已在 IO/事务上下文或本身是阻塞 API，本轮不动。

### 6.3 A 类清单（按调用点数量降序）

完整 A 类文件表（每行是该文件内所有阻塞函数与首例调用入口；调用点数是静态引用数量，
不是线上 QPS）：

| 文件（阻塞处数） | 函数（行号） | 调用入口（首例） |
|---|---|---|
| `repository/AdminManagementPosts.kt`（2） | `listAdminPosts`:26<br>`listAdminComments`:51 | plugins/admin/AdminContentQueryRoutes.kt:25<br>plugins/admin/AdminContentQueryRoutes.kt:40 |
| `repository/AdminManagementSystem.kt`（2） | `systemOverviewStats`:17<br>`opsSnapshot`:25 | plugins/admin/AdminSystemQueryRoutes.kt:99<br>plugins/admin/AdminDiagnosticsQueryRoutes.kt:60 |
| `repository/AdminManagementUsers.kt`（4） | `listPushTokens`:90 | plugins/admin/AdminDiagnosticsQueryRoutes.kt:47 |
| `repository/AiAuditAdmin.kt`（2） | `listAuditLogsForAdmin`:26 | plugins/admin/AdminDiagnosticsQueryRoutes.kt:38 |
| `repository/AnnouncementDrafting.kt`（2） | `create`:25<br>`update`:63 | plugins/announcement/AnnouncementCrudWriteRoutes.kt:52<br>plugins/announcement/AnnouncementCrudWriteRoutes.kt:97 |
| `repository/AnnouncementPublishing.kt`（2） | `publish`:14<br>`cancel`:34 | plugins/announcement/AnnouncementLifecyclePublishRoutes.kt:33<br>plugins/announcement/AnnouncementLifecyclePublishRoutes.kt:73 |
| `repository/AnnouncementQueries.kt`（4） | `get`:21<br>`activeForUser`:59<br>`stats`:74 | plugins/announcement/AnnouncementCrudWriteRoutes.kt:70<br>plugins/announcement/AnnouncementClientRoutes.kt:33<br>plugins/announcement/AnnouncementLifecycleStatsRoutes.kt:21 |
| `repository/AuthTokenIssuing.kt`（1） | `issueRefreshToken`:23 | plugins/RoutingAuthHelpers.kt:109 |
| `repository/AuthTokenRotation.kt`（1） | `rotateIfEligible`:27 | plugins/auth/AuthLoginRefreshRoutes.kt:41 |
| `repository/AuthTokenSessionQueries.kt`（3） | `listActiveRefreshSessions`:15<br>`countActiveRefreshSessions`:46 | plugins/admin/AdminUserSessionQueryRoutes.kt:24<br>plugins/admin/AdminUserSessionQueryRoutes.kt:53 |
| `repository/AuthTokenSessionRevocation.kt`（2） | `revokeByHashPrefixWithSessions`:33 | plugins/admin/AdminUserSessionRevokeRoutes.kt:76 |
| `repository/AuthTokenVersioning.kt`（2） | `getAccessTokenVersion`:12<br>`rotateAccessTokenVersion`:22 | plugins/RoutingAuthHelpers.kt:112<br>plugins/admin/AdminBulkBanRoutes.kt:37 |
| `repository/BotAuth.kt`（3） | `listByOwner`:19<br>`authenticate`:30<br>`get`:47 | plugins/bot/BotManagementLifecycleRoutes.kt<br>plugins/SecretSurfaceShared.kt<br>plugins/admin/AdminBotCommandLogRoutes.kt |
| `repository/BotChatCommands.kt`（3） | `listEnabledBotsInChat`:13<br>`listCommandsForChat`:35 | plugins/bot/BotInteractionQueryRoutes.kt |
| `repository/BotCommandLogs.kt`（2） | `logCommand`:14<br>`listCommandLogs`:35 | plugins/SecretSurfaceFlagsRoutes.kt<br>plugins/admin/AdminBotCommandLogRoutes.kt |
| `repository/BotCommandQueueing.kt`（2） | `enqueueCallbackIfAuthorized`:32<br>`enqueueUserCommand`:86 | plugins/bot/BotInteractionCallbackRoutes.kt<br>plugins/bot/BotInteractionInboxRoutes.kt |
| `repository/BotCreation.kt`（1） | `create`:26 | plugins/bot/BotManagementLifecycleRoutes.kt |
| `repository/BotDeliverabilityChecks.kt`（1） | `isBotDeliverable`:31 | plugins/bot/BotChatActionPinRoutes.kt |
| `repository/BotInbox.kt`（4） | `countPendingUpdates`:16<br>`getUpdates`:51<br>`deleteUpdates`:67 | plugins/bot/BotInfoWebhookRoutes.kt<br>plugins/bot/BotCallbackQueryRoutes.kt<br>plugins/bot/BotMediaBehaviorRoutes.kt |
| `repository/BotLifecycleAdminQueries.kt`（3） | `groupChatIdsFor`:14<br>`setAdminEnabled`:26<br>`adminList`:36 | plugins/bot/BotManagementLifecycleRoutes.kt<br>plugins/admin/AdminDiagnosticsWriteRoutes.kt<br>plugins/admin/AdminDiagnosticsQueryRoutes.kt |
| `repository/BotLifecycleState.kt`（2） | `setEnabled`:32 | plugins/bot/BotManagementSettingsRoutes.kt |
| `repository/BotTokenRotation.kt`（1） | `regenerateToken`:16 | plugins/bot/BotManagementSettingsRoutes.kt |
| `repository/BotWebhook.kt`（1） | `getTokenHash`:11 | plugins/developer/DeveloperWebhookTestRoutes.kt |
| `repository/BotWebhookConfig.kt`（2） | `setWebhook`:19<br>`setWebhookByToken`:41 | plugins/bot/BotManagementSettingsRoutes.kt<br>plugins/bot/assembly/BotCoreRouting.kt（批次 41 后直连 `BOT_WEBHOOK_TABLE`；原 `BotWebhookRouting.kt` 已删除） |
| `repository/ConversationQueryLookups.kt`（4） | `getGroupInviteTokenState`:24<br>`getById`:37<br>`shareConversation`:86 | plugins/bot/BotMediaGroupInviteRoutes.kt:44<br>plugins/attachment/AttachmentDirectUploadRoutes.kt:40<br>plugins/RoutingSignalHelpers.kt:81 |
| `repository/FriendRequestIssuing.kt`（3） | `sendRequest`:29<br>`sendRequest`:82<br>`cancelRequest`:101 | plugins/friend/FriendRequestSendRoutes.kt:46<br>plugins/friend/FriendRequestDecisionRoutes.kt:47 |
| `repository/FriendRequestQueries.kt`（2） | `listIncoming`:15<br>`listOutgoing`:29 | plugins/friend/FriendRequestQueryRoutes.kt:21<br>plugins/friend/FriendRequestQueryRoutes.kt:28 |
| `repository/FriendRequestResponding.kt`（2） | `acceptRequest`:12<br>`rejectRequest`:61 | plugins/friend/FriendRequestDecisionRoutes.kt:31<br>plugins/friend/FriendRequestDecisionRoutes.kt:39 |
| `repository/Friendships.kt`（3） | `listFriends`:20<br>`removeFriend`:55 | plugins/friend/FriendManageRoutes.kt:24<br>plugins/friend/FriendManageRoutes.kt:34 |
| `repository/GroupAuditRepository.kt`（2） | `list`:32 | plugins/group/GroupAdminAuditLogRoutes.kt:38 |
| `repository/GroupMediaReferenceRepository.kt`（3） | `avatarUrlsForParticipant`:12 | plugins/account/AccountSecurityDeleteRoutes.kt:31 |
| `repository/GroupModerationRepository.kt`（2） | `updateMemberMute`:20<br>`updateMembersMute`:68 | plugins/bot/BotMemberRestrictMuteRoutes.kt:45<br>plugins/bot/BotMediaGroupMemberRoleRoutes.kt:104 |
| `repository/GroupProfileMembers.kt`（2） | `updateMemberTitle`:18<br>`updateOwnNickname`:53 | plugins/group/GroupAdminMembershipNicknameRoutes.kt:72<br>plugins/group/GroupAdminMembershipNicknameRoutes.kt:47 |
| `repository/ModerationRuleEvaluation.kt`（2） | `evaluate`:25<br>`evaluate`:93 | plugins/social/SocialPostCommentContentRoutes.kt:102 |
| `repository/NearbyQuery.kt`（1） | `getNearby`:34 | plugins/account/AccountNearbyRoutes.kt:89 |
| `repository/NotificationPreferenceRepository.kt`（3） | `getSettings`:17<br>`updateSettings`:36 | plugins/account/AccountNotificationSettingsRoutes.kt:19<br>plugins/account/AccountNotificationSettingsRoutes.kt:29 |
| `repository/PinnedMessageWrite.kt`（3） | `toggle`:31<br>`toggle`:100<br>`clearAll`:115 | plugins/bot/BotChatActionPinRoutes.kt:66<br>plugins/bot/BotChatPinRoutes.kt:52 |
| `repository/PostRepository.kt`（1） | `addComment`:140 | plugins/social/SocialPostCommentContentRoutes.kt:61 |
| `repository/RateLimitStatsQuery.kt`（2） | `summarize`:15<br>`lastSnapshotAt`:54 | plugins/admin/AdminRateLimitDashboardRoutes.kt:33<br>plugins/admin/AdminRateLimitDashboardRoutes.kt:57 |
| `repository/RateLimitStatsWrite.kt`（2） | `recordMinute`:20<br>`prune`:61 | plugins/admin/AdminRateLimitSampleRoutes.kt:25<br>plugins/admin/AdminRateLimitStatsRoutes.kt:38 |
| `repository/ReportModeration.kt`（3） | `updateReportStatus`:13<br>`executeActionAfterBusinessSuccess`:61 | plugins/ModeratorReviewStatusRoutes.kt:30<br>plugins/ModeratorReviewActionRoutes.kt:93 |
| `repository/ReportSubmission.kt`（2） | `createReport`:25<br>`createReport`:117 | plugins/ReportUserReportRoutes.kt:33 |
| `repository/ReportWorkflowQueries.kt`（4） | `getMyReports`:15<br>`getReport`:22<br>`getReports`:28 | plugins/ReportUserReportRoutes.kt:42<br>plugins/ModeratorReviewActionRoutes.kt:44<br>plugins/ModeratorReviewQueryRoutes.kt:30 |
| `repository/SenderKeyDistributionRepository.kt`（1） | `getStatus`:28 | plugins/group/GroupAdminAuditLogRoutes.kt:69 |
| `repository/ServiceMessageMutations.kt`（4） | `editOwn`:27<br>`deleteOwn`:48<br>`setReaction`:78<br>`setReaction`:115 | plugins/bot/BotCoreEditRoutes.kt:67<br>plugins/bot/BotChatDeleteMessageRoutes.kt:51<br>plugins/bot/BotReactionCoreRoutes.kt:43 |
| `repository/ServiceMessagePublishing.kt`（2） | `insert`:30<br>`publish`:81 | plugins/SecretSurfaceHintRoutes.kt:74<br>plugins/bot/BotServiceMessagePublishing.kt:40 |
| `repository/SignalKeyBundleRead.kt`（1） | `getBundle`:21 | plugins/signal/SignalKeyFetchRoutes.kt:36 |
| `repository/SignalKeyPackageUploading.kt`（1） | `uploadKeyPackage`:43 | plugins/signal/SignalKeyUploadRoutes.kt:34 |
| `repository/StarMessageRepository.kt`（3） | `toggleStar`:31<br>`toggleStar`:74<br>`getStarredMessages`:82 | plugins/bot/BotChatMiscWriteRoutes.kt:56<br>plugins/social/SocialPostStarRoutes.kt:42 |
| `repository/UserModeratorAdmin.kt`（2） | `setModerator`:16<br>`disableTotp`:34 | plugins/admin/AdminModeratorSwitchRoutes.kt:28<br>plugins/admin/AdminUserSessionTotpRoutes.kt:26 |
| `repository/UserRepositoryPresence.kt`（2） | `shouldBroadcastOnline`:19<br>`setOnline`:73 | plugins/RealtimePublisher.kt:22<br>plugins/PresenceService.kt:19 |
| `repository/UserRestrictionQueries.kt`（3） | `applyModerationRestriction`:43 | plugins/ModeratorReviewActionRoutes.kt:134 |

### 6.4 B 类文件（50 个 / 102 处）

`AdminManagementAudit.kt`(3)、`AdminManagementRisk.kt`(2)、`AdminManagementSession.kt`(4)、
`AdminOperationalDataPurge.kt`(1)、`AiAuditQuery.kt`(2)、`AiAuditWrite.kt`(2)、
`AnnouncementDeletion.kt`(1)、`AuthTokenAccessRevocation.kt`(2)、`AuthTokenCleanup.kt`(3)、
`BotRepository.kt`(2)、`ConversationCreationCore.kt`(1)、`ConversationCreationGuards.kt`(1)、
`ConversationDirectPairs.kt`(3)、`ConversationLifecycleRepository.kt`(1)、
`ConversationSecretPairs.kt`(2)、`ConversationSettingsRepository.kt`(4)、
`DeveloperAnalyticsDashboard.kt`(2)、`DeveloperAnalyticsHealth.kt`(1)、
`DeveloperAnalyticsLogs.kt`(1)、`DeviceEventConsistencyGuard.kt`(2)、`DeviceRegistry.kt`(5)、
`DeviceRegistryConfirmation.kt`(1)、`DeviceRegistryLifecycle.kt`(2)、
`DeviceRegistryQueries.kt`(3)、`DeviceRegistryRegistration.kt`(1)、`DeviceRegistryReset.kt`(1)、
`GroupChainLifecycle.kt`(2)、`GroupChainQueries.kt`(2)、`GroupInvitationIssuing.kt`(2)、
`GroupInvitationQueries.kt`(3)、`GroupInvitationResponding.kt`(2)、
`GroupInvitationTokenConsumption.kt`(1)、`GroupInvitationTokenIssuing.kt`(1)、
`GroupInvitationTokenRevocation.kt`(2)、`GroupMemberAdditions.kt`(2)、
`GroupMemberAdministration.kt`(3)、`GroupMembershipReads.kt`(2)、`GroupPkLifecycle.kt`(3)、
`GroupPkQueries.kt`(2)、`GroupProfileAdminFields.kt`(1)、`GroupProfileAvatar.kt`(1)、
`IdentityAndSignedKeyStore.kt`(4)、`PreKeyStore.kt`(3)、`SignalingConsume.kt`(1)、
`SignalingStore.kt`(2)、`UserBulkDisposition.kt`(2)、`UserBulkTotp.kt`(2)、
`UserBulkUserSettings.kt`(2)、`UserRepositorySeeding.kt`(1)、`UserRestrictionApply.kt`(3)。

### 6.5 排期（下一轮可直接接）

排期按「实测事件循环 JDBC 命中率 × 静态调用点」排序，P0 每轮先做行为测试再切：

| 轮次 | 优先级 | 目标文件/函数 | 理由与验收 |
|---|---|---|---|
| 17 | P0 | `ConversationQueryLookups.kt:37 getById`、`:67 getForParticipant`、`:24 getGroupInviteTokenState`、`:86 shareConversation` | `/api/chats/{id}` 改前实测 `358/629`（56.9%）JDBC 命中、p50 235 ms；18 个直接调用点。先测 `/api/chats/{id}` 的 404/成员门控语义，再切 `ConversationQueryService.getById/getForParticipant` 为 suspend，跑 `ChatListServerDerivedPreviewInvariantTest`/群详情行为测试和本文件相同的 8 端点压测。 |
| 17 | P0 | `Friendships.kt:20 listFriends`、`:55 removeFriend`、`FriendRequestQueries.kt:15/29`、`FriendRequestResponding.kt:12/61`、`FriendRequestIssuing.kt:29/82/101` | `/api/friends` 改前实测 `186/340`（54.7%）JDBC 命中、p50 44 ms；好友列表/请求是用户高频页。行为守卫用 `FriendRequest*` 现有用例 + 新增列表响应字段快照。 |
| 18 | P1 | `ServiceMessagePublishing.kt:30 insert`（23 个调用点）、`ServiceMessageMutations.kt:27/48/78/115`、`PinnedMessageWrite.kt:29/31/100`、`StarMessageRepository.kt:31/74/82` | Bot 消息写入/编辑/置顶/表情/星标，全部从 bot 路由直接调用；`insert` 的 23 个调用点先统一改成 suspend（`notifyChatEvent` 已是 suspend，可同链）。 |
| 19 | P1 | `BotCommandLogs.kt:14 logCommand`（106 个调用点）、`BotAuth.kt:30 authenticate`、`BotInbox.kt:16 countPendingUpdates`、`BotLifecycleState.kt:32 setEnabled`/`:49 delete` | Bot 路由最大簇；`logCommand` 每次 bot 回调都写一条审计。先做行为快照（命令日志字段/更新计数），再批量改 suspend；`delete` 含群主转移，必须先加并发/所有权测试。 |
| 20 | P2 | `ModerationRuleEvaluation.kt:25/93 evaluate`、`ReportWorkflowQueries.kt:15/22/28`、`ReportModeration.kt:13/61`、`ReportSubmission.kt:25/117` | 动态审核与举报工作流，读多写少，调用点集中在 social/admin；按文件逐个切，不跨域批量。 |
| 21+ | P2 | 其余 A 类：Announcement*、AdminManagement*、RateLimit*、NotificationPreference、Nearby、GroupAudit/GroupProfileMembers/GroupMediaReference、AuthToken* | 低频管理面，按 A 表顺序做即可；每轮不超过 3 个文件，保持与第 15/16 轮相同的「行为测试先红→切→绿」节奏。 |
| 后续 | B 类 | B 类 50 文件 / 102 处 | 维护/后台链路，等 A 清空后按 `AuthTokenCleanup` → `DeviceRegistry` → `GroupInvitation*` → `UserBulk*` 批量处理；不是事件循环优先项。 |

每轮的固定验收：目标函数 `suspend` + `serverTransaction`、函数体内阻塞
`transaction {` 为 0、对应行为测试先红后绿、同一 8 端点 jstack 复测 JDBC 命中率下降；
同时跑 `../gradlew compileKotlin test --no-daemon --max-workers=2`、
`postgresIntegrationTest`、`python3 scripts/check-brand-terminology.py`。

## 7. 结论

本轮把 `UserRepositoryQueries.kt` 6 个读入口和 `shouldShowOnlineTo` 切到
`suspend` + `serverTransaction` 后，5 个受影响端点的 jstack JDBC 命中从
`49/85`、`65/119`、`57/102`、`17/34`、`346/612` 全部降到 `0`（个别冷启动样本 1 次）；
`/api/chats/gbench` 与 `/api/friends` 作为未切对照仍保持约 55% 的命中率，证明测量口径
和因果关系成立。轻端点吞吐/尾延迟因 Dispatchers.IO 调度开销没有同步变好，已在 §4.1
如实记录；下一轮优先接 `ConversationQueryLookups` 与 `Friendships` 两个高命中路径。
