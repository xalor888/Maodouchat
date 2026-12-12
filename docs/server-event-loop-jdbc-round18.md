# 服务端事件循环上的 JDBC（第 18 轮）：Bot 消息写入链

第 17 轮把只读簇（`UserRepositoryQueries`）与会话/好友查询切到 `suspend` + `serverTransaction` 后，
`/api/chats/{id}` 与 `/api/friends` 的事件循环 JDBC 命中已归零。本轮继续按
`server-event-loop-jdbc-round17.md` §6.5 的排期，处理 **Bot 消息写入链**——这些入口全部由
`plugins/bot/**` 的 suspend handler 直接调用，是剩余 A 类里调用点最集中的一簇。

## 1. 本轮切换范围

| 文件 | 入口 | 调用点 |
| --- | --- | ---: |
| `repository/ServiceMessagePublishing.kt` | `insert`、`publish` | 23（全部在 bot 路由） |
| `repository/ServiceMessageMutations.kt` | `editOwn`、`deleteOwn`、`setReaction`×2 | 5 |
| `repository/PinnedMessageWrite.kt` | `toggle`×2、`clearAll` | 置顶/取消置顶/清空三条 |
| `repository/StarMessageRepository.kt` | `toggleStar`×2、`getStarredMessages` | bot 星标与动态星标 |

全部改为 `suspend fun` + `serverTransaction { }`，事务内 SQL、`forUpdate()` 锁序与返回语义逐字未改。
调用链上的 bot 路由 handler 本就是 `suspend`，无需改签名。

## 2. 守卫

新增两个测试文件：

- `ServiceMessageWriteTransactionModeTest`（源码棘轮，5 例）：四个文件的入口必须是
  `suspend fun` 且函数体内不得出现阻塞 `transaction {`。把任意一个入口退回 `fun` + `transaction {`
  即红。
- `ServiceMessageWriteBehaviorTest`（真实 H2 + `initDatabase`，行为快照）：覆盖
  service 消息插入（含密聊拒绝、禁用 bot 拒绝、重复 id 拒绝）、编辑/删除/设置与清除反应、
  置顶上限与重复置顶、清空、星标切换幂等与列表排序。

既有守卫同步适配：`PerUserStateIsolationRouteTest`、`BotCreateOutcomeTest` 的调用点补
`runBlocking`，断言不变。

## 3. 事务计数

口径与第 17 轮一致（`transaction[ \t]*[({]`，只数 `repository/`）：

| 口径 | 第 17 轮末 | 第 18 轮末 | 变化 |
| --- | ---: | ---: | ---: |
| 阻塞事务行数 | 207 | **195** | −12 |
| 含阻塞事务的文件数 | 98 | **95** | −3 |

（`StarMessageRepository` 的 `getStarredMessages` 原本与 `toggleStar` 同文件，切完后该文件
仍有其它阻塞入口，所以文件数只降 3。）

## 4. 本轮未做

- `Friendships.areFriends` 仍是阻塞事务（被 `UserRepository` 的 contacts 关系判定调用），
  属另一条调用链，留待后续单独切。
- `BotCommandLogs.logCommand`（106 个调用点）与 `BotAuth.authenticate` 是第 19 轮 P1 目标，
  本轮不动。
- 未做定向压测：Bot 写入路径没有像 `/api/chats` 那样的稳定压测端点，本轮以源码棘轮
  与行为快照作为验收，事件循环命中率留到第 19 轮连同 bot 命令日志一起测。

## 5. 门禁

```sh
cd server
../gradlew compileKotlin test --no-daemon --max-workers=2   # 全量通过
POSTGRES_TEST_DATABASE_URL='jdbc:postgresql://127.0.0.1:5432/maodouchat_pg_test?user=xalor' \
  ../gradlew postgresIntegrationTest --no-daemon --max-workers=2
python3 ../scripts/check-brand-terminology.py                # brand terminology OK (6351 files)
../gradlew test --tests 'com.maodouchat.server.architecture.ServerArchitectureTest'
```

`postgresIntegrationTest` 需要显式设置 `POSTGRES_TEST_DATABASE_URL`，否则
`PostgresV2MailboxConcurrencyTest` 会以 `POSTGRES_TEST_DATABASE_URL is required` 失败——
这是测试的前置条件，不是本轮改动导致的回归。
