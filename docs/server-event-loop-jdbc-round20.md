# 服务端事件循环上的 JDBC（第 20 轮）：bot 事件 fanout 的逐 bot 阻塞事务

第 19 轮把命令日志/鉴权/收件箱计数/生命周期切到 `suspend` + `serverTransaction` 后，65-bot
群压测仍有 **374/1700** 个事件循环 JDBC 命中，栈全部落在 fanout：
`notifyChatEvent` 解析完目标后，对群里的每个 bot 依次做

1. 无 webhook → `BotRepository.enqueueUpdate`（阻塞 `transaction` + `BotApps.forUpdate()` +
   `evictOldestInboxLocked`），或
2. 有 webhook → `insertOutbox`（阻塞事务）。

一个 65-bot 群（64 个接收者）就是 64 次串行事务，全部在同一个事件循环线程上。本轮把它收敛为
**一次批量 + 一次写**。

## 1. 批量改法

### 1.1 目标解析

`BotWebhookNotify.kt` 里的目标解析 `transaction { }` 改为 `serverTransaction { }`，一次读完
`ChatParticipants` / `BotApps` / owner 状态；不再占用事件循环线程。

### 1.2 收件箱批量写

新增 `repository/BotInboxBatch.kt`：

- `suspend fun BotRepository.enqueueUpdates(items: List<Pair<String, String>>)`：单次
  `serverTransaction`；
- `internal fun BotRepository.enqueueUpdatesInTransaction(items, now)`：供 fanout 与 outbox
  合并进同一个事务。
- 每个 bot 的语义与 `enqueueUpdate` 逐字一致：
  - 超过 `MAX_UPDATE_JSON_CHARS` 的事件整条丢弃并告警，不截断；
  - 一条 `SELECT ... FROM bot_apps WHERE id IN (...) AND enabled ORDER BY id FOR UPDATE`
    锁住整批 bot 行（按 id 升序，避免与删除/停用流程反向加锁）；
  - owner 门禁用一次 `Users` 查询 + 与 `isOwnerDeliverable` 完全相同的四个条件；
  - 写前逐 bot 调 `evictOldestInboxLocked`，`MAX_INBOX_PENDING_PER_BOT=500` 不变；
  - 用 `batchInsert` 一次提交全部行。
- 同一批里同一 bot 出现多条时退回逐条 `evictOldestInboxLocked`，保持逐次淘汰语义。

### 1.3 webhook outbox 批量写

`BotWebhookOutbox.kt` 新增：

- `internal suspend fun BotWebhookService.insertOutboxBatch(entries: List<OutboxEntry>)`：
  单事务批量落 PENDING 行，返回 `OutboxEntry` 列表供异步投递；
- `internal fun BotWebhookService.insertOutboxInTransaction(entries, now)`：事务内复用。

单行 `insertOutbox` 保留，`notifyBotDirect` 仍用它。

### 1.4 fanout 路由

`notifyChatEvent` 按目标类型走三条路径：

| 目标 | 写事务 |
| --- | --- |
| 只有 inbox | `enqueueUpdates`（1 个） |
| 只有 webhook | `insertOutboxBatch`（1 个） |
| inbox + webhook 混合 | 同一 `serverTransaction` 内先 `enqueueUpdatesInTransaction` 再 `insertOutboxInTransaction`（1 个） |

失败语义：

- 纯 inbox：与旧逐 bot 的 `try/catch` 一致，整批失败只告警；
- 有 outbox：与旧 `insertOutbox` 一致向上抛（事件不能静默丢）；
- 混合：同一事务无法拆成「inbox 失败继续、outbox 失败抛」，取更严格的一侧——整批回滚并
  向上抛，调用方收到 5xx。这是本轮唯一的语义收紧点。

### 1.5 `notifyBotDirect`

`transaction { }` → `serverTransaction { }`（函数本来就是 `suspend`）。其余逻辑不变：
调用方负责 inbox，本函数只落 webhook outbox。

### 1.6 DEAD 兜底

`enqueue { }` 里的兜底从阻塞 `enqueueUpdate` 改成 `suspend` 的
`enqueueUpdates(listOf(botId to body))`。DELIVERED/DEAD 判定与 inbox 兜底条件不变。

## 2. 守卫

### 2.1 行为测试 `BotFanoutBatchBehaviorTest`（H2，4 例）

1. **混合 fanout（3 个无 webhook + 2 个有 webhook）**：每个 bot 恰好 1 条 inbox 或 1 条
   outbox；发送者不收到回声；5 条 body 两两逐字节相等，且与旧路径构造的期望 JSON
   （`event/chatId/messageId/senderId/type/text/ts`）逐字节相同。
2. **5 个 inbox 目标只开 1 个写事务**：用记录 SQL 的 DataSource 探针统计，单 bot fanout 与
   5-bot fanout 都是 1 次读 + 1 次写（2 个连接）；写事务数都为 1。改动前实测 5 bots = 6 个
   连接（1 读 + 5 写）。
3. **`notifyBotDirect` webhook 分支**：只落 1 条 outbox，body 与入参一致；无 webhook bot
   不落 outbox，也不补写 inbox。
4. **批量入口的 500 条 FIFO 封顶**：预置 500 条后连续两次批量入队，仍保持 500 条，最旧的
   两条被淘汰，最新一条保留。既有 `BotUpdateInboxCapTest`（单条入口）同时保持绿。

RED 证据（改前 HEAD `f8c464bc9`）：

```
BotFanoutBatchBehaviorTest > five inbox targets open one write transaction not five FAILED
  5 个 bot 也必须只有 1 写事务（总连接 1 读 + 1 写），实际 6 ==> expected: <2> but was: <6>
```

GREEN（改后）：

```
BUILD SUCCESSFUL
```

### 2.2 源码棘轮 `BotFanoutTransactionModeTest`

- `BotWebhookNotify.kt` 中 `transaction {` 必须为 0；
- `notifyChatEvent` / `notifyBotDirect` 必须保持 `suspend fun`；
- 必须使用 `serverTransaction {`（至少 2 处）；
- fanout 必须走 `enqueueUpdatesInTransaction` / `insertOutboxInTransaction`，不得再出现
  `BotRepository.enqueueUpdate(`；
- `BotInboxBatch.kt` 必须是 `suspend fun enqueueUpdates`、恰好 1 个 `serverTransaction`、
  0 个阻塞 `transaction`，且保留 `evictOldestInboxLocked` 与 `.forUpdate()`；
- `BotWebhookOutbox.kt` 必须保留 `internal suspend fun insertOutboxBatch` 与单行
  `insertOutbox`。

改前红：`BotWebhookNotify.kt` 有 2 处阻塞 `transaction {`，`BotInboxBatch.kt` 不存在。
改后绿。

## 3. 65-bot 群复测

口径沿用第 19 轮：`PORT=18090` 只监听 `127.0.0.1`，共享 8080 未触碰；本机 PostgreSQL 16
（库 `maodouchat_loop20`）；65 个 bot + owner 共 66 个群成员，每条消息 fanout 64 个 bot；
64 并发、64 个 keep-alive socket、固定 1792 请求；每 200 ms `jstack`，只数
`eventLoopGroupProxy-*` 线程，前 10 帧命中 `java.sql` / `org.jetbrains.exposed` /
`org.postgresql` / `com.zaxxer.hikari` / `TransactionManager` 记一次命中。

两点口径说明：

- 两边都设 `GLOBAL_RATE_LIMIT_PER_MINUTE=60000`。bot token 走的是未认证 IP 桶（默认
  1200/min），不抬高会被全局 429 掩盖真实差异；抬高后两组都是 1792/1792 成功。
- 本机当前同时跑着另一 worktree 的 8080 实例，绝对延迟比第 19 轮文档高；**改前/改后是同一
  台机器、同一数据库、同一脚本顺序跑出的 A/B**，横向可比。

### 3.1 改前（HEAD `f8c464bc9`，第 19 轮末代码）

```
{"path":"/api/bot/sendMessage","total":1792,"concurrency":64,"ok":1792,"bad":0,"err":0,
 "wallMs":19010,"rps":"94.3","p50":"529.32","p95":"1784.75","p99":"2463.49"}
eventLoop samples=2214 jdbcHits=661
```

命中栈分类（661 条）：

| 栈首应用帧 | 次数 |
| --- | ---: |
| `BotInboxRetentionKt.evictOldestInboxLocked` | 306 |
| `BotInboxKt.enqueueUpdate$lambda$0` | 209 |
| `BotInboxKt.enqueueUpdate` | 97 |
| `BotDeliverabilityChecksKt.isOwnerDeliverable` | 45 |
| `BotWebhookNotifyKt.notifyChatEvent$lambda$0` | 4 |

第 19 轮文档记录的同口径数字是 `374/1700`（p50 381.39 / p95 681.22）；本轮机器更忙，绝对
值更高，但命中构成一致——全部是 fanout 的逐 bot 事务。

### 3.2 改后

```
{"path":"/api/bot/sendMessage","total":1792,"concurrency":64,"ok":1792,"bad":0,"err":0,
 "wallMs":25540,"rps":"70.2","p50":"1009.65","p95":"1189.32","p99":"1298.53"}
eventLoop samples=2265 jdbcHits=1
```

唯一一条“命中”不是 JDBC，而是采样器把 `TransactionManager` 关键字也计入：

```
at org.jetbrains.exposed.sql.transactions.TransactionManager$Companion.getDefaultDatabase
at com.maodouchat.server.db.DatabaseKt.serverTransaction
at com.maodouchat.server.repository.ConversationParticipantRepository.chatType
at com.maodouchat.server.plugins.BotCoreSendRoutesKt$configureBotCoreSendRoutes$1.invokeSuspend
```

`chatType` 已经是 `suspend` + `serverTransaction`，这一帧是在事件循环线程上做
`TransactionManager.defaultDatabase` 的极短查找，没有执行任何 JDBC。实际 JDBC 命中为 **0**。

### 3.3 p50 取舍（如实记录）

| 指标 | 改前 | 改后 | 变化 |
| --- | ---: | ---: | --- |
| p50 | 529.32 ms | **1009.65 ms** | +90.7% |
| p95 | 1784.75 ms | **1189.32 ms** | −33.4% |
| p99 | 2463.49 ms | **1298.53 ms** | −47.3% |
| 吞吐 | 94.3 req/s | 70.2 req/s | −25.5% |
| 事件循环 JDBC 命中 | 661/2214 | **0/2265** | 归零 |

原因：为了保持 `forUpdate` + FIFO 语义不变，一个 fanout 的 64 个 bot 行锁必须持有到同一个
事务提交。64 个并发请求都发往同一个群、目标集合完全相同，于是这 64 个事务在行锁上排队；
旧实现虽然事务数多 64 倍，但每把锁只持有一次单 bot 写入的时间，32 条连接可以流水线交错，
所以 p50 更低。改后把长尾抹平了（p95/p99 明显下降），代价是 p50 和吞吐。

这是「一次 fanout 一个写事务」的固有取舍：收益是事件循环线程完全不再执行 JDBC。真实场景中
同一个群的并发发送通常远低于 64，且 bot 收件箱多半未到 500 条封顶；压测的 64 并发同群是
最坏情况。如果后续要在保持单事务的前提下继续压 p50，可考虑按目标分片（例如每 16 个 bot 一个
事务，5 个 bot 的守卫场景仍是 1 个事务），但那就不再是「一次批量 + 一次写」，本轮不做。

## 4. 事务计数

口径与第 17/18/19 轮一致（`transaction[ \t]*[({]`）：

| 口径 | 第 19 轮末 | 第 20 轮末 |
| --- | ---: | ---: |
| `repository/` 阻塞事务行数 / 文件数 | 184 / 91 | **184 / 91** |
| `service/` 阻塞事务行数 | 67 | **65**（`BotWebhookNotify.kt` 2 → 0） |
| 全 `server/src/main` 行数 / 文件数 | 266 / 128 | **264 / 127** |

`repository/` 数字不变是因为新增的 `BotInboxBatch.kt` 只用 `serverTransaction`，而单条
`enqueueUpdate` 仍保留给非 fanout 调用方/测试；fanout 不再调用它。

## 5. 门禁

```sh
cd server
../gradlew compileKotlin test --no-daemon --max-workers=2
POSTGRES_TEST_DATABASE_URL='jdbc:postgresql://127.0.0.1:5432/maodouchat_pg_test?user=xalor' \
  ../gradlew postgresIntegrationTest --no-daemon --max-workers=2
python3 ../scripts/check-brand-terminology.py
../gradlew test --tests 'com.maodouchat.server.architecture.ServerArchitectureTest' --no-daemon --max-workers=2
```

新增/相关测试：`BotFanoutBatchBehaviorTest`、`BotFanoutTransactionModeTest`；既有
`BotWebhookOutboxTest`（租约语义）、`BotUpdateInboxCapTest`（500 FIFO）、
`BotAuthInboxBehaviorTest`、`BotDeleteConcurrencyTest`、`ServiceMessageWriteBehaviorTest`
全部保持绿。`ServerArchitectureTest` 棘轮未放宽。
