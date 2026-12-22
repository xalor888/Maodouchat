# Phase 4 `/api/v2/sync` 真实 HTTP 端到端联调证据

- **验证时间**：2026-12-22 21:18 CST（Phase 4 扩展：`PRESENCE` WebSocket → `/api/v2/sync` 端到端验证）
- **仓库 / HEAD**：`/Users/xalor/Documents/Maodouchat`（`ad35db554`，未改动服务端业务代码）
- **脚本路径**：`scripts/sync-http-e2e.sh`（可执行，`set -euo pipefail`，复用系统 `python3` 内置 `websockets 17.4`，无新增依赖）
- **服务端产物**：复用 `server/build/install/maodouchat-server/bin/maodouchat-server`（脚本支持 `E2E_REBUILD=1` 或产物缺失时自动 `../gradlew installDist`）
- **运行配置**：`APP_ENV=development`、`HOST=127.0.0.1`、随机空闲端口 `63555`、`DATABASE_URL=jdbc:h2:mem:sync-http-e2e-63555;DB_CLOSE_DELAY=-1`、`DATABASE_DRIVER=org.h2.Driver`、`SEED_DEMO_USERS=true`、`AUTH_RATE_LIMIT_PER_MINUTE=100`
- **运行结果**：`passed=19 failed=0`，耗时 `12.341s`，退出码 `0`，端口 `63555` 与临时目录已清理（服务端日志尾部可见 `HikariDataSource - Shutdown completed.`）
- **独立复跑**：项目 owner（lead）在同一 HEAD 上用 `bash scripts/sync-http-e2e.sh` 复跑一次，结果同为 **19 PASS / 0 FAIL**（端口 63747，含 14a–14d 全部 PASS）。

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
   - 此前实测创建 `chat1`（`u1↔u2` 私聊）、`chat2`（`u1↔u3` 私聊）、`grp1`（`u1` 群聊）均返回 `201` 后，`GET /api/v2/sync?since=0&limit=50` 返回 `{"events":[],"nextPts":0,"hasMore":false}`。
   - **修复**：`ConversationCreationService.create`（群/频道，1 条哨兵）与 `ConversationPairShared.createPairedConversationInTx`（私聊/密聊，双方各 1 条）现写 `payloadRef=created` 事件，断言 `6d` 校验 `u1` 建 3 个会话后立即看到 3 条 `created`、`u2` 看到 `chat1` 的 `created`（`pts=1`）。
   - **仍保留**：脚本继续通过 4 个真实 HTTP 会话变更接口制造 `metadata_changed` 事件（覆盖专属事件、双方共享私聊事件与群哨兵 `user_id="*"` 事件）：
     - `PUT /api/chats/{chat1}/settings` `{"pinned":true}`（`u1` 专属）
     - `PUT /api/chats/{chat1}/disappearing-messages` `{"seconds":60}`（`u1` 与 `u2` 双方）
     - `PUT /api/chats/{chat2}/settings` `{"notificationsMuted":true}`（`u1` 专属）
     - `PUT /api/chats/{grp1}/name` `{"groupName":"sync-e2e-group-renamed"}`（群哨兵）
   - 并在第 10 步再触发 `PUT /api/chats/{chat1}/settings` `{"archived":true}` 验证增量续拉。
3. **`PRESENCE` WebSocket 鉴权与节流语义**
   - `server/src/main/kotlin/com/maodouchat/server/plugins/Sockets.kt` 的 `webSocket("/ws")` 仅从 `Authorization: Bearer <token>` header 读 JWT（不接受 query param）。`python3` `websockets 17.4` 使用 `additional_headers={"Authorization": f"Bearer {token}"}` 建连。
   - `PRESENCE` 事件由 `UserRepository.setOnline` → `recordPresenceSyncEventInTx` 写入，仅在 `Users.isOnline` 发生真实翻转且距上条 `PRESENCE` 满 `PRESENCE_EVENT_MIN_INTERVAL_MS = 30_000L` 时落库（`kind="PRESENCE"`、`conversationId=null`（JSON 序列化时省略）、`payloadRef="presence"`），仅写给用户本人。
   - 步骤 14 用后台 `python3` 协程持有 `u1` WS 连接跨越 14a（握手确认）与 14b（轮询 ≤40s 读取 `PRESENCE`），14c 发送关闭信号完成干净断开并短等 `0.5s`（让服务端 `finally -> PresenceService.markOffline` 执行，相对 30s 节流窗仍属立即）后重拉 sync 验证不产生第二条 `PRESENCE`，14d 验证 `u2` 流中 `PRESENCE` 计数为 `0`。

## 真实运行输出（19 PASS / 0 FAIL）

```text
[sync-e2e] 启动真服务端 port=63555 db=h2:mem log=/Users/xalor/Documents/Maodouchat/build/e2e-sync-server.log
PASS: 1. /health/ready -> 200 (poll #5, port=63555)
PASS: 2. 未鉴权 GET /api/v2/sync 与 POST /api/v2/sync/ack 均返回 401
PASS: 3. u1/u2/u3 登录 POST /api/auth/login -> 200 并取得非空 token
PASS: 4. 未绑定设备门控 -> 409 DEVICE_NOT_READY ({"error":"当前登录会话尚未绑定已确认设备","code":"DEVICE_NOT_READY"})
PASS: 5. u1/u2/u3 通过 POST /api/keys/upload 注册首设备并自确认 -> 200
INFO: 建会话后 created 事件 body={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"created","createdAt":1797945492389},{"pts":4,"kind":"CONVERSATION","conversationId":"c_f26aaf3f-9cea-4a8a-aec8-422175d2153f","payloadRef":"created","createdAt":1797945492435},{"pts":5,"kind":"CONVERSATION","conversationId":"c_8a5bbd72-8493-4f38-b6c2-f415517489b5","payloadRef":"created","createdAt":1797945492478}],"nextPts":5,"hasMore":false}
PASS: 6d. 新会话进统一事件流：3 条 payloadRef=created 事件（chat1/chat2/grp1）
PASS: 6. 创建会话并触发 4 次会话变更产生 CONVERSATION 事件 (chat1=c_e32bbc6e-de18-44b6-b974-998a4b267a90, chat2=c_f26aaf3f-9cea-4a8a-aec8-422175d2153f, grp1=c_8a5bbd72-8493-4f38-b6c2-f415517489b5)
INFO: sync_all={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"created","createdAt":1797945492389},{"pts":4,"kind":"CONVERSATION","conversationId":"c_f26aaf3f-9cea-4a8a-aec8-422175d2153f","payloadRef":"created","createdAt":1797945492435},{"pts":5,"kind":"CONVERSATION","conversationId":"c_8a5bbd72-8493-4f38-b6c2-f415517489b5","payloadRef":"created","createdAt":1797945492478},{"pts":6,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"metadata_changed","createdAt":1797945492551},{"pts":7,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"metadata_changed","createdAt":1797945492566},{"pts":9,"kind":"CONVERSATION","conversationId":"c_f26aaf3f-9cea-4a8a-aec8-422175d2153f","payloadRef":"metadata_changed","createdAt":1797945492580},{"pts":10,"kind":"CONVERSATION","conversationId":"c_8a5bbd72-8493-4f38-b6c2-f415517489b5","payloadRef":"metadata_changed","createdAt":1797945492594}],"nextPts":10,"hasMore":false}
PASS: 7. GET /api/v2/sync?since=0&limit=50 -> 200, count=7, pts=[2..10] 严格递增, nextPts=10, hasMore=false
INFO: page1={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"created","createdAt":1797945492389},{"pts":4,"kind":"CONVERSATION","conversationId":"c_f26aaf3f-9cea-4a8a-aec8-422175d2153f","payloadRef":"created","createdAt":1797945492435}],"nextPts":4,"hasMore":true}
INFO: page2={"events":[{"pts":5,"kind":"CONVERSATION","conversationId":"c_8a5bbd72-8493-4f38-b6c2-f415517489b5","payloadRef":"created","createdAt":1797945492478},{"pts":6,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"metadata_changed","createdAt":1797945492551}],"nextPts":6,"hasMore":true}
PASS: 7b. 分页校验通过 (limit=2): page1 hasMore=true nextPts=4，两页拼接无重无漏
PASS: 8. POST /api/v2/sync/ack {pts:10} -> 200, response={"pts":10}
PASS: 9. 更小 pts=2 ack 不回退 -> 200, response={"pts":10}
INFO: resume_empty={"events":[],"nextPts":10,"hasMore":false}
INFO: resume_incremental={"events":[{"pts":11,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"metadata_changed","createdAt":1797945492782}],"nextPts":11,"hasMore":false}
PASS: 10. 无 since 续拉正确：先返回 []（nextPts=10），新增事件后仅返回 1 条 (pts=11 > 10)
INFO: filter_chat1={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"created","createdAt":1797945492389},{"pts":6,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"metadata_changed","createdAt":1797945492551},{"pts":7,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"metadata_changed","createdAt":1797945492566},{"pts":11,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"metadata_changed","createdAt":1797945492782}],"nextPts":11,"hasMore":false}
PASS: 11. conversationId=c_e32bbc6e-de18-44b6-b974-998a4b267a90 过滤 -> 200, count=4，全部归属 chat1
INFO: u2_sync={"events":[{"pts":1,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"created","createdAt":1797945492389},{"pts":8,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"metadata_changed","createdAt":1797945492566}],"nextPts":8,"hasMore":false}
INFO: u3_group_filter={"events":[],"nextPts":0,"hasMore":false}
PASS: 12. 隔离性通过：u2 仅见 chat1 共享事件 (count=2)，非群成员 u3 对 grp1 可见数为 0
PASS: 13. 非法参数 (since=-1 / since=notanumber / bad conversationId / pts=-5 / {}) 均返回 400
PASS: 14a. u1 WS 连接 ws://127.0.0.1:63555/ws 握手成功（Authorization: Bearer，state=OPEN）
INFO: u1_presence_14b={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"created","createdAt":1797945492389},{"pts":4,"kind":"CONVERSATION","conversationId":"c_f26aaf3f-9cea-4a8a-aec8-422175d2153f","payloadRef":"created","createdAt":1797945492435},{"pts":5,"kind":"CONVERSATION","conversationId":"c_8a5bbd72-8493-4f38-b6c2-f415517489b5","payloadRef":"created","createdAt":1797945492478},{"pts":6,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"metadata_changed","createdAt":1797945492551},{"pts":7,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"metadata_changed","createdAt":1797945492566},{"pts":9,"kind":"CONVERSATION","conversationId":"c_f26aaf3f-9cea-4a8a-aec8-422175d2153f","payloadRef":"metadata_changed","createdAt":1797945492580},{"pts":10,"kind":"CONVERSATION","conversationId":"c_8a5bbd72-8493-4f38-b6c2-f415517489b5","payloadRef":"metadata_changed","createdAt":1797945492594},{"pts":11,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"metadata_changed","createdAt":1797945492782},{"pts":12,"kind":"PRESENCE","payloadRef":"presence","createdAt":1797945493028}],"nextPts":12,"hasMore":false}
PASS: 14b. u1 sync 出现 PRESENCE 事件 (count=1, match={"count": 1, "pts": [12], "first": {"pts": 12, "kind": "PRESENCE", "payloadRef": "presence", "createdAt": 1797945493028}})
INFO: u1_presence_after_close={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"created","createdAt":1797945492389},{"pts":4,"kind":"CONVERSATION","conversationId":"c_f26aaf3f-9cea-4a8a-aec8-422175d2153f","payloadRef":"created","createdAt":1797945492435},{"pts":5,"kind":"CONVERSATION","conversationId":"c_8a5bbd72-8493-4f38-b6c2-f415517489b5","payloadRef":"created","createdAt":1797945492478},{"pts":6,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"metadata_changed","createdAt":1797945492551},{"pts":7,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"metadata_changed","createdAt":1797945492566},{"pts":9,"kind":"CONVERSATION","conversationId":"c_f26aaf3f-9cea-4a8a-aec8-422175d2153f","payloadRef":"metadata_changed","createdAt":1797945492580},{"pts":10,"kind":"CONVERSATION","conversationId":"c_8a5bbd72-8493-4f38-b6c2-f415517489b5","payloadRef":"metadata_changed","createdAt":1797945492594},{"pts":11,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"metadata_changed","createdAt":1797945492782},{"pts":12,"kind":"PRESENCE","payloadRef":"presence","createdAt":1797945493028}],"nextPts":12,"hasMore":false}
PASS: 14c. 断开 WS 后立即再拉 sync，未出现第二条 PRESENCE 事件（30s 节流生效，OK count=1 pts=[12]）
INFO: u2_presence_check={"events":[{"pts":1,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"created","createdAt":1797945492389},{"pts":8,"kind":"CONVERSATION","conversationId":"c_e32bbc6e-de18-44b6-b974-998a4b267a90","payloadRef":"metadata_changed","createdAt":1797945492566}],"nextPts":8,"hasMore":false}
PASS: 14d. u2 流中 PRESENCE 事件计数为 0（用户级隔离通过）
[sync-e2e] DONE: passed=19 failed=0
[sync-e2e] cleanup 完成（port=63555, temp已清理）
```

## 服务端日志关键片段（`build/e2e-sync-server.log`）

```text
21:18:06.622 [DefaultDispatcher-worker-1] INFO  ktor.application - Responding at http://127.0.0.1:63555
21:18:08.232 [eventLoopGroupProxy-4-7] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=409 durationMs=2 requestId=a48bfea4-24d8-4122-a5bb-8e4105156939 slow=false
21:18:10.134 [eventLoopGroupProxy-4-9] INFO  RequestObservability - http_request method=POST path=/api/keys/upload status=200 durationMs=753 requestId=9692b714-f539-4c3c-9064-ef1594a81890 slow=false
...
21:18:12.907 [eventLoopGroupProxy-4-1] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=400 durationMs=1 requestId=76f71cd1-b2a3-498f-b57b-72db81fee165 slow=false
21:18:12.953 [eventLoopGroupProxy-4-5] INFO  RequestObservability - http_request method=POST path=/api/v2/sync/ack status=400 durationMs=1 requestId=10da2522-a651-4d0e-97e7-41a6cf8fe121 slow=false
21:18:13.450 [eventLoopGroupProxy-4-7] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=2 requestId=77bee6a4-5144-4404-a18d-3d244fdafccc slow=false
21:18:14.194 [eventLoopGroupProxy-4-8] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=3 requestId=de26331d-b005-4a5d-9ab2-43b752351eb9 slow=false
21:18:14.254 [eventLoopGroupProxy-4-9] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=2 requestId=7fb8887d-e0ee-4ae3-8112-12a7ea3452f2 slow=false
21:18:16.412 [KtorShutdownHook] INFO  com.zaxxer.hikari.HikariDataSource - maodouchat-db - Shutdown initiated...
21:18:16.414 [KtorShutdownHook] INFO  com.zaxxer.hikari.HikariDataSource - maodouchat-db - Shutdown completed.
```

## 断言汇总表（总计 `19 PASS / 0 FAIL`）

| # | 验证项 | 状态 | 关键观察 |
|---|--------|------|----------|
| 1 | 启动 H2 非生产服务端并轮询 `/health/ready` | PASS | 第 5 次探测返回 `200`（端口 `63555`） |
| 2 | 未鉴权访问 `/api/v2/sync` 与 `/api/v2/sync/ack` | PASS | 均返回 `401` |
| 3 | `u1` / `u2` / `u3` 登录 `POST /api/auth/login` | PASS | 均返回 `200` 并取得非空 `token` |
| 4 | 未绑定设备访问 `/api/v2/sync` 与 `/ack` | PASS | 均返回 `409` `DEVICE_NOT_READY` |
| 5 | `POST /api/keys/upload` 首设备注册自确认 | PASS | `u1`/`u2`/`u3` 均返回 `200` |
| 6d | 建会话后立即查询 `payloadRef=created` 事件 | PASS | `u1` 立即看到 3 条 `created`（`pts=2,4,5`，覆盖 `chat1`/`chat2`/`grp1`） |
| 6 | 创建会话与触发 4 次会话变更产生事件 | PASS | 4 次变更产生 `u1` 专属/共享 `metadata_changed` 事件（`pts=6,7,9,10`） |
| 7 | `GET /api/v2/sync?since=0&limit=50` | PASS | `200`，`count=7`，`pts=[2, 4, 5, 6, 7, 9, 10]` 严格递增，`nextPts=10`，`hasMore=false` |
| 7b | 分页 `limit=2` 续拉 | PASS | page1 `hasMore=true, nextPts=4`，page2 `hasMore=true, nextPts=6`，拼接无重无漏 |
| 8 | `POST /api/v2/sync/ack {"pts":10}` | PASS | `200`，返回 `{"pts":10}` |
| 9 | `POST /api/v2/sync/ack {"pts":2}`（更小值） | PASS | `200`，返回 `{"pts":10}`（单调只增、不回退） |
| 10 | 不传 `since` 续拉 + 新增事件增量 | PASS | ack 后返回 `events=[]`, `nextPts=10`；新增 `archived=true` 后仅返回 `pts=11` |
| 11 | `conversationId` 过滤（`chat1`） | PASS | `200`，返回 4 条（`pts=2,6,7,11`），全部归属 `chat1` |
| 12 | 跨用户与非群成员隔离 | PASS | `u2` 仅见 `chat1` 共享事件（`pts=1,8`，`count=2`）；`u3` 查 `grp1` 返回 `[]` |
| 13 | 非法参数防护 | PASS | `since=-1`、`since=notanumber`、`conversationId=bad/id`、`ack {pts:-5}`、`ack {}` 均返回 `400` |
| 14a | `u1` WS 连接 `ws://127.0.0.1:63555/ws`（`Authorization: Bearer`） | PASS | 握手成功，停留 `0.3s` 后仍为 `state=OPEN`（未被 `1008` 踢掉） |
| 14b | 轮询 `GET /api/v2/sync?since=0&limit=50` 读取 `PRESENCE` | PASS | 首轮即命中 `{"pts":12,"kind":"PRESENCE","payloadRef":"presence","createdAt":1797945493028}`（`conversationId` 缺省/`null`，`count=1`） |
| 14c | 断开 WS（`markOffline`）后立即重拉 sync（30s 节流） | PASS | 仅返回 `pts=12`（`count=1`），未产生第二条 `PRESENCE` 事件 |
| 14d | 跨用户 `PRESENCE` 隔离（`u2` sync） | PASS | `u2` 流中仅含 `chat1` 的 `pts=1,8`，`kind="PRESENCE"` 计数为 `0` |

清理校验：`trap cleanup` 正常关闭 `WS_PID` 与服务端进程，临时目录已删除（服务端日志尾部 `HikariDataSource - Shutdown completed.`）。

## 缺陷排查结论

- `/api/v2/sync`、`/api/v2/sync/ack` 及本次新增的真实 WebSocket `PRESENCE` → `/api/v2/sync` 链路（含 30s 写入节流与用户级隔离）**未发现真实缺陷**。
- 注：kotlinx.serialization 默认省略值为 `null` 的字段，因此 `PRESENCE` 事件在线上 JSON 中表现为 `{"pts":12,"kind":"PRESENCE","payloadRef":"presence","createdAt":1797945493028}`（不含 `"conversationId": null` 键），断言侧以 `e.get("conversationId") is None` 兼容两种序列化形式。

## 未覆盖部分

- **`MESSAGE` / `GROUP_MESSAGE` 事件**：本次未走 E2EE 密文信封发送接口 `POST /api/v2/messages`（需双端 Signal 加密会话与密文信封）。
- **`PRESENCE` 超过 30s 节流窗后的二次翻转与入站 `PRESENCE` 控制帧**：本次验证了建连（`false→true`）产生事件、立即断开（`true→false`）被 30s 节流抑制及跨用户隔离；未等待 >30s 验证再次翻转写入，也未发客户端 `PRESENCE` 控制帧。
- **多设备独立游标与第二台设备确认流程**：仅测了单用户首设备（`deviceId=1`）自确认；未覆盖 `deviceId=2` 签名确认（`POST /api/keys/devices/{deviceId}/confirm`）及同账号双设备各自独立 `user_sync_points` 水位。
- **PostgreSQL 真库与并发 ACK**：本次按任务约束使用 H2 内存库；未测 PG 下 `23505` 并发首插重试与 `FOR UPDATE` 锁语义。
- **`purgeEventsOlderThan` 过期清理与长期离线跳过行为**：未测保留期清理任务。
- **Android 真客户端联调**：本脚本为 bash + curl + python3 直打真服务端 HTTP/WS 接口，不含模拟器客户端 UI/本地数据库同步。
