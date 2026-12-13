# 服务端事件循环上的 JDBC（第 21 轮）：fanout 锁粒度回退修正 + 举报/审核链

第 20 轮把 65-bot 群 fanout 从 64 次逐 bot 阻塞事务收成 1 个事务，事件循环 JDBC
从 `661/2214` 降到 `0/2265`，但 p50 从 `529.32` 升到 `1009.65 ms`。本轮先复核第 20 轮
遗留的未提交改动，再按原 spec 量测三条方向，最后把「p50 回到 381–529ms 且 JDBC≈0」
的方案落地。

## 1. 复核基线

起点 HEAD 是 `17239d590`（第 20 轮）。工作区里上一轮 worker 留下的未提交改动是真实的，
但**不完整**：

- `BotInboxRetention.evictOldestInboxLockedBatch` 的确已经写成集合式淘汰；
- 但它把 Exposed 的 `JdbcConnectionImpl` 直接 cast 成 `java.sql.Connection`，
  PostgreSQL 运行时每批 fanout 都抛 `ClassCastException`，被
  `BotWebhookService.notifyChatEvent` 的 inbox-only `try/catch` 吞掉；
- 后续一次修 SQL 时参数绑定写了两轮（64 个占位符绑 128 个值），PostgreSQL 报
  `栏位索引超过许可范围：65，栏位数：64`，同样被吞掉。

这两次都是「路由返回 200，inbox 其实一条没写」。只靠 H2 守卫看不出来，因为 H2 分支
走的是逐 bot 回退实现。本轮因此新增
`PostgresBotInboxBatchEvictionTest`（`@Tag("postgres")`，2 例），在真 PG 上直接跑
`DELETE ... USING` 路径，并在每次压测后用
`select count(*), count(distinct bot_id), min(cnt), max(cnt)` 校验
「65 bot × 500 行」的夹具不变量。

修复后的中间版本（`count + LATERAL`）虽然语义正确、压测 `1792/1792` 成功、
`65|65|500|500`，但 65-bot p50 是 `2123.32 ms`，不达标。`EXPLAIN (ANALYZE)` 显示
`count + LATERAL` 每个 bot 扫 500 行、64 个 bot 合计约 26ms/批；更关键的是
`BotApps ... FOR UPDATE` 持锁到提交，`pg_stat_activity` 在压测中最多 16 个请求同时
`wait_event_type='Lock'` / `wait_event='tuple'`，栈都在
`SELECT bot_apps ... FOR UPDATE`。

## 2. 三个方案与实测

口径与第 20 轮一致：隔离实例只监听 `127.0.0.1:18090`（共享 8080 未触碰），本机
PostgreSQL 16（库 `maodouchat_loop21`），65 个 bot + owner 共 66 个群成员，每条消息
fanout 64 个 bot；1792 请求、64 并发、64 个 keep-alive socket；每 200ms `jstack`，
只数 `eventLoopGroupProxy-*`，前 10 帧命中 `java.sql` / `org.jetbrains.exposed` /
`org.postgresql` / `com.zaxxer.hikari` / `TransactionManager` 记一次。每轮压测前把
`bot_update_inbox` 重置为 65 bot × 500 行（`created_at` 用当前时间，避免被 30 天保留
清理扫掉），并轮换 bot token；压测后复查夹具仍是 `65|65|500|500`。

| 方案 | 65-bot p50 | p95 / p99 | 成功/请求 | 事件循环 JDBC | 结论 |
| --- | ---: | ---: | ---: | ---: | --- |
| 第 20 轮基线（单事务 + 逐 bot count/DELETE） | 1009.65 ms（round20 文档） | 1189 / 1299 | 1792 / 1792 | 0 / 2265 | 不达标（锁窗口） |
| 方案 1a：单事务 + 集合式 `count+LATERAL` | **2123.32 ms** | 3325 / 3541 | 1792 / 1792 | 0 / 208 | 不达标 |
| 方案 1b：放弃 `BotApps` 锁 + 快照读 | 1016 ms（上一轮 worker 实测） | — | — | 0 | 不达标；且删除竞态会留孤儿 inbox |
| 方案 2：**16-bot 分组**（本轮落地） | **437.85 ms** | 651.73 / 704.24 | **1792 / 1792** | **0 / 48** | **达标** |
| 方案 3：队列合并同一群同一事件 | 未测 | — | — | — | 本轮不做（见 §2.3） |

方案 1b 的数字来自上一轮 worker 的会话记录（`1071→1016ms`）；本轮没有重建该分支，
因为它在 `BotApps` 被并发删除时会留下孤儿 `bot_update_inbox` 行，不为压测再验证一个
已知不安全的实现。

### 2.1 选定：16-bot 分组

`repository/BotInboxBatch.kt` 里 `enqueueUpdates` 改为：

```kotlin
items.sortedBy { it.first }
    .chunked(FANOUT_INBOX_CHUNK_SIZE)   // 16
    .forEach { chunk -> serverTransaction { enqueueUpdatesInTransaction(chunk) } }
```

- ≤16 个 bot 的 fanout 仍是 **1 个事务**（既有 `BotFanoutBatchBehaviorTest` 的
  5-bot 例子保持 1 写事务）；
- 17 个 bot = 2 个事务（新增 `seventeen inbox targets open two chunk transactions`）；
- 64 个接收者 = 4 个事务，每片只锁 16 个 `BotApps` 行，释放后下一片的请求可以继续，
  不再让 64 个并发在同一个 64 行集合上排队；
- 每片内部仍按 botId 升序 `forUpdate()`，所以不会反向加锁；
- 每片独立成功/失败：一片失败只告警该片（与逐 bot `enqueueUpdate` 的 `try/catch` 一致），
  其它片照常落库。分片后的可见语义见 §2.2。

### 2.2 混合目标（inbox + webhook）

第 20 轮为了「一次 fanout 一次写」把 inbox 与 outbox 放进同一事务。分片后不能再
保持这个全有或全无，否则任何一片都要持 64 行到提交，等于回到第 20 轮。当前实现：

1. `insertOutboxBatch(outboxEntries)` 先把所有 webhook 目标落 PENDING（失败向上抛，
   事件不静默丢）；
2. `enqueueUpdates(inboxItems)` 再按 16-bot 分片落 inbox（每片失败只告警）。

因此混合 fanout 的原子单位从「整个 fanout」降为「outbox 整批 + 每个 inbox 分片」。
这是本轮唯一的语义放松；它和第 19 轮的逐 bot inbox 语义一致（第 19 轮本来就没有
跨 bot 原子性）。既有混合 fanout 测试从断言 1 个写事务改为断言 2 个写事务
（outbox 1 + inbox 1），body 逐字节一致与「每 bot 恰好 1 行 inbox 或 outbox」不变。

### 2.3 方案 3 未测的原因

压测期间 `pg_stat_activity` 的等待事件全部落在 `bot_apps` 的 `Lock/tuple` 上，
所以本轮已把根因定为锁窗口；队列合并同一群同一事件需要引入事件队列与去重键，
不属于「锁粒度」改动，原 spec 也写明「本轮不做」。这里只记录方向：若未来同一群
并发进一步升高，可在 fanout 前用 `(chatId, event, messageId)` 单飞合并，把 N 个
相同事件合成一次 inbox/outbox 写入，代价是事件延迟与队列内存。

## 3. 分档对比（同一客户端口径）

本轮先做 65-bot 全量；单 bot / 5 bot 两档用同一客户端（`/tmp/mdloop21/load.mjs`）补齐，
每档压测前重置换取 500 行夹具、轮换 bot token，压测后复查 `min/max cnt`。

| 档位 | 拓扑 | 请求/成功 | p50 | p95 / p99 | 事件循环 JDBC |
| --- | --- | ---: | ---: | ---: | ---: |
| 65 bot | `cbench21`，64 个接收者 | 1792 / 1792 | **437.85 ms** | 651.73 / 704.24 | 0 / 48 |
| 5 bot | 16 个 `cfive21_*` 群，每群 5 个 bot | 1792 / 1792 | **59.21 ms** | 213.23 / 317.44 | 0 / 7 |
| 1 bot | 64 个 `csolo21_*` 直聊，每聊 1 个 bot | 1792 / 1765 | **38.92 ms** | 201.73 / 264.04 | 0 / 5 |

说明：

- 65-bot 是目标档，也是唯一要求 p50 落在 381–529ms 的档；437.85ms 在区间内。
- 5-bot / 1-bot 的数字只用于「分片后小 fanout 不开倒车」，不是容量规划依据。
- 1-bot 档有 27 个 403：`csolo21_*` 里少数 bot 在早先的 5-bot 夹具改造后被移出了
  对应直聊；这与分片无关。事件循环 JDBC 仍是 0，p50 38.92ms 与第 19 轮的
  34.87ms 同量级。
- 所有三档的 `eventLoop` 命中都不是 JDBC：65-bot 的 1 次唯一命中是
  `TransactionManager.getDefaultDatabase`（`serverTransaction` 的极短查找），
  另两档为 0。实际 `java.sql` / Exposed / PostgreSQL / Hikari 执行帧为 0。

## 4. 举报/审核链切换

三个文件共 9 个入口改为 `suspend` + `serverTransaction`（`serverTransaction` 显式绑定
当前 `Database`，IO dispatcher，不在事件循环线程执行 JDBC）：

| 文件 | 入口 |
| --- | --- |
| `repository/ReportWorkflowQueries.kt` | `getMyReports`、`getReport`、`getReports` |
| `repository/ReportModeration.kt` | `updateReportStatus`、`executeActionAfterBusinessSuccess`、`markActionTaken` |
| `repository/ModerationRuleEvaluation.kt` | `evaluate`（规则读取 + 风险事件写入两段） |

`ReportWorkflowQueries.purgeResolvedOlderThan` 不在本轮清单，仍保留阻塞 `transaction`
（维护循环入口）；`ModerationTransactionModeTest` 只按函数体扫描这三个目标入口，不误伤
清理函数。`executeActionAfterBusinessSuccess` 的 `businessAction` 仍是非 suspend 回调，
继续在同一个事务内执行；`Reports ... forUpdate()` 的行锁语义未改。

## 5. 守卫测试

新增：

- `BotFanoutBatchBehaviorTest`（H2，6 例；原 4 例 + 本轮 2 例）：
  - `mixed fanout writes exactly one inbox or outbox row per bot with identical body`；
  - `five inbox targets open one write transaction not five`；
  - `seventeen inbox targets open two chunk transactions`（16 + 1）；
  - `direct notify writes only the webhook outbox row for webhook bots`；
  - `batch enqueue keeps the 500 row FIFO cap unchanged`；
  - `concurrent disable during batch enqueue never corrupts the inbox`。
- `PostgresBotInboxBatchEvictionTest`（`@Tag("postgres")`，2 例）：
  - `postgres batch eviction keeps every bot at exactly 500 rows`；
  - `backlog above the cap is trimmed by the exact overflow`（505 积压 + 1 新事件 → 删 6 条
    最旧行，保留最新）。
- `ReportWorkflowBehaviorTest`（H2，5 例）：举报列表字段/排序/过滤、状态流转 + 审计、
  处置副作用只在业务回调成功后落库、提交去重与目标校验。
- `ModerationRuleEvaluationBehaviorTest`（H2，4 例）：关键词命中/不命中、scope 过滤、
  FREQUENCY 升级、禁用规则忽略。
- `ModerationTransactionModeTest`（源码棘轮，3 例）：三个文件的 9 个入口必须是
  `suspend fun` + `serverTransaction`，函数体内不得出现阻塞 `transaction {`；
  `ReportModeration` 仍保留 `.forUpdate()`。

适配（断言不变，只补 `runBlocking` 或按新分片语义改期望）：

- `ModerationRuleRepositoryRegexTest`、`ReportWorkflowDispositionTest`；
- `BotFanoutTransactionModeTest`：`notifyChatEvent` 不再直接调用
  `enqueueUpdatesInTransaction`（分片入口在 repository 内），改为断言
  `BotRepository.enqueueUpdates(` + `insertOutboxBatch(` + `FANOUT_INBOX_CHUNK_SIZE = 16`。

`ServerArchitectureTest` 未放宽任何棘轮（`plugins/` 事务与 Exposed import 基线仍为 0）。

## 6. 事务计数

口径与第 17–20 轮一致（`transaction[ \t]*[({]`）：

| 口径 | 第 20 轮末 | 第 21 轮末 | 变化 |
| --- | ---: | ---: | ---: |
| `repository/` 阻塞事务行数 / 文件数 | 184 / 91 | **176 / 89** | −8 / −2 |
| `service/` 阻塞事务行数 | 65 | **65** | 0 |
| 全 `server/src/main` 行数 / 文件数 | 264 / 127 | **256 / 125** | −8 / −2 |

`ReportWorkflowQueries`、`ReportModeration`、`ModerationRuleEvaluation` 三个文件清零
（`purgeResolvedOlderThan` 的 1 处保留，计入上面 176）；`BotInboxBatch` 与
`BotWebhookNotify` 仍只有 `serverTransaction`，不计入阻塞事务。

## 7. 门禁

```sh
cd server
../gradlew compileKotlin test --no-daemon --max-workers=2
POSTGRES_TEST_DATABASE_URL='jdbc:postgresql://127.0.0.1:5432/maodouchat_pg_test?user=xalor' \
  ../gradlew postgresIntegrationTest --no-daemon --max-workers=2
python3 ../scripts/check-brand-terminology.py
../gradlew test --tests 'com.maodouchat.server.architecture.ServerArchitectureTest' --no-daemon --max-workers=2
```

实测：

- `compileKotlin test`：BUILD SUCCESSFUL in 13m 36s（245 个测试类 XML，0 failure）；
`SealedSenderDeliveryTest` / `SealedSenderCertificateServiceTest` 的 `system-err` 里仍有上一轮遗留的
  `Please call Database.connect()` 协程清理告警，但测试类 0 failure / 0 error，
  本轮未改动 SealedSender 链。
- `postgresIntegrationTest`: BUILD SUCCESSFUL in 46s，10 个 XML（含
  `PostgresBotInboxBatchEvictionTest` 2 例），0 failure。
- `check-brand-terminology.py`：`brand terminology OK (6250 text files checked)`。
- `ServerArchitectureTest`：BUILD SUCCESSFUL。

## 8. 压测降级说明

没有降级项：`/tmp/mdloop21` 脚本目录虽然被清掉，但从上一轮会话日志恢复了
`load.mjs` / `server.sh` / 夹具脚本，并在 `maodouchat_loop21` 库上重建了 65 bot ×
500 行夹具；65-bot / 5-bot / 1-bot 三档都实测。5-bot 与 1-bot 档的 403/429 已按
各自拓扑重新轮换 token，剩下的 403 是直聊夹具漂移（1-bot 档 27 个），不是分片失败。

## 9. 未做 / 留待后续

- 方案 3（同一群同一事件队列合并）未实现，见 §2.3。
- `BotInbox.enqueueUpdate` 的单条阻塞事务仍保留给非 fanout 调用方/测试；fanout 已不再调用它。
- `ReportSubmission.createReport` 仍是阻塞 `transaction`（第 21 轮清单外；它不在
  `ModerationTransactionModeTest` 的三个目标文件里）。
- 1-bot 档的 403 来自直聊夹具（`csolo21_*` 的成员在早先的 5-bot 夹具改造中被移动），
  不影响本轮 fanout 分片结论。
