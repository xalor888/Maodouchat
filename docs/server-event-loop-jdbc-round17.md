# 服务端事件循环上的 JDBC（第 17 轮）

本轮接第 16 轮 §6.5 的排期，完成三件事：

1. `ConversationQueryLookups` 的 4 个会话单查入口切 `suspend` + `serverTransaction`；
2. 好友链族（`Friendships` / `FriendRequest*`）8 个入口切挂起事务，并补双向并发删除测试；
3. 修掉第 16 轮 §5 记录的 `RuntimeConfigService.refreshIfStale` 池满雪崩。

核心结果：`/api/chats/{id}` 的事件循环 JDBC 命中从 `572/1003（57.0%）` 降到
`0/918（0%）`；`/api/friends` 从 `265/510（52.0%）` 降到 `0/493（0%）`。
`RuntimeConfigService` 在 `system_settings` 被长事务锁住时，旧构建 64 并发下
0 个请求完成、531 个事件循环 BLOCKED 样本；新构建 69,913 个请求全部完成、
0 个事件循环 BLOCKED 样本。

## 1. 测量方法

沿用第 16 轮的隔离实例口径，避免把共享 8080 的 launchctl 旧构建算进来：

- 端口：`PORT=18090`，只监听 `127.0.0.1`；共享 8080 只读，未触碰。
- 数据库：本机 PostgreSQL 16（`127.0.0.1:5432`），库 `maodouchat_eventloop`
  （`users=20,013`、`chat_participants=2,201`、`messaging_v2_messages=6,000`、
  `friendships=500`、`blocked_users=10`，`gbench` 群 2,001 人）。
- JDK 21（`/usr/libexec/java_home -v 21`），服务端 `-Xms1g -Xmx2g`。
- 压测客户端：Node 26 原生 `http`，64 并发、64 个 keep-alive socket；固定请求数，
  p50/p95/p99 与吞吐都来自客户端 `process.hrtime.bigint()`。
- 认证：预生成 801 个真实 JWT（`u1` + `u10000..u10799`），每个 token 对应数据库里
  未吊销的 `auth_sessions` 行；`u1` 固定用于 `/api/chats` 与 `/api/friends` 的重路径，
  其余端点轮转 801 个 token，避免用户级 4000/min 限流影响测量。
- jstack：每 200 ms 一次，只统计线程名以 `eventLoopGroupProxy-` 开头的 Ktor Netty
  事件循环线程；前 10 帧命中 `java.sql` / `org.jetbrains.exposed` / `org.postgresql`
  / `com.zaxxer.hikari` / `TransactionManager` 记一次 JDBC 命中。

主压测使用 `DATABASE_POOL_SIZE=128`（与第 16 轮一致）；另做两组放大实验：
`DATABASE_POOL_SIZE=4` 的焦点端点压测，以及 `system_settings` 表被外部事务持锁 20 s
时的 64 并发配置读探针。

## 2. 第 1 项：`ConversationQueryLookups` 四入口

### 2.1 范围

`repository/ConversationQueryLookups.kt`：

- `getGroupInviteTokenState`（`:24`）
- `getById`（`:38`）
- `getForParticipant`（`:73`）
- `shareConversation`（`:93`）

四个入口全部改成 `suspend fun` + `serverTransaction { }`，事务内 SQL 与返回语义
逐字未改。`getByIdInTx` 是抽出来的事务内实现：`getForParticipant` 的成员门控与
读模型仍复用同一个事务，没有因为切挂起而拆成两次事务。

调用链全部是 Ktor `suspend` handler 或已是 `suspend` 的 helper：
`ConversationQueryService`、`ConversationQueryRoutes`、`ConversationJoinRoutes`、
`ConversationCreateRoutes`、`plugins/bot/BotMediaGroupInviteRoutes`、
`plugins/bot/BotMessagingMemberRoutes`、`BotChat*Routes`、`BotGeoMiscPinRoutes`、
`BotInteractionDmRoutes`、`plugins/attachment/AttachmentDirectUploadRoutes`、
`AttachmentUploadSession*Routes`、`plugins/RoutingSignalHelpers`、
`plugins/group/Group*Routes`、`plugins/social/SocialPost*Routes`、
`common/CallSignalingValidators.isValidGroupSignalMetadata`。
**没有发现非 suspend 调用点**：`compileKotlin` 全量通过，也没有留在
`transaction { }` 内或 `Application` 装配期的残留。

### 2.2 行为与源码守卫

新增 `ConversationQueryRouteBehaviorTest`：真实路由 + H2，钉住
`/api/chats/{id}` 的三条语义——成员 `200`、非成员 `404`、匿名 `401`，以及不存在的
`chatId` 仍 `404`。

新增 `ConversationQueryLookupsTransactionModeTest`：源码约束四个入口必须是
`suspend fun`、函数体内无阻塞 `transaction {`、且使用 `serverTransaction {`。
RED 证明：把 `getById` 临时退回 `fun` + 阻塞 `transaction {`，测试红在
`这些入口必须改成 suspend fun：[getById]`；恢复后绿。

## 3. 第 2 项：好友链族

### 3.1 范围

- `Friendships.kt`：`listFriends`（`:21`）、`removeFriend`（`:57`）
- `FriendRequestQueries.kt`：`listIncoming`（`:14`）、`listOutgoing`（`:28`）
- `FriendRequestResponding.kt`：`acceptRequest`（`:12`）、`rejectRequest`（`:61`）
- `FriendRequestIssuing.kt`：`sendRequest`（`:17`）、`cancelRequest`（`:101`）

全部 `suspend fun` + `serverTransaction { }`。`sendRequest` 的「唯一冲突后回读」
catch 分支也从阻塞事务改为独立 `serverTransaction`，保持「catch 在事务外、回滚后
新事务回读」的原有语义；`claimLease` 等既有原子语义未改。

### 3.2 并发/所有权测试

先补 `FriendRemoveConcurrencyTest`：

- `u1`/`u2` 建立一条好友关系；
- `u1→u2` 与 `u2→u1` 同时删除，断言恰好一个成功；
- 两个方向的 `listFriends` 都为空，`friendships` 表计数为 0（不留半边）；
- 非好友 `u3→u1` 与自删 `u1→u1` 都返回 false。

行为基线：`FriendRepositoryTest` 的发送/同意/拒绝/取消/重复申请 6 例继续绿，
`FriendRequestRouteTest` 的路由级接受/拒绝/取消/删除继续绿。

### 3.3 源码守卫

新增 `FriendRequestTransactionModeTest`：约束 4 个文件 8 个入口必须是
`suspend fun`、函数体内无阻塞 `transaction {`、使用 `serverTransaction {`。
切换前该测试 4 个用例全红（入口仍为 `fun` + `transaction`）；切换后全绿。

## 4. 第 3 项：`RuntimeConfigService.refreshIfStale`

### 4.1 改法

旧实现：`all()`/`get()` 在调用线程里 `synchronized(this)` 后同步
`transaction { SystemSettings.selectAll() }`；池满时持锁线程等 Hikari 连接，其余
事件循环线程在监视器上排队。

新实现（`service/RuntimeConfigService.kt:322-382`）：

- `AtomicReference<Map<String,String>>` 保存不可变快照，发布时整表替换，
  读者只做一次 `get()`，不会看到 `clear()+putAll()` 的中间态；
- `AtomicBoolean refreshInFlight` 单飞，同一时刻最多一个后台刷新；
- 刷新在 `CoroutineScope(SupervisorJob() + Dispatchers.IO)` 里跑
  `serverTransaction`，调用线程只负责 `launch`，不做同步 DB 查询；
- `all()`/`get()` 在刷新进行中直接读旧快照；`REFRESH_RETRY_MS=1s` 节流失败重试；
- `ensureStarted()` 在 `Application.main` 的 migration 之后调用一次，首次 `get` 也会触发；
- `publishLocal()` 用 CAS 合并 `set/setMany/applyPublishedUpdate` 的本地写入，并用
  `localWriteGeneration` 防止在途刷新用旧 DB 读回盖刚写入的值；
- `defaults()` 仍是 `by lazy`（Kotlin lazy 本身线程安全，只构建一次）；不再有
  `cache.clear()`，因此没有 ConcurrentHashMap 迭代弱一致问题。

### 4.2 池满复现（单元测试）

`RuntimeConfigRefreshIsolationTest`：

- Hikari `maximumPoolSize=1`，一个事务先执行 `SELECT 1` 占住唯一连接；
- 4 个名为 `eventLoopGroupProxy-4-N` 的线程同时调用
  `RuntimeConfigService.get(KEY_ALLOW_REGISTRATION)`；
- 断言 4 个线程在 1 s 内返回、总耗时 < 500 ms、且没有线程处于 `BLOCKED`。

RED（旧实现）：`get() 不得阻塞等待连接池：eventLoopGroupProxy-4-1`。
GREEN（新实现）：4 个线程立即返回，无 BLOCKED。

### 4.3 真实服务复现（64 并发 + 长事务锁）

为了在真实 Netty 事件循环上复现，使用外部事务把 `system_settings` 表
`ACCESS EXCLUSIVE` 锁 20 s，然后 64 并发、每请求 3 s 超时重试地打
`GET /api/users/me`（每个请求都会经过限流插件的 `RuntimeConfigService.get`）：

| 构建 | 完成请求 | 错误/超时 | p50 | p95 | 事件循环 BLOCKED 样本 | `RuntimeConfigService` 相关样本 |
|---|---:|---:|---:|---:|---:|---:|
| 旧（HEAD `5e5b1b3fe`） | 0 | 256 | — | — | **531** | **590** |
| 新（本轮） | 69,913 | 0 | 8.92 ms | 21.39 ms | **0** | **0** |

旧构建在表锁期间所有事件循环都卡在
`RuntimeConfigService.refreshIfStale` / `SystemSettings.selectAll` 上；新构建的
后台刷新协程被表锁挡住，但事件循环继续用旧快照服务请求。

## 5. 改前/改后压测

### 5.1 同一 8 端点（pool 128、64 并发）

| 端点 | 改前 p50/p95/吞吐 | 改后 p50/p95/吞吐 | 改前 → 改后 JDBC 样本 |
|---|---:|---:|---:|
| `GET /api/users/me` | 5.78 / 24.27 / 5,934.7 | 7.51 / 28.91 / 5,113.8 | 1/255 → 0/306 |
| `GET /api/users/u2` | 2.28 / 19.90 / 8,417.5 | 3.41 / 22.03 / 6,807.4 | 0/187 → 0/238 |
| `GET /api/users/me/public` | 2.34 / 10.55 / 12,730.7 | 4.25 / 16.16 / 9,341.4 | 0/119 → 0/170 |
| `GET /api/users?limit=100` | 7.14 / 23.41 / 7,142.9 | 4.82 / 23.64 / 6,640.1 | 0/51 → 0/51 |
| `GET /api/users/search?q=用户199` | 121.85 / 233.80 / 518.2 | 121.69 / 244.48 / 510.1 | 1/816 → 0/816 |
| `GET /api/chats/gbench` | **260.37 / 370.25 / 250.4** | **248.54 / 432.03 / 271.4** | **572/1003 → 0/918** |
| `GET /api/chats` | 131.17 / 462.67 / 366.7 | 157.96 / 439.40 / 352.7 | 0/1139 → 0/1190 |
| `GET /api/friends` | **45.27 / 79.23 / 1,328.9** | **7.02 / 263.95 / 1,332.2** | **265/510 → 0/493** |

`/api/friends` 的 p95 在改后变差（80 ms → 264 ms），单独重跑一次为
`9.16 / 278.10 / 1,344.3`、JDBC `1/493`，可复现。原因是切挂起后 64 个请求同时
进入 `Dispatchers.IO`（旧实现被 10 个事件循环天然限流成约 10 路并发），32 路以上
同时扫 500 条好友关系时 PostgreSQL 侧出现排队；p50 从 45 ms 降到 7–9 ms、吞吐持平，
JDBC 命中归零。这个尾延迟取舍与第 16 轮轻端点一致，后续若要压 p95，应在
`listFriends` 上加短 TTL 读缓存或限制并发，而不是退回阻塞事务。

### 5.2 pool 4 焦点端点

| 端点 | 改前 p50/p95/吞吐 | 改后 p50/p95/吞吐 | 改前 → 改后 JDBC 样本 |
|---|---:|---:|---:|
| `GET /api/users/me`（10k） | 10.39 / 19.89 / 5,621.1 | 8.43 / 16.09 / 7,117.4 | 0/136 → 2/102（冷启动） |
| `GET /api/chats/gbench`（3k） | 271.32 / 353.09 / 231.5 | 282.81 / 323.32 / 233.6 | 599/1088 → 0/1071 |
| `GET /api/friends`（8k） | 60.46 / 79.42 / 1,053.2 | 61.48 / 87.98 / 1,023.1 | 352/629 → 0/663 |

pool 4 下旧构建没有出现 `RuntimeConfigService` 阻塞样本：单条会话查询太快，
Hikari 连接在请求之间会短暂归还，刷新线程通常能抢到连接；因此池满雪崩用
§4.2 的单元测试（占住唯一连接）和 §4.3 的表锁实验做可重复证据。

## 6. 守卫与门禁

新增/更新守卫：

- `ConversationQueryLookupsTransactionModeTest`（源码棘轮，RED→GREEN）
- `ConversationQueryRouteBehaviorTest`（404/成员/匿名）
- `FriendRequestTransactionModeTest`（源码棘轮，切换前 4 红→切换后 4 绿）
- `FriendRemoveConcurrencyTest`（双向并发删除只成功一次、无半边）
- `RuntimeConfigRefreshIsolationTest`（池 1 + 4 个事件循环线程，RED→GREEN）
- 既有 `FriendRepositoryTest` / `FriendRequestRouteTest` /
  `ChatList*Preview*Test` / `CallSignaling*Test` 同步补 `runBlocking`，断言不变

绝对计数（`transaction[ \t]*[({]`）：`repository/` 从 HEAD 的 `221` 处 / `102` 文件
降到 `207` 处 / `98` 文件（-14 处）。`Friendships.areFriends` 仍保留阻塞事务：
它被 `UserRepository` 的「contacts」关系判定调用，不在本轮四个目标入口内，
留待后续按调用链单独切。

固定门禁：

```sh
cd server
../gradlew compileKotlin test --no-daemon --max-workers=2
../gradlew postgresIntegrationTest --no-daemon --max-workers=2
python3 ../scripts/check-brand-terminology.py
../gradlew test --tests 'com.maodouchat.server.architecture.ServerArchitectureTest' --no-daemon --max-workers=2
```

第 18 轮按第 16 轮 §6.5 继续：`ServiceMessagePublishing.insert`（23 个调用点）、
`ServiceMessageMutations`、`PinnedMessageWrite`、`StarMessageRepository`。
