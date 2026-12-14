# 服务端事件循环上的 JDBC（第 19 轮）：bot 命令日志 / 鉴权 / 收件箱 / 生命周期

第 18 轮把 Bot 消息写入链切到 `suspend` + `serverTransaction` 后，本轮按
`server-event-loop-jdbc-round17.md` §6.5 的 P1 排期处理 bot 簇里调用点最密的一块：
命令日志、token 鉴权、收件箱计数/拉取/确认、启停/删除。另补第 18 轮欠的定向压测。

## 1. 本轮切换清单

| 文件 | 入口 | 调用点 |
| --- | --- | ---: |
| `repository/BotCommandLogs.kt` | `logCommand`（:13）、`listCommandLogs`（:35） | 151（107 个文件） |
| `repository/BotAuth.kt` | `listByOwner`（:19）、`authenticate`（:28）、`get`（:47） | 20 |
| `repository/BotInbox.kt` | `countPendingUpdates`（:17）、`getUpdates`（:54）、`deleteUpdates`（:70） | 8 |
| `repository/BotLifecycleState.kt` | `setEnabled`（:30）、`delete`（:48） | 4 |

全部改成 `suspend fun` + `serverTransaction { }`。事务内 SQL、`forUpdate()` 锁序、
返回语义逐字未改：`logCommand` 的 bot 启用/owner 可投递门禁、`authenticate` 的
owner 封禁/注销/禁言/禁发门禁、收件箱的 offset 过滤与 `deleteUpdates` 的
`id <= upToId` 含端语义都保持原样。

`evictOldestCommandLogsLocked`（`BotCommandLogRetention.kt`）仍是「须在事务内调用」，
`logCommand` 切完后调用点仍在同一个 `serverTransaction` 内，没有跨事务调用。

## 2. 补上的第 18 轮缺口：`ServiceMessagePublishing.publish`

压测时发现第 18 轮文档声称切过的 `ServiceMessageRepository.publish` 在 HEAD 上仍是
`fun` + 阻塞 `transaction { }`（`ServiceMessagePublishing.kt:74`）。本轮把它也切到
`suspend` + `serverTransaction`，它的唯一调用方 `publishBotServiceMessage` 本来就是
`suspend`。

这是第 18 轮遗漏，不是本轮新引入的入口；`ServiceMessageWriteTransactionModeTest`
此前只固定了 `insert`，本轮把 `publish` 加进同一棘轮，先红后绿。

## 3. 守卫

新增：

- `BotClusterTransactionModeTest`（源码棘轮，4 例）：四文件的 10 个入口必须是
  `suspend fun BotRepository.<name>(`、函数体内无阻塞 `transaction {`、且使用
  `serverTransaction {`；另钉 `BotCommandLogRetention.kt` 自己不得再开事务。
- `BotCommandLogsBehaviorTest`（H2 行为快照，4 例）：写后 `listCommandLogs` 可见、
  按 bot 隔离且最新在前、2000 行 FIFO 淘汰最旧、owner 封禁/禁用 bot 不落日志。
- `BotAuthInboxBehaviorTest`（H2 行为快照，4 例）：真实 token 解析、错误 token、
  owner 封禁/禁用拒绝；`listByOwner`/`get` 的 owner 范围；收件箱计数、offset 拉取、
  含端删除、封禁后计数/拉取/删除全部归零。
- `BotDeleteConcurrencyTest`（H2 并发，2 例）：两个线程同时删同一 bot 只成功一次，
  且成功方清空 `bot_update_inbox`/`bot_command_logs`、群主只剩余一个；
  非 owner 删除被拒且不破坏行。

适配：

- `BotCreateOutcomeTest` 的既有断言补 `runBlocking`，断言不变。
- `ServiceMessageWriteTransactionModeTest` 的 `publish` 棘轮（上述第 2 节）。
- `AdminRetrievalPlaintextSweepTest`、`PostgresPlaintextSweepIntegrationTest`、
  `MessagingV2RepositoryTest`、`ServerPlaintextSweepTest` 的 `publish` 调用补
  `runBlocking`/`runBlocking` 包装，断言不变。

## 4. 事务计数

口径与第 17/18 轮一致（`transaction[ \t]*[({]`，只数 `repository/`）：

| 口径 | 第 18 轮末 | 第 19 轮末 | 变化 |
| --- | ---: | ---: | ---: |
| 阻塞事务行数 | 195 | **184** | −11 |
| 含阻塞事务的文件数 | 95 | **91** | −4 |

（`publish` 的 −1 计入本轮；四个 bot 文件全部清零，`BotInbox` 只剩
`enqueueUpdate` 一处阻塞事务——它不在本轮 P1 清单内，队列的 500 条封顶依赖
该事务内的 `forUpdate` + FIFO 淘汰，留待后续单独切。）

## 5. 定向压测

第 18 轮写的是「未做定向压测」。本轮用隔离实例补最小口径：

- 端口 `18090`（只监听 `127.0.0.1`），共享 8080 未触碰；本机 PostgreSQL 16，
  库 `maodouchat_loop19`。
- 服务端 JDK 21，`DATABASE_POOL_SIZE=32`；压测客户端 Node 26 原生 `http`，
  64 并发、64 个 keep-alive socket、固定 1792 请求。
- 每 200 ms 抓一次 `jstack`，只数 `eventLoopGroupProxy-*` 线程；前 10 帧命中
  `java.sql` / `org.jetbrains.exposed` / `org.postgresql` / `com.zaxxer.hikari`
  / `TransactionManager` 记一次命中。
- 认证用 64 个真实 bot token（每个 bot 一个 chat），避免单 bot 30/min 限流把
  样本变成 429；限流按 bot 桶独立，所有请求的 200/429 比例两组一致（约 96% 200）。

### 5.1 65-bot 群（`cbench`，每条消息 fanout 64 个 bot）

| 构建 | 请求 | 成功/限流 | p50/p95/吞吐（ms, req/s） | 事件循环样本 | JDBC 命中 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 改前 `d20fdb17f` | 1792 | 1700 / 92 | 365.03 / 515.87 / 175.9 | 1700 | **336** |
| 改后（本轮） | 1792 | 1703 / 89 | 381.39 / 681.22 / 163.7 | 1700 | **374** |

改后命中上升不是 bot 簇回退：本轮四簇在改后栈里已归零；剩余命中全部是
`publishBotServiceMessage` 写 service message 后，`BotWebhookService.notifyChatEvent`
对 64 个 bot 逐个 `enqueueUpdate`（`BotInbox.kt` 的阻塞事务，每次 fanout 64 条）。
这是本轮未列入 P1 的下一块；同拓扑下改前也有同样的 fanout 命中。

### 5.2 单 bot chat（`csolo*`，每条消息只 fanout 1 个 bot）

为了把本轮四簇与 fanout 噪声分开，再用 64 个「1 群 1 bot」的会话重复同一口径：

| 构建 | 请求 | 成功/限流 | p50/p95/吞吐（ms, req/s） | 事件循环样本 | JDBC 命中 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 改前 `d20fdb17f`（先经 `sendMessage` 预热） | 1792 | 1544 / 248 | 34.87 / 123.42 / 1377.1 | 1734 | **37** |
| 改后（本轮，含 `publish` 修复） | 1792 | 1486 / 306 | 44.15 / 179.71 / 1029.2 | 1666 | **31** |

栈分类（改前 / 改后）：

| 栈首应用帧 | 改前 | 改后 |
| --- | ---: | ---: |
| `BotAuthKt.authenticate` | 8 | **0** |
| `BotCommandLogsKt.logCommand` | 2 | **0** |
| `BotInboxKt.enqueueUpdate`（fanout，非本轮 P1） | 3 | 3 |
| `BotWebhookNotifyKt.notifyChatEvent`（fanout 前的阻塞事务，非本轮 P1） | 3 | 28 |
| `ServiceMessagePublishingKt.publish` / `insertServiceMessageInTransaction`（第 18 轮遗漏，本轮已修） | 10 + 7 | 0 |

结论：本轮四个目标簇（命令日志、鉴权、收件箱计数/拉取、生命周期）在改后事件循环
栈里为 0；单 bot 拓扑下总命中从 37 降到 31，剩余命中都在两条未列入本轮的
fanout 路径上（`enqueueUpdate`、`notifyChatEvent`）。

限制：`sendMessage` 每 bot 30/min 的限流仍在，两组都出现约 5–17% 的 429；
数字用于栈内命中分类，不用于容量规划。

## 6. 未做 / 留待后续

- `BotInbox.enqueueUpdate`（fanout 写路径）仍是阻塞事务：它有 500 条封顶的
  `forUpdate` + FIFO 淘汰语义，需先补「并发入队不超 500、不丢最新」的行为测试再切。
- `BotWebhookNotify.notifyChatEvent` / `notifyBotDirect` 的阻塞事务同理，属 fanout
  通知路径，不在本轮 P1 四个入口内。
- `BotCreation.create`、`BotWebhook.getTokenHash`、`BotChatCommands` 等剩余 bot
  入口未在本轮清单内，后续按调用链单独排期。

## 7. 门禁

```sh
cd server
../gradlew compileKotlin test --no-daemon --max-workers=2
POSTGRES_TEST_DATABASE_URL='jdbc:postgresql://127.0.0.1:5432/maodouchat_pg_test?user=xalor' \
  ../gradlew postgresIntegrationTest --no-daemon --max-workers=2
python3 ../scripts/check-brand-terminology.py
../gradlew test --tests 'com.maodouchat.server.architecture.ServerArchitectureTest' --no-daemon --max-workers=2
```

`postgresIntegrationTest` 需要显式设置 `POSTGRES_TEST_DATABASE_URL`，否则
`PostgresV2MailboxConcurrencyTest` 会以 `POSTGRES_TEST_DATABASE_URL is required` 失败。
