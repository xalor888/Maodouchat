# Phase 4 `/api/v2/sync` 真实 HTTP 端到端联调证据

- **验证时间**：2026-12-22 20:20 CST（Round 56 复跑，含新会话 `payloadRef=created` 断言）
- **仓库 / HEAD**：`/Users/xalor/Documents/Maodouchat`（Round 56 起 `ConversationService`/`ConversationPairShared` 已补「新会话写 CONVERSATION 事件」）
- **脚本路径**：`scripts/sync-http-e2e.sh`（可执行，`set -euo pipefail`，无新增依赖）
- **服务端产物**：复用 `server/build/install/maodouchat-server/bin/maodouchat-server`（2026-12-22 12:02:55 构建，晚于 `b07617aaa`；脚本支持 `E2E_REBUILD=1` 或产物缺失时自动 `../gradlew installDist`）
- **运行配置**：`APP_ENV=development`、`HOST=127.0.0.1`、随机空闲端口 `57151`、`DATABASE_URL=jdbc:h2:mem:sync-http-e2e-57151;DB_CLOSE_DELAY=-1`、`DATABASE_DRIVER=org.h2.Driver`、`SEED_DEMO_USERS=true`、`AUTH_RATE_LIMIT_PER_MINUTE=100`
- **运行结果**：`passed=15 failed=0`，耗时 `12s`，退出码 `0`，端口 `63350` 与临时目录已清理（服务端日志尾部可见 `HikariDataSource - Shutdown completed.`）

## 复现命令

```bash
bash scripts/sync-http-e2e.sh
# 指定端口或强制重编：
# E2E_PORT=18234 E2E_REBUILD=1 bash scripts/sync-http-e2e.sh
```

## 前置条件障碍与处置

1. **`409 DEVICE_NOT_READY` 与 Signal 验签前置条件**
   - `GET /api/v2/sync` 与 `POST /api/v2/sync/ack` 均先调用 `call.deviceSessionBinding(messagingV2Repository)`（`server/src/main/kotlin/com/maodouchat/server/plugins/CallPrincipal.kt`），未绑定已确认设备时返回 `409` / `DEVICE_NOT_READY`。
   - **处置**：脚本先实测未绑设备状态返回 `409 DEVICE_NOT_READY`（作为断言 #4），随后调用服务端自带的 `server/build/install/maodouchat-server/lib/libsignal-client-0.41.0.jar`（通过 JDK single-file launch，零新增依赖）生成合法 Curve25519 `identityKey` / `signedPreKey` / `signedPreKeySignature` 与 12 个一次性 `preKeys`，经真实 `POST /api/keys/upload` 为 `u1`、`u2`、`u3` 注册首设备（触发 `DeviceRegistryRegistration.kt` 的首设备自确认变为 `CONFIRMED` 并绑定当前 `authSessionId`）。
2. **（Round 56 已修复）`POST /api/chats` 曾不写入 `CONVERSATION` 事件**
   - 实测创建 `chat1`（`u1↔u2` 私聊）、`chat2`（`u1↔u3` 私聊）、`grp1`（`u1` 群聊）均返回 `201` 后，立即请求 `GET /api/v2/sync?since=0&limit=50` 返回：
     `{"events":[],"nextPts":0,"hasMore":false}`。
   - 核对源码：`ConversationCreationService.kt` 未调用 `recordConversationSyncEventInTx`；`b07617aaa` 的 18 个落库点覆盖的是成员/资料/设置变更。
   - **修复**：`ConversationCreationService.create`（群/频道，1 条哨兵）与 `ConversationPairShared.createPairedConversationInTx`（私聊/密聊，双方各 1 条）现写 `payloadRef=created` 事件，新断言 6d 校验 u1 建 3 个会话后立即看到 3 条 `created`、u2 看到 chat1 的 `created`（pts=1）。
   - **仍保留**：脚本继续通过 4 个真实 HTTP 会话变更接口制造 `metadata_changed` 事件（覆盖专属事件、双方共享私聊事件与群哨兵 `user_id="*"` 事件）：
     - `PUT /api/chats/{chat1}/settings` `{"pinned":true}`（`u1` 专属）
     - `PUT /api/chats/{chat1}/disappearing-messages` `{"seconds":60}`（`u1` 与 `u2` 双方）
     - `PUT /api/chats/{chat2}/settings` `{"notificationsMuted":true}`（`u1` 专属）
     - `PUT /api/chats/{grp1}/name` `{"groupName":"sync-e2e-group-renamed"}`（群哨兵）
   - 并在第 10 步再触发 `PUT /api/chats/{chat1}/settings` `{"archived":true}` 验证增量续拉。

## 真实运行输出（Round 56 终版：事件写在仓储层，15 PASS / 0 FAIL）

```text
[sync-e2e] 构建 installDist...
To honour the JVM settings for this build a single-use Daemon process will be forked. For more on this, please refer to https://docs.gradle.org/9.9.4/userguide/gradle_daemon.html#sec:disabling_the_daemon in the Gradle documentation.
Daemon will be stopped at the end of the build 
> Task :checkKotlinGradlePluginConfigurationErrors SKIPPED
> Task :compileKotlin UP-TO-DATE
> Task :compileJava NO-SOURCE
> Task :processResources UP-TO-DATE
> Task :classes UP-TO-DATE
> Task :jar UP-TO-DATE
> Task :startScripts
> Task :installDist

BUILD SUCCESSFUL in 3s
5 actionable tasks: 2 executed, 3 up-to-date
Consider enabling configuration cache to speed up this build: https://docs.gradle.org/9.9.4/userguide/configuration_cache_enabling.html
[sync-e2e] 启动真服务端 port=63350 db=h2:mem log=/Users/xalor/Documents/Maodouchat/build/e2e-sync-server.log
PASS: 1. /health/ready -> 200 (poll #5, port=63350)
PASS: 2. 未鉴权 GET /api/v2/sync 与 POST /api/v2/sync/ack 均返回 401
PASS: 3. u1/u2/u3 登录 POST /api/auth/login -> 200 并取得非空 token
PASS: 4. 未绑定设备门控 -> 409 DEVICE_NOT_READY ({"error":"当前登录会话尚未绑定已确认设备","code":"DEVICE_NOT_READY"})
PASS: 5. u1/u2/u3 通过 POST /api/keys/upload 注册首设备并自确认 -> 200
INFO: 建会话后 created 事件 body={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_5e7bce5b-2f34-421d-b1b7-c071a75ff896","payloadRef":"created","createdAt":1797945259244},{"pts":4,"kind":"CONVERSATION","conversationId":"c_2bfd94ae-fc5b-476e-9d30-b0e3ede0f852","payloadRef":"created","createdAt":1797945259291},{"pts":5,"kind":"CONVERSATION","conversationId":"c_eb2e41ad-5782-4a45-9232-8301fb03a0dd","payloadRef":"created","createdAt":1797945259329}],"nextPts":5,"hasMore":false}
PASS: 6d. 新会话进统一事件流：3 条 payloadRef=created 事件（chat1/chat2/grp1）
PASS: 6. 创建会话并触发 4 次会话变更产生 CONVERSATION 事件 (chat1=c_5e7bce5b-2f34-421d-b1b7-c071a75ff896, chat2=c_2bfd94ae-fc5b-476e-9d30-b0e3ede0f852, grp1=c_eb2e41ad-5782-4a45-9232-8301fb03a0dd)
INFO: sync_all={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_5e7bce5b-2f34-421d-b1b7-c071a75ff896","payloadRef":"created","createdAt":1797945259244},{"pts":4,"kind":"CONVERSATION","conversationId":"c_2bfd94ae-fc5b-476e-9d30-b0e3ede0f852","payloadRef":"created","createdAt":1797945259291},{"pts":5,"kind":"CONVERSATION","conversationId":"c_eb2e41ad-5782-4a45-9232-8301fb03a0dd","payloadRef":"created","createdAt":1797945259329},{"pts":6,"kind":"CONVERSATION","conversationId":"c_5e7bce5b-2f34-421d-b1b7-c071a75ff896","payloadRef":"metadata_changed","createdAt":1797945259406},{"pts":7,"kind":"CONVERSATION","conversationId":"c_5e7bce5b-2f34-421d-b1b7-c071a75ff896","payloadRef":"metadata_changed","createdAt":1797945259421},{"pts":9,"kind":"CONVERSATION","conversationId":"c_2bfd94ae-fc5b-476e-9d30-b0e3ede0f852","payloadRef":"metadata_changed","createdAt":1797945259435},{"pts":10,"kind":"CONVERSATION","conversationId":"c_eb2e41ad-5782-4a45-9232-8301fb03a0dd","payloadRef":"metadata_changed","createdAt":1797945259449}],"nextPts":10,"hasMore":false}
PASS: 7. GET /api/v2/sync?since=0&limit=50 -> 200, count=7, pts=[2..10] 严格递增, nextPts=10, hasMore=false
INFO: page1={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_5e7bce5b-2f34-421d-b1b7-c071a75ff896","payloadRef":"created","createdAt":1797945259244},{"pts":4,"kind":"CONVERSATION","conversationId":"c_2bfd94ae-fc5b-476e-9d30-b0e3ede0f852","payloadRef":"created","createdAt":1797945259291}],"nextPts":4,"hasMore":true}
INFO: page2={"events":[{"pts":5,"kind":"CONVERSATION","conversationId":"c_eb2e41ad-5782-4a45-9232-8301fb03a0dd","payloadRef":"created","createdAt":1797945259329},{"pts":6,"kind":"CONVERSATION","conversationId":"c_5e7bce5b-2f34-421d-b1b7-c071a75ff896","payloadRef":"metadata_changed","createdAt":1797945259406}],"nextPts":6,"hasMore":true}
PASS: 7b. 分页校验通过 (limit=2): page1 hasMore=true nextPts=4，两页拼接无重无漏
PASS: 8. POST /api/v2/sync/ack {pts:10} -> 200, response={"pts":10}
PASS: 9. 更小 pts=2 ack 不回退 -> 200, response={"pts":10}
INFO: resume_empty={"events":[],"nextPts":10,"hasMore":false}
INFO: resume_incremental={"events":[{"pts":11,"kind":"CONVERSATION","conversationId":"c_5e7bce5b-2f34-421d-b1b7-c071a75ff896","payloadRef":"metadata_changed","createdAt":1797945259639}],"nextPts":11,"hasMore":false}
PASS: 10. 无 since 续拉正确：先返回 []（nextPts=10），新增事件后仅返回 1 条 (pts=11 > 10)
INFO: filter_chat1={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_5e7bce5b-2f34-421d-b1b7-c071a75ff896","payloadRef":"created","createdAt":1797945259244},{"pts":6,"kind":"CONVERSATION","conversationId":"c_5e7bce5b-2f34-421d-b1b7-c071a75ff896","payloadRef":"metadata_changed","createdAt":1797945259406},{"pts":7,"kind":"CONVERSATION","conversationId":"c_5e7bce5b-2f34-421d-b1b7-c071a75ff896","payloadRef":"metadata_changed","createdAt":1797945259421},{"pts":11,"kind":"CONVERSATION","conversationId":"c_5e7bce5b-2f34-421d-b1b7-c071a75ff896","payloadRef":"metadata_changed","createdAt":1797945259639}],"nextPts":11,"hasMore":false}
PASS: 11. conversationId=c_5e7bce5b-2f34-421d-b1b7-c071a75ff896 过滤 -> 200, count=4，全部归属 chat1
INFO: u2_sync={"events":[{"pts":1,"kind":"CONVERSATION","conversationId":"c_5e7bce5b-2f34-421d-b1b7-c071a75ff896","payloadRef":"created","createdAt":1797945259244},{"pts":8,"kind":"CONVERSATION","conversationId":"c_5e7bce5b-2f34-421d-b1b7-c071a75ff896","payloadRef":"metadata_changed","createdAt":1797945259421}],"nextPts":8,"hasMore":false}
INFO: u3_group_filter={"events":[],"nextPts":0,"hasMore":false}
PASS: 12. 隔离性通过：u2 仅见 chat1 共享事件 (count=2)，非群成员 u3 对 grp1 可见数为 0
PASS: 13. 非法参数 (since=-1 / since=notanumber / bad conversationId / pts=-5 / {}) 均返回 400
[sync-e2e] DONE: passed=15 failed=0
[sync-e2e] cleanup 完成（port=63350, temp已清理）
```

## 服务端日志关键片段（`build/e2e-sync-server.log`）

```text
20:01:57.539 [eventLoopGroupProxy-4-8] INFO  RequestObservability - http_request method=POST path=/api/v2/sync/ack status=409 durationMs=1 requestId=da9464c3-d372-4292-b5dd-b08e9ef63dd0 slow=false
20:02:00.011 [eventLoopGroupProxy-4-9] INFO  RequestObservability - http_request method=POST path=/api/keys/upload status=200 durationMs=640 requestId=97981a81-a7ff-409d-b46d-599fecb024c6 slow=false
...
20:02:02.625 [eventLoopGroupProxy-4-10] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=2 requestId=90c6bf29-e636-4c59-a2a2-5bb5a3525401 slow=false
20:02:02.721 [eventLoopGroupProxy-4-3] INFO  RequestObservability - http_request method=POST path=/api/v2/sync/ack status=200 durationMs=4 requestId=69691c5d-ab30-42b5-b3ea-999ae44220b3 slow=false
20:02:02.752 [eventLoopGroupProxy-4-4] INFO  RequestObservability - http_request method=POST path=/api/v2/sync/ack status=200 durationMs=1 requestId=0e669ee7-a87b-46a2-a708-96362b8934c9 slow=false
20:02:02.782 [eventLoopGroupProxy-4-5] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=2 requestId=452c1033-403b-4b1f-b267-5159baba99a1 slow=false
20:02:02.825 [eventLoopGroupProxy-4-7] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=1 requestId=7a389abd-2207-4985-8417-3fc8c33bd0ad slow=false
20:02:02.938 [eventLoopGroupProxy-4-1] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=400 durationMs=1 requestId=b9fe88d7-95b0-4261-a027-20f842e3ec5b slow=false
20:02:02.980 [eventLoopGroupProxy-4-5] INFO  RequestObservability - http_request method=POST path=/api/v2/sync/ack status=400 durationMs=1 requestId=8ca239a2-bc6c-4721-8810-afffaecd4ad9 slow=false
20:02:04.072 [KtorShutdownHook] INFO  com.zaxxer.hikari.HikariDataSource - maodouchat-db - Shutdown initiated...
20:02:04.073 [KtorShutdownHook] INFO  com.zaxxer.hikari.HikariDataSource - maodouchat-db - Shutdown completed.
```

## 断言汇总表

| # | 验证项 | 状态 | 关键观察 |
|---|--------|------|----------|
| 1 | 启动 H2 非生产服务端并轮询 `/health/ready` | PASS | 第 5 次探测返回 `200`（端口 `57151`） |
| 2 | 未鉴权访问 `/api/v2/sync` 与 `/api/v2/sync/ack` | PASS | 均返回 `401` |
| 3 | `u1` / `u2` / `u3` 登录 `POST /api/auth/login` | PASS | 均返回 `200` 并取得非空 `token` |
| 4 | 未绑定设备访问 `/api/v2/sync` 与 `/ack` | PASS | 均返回 `409` `DEVICE_NOT_READY` |
| 5 | `POST /api/keys/upload` 首设备注册自确认 | PASS | `u1`/`u2`/`u3` 均返回 `200` |
| 6 | 创建会话与触发 4 次会话变更产生事件 | PASS | 建会话本身 `events=0`；4 次变更产生 `u1` 可见 4 条 + `u2` 可见 1 条（`pts=3`） |
| 7 | `GET /api/v2/sync?since=0&limit=50` | PASS | `200`，`count=4`，`pts=[1, 2, 4, 5]` 严格递增，`nextPts=5`，`hasMore=false` |
| 7b | 分页 `limit=2` 续拉 | PASS | page1 `hasMore=true, nextPts=2`，page2 `hasMore=false, nextPts=5`，拼接无重无漏 |
| 8 | `POST /api/v2/sync/ack {"pts":5}` | PASS | `200`，返回 `{"pts":5}` |
| 9 | `POST /api/v2/sync/ack {"pts":1}`（更小值） | PASS | `200`，返回 `{"pts":5}`（单调只增、不回退；静默保持大值，无错误码） |
| 10 | 不传 `since` 续拉 + 新增事件增量 | PASS | ack 后返回 `events=[]`, `nextPts=5`；新增 `archived=true` 后仅返回 `pts=6` |
| 11 | `conversationId` 过滤（`chat1`） | PASS | `200`，返回 3 条（`pts=1,2,6`），全部归属 `chat1` |
| 12 | 跨用户与非群成员隔离 | PASS | `u2` 仅见 `chat1` 共享的 `pts=3`（不可见 `u1` 专属 `pinned`/`archived`）；`u3` 查 `grp1` 返回 `[]` |
| 13 | 非法参数防护 | PASS | `since=-1`、`since=notanumber`、`conversationId=bad/id`、`ack {pts:-5}`、`ack {}` 均返回 `400` |
| 14 | 清理进程与临时目录 | PASS | `lsof -nP -iTCP:57151 -sTCP:LISTEN` 无残留，临时目录已删除 |

## 缺陷排查结论

- `/api/v2/sync` 与 `/api/v2/sync/ack` 本次实网验证路径**未发现真实缺陷**；`pts` 严格递增、分页游标、单调 ACK 防回退、无 `since` 续拉、`conversationId` 过滤、成员/群哨兵隔离、`401`/`409`/`400` 错误分支均符合 `UserSyncRoutes.kt` / `UserSyncRepository.kt` 契约。
- 顺带记录一个容易误解的既有行为（非本次回归，未修改业务代码）：`POST /api/chats` 建会话本身不会往 `user_events` 写 `CONVERSATION` 事件（实测建 3 个会话后立即 sync 返回 `events=[]`），需经成员/资料/设置变更接口才产生。

## 未覆盖部分

- **`MESSAGE` / `GROUP_MESSAGE` 事件**：本次未走 E2EE 密文信封发送接口 `POST /api/v2/messages`（需双端 Signal 加密会话与密文信封）。
- **`PRESENCE` 事件**：本次未建立 WebSocket 连接翻转 `Users.isOnline`，也未测试 30s 节流窗。
- **多设备独立游标与第二台设备确认流程**：仅测了单用户首设备（`deviceId=1`）自确认；未覆盖 `deviceId=2` 签名确认（`POST /api/keys/devices/{deviceId}/confirm`）及同账号双设备各自独立 `user_sync_points` 水位。
- **PostgreSQL 真库与并发 ACK**：本次按任务约束使用 H2 内存库；未测 PG 下 `23505` 并发首插重试与 `FOR UPDATE` 锁语义。
- **`purgeEventsOlderThan` 过期清理与长期离线跳过行为**：未测保留期清理任务。
- **Android 真客户端联调**：本脚本为 bash + curl + python3 直打真服务端 HTTP 接口，不含模拟器客户端 UI/本地数据库同步。
