# Phase 4 `/api/v2/sync` 真实 HTTP 端到端联调证据

- **验证时间**：2026-12-23 00:50 CST（Phase 4 收口：真实 E2EE `libsignal` 加密 → `POST /api/v2/messages` → `MESSAGE` 同步事件端到端验证）
- **仓库 / HEAD**：`/Users/xalor/Documents/Maodouchat`（`96135e5e3`，未改动服务端业务代码）
- **脚本路径**：`scripts/sync-http-e2e.sh`（可执行，`set -euo pipefail`，复用系统 `python3` 内置 `websockets 17.4`，无新增依赖）
- **服务端产物**：复用 `server/build/install/maodouchat-server/bin/maodouchat-server`（未修改服务端代码；脚本支持 `E2E_REBUILD=1` 或产物缺失时自动 `../gradlew installDist`）
- **运行配置**：`APP_ENV=development`、`HOST=127.0.0.1`、随机空闲端口 `55553`、`DATABASE_URL=jdbc:h2:mem:sync-http-e2e-55553;DB_CLOSE_DELAY=-1`、`DATABASE_DRIVER=org.h2.Driver`、`SEED_DEMO_USERS=true`、`AUTH_RATE_LIMIT_PER_MINUTE=100`
- **运行结果**：`passed=30 failed=0`，耗时 `14.323s`，退出码 `0`，端口 `55553` 与临时目录已清理（服务端日志尾部可见 `HikariDataSource - Shutdown completed.`）
- **历史基线**：steps 1–14d 在 `ad35db554` / `b2018602b` 上为 `19 PASS / 0 FAIL`（端口 `63555` / `63747`）；steps 1–15f 在 `71fc29b42` 上为 `25 PASS / 0 FAIL`（端口 `63944` / `64069`）。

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
4. **真实 Bot 路由鉴权与 `GROUP_MESSAGE` / `MESSAGE` 事件链路**
   - `POST /api/bots`（`BotManagementLifecycleRoutes.kt`）校验 `username` 匹配 `^[a-z][a-z0-9_]{2,31}$`，成功返回 `200 OK` 及 `BotDto`（含一次性明文 `tokenOnce`，脚本日志中已脱敏为 `<redacted len=68>` 并保留 `tokenPrefix`）。
   - `POST /api/chats/{chatId}/bots`（`BotInteractionManageRoutes.kt`）body 为 `{"botId":"..."}`，成功返回 `200 OK` `{"ok":true,"botId":"..."}`，同时产生 `grp1` 的 `CONVERSATION` `payloadRef="membership_changed"` 事件（实测 `pts=13`）。
   - `POST /api/bot/sendMessage`（`BotCoreSendRoutes.kt`）经 `call.requireBot()` 鉴权（`BotRoutingSupport.kt` 优先读 `X-Bot-Token`，否则读 `Authorization: Bearer <tokenOnce>`），脚本以 `Authorization: Bearer ${BOT_TOKEN}` 调用；内部通过 `publishBotServiceMessage` → `ServiceMessageRepository.publish(...)` → `enqueueServiceMessageInTransaction` 在同一事务写 `user_events`（群/频道写 `GROUP_MESSAGE` 哨兵 `user_id="*"`，私聊按 `deliveredRecipientUserIds` 各写 `MESSAGE`）。
   - **15f 私聊路径**：未走 `POST /api/chats` 塞 bot 参与者，而是直接调用服务端专用的 `POST /api/bots/{botId}/dm`（`BotInteractionDmRoutes.kt`，内部委托 `commandService.getOrCreateDirect(userId, botId)`，返回 `201 Created`），同时产生 `created`（`pts=15`），随后 bot 发消息产生 `MESSAGE`（`pts=17`）。
5. **真实 E2EE `libsignal` 加密与 `POST /api/v2/messages` 契约**
   - 扩展 `GenKeys.java`：上传密钥时同步将 `u1` 的 `registrationId` 与 `IdentityKeyPair.serialize()`（base64）写入 `$TMP_DIR/u1_identity.txt`。
   - 新增 `EncryptMsg.java`（同样通过 JDK single-file launch 复用 `server/build/install/maodouchat-server/lib/libsignal-client-0.41.0.jar`）：读取 `u1` 身份密钥，按 `GET /api/keys/u2/prekey-bundle` 返回的 `PreKeyBundleResponse` 字段（`registrationId`、`deviceId`、`identityKey`、`signedPreKeyId`、`signedPreKey`、`signedPreKeySignature`、`preKeyId`、`preKey`）构造 `PreKeyBundle`，经 `SessionBuilder.process` + `SessionCipher.encrypt` 生成真实 `PREKEY` 密文（`rawType=3`，`161` 字节，base64 长 `216`）。
   - `POST /api/v2/messages`（`MessagingV2SendRoutes.kt`）校验 `kind in {"DATA","EVENT","RECEIPT","SENDER_KEY","KEY_REQUEST"}`、`id` 匹配 `^[A-Za-z0-9._:-]{1,100}$`、`ciphertextType` 匹配 `^[A-Z0-9_-]{1,32}$`（注意为大写 `"PREKEY"` / `"SIGNAL"`），成功后返回 `202 Accepted`（含 `messageId`、`serverTimestamp`、`envelopeCount`、`idempotentReplay`），并由 `MessageAdmissionPolicy.recordMessageSyncEventsInTx` 在同事务为私聊双方各写 1 条 `MESSAGE` 事件（`payloadRef = messageId`）。
   - **服务端是否校验密文可解性（源码结论）**：服务端不持有任何用户私钥，不解码 base64 也不解析 libsignal 密文结构；`MessagingV2SendRoutes.kt` 仅校验载荷格式/长度/字符集，`MessageAdmissionPolicy.kt` 仅校验参与者、设备覆盖集（`expectedTargets == providedTargets`）、`groupRevision`、幂等摘要与限流。这是 E2EE 架构下的固有设计取舍。本次 16a/16b 已走通真实 libsignal 加密（未降级为随机字节）。

## 真实运行输出（30 PASS / 0 FAIL）

```text
[sync-e2e] 启动真服务端 port=55553 db=h2:mem log=/Users/xalor/Documents/Maodouchat/build/e2e-sync-server.log
PASS: 1. /health/ready -> 200 (poll #5, port=55553)
PASS: 2. 未鉴权 GET /api/v2/sync 与 POST /api/v2/sync/ack 均返回 401
PASS: 3. u1/u2/u3 登录 POST /api/auth/login -> 200 并取得非空 token
PASS: 4. 未绑定设备门控 -> 409 DEVICE_NOT_READY ({"error":"当前登录会话尚未绑定已确认设备","code":"DEVICE_NOT_READY"})
PASS: 5. u1/u2/u3 通过 POST /api/keys/upload 注册首设备并自确认 -> 200
INFO: 建会话后 created 事件 body={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"created","createdAt":1797958251904},{"pts":4,"kind":"CONVERSATION","conversationId":"c_1c25315f-51ab-4442-90df-7f161fdc8fc3","payloadRef":"created","createdAt":1797958251946},{"pts":5,"kind":"CONVERSATION","conversationId":"c_d3850576-cadc-4a9c-a6ac-59968a1d813e","payloadRef":"created","createdAt":1797958251979}],"nextPts":5,"hasMore":false}
PASS: 6d. 新会话进统一事件流：3 条 payloadRef=created 事件（chat1/chat2/grp1）
PASS: 6. 创建会话并触发 4 次会话变更产生 CONVERSATION 事件 (chat1=c_22d78e58-681f-410b-8e8e-ab71a5eeda42, chat2=c_1c25315f-51ab-4442-90df-7f161fdc8fc3, grp1=c_d3850576-cadc-4a9c-a6ac-59968a1d813e)
INFO: sync_all={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"created","createdAt":1797958251904},{"pts":4,"kind":"CONVERSATION","conversationId":"c_1c25315f-51ab-4442-90df-7f161fdc8fc3","payloadRef":"created","createdAt":1797958251946},{"pts":5,"kind":"CONVERSATION","conversationId":"c_d3850576-cadc-4a9c-a6ac-59968a1d813e","payloadRef":"created","createdAt":1797958251979},{"pts":6,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252049},{"pts":7,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252064},{"pts":9,"kind":"CONVERSATION","conversationId":"c_1c25315f-51ab-4442-90df-7f161fdc8fc3","payloadRef":"metadata_changed","createdAt":1797958252079},{"pts":10,"kind":"CONVERSATION","conversationId":"c_d3850576-cadc-4a9c-a6ac-59968a1d813e","payloadRef":"metadata_changed","createdAt":1797958252093}],"nextPts":10,"hasMore":false}
PASS: 7. GET /api/v2/sync?since=0&limit=50 -> 200, count=7, pts=[2..10] 严格递增, nextPts=10, hasMore=false
INFO: page1={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"created","createdAt":1797958251904},{"pts":4,"kind":"CONVERSATION","conversationId":"c_1c25315f-51ab-4442-90df-7f161fdc8fc3","payloadRef":"created","createdAt":1797958251946}],"nextPts":4,"hasMore":true}
INFO: page2={"events":[{"pts":5,"kind":"CONVERSATION","conversationId":"c_d3850576-cadc-4a9c-a6ac-59968a1d813e","payloadRef":"created","createdAt":1797958251979},{"pts":6,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252049}],"nextPts":6,"hasMore":true}
PASS: 7b. 分页校验通过 (limit=2): page1 hasMore=true nextPts=4，两页拼接无重无漏
PASS: 8. POST /api/v2/sync/ack {pts:10} -> 200, response={"pts":10}
PASS: 9. 更小 pts=2 ack 不回退 -> 200, response={"pts":10}
INFO: resume_empty={"events":[],"nextPts":10,"hasMore":false}
INFO: resume_incremental={"events":[{"pts":11,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252290}],"nextPts":11,"hasMore":false}
PASS: 10. 无 since 续拉正确：先返回 []（nextPts=10），新增事件后仅返回 1 条 (pts=11 > 10)
INFO: filter_chat1={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"created","createdAt":1797958251904},{"pts":6,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252049},{"pts":7,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252064},{"pts":11,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252290}],"nextPts":11,"hasMore":false}
PASS: 11. conversationId=c_22d78e58-681f-410b-8e8e-ab71a5eeda42 过滤 -> 200, count=4，全部归属 chat1
INFO: u2_sync={"events":[{"pts":1,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"created","createdAt":1797958251904},{"pts":8,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252064}],"nextPts":8,"hasMore":false}
INFO: u3_group_filter={"events":[],"nextPts":0,"hasMore":false}
PASS: 12. 隔离性通过：u2 仅见 chat1 共享事件 (count=2)，非群成员 u3 对 grp1 可见数为 0
PASS: 13. 非法参数 (since=-1 / since=notanumber / bad conversationId / pts=-5 / {}) 均返回 400
PASS: 14a. u1 WS 连接 ws://127.0.0.1:55553/ws 握手成功（Authorization: Bearer，state=OPEN）
INFO: u1_presence_14b={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"created","createdAt":1797958251904},{"pts":4,"kind":"CONVERSATION","conversationId":"c_1c25315f-51ab-4442-90df-7f161fdc8fc3","payloadRef":"created","createdAt":1797958251946},{"pts":5,"kind":"CONVERSATION","conversationId":"c_d3850576-cadc-4a9c-a6ac-59968a1d813e","payloadRef":"created","createdAt":1797958251979},{"pts":6,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252049},{"pts":7,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252064},{"pts":9,"kind":"CONVERSATION","conversationId":"c_1c25315f-51ab-4442-90df-7f161fdc8fc3","payloadRef":"metadata_changed","createdAt":1797958252079},{"pts":10,"kind":"CONVERSATION","conversationId":"c_d3850576-cadc-4a9c-a6ac-59968a1d813e","payloadRef":"metadata_changed","createdAt":1797958252093},{"pts":11,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252290},{"pts":12,"kind":"PRESENCE","payloadRef":"presence","createdAt":1797958252523}],"nextPts":12,"hasMore":false}
PASS: 14b. u1 sync 出现 PRESENCE 事件 (count=1, match={"count": 1, "pts": [12], "first": {"pts": 12, "kind": "PRESENCE", "payloadRef": "presence", "createdAt": 1797958252523}})
INFO: u1_presence_after_close={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"created","createdAt":1797958251904},{"pts":4,"kind":"CONVERSATION","conversationId":"c_1c25315f-51ab-4442-90df-7f161fdc8fc3","payloadRef":"created","createdAt":1797958251946},{"pts":5,"kind":"CONVERSATION","conversationId":"c_d3850576-cadc-4a9c-a6ac-59968a1d813e","payloadRef":"created","createdAt":1797958251979},{"pts":6,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252049},{"pts":7,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252064},{"pts":9,"kind":"CONVERSATION","conversationId":"c_1c25315f-51ab-4442-90df-7f161fdc8fc3","payloadRef":"metadata_changed","createdAt":1797958252079},{"pts":10,"kind":"CONVERSATION","conversationId":"c_d3850576-cadc-4a9c-a6ac-59968a1d813e","payloadRef":"metadata_changed","createdAt":1797958252093},{"pts":11,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252290},{"pts":12,"kind":"PRESENCE","payloadRef":"presence","createdAt":1797958252523}],"nextPts":12,"hasMore":false}
PASS: 14c. 断开 WS 后立即再拉 sync，未出现第二条 PRESENCE 事件（30s 节流生效，OK count=1 pts=[12]）
INFO: u2_presence_check={"events":[{"pts":1,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"created","createdAt":1797958251904},{"pts":8,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252064}],"nextPts":8,"hasMore":false}
PASS: 14d. u2 流中 PRESENCE 事件计数为 0（用户级隔离通过）
INFO: bot_created={"id": "bot_7a8bbcfe22fa4e88", "ownerUserId": "u1", "name": "Sync E2E Bot", "username": "sync_e2e_bot_55553", "description": "phase4 sync e2e bot", "tokenPrefix": "mdc_941f", "commandsJson": "[{\"command\":\"start\",\"description\":\"开始使用\"},{\"command\":\"help\",\"description\":\"帮助\"}]", "enabled": true, "createdAt": 1797958253678, "updatedAt": 1797958253678, "tokenOnce": "<redacted len=68>"}
PASS: 15a. u1 POST /api/bots -> HTTP 200, botId=bot_7a8bbcfe22fa4e88, username=sync_e2e_bot_55553, tokenPrefix=mdc_941f, tokenOnceLen=68
INFO: bot_added_to_grp1={"ok":true,"botId":"bot_7a8bbcfe22fa4e88"}
PASS: 15b. u1 POST /api/chats/c_d3850576-cadc-4a9c-a6ac-59968a1d813e/bots -> HTTP 200, body={"ok":true,"botId":"bot_7a8bbcfe22fa4e88"}
INFO: grp1_sync_before_bot_msg={"events":[{"pts":5,"kind":"CONVERSATION","conversationId":"c_d3850576-cadc-4a9c-a6ac-59968a1d813e","payloadRef":"created","createdAt":1797958251979},{"pts":10,"kind":"CONVERSATION","conversationId":"c_d3850576-cadc-4a9c-a6ac-59968a1d813e","payloadRef":"metadata_changed","createdAt":1797958252093},{"pts":13,"kind":"CONVERSATION","conversationId":"c_d3850576-cadc-4a9c-a6ac-59968a1d813e","payloadRef":"membership_changed","createdAt":1797958253738}],"nextPts":13,"hasMore":false}
INFO: bot_grp_send={"ok":true,"messageId":"bot_c344626792284f0c"}
PASS: 15c. bot POST /api/bot/sendMessage (grp1) -> HTTP 200, body={"ok":true,"messageId":"bot_c344626792284f0c"}
INFO: grp1_sync_after_bot_msg={"events":[{"pts":5,"kind":"CONVERSATION","conversationId":"c_d3850576-cadc-4a9c-a6ac-59968a1d813e","payloadRef":"created","createdAt":1797958251979},{"pts":10,"kind":"CONVERSATION","conversationId":"c_d3850576-cadc-4a9c-a6ac-59968a1d813e","payloadRef":"metadata_changed","createdAt":1797958252093},{"pts":13,"kind":"CONVERSATION","conversationId":"c_d3850576-cadc-4a9c-a6ac-59968a1d813e","payloadRef":"membership_changed","createdAt":1797958253738},{"pts":14,"kind":"GROUP_MESSAGE","conversationId":"c_d3850576-cadc-4a9c-a6ac-59968a1d813e","payloadRef":"bot_c344626792284f0c","createdAt":1797958253797}],"nextPts":14,"hasMore":false}
PASS: 15d. u1 sync(grp1) 出现 GROUP_MESSAGE (pts=14 > prev_max=13, payloadRef=bot_c344626792284f0c)
INFO: u3_grp1_sync_after_bot_msg={"events":[],"nextPts":0,"hasMore":false}
PASS: 15e. 非群成员 u3 sync(grp1) 返回空，未泄露 GROUP_MESSAGE (pts=14, payloadRef=bot_c344626792284f0c)
INFO: bot_dm_created={"id":"c_4aafa793-4fcb-4171-819b-423e015620d9","participants":[{"id":"u1","name":"陈亚历克斯","status":"在线"},{"id":"bot_7a8bbcfe22fa4e88","name":"Sync E2E Bot"}],"memberLimit":null,"memberLimitDefault":200}
INFO: dm_sync_before_bot_msg={"events":[{"pts":15,"kind":"CONVERSATION","conversationId":"c_4aafa793-4fcb-4171-819b-423e015620d9","payloadRef":"created","createdAt":1797958253892}],"nextPts":15,"hasMore":false}
INFO: bot_dm_send={"ok":true,"messageId":"bot_c536626543ea4f7b"}
INFO: dm_sync_after_bot_msg={"events":[{"pts":15,"kind":"CONVERSATION","conversationId":"c_4aafa793-4fcb-4171-819b-423e015620d9","payloadRef":"created","createdAt":1797958253892},{"pts":17,"kind":"MESSAGE","conversationId":"c_4aafa793-4fcb-4171-819b-423e015620d9","payloadRef":"bot_c536626543ea4f7b","createdAt":1797958253953}],"nextPts":17,"hasMore":false}
PASS: 15f. u1 sync(bot_dm=c_4aafa793-4fcb-4171-819b-423e015620d9) 出现 MESSAGE (pts=17 > prev_dm_max=15 / grp_msg_pts=14, payloadRef=bot_c536626543ea4f7b)
INFO: e2ee_before u1_max_pts=11 u1_msg_cnt=0 u2_max_pts=8 u2_msg_cnt=0
INFO: u2_prekey_bundle={"registrationId":10885,"deviceId":1,"identityKey":"BTCZsrgrkn1NTcmCNj/3vOpRtx9jwzSBxijHDdp5oANy","signedPreKeyId":1,"signedPreKey":"Be+bfNpJXRVApaLtD7/SKF5zNM1kiuXrGKNOr57dyA1p","signedPreKeySignature":"KP/n6ZKFDvmiMGSFsVeEmvZzJbz3DjTnuZLadDtybpfu2+ny7KQ2kaGnyNEmZMPqXimZosAhvd/KLHfEbKObDA==","preKeyId":1,"preKey":"Bcs9a9L9RPvPQ7tvb3T2JO3lro7UYr8bim75YuEEug4d"}
INFO: libsignal_encrypted={"ciphertextType":"PREKEY","rawType":3,"ciphertextBytes":161,"b64Len":216}
PASS: 16a. u1 拉取 u2 prekey-bundle 并用 libsignal 加密成功 (deviceId=1, preKeyId=1, ciphertextType=PREKEY, rawType=3, ciphertextBytes=161)
INFO: e2ee_send_resp={"messageId":"msg_4dd6448411036aa3","serverTimestamp":1797958255260,"envelopeCount":1,"idempotentReplay":false}
PASS: 16b. u1 POST /api/v2/messages (kind=DATA, id=msg_4dd6448411036aa3) -> HTTP 202, body={"messageId":"msg_4dd6448411036aa3","serverTimestamp":1797958255260,"envelopeCount":1,"idempotentReplay":false}
INFO: u1_chat1_sync_after_e2ee={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"created","createdAt":1797958251904},{"pts":6,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252049},{"pts":7,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252064},{"pts":11,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252290},{"pts":19,"kind":"MESSAGE","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"msg_4dd6448411036aa3","createdAt":1797958255260}],"nextPts":19,"hasMore":false}
INFO: u2_chat1_sync_after_e2ee={"events":[{"pts":1,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"created","createdAt":1797958251904},{"pts":8,"kind":"CONVERSATION","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"metadata_changed","createdAt":1797958252064},{"pts":18,"kind":"MESSAGE","conversationId":"c_22d78e58-681f-410b-8e8e-ab71a5eeda42","payloadRef":"msg_4dd6448411036aa3","createdAt":1797958255260}],"nextPts":18,"hasMore":false}
PASS: 16c. u1/u2 sync(chat1) 双方均出现唯一 MESSAGE (payloadRef=msg_4dd6448411036aa3, u1_pts=19 > 11, u2_pts=18 > 8)
INFO: u3_chat1_sync_after_e2ee={"events":[],"nextPts":0,"hasMore":false}
PASS: 16d. 非成员 u3 sync(chat1) 返回空，未泄露 MESSAGE (u1_pts=19, u2_pts=18, payloadRef=msg_4dd6448411036aa3)
INFO: neg_empty_envelopes status=409 body={"error":"设备列表已变化，请刷新密钥后重试","code":"DEVICE_COVERAGE_MISMATCH"}
INFO: neg_omit_envelopes status=400 body={"error":"v2 消息参数无效","code":"INVALID_MESSAGE"}
INFO: neg_non_member_envelope status=409 body={"error":"设备列表已变化，请刷新密钥后重试","code":"DEVICE_COVERAGE_MISMATCH"}
PASS: 16e. 负向发送均被 4xx 拒绝且未新增 MESSAGE (empty=409, omit=400, non_member=409; u1/u2 MESSAGE 计数均保持 1)
[sync-e2e] DONE: passed=30 failed=0
[sync-e2e] cleanup 完成（port=55553, temp已清理）
```

## 服务端日志关键片段（`build/e2e-sync-server.log`）

```text
00:50:45.953 [DefaultDispatcher-worker-1] INFO  ktor.application - Responding at http://127.0.0.1:55553
00:50:47.476 [eventLoopGroupProxy-4-7] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=409 durationMs=2 requestId=5bd7016f-176f-497b-a253-c108490d24e8 slow=false
00:50:49.320 [eventLoopGroupProxy-4-9] INFO  RequestObservability - http_request method=POST path=/api/keys/upload status=200 durationMs=739 requestId=1cd1893d-ed54-426d-8fe0-dc2ef3d72329 slow=false
...
00:50:53.683 [eventLoopGroupProxy-4-10] INFO  RequestObservability - http_request method=POST path=/api/bots status=200 durationMs=9 requestId=ae91ab35-e957-4c33-9fbd-4731525fdd44 slow=false
...
00:50:54.072 [eventLoopGroupProxy-4-2] INFO  RequestObservability - http_request method=GET path=/api/keys/u2/prekey-bundle status=200 durationMs=5 requestId=732f1208-4721-458c-8fda-c1921de88f21 slow=false
00:50:55.267 [eventLoopGroupProxy-4-3] INFO  RequestObservability - http_request method=POST path=/api/v2/messages status=202 durationMs=9 requestId=33fa77dd-3f49-49b3-947f-d5a50e50ebb4 slow=false
00:50:55.301 [eventLoopGroupProxy-4-4] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=2 requestId=aaa703bd-40e1-47e1-af71-8ba68487d049 slow=false
00:50:55.333 [eventLoopGroupProxy-4-5] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=1 requestId=a6f1e87a-ed1c-442d-bc87-374d45d6d22c slow=false
00:50:55.366 [eventLoopGroupProxy-4-6] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=1 requestId=ab09c607-4323-44ea-a2ed-6d3b0fad5dec slow=false
00:50:55.431 [eventLoopGroupProxy-4-7] INFO  RequestObservability - http_request method=POST path=/api/v2/messages status=409 durationMs=2 requestId=d843918a-d490-490e-9027-b501f3c8929a slow=false
00:50:55.475 [eventLoopGroupProxy-4-8] INFO  RequestObservability - http_request method=POST path=/api/v2/messages status=400 durationMs=1 requestId=c9f5ad6b-f89b-4cbb-b262-511cc8106427 slow=false
00:50:55.520 [eventLoopGroupProxy-4-9] INFO  RequestObservability - http_request method=POST path=/api/v2/messages status=409 durationMs=2 requestId=c15d1b0c-0736-4ca5-b0ac-fa6005faba16 slow=false
00:50:55.532 [eventLoopGroupProxy-4-10] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=1 requestId=b25a92d8-29c4-47b2-98d0-447b11fd1fcd slow=false
00:50:55.559 [eventLoopGroupProxy-4-1] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=1 requestId=f977297f-e3d5-4c9f-89c2-f5000732eec7 slow=false
00:50:56.659 [KtorShutdownHook] INFO  com.zaxxer.hikari.HikariDataSource - maodouchat-db - Shutdown initiated...
00:50:56.660 [KtorShutdownHook] INFO  com.zaxxer.hikari.HikariDataSource - maodouchat-db - Shutdown completed.
```

## 断言汇总表（总计 `30 PASS / 0 FAIL`）

| # | 验证项 | 状态 | 关键观察 |
|---|--------|------|----------|
| 1 | 启动 H2 非生产服务端并轮询 `/health/ready` | PASS | 第 5 次探测返回 `200`（端口 `55553`） |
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
| 14a | `u1` WS 连接 `ws://127.0.0.1:55553/ws`（`Authorization: Bearer`） | PASS | 握手成功，停留 `0.3s` 后仍为 `state=OPEN`（未被 `1008` 踢掉） |
| 14b | 轮询 `GET /api/v2/sync?since=0&limit=50` 读取 `PRESENCE` | PASS | 首轮即命中 `{"pts":12,"kind":"PRESENCE","payloadRef":"presence","createdAt":1797958252523}`（`conversationId` 缺省/`null`，`count=1`） |
| 14c | 断开 WS（`markOffline`）后立即重拉 sync（30s 节流） | PASS | 仅返回 `pts=12`（`count=1`），未产生第二条 `PRESENCE` 事件 |
| 14d | 跨用户 `PRESENCE` 隔离（`u2` sync） | PASS | `u2` 流中仅含 `chat1` 的 `pts=1,8`，`kind="PRESENCE"` 计数为 `0` |
| 15a | `u1` `POST /api/bots` 创建机器人并取 `botId` 与 `tokenOnce` | PASS | `200`，`id=bot_7a8bbcfe22fa4e88`，`username=sync_e2e_bot_55553`，`tokenPrefix=mdc_941f`，`tokenOnceLen=68`（输出已脱敏） |
| 15b | `u1` `POST /api/chats/{grp1}/bots` 把 bot 拉进 `grp1` | PASS | `200`，`{"ok":true,"botId":"bot_7a8bbcfe22fa4e88"}`，且同会话产生 `membership_changed`（`pts=13`） |
| 15c | bot `POST /api/bot/sendMessage` 向 `grp1` 发文本 | PASS | `200`，`{"ok":true,"messageId":"bot_c344626792284f0c"}`（`Authorization: Bearer <tokenOnce>`） |
| 15d | `u1` `GET /api/v2/sync?since=0&limit=100&conversationId={grp1}` | PASS | 出现唯一 `GROUP_MESSAGE`（`pts=14 > prev_max=13`，`payloadRef=bot_c344626792284f0c`），`pts` 严格递增 |
| 15e | 非群成员 `u3` 用同一 `conversationId` 拉取 | PASS | `200`，`{"events":[],"nextPts":0,"hasMore":false}`，未泄露 `GROUP_MESSAGE`（`pts=14`） |
| 15f | `u1` 经 `POST /api/bots/{botId}/dm` 建 1:1 会话，bot 发消息后 `u1` 拉 sync | PASS | 建 DM `201`（`created` 在 `pts=15`）；sendMessage `200`（`bot_c536626543ea4f7b`）；`u1` 出现唯一 `MESSAGE`（`pts=17 > prev_dm_max=15 / grp_msg_pts=14`） |
| 16a | `u1` 拉取 `u2` prekey-bundle 并用 `libsignal` 加密文本 | PASS | `GET /api/keys/u2/prekey-bundle` -> `200`（`deviceId=1, preKeyId=1`）；`EncryptMsg.java` 产出 `PREKEY`（`rawType=3, ciphertextBytes=161, b64Len=216`） |
| 16b | `u1` `POST /api/v2/messages`（`kind="DATA"`）发送密文信封 | PASS | `202`，`{"messageId":"msg_4dd6448411036aa3","serverTimestamp":1797958255260,"envelopeCount":1,"idempotentReplay":false}` |
| 16c | `u1` 与 `u2` 各自 `GET /api/v2/sync?since=0&limit=100&conversationId={chat1}` | PASS | 双方均出现唯一 `MESSAGE`（`payloadRef=msg_4dd6448411036aa3`），`u1` `pts=19 > 11`，`u2` `pts=18 > 8`，各自 `pts` 严格递增 |
| 16d | 非成员 `u3` 用同一 `conversationId` 拉取 | PASS | `200`，`{"events":[],"nextPts":0,"hasMore":false}`，未泄露 `u1_pts=19`/`u2_pts=18` 或 `msg_4dd6448411036aa3` |
| 16e | 负向发送（空 `envelopes:[]` / 缺 `envelopes` 字段 / 非成员 `u3` 信封） | PASS | 分别返回 `409 DEVICE_COVERAGE_MISMATCH`、`400 INVALID_MESSAGE`、`409 DEVICE_COVERAGE_MISMATCH`；复查 `u1`/`u2` `MESSAGE` 计数均保持 `1` 且无被拒 `messageId` |

清理校验：`trap cleanup` 正常关闭 `WS_PID` 与服务端进程，临时目录已删除（服务端日志尾部 `HikariDataSource - Shutdown completed.`）。

## 缺陷排查结论

- `/api/v2/sync`、`/api/v2/sync/ack`、真实 WebSocket `PRESENCE` → `/api/v2/sync` 链路（含 30s 写入节流与用户级隔离）、真实 Bot `POST /api/bots` → `POST /api/chats/{chatId}/bots` / `POST /api/bots/{botId}/dm` → `POST /api/bot/sendMessage` → `GROUP_MESSAGE` / `MESSAGE` 链路，以及本次新增的真实 E2EE `libsignal` 加密 → `POST /api/v2/messages` → `MESSAGE` 链路（含私聊双端各写 1 条、非成员隔离与负向覆盖集/字段校验）**均未发现真实缺陷**。
- 注：kotlinx.serialization 默认省略值为 `null` 的字段，因此 `PRESENCE` 事件在线上 JSON 中表现为 `{"pts":12,"kind":"PRESENCE","payloadRef":"presence","createdAt":1797958252523}`（不含 `"conversationId": null` 键），断言侧以 `e.get("conversationId") is None` 兼容两种序列化形式。
- 注：15f 的 `dm_sync_before_bot_msg` 显示 `u1` 侧 `created` 为 `pts=15`、`MESSAGE` 为 `pts=17`（中间 `pts=16` 为私聊配对写给 bot 侧的 `created` 事件），`u1` 视角 `pts` 严格递增且未泄露对方专属事件。
- 注：16c 中 `u2` 的 `MESSAGE` 为 `pts=18`、`u1` 为 `pts=19`（同一 `createdAt=1797958255260`），符合 `MessageAdmissionPolicy.recordMessageSyncEventsInTx` 在单事务内按参与者列表逐人分配全局 `pts` 的设计。

## 未覆盖部分

- **E2EE 群聊 `POST /api/v2/messages`（Sender Key / `GROUP_MESSAGE`）与 `u2` 侧 `GET /api/v2/inbox` 实际解密回环**：本次已走通 `u1→u2` 私聊真实 `libsignal` 加密发送与双端 `MESSAGE` 同步事件及负向拦截，但未测 `u2` 拉收件箱并用 `SessionCipher.decrypt` 还原明文，也未测群聊 `POST /api/v2/messages` 的 `GROUP_MESSAGE` 哨兵路径。
- **Bot DM 的跨用户隔离与 `POST /api/chats` 带 bot 参与者**：15f 走的是专用路由 `POST /api/bots/{botId}/dm`，未测 `POST /api/chats` 直接传 `participantIds:[botId]`，也未额外断言 `u2`/`u3` 查 `BOT_DM_ID` 为空。
- **Bot 群消息多成员/入群前后可见性与拉黑排除边界**：`grp1` 当前仅 `u1` + `bot`；未测拉黑 bot 后 `deliveredRecipientUserIds` 过滤与空收件人跳过写事件、以及多人类群成员共享 `GROUP_MESSAGE` 哨兵的场景。
- **Bot `X-Bot-Token` header 鉴权与 `30/min` 限流**：本次使用 `Authorization: Bearer <tokenOnce>` 验证鉴权，未单独测 `X-Bot-Token` 路径和限流触发。
- **`PRESENCE` 超过 30s 节流窗后的二次翻转与入站 `PRESENCE` 控制帧**：本次验证了建连（`false→true`）产生事件、立即断开（`true→false`）被 30s 节流抑制及跨用户隔离；未等待 >30s 验证再次翻转写入，也未发客户端 `PRESENCE` 控制帧。
- **多设备独立游标与第二台设备确认流程**：仅测了单用户首设备（`deviceId=1`）自确认；未覆盖 `deviceId=2` 签名确认（`POST /api/keys/devices/{deviceId}/confirm`）及同账号双设备各自独立 `user_sync_points` 水位。
- **PostgreSQL 真库与并发 ACK**：本次按任务约束使用 H2 内存库；未测 PG 下 `23505` 并发首插重试与 `FOR UPDATE` 锁语义。
- **`purgeEventsOlderThan` 过期清理与长期离线跳过行为**：未测保留期清理任务。
- **Android 真客户端联调**：本脚本为 bash + curl + python3 直打真服务端 HTTP/WS 接口，不含模拟器客户端 UI/本地数据库同步。
- **独立复跑历史**：Round 58 lead 在 `71fc29b42` 用 `bash scripts/sync-http-e2e.sh` 复跑 steps 1–15f，结果为 **25 PASS / 0 FAIL**（端口 `64069`）。
- **独立复跑（Round 69）**：lead 在同一 HEAD 用 `bash scripts/sync-http-e2e.sh` 复跑，结果同为 **30 PASS / 0 FAIL**（含 16a–16e：libsignal 真实加密 `PREKEY` 162B、`POST /api/v2/messages` 202、u1/u2 双方 MESSAGE 事件、非成员不可见、三类负向 4xx 且事件计数不变）。
