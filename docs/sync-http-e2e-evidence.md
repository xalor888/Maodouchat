# Phase 4 `/api/v2/sync` 真实 HTTP 端到端联调证据

- **验证时间**：2026-12-23 04:24 CST（Phase 4 补齐最后两项未覆盖项：新增 20a–20e 群内 ≥3 名人类成员 `GROUP_MESSAGE` 哨兵 O(1) 扇出 + 接收侧 `u2`/`u3` `GroupCipher.decrypt` 真解密）
- **仓库 / HEAD**：`/Users/xalor/Documents/Maodouchat`（`b7bf5778f`，未改动服务端业务代码）
- **脚本路径**：`scripts/sync-http-e2e.sh`（可执行，`set -euo pipefail`，复用系统 `python3` 内置 `websockets 17.4` 与服务端自带 `libsignal-client-0.41.0.jar`，无新增依赖）
- **服务端产物**：复用 `server/build/install/maodouchat-server/bin/maodouchat-server`（未修改服务端代码；脚本支持 `E2E_REBUILD=1` 或产物缺失时自动 `../gradlew installDist`）
- **运行配置**：`APP_ENV=development`、`HOST=127.0.0.1`、随机空闲端口 `58954`、`DATABASE_URL=jdbc:h2:mem:sync-http-e2e-58954;DB_CLOSE_DELAY=-1`、`DATABASE_DRIVER=org.h2.Driver`、`SEED_DEMO_USERS=true`、`AUTH_RATE_LIMIT_PER_MINUTE=100`
- **运行结果**：`passed=47 failed=0`，耗时 `24s`，退出码 `0`，端口 `58954` 与临时目录已清理（服务端日志尾部可见 `HikariDataSource - Shutdown completed.`）
- **独立复跑（Round 79）**：lead 在同一 HEAD 复跑 `bash scripts/sync-http-e2e.sh` → **47 PASS / 0 FAIL**，含 20a–20e（u3 入群至 3 人类成员；SENDER_KEY + 群 DATA 覆盖 3 目标；u1/u2/u3 共享**同一** `GROUP_MESSAGE` pts；u2 与 u3 各自 `GroupCipher.decrypt` 解出同一 32B 明文）。
- **历史基线**：steps 1–14d 在 `ad35db554` / `b2018602b` 上为 `19 PASS / 0 FAIL`（端口 `63555` / `63747`）；steps 1–15f 在 `71fc29b42` 上为 `25 PASS / 0 FAIL`（端口 `63944` / `64069`）；steps 1–16e 在 `96135e5e3` 上为 `30 PASS / 0 FAIL`（端口 `55553`）；steps 1–18d 在 `575eae84b` 上为 `37 PASS / 0 FAIL`（端口 `55951`）；steps 1–19e 在 `ff35e7a88` 上为 `42 PASS / 0 FAIL`（端口 `58447`）。

## 复现命令

```bash
bash scripts/sync-http-e2e.sh
# 指定端口或强制重编：
# E2E_PORT=18234 E2E_REBUILD=1 bash scripts/sync-http-e2e.sh
```

## 前置条件障碍与处置

1. **`409 DEVICE_NOT_READY` 与 Signal 验签前置条件**
   - `GET /api/v2/sync`、`POST /api/v2/sync/ack`、`GET /api/v2/inbox`、`POST /api/v2/inbox/ack` 均先调用 `call.deviceSessionBinding(messagingV2Repository)`（`server/src/main/kotlin/com/maodouchat/server/plugins/CallPrincipal.kt`），未绑定已确认设备时返回 `409` / `DEVICE_NOT_READY`。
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
   - 扩展 `GenKeys.java`：上传密钥时同步将 `registrationId`、`IdentityKeyPair.serialize()`、`SignedPreKeyRecord.serialize()` 与 12 个 `PreKeyRecord.serialize()`（均为 base64）写入 `$TMP_DIR/${label}_identity.txt`（保持第 0、1 行兼容 `EncryptMsg.java`）。
   - `EncryptMsg.java`（JDK single-file launch 复用 `libsignal-client-0.41.0.jar`）：读取 `u1` 身份密钥，按 `GET /api/keys/u2/prekey-bundle` 返回字段构造 `PreKeyBundle`，经 `SessionBuilder.process` + `SessionCipher.encrypt` 生成真实 `PREKEY` 密文（`rawType=3`，`162` 字节，base64 长 `216`）。
   - `POST /api/v2/messages`（`MessagingV2SendRoutes.kt`）校验 `kind in {"DATA","EVENT","RECEIPT","SENDER_KEY","KEY_REQUEST"}`、`id` 匹配 `^[A-Za-z0-9._:-]{1,100}$`、`ciphertextType` 匹配 `^[A-Z0-9_-]{1,32}$`（大写 `"PREKEY"` / `"SIGNAL"` / `"SENDER_KEY"`），成功后返回 `202 Accepted`，并由 `MessageAdmissionPolicy.recordMessageSyncEventsInTx` 在同事务为私聊双方各写 1 条 `MESSAGE` 事件（`payloadRef = messageId`）。
   - **服务端是否校验密文可解性（源码结论）**：服务端不持有任何用户私钥，不解码 base64 也不解析 libsignal 密文结构；`MessagingV2SendRoutes.kt` 仅校验载荷格式/长度/字符集，`MessageAdmissionPolicy.kt` 仅校验参与者、设备覆盖集（`expectedTargets == providedTargets`）、`groupRevision`、幂等摘要与限流。
6. **接收侧解密回环（17a–17c）与群聊 `GROUP_MESSAGE` 哨兵（18a–18d）**
   - **DecryptMsg.java**：从 `$TMP_DIR/u2_identity.txt` 重建 `InMemorySignalProtocolStore`（含 `IdentityKeyPair`、`SignedPreKeyRecord` 与全部 12 个 `PreKeyRecord`），以 `PreKeySignalMessage` + `SessionCipher.decrypt` 还原 `u2` 在 `GET /api/v2/inbox` 拉到的 16b 密文，断言 UTF-8 明文与 16a 原文逐字一致（`sync-e2e-e2ee-msg-58954`，`23` 字节，`preKeyIdUsed=1`、`signedPreKeyIdUsed=1`），再通过 `POST /api/v2/inbox/ack` 确认消费并复查 `inbox` 为空。
   - **GroupEncrypt.java & 群邀请入群**：`grp1` 原先为 `["bot_ab38c9d90aa54d68","u1"]`（`memberRevision=3`，`targets=[]`）。`u1` 通过 `POST /api/chats/{grp1}/members` 邀请 `u2`，`u2` 通过 `GET /api/group-invitations` + `POST /api/group-invitations/{inviteId}/accept` 接受入群后，快照更新为 `memberRevision=4`、`participantUserIds=["bot_ab38c9d90aa54d68","u1","u2"]`、`targets=[{"userId":"u2","deviceId":1}]`（`MessageAdmissionPolicy` 自动排除发送方设备 `(u1,1)` 与无 Signal 密钥的 `bot_*`）。随后 `u1` 用真实 libsignal `GroupSessionBuilder.create` 生成 `SenderKeyDistributionMessage`（`95B`，用 `u2` 新 prekey-bundle 封装为 `PREKEY` `227B`）先发 `kind="SENDER_KEY"`（`202`，不产生 sync 事件），再用 `GroupCipher.encrypt` 产生真实 `SENDERKEY_TYPE`（`rawType=7`，`124B`，`ciphertextType="SENDER_KEY"`）发 `kind="DATA"`（`202`）。成员 `u1`/`u2` 看到同一条 `GROUP_MESSAGE` 哨兵（`pts=21`），非成员 `u3` 不可见，错误 `groupRevision=1003` 返回 `409 GROUP_REVISION_MISMATCH`。
7. **同账号多设备注册、签名确认与独立同步游标（19a–19e）**
   - **会话↔设备绑定**：`CallPrincipal.kt` 的 `deviceSessionBinding` 通过 JWT 的 `auth_session_id` claim 反查设备（`resolveAuthenticatedDevice`）。因此脚本为 `u1` 再次调用 `POST /api/auth/login` 拿到独立新会话（`dev1_sid` ≠ `dev2_sid`），并将 `upload_device_keys` 参数化（默认仍为 `deviceId=1` / `${label}_identity.txt`，保持步骤 5 不变）以 `deviceId=2` 上传新密钥至独立文件 `$TMP_DIR/u1_dev2_identity.txt`。
   - **设备确认契约**：`DeviceRegistryRegistration.kt` 仅对首设备自确认，`deviceId=2` 上传后处于 `PENDING`，确认前访问 `GET /api/v2/sync` 被 `409 DEVICE_NOT_READY` 拦截。`SignalKeyDeviceManageRoutes.kt` 的 `POST /api/keys/devices/2/confirm` 经 `DeviceRegistryConfirmation.kt` 校验 `approverDeviceId` 已确认且 `Curve.verifySignature` 通过，签名载荷为 `maodouchat-device-confirm:v1\n{userId}\n{approverDeviceId}\n{targetDeviceId}\n{targetIdentityKeyBase64}`。
   - **ConfirmDeviceSign.java**：使用 `u1` 的 `deviceId=1` 身份私钥对上述载荷做真实 Curve25519 签名，由 `deviceId=1` 会话提交 `POST /api/keys/devices/2/confirm` → `200 {"status":"ok"}`。
8. **群 ≥3 人类成员 O(1) `GROUP_MESSAGE` 哨兵扇出与接收侧 `GroupCipher.decrypt` 真解密（20a–20e）**
   - **多设备目标集变化**：因步骤 19 已为 `u1` 注册并确认了 `deviceId=2`，`u3` 入群后 `grp1` 快照为 `memberRevision=5`、`participantUserIds=["bot_ab38c9d90aa54d68","u1","u2","u3"]`、`targets=[u1:2, u2:1, u3:1]`。`MessageAdmissionPolicy` 只排除发送方设备 `(u1,1)` 与无 Signal 密钥的 `bot_*`，因此 20b 通过 `GET /api/keys/{userId}/devices/{deviceId}/prekey-bundle` 逐设备拉取预密钥包（覆盖 `u1:2`、`u2:1`、`u3:1` 三个目标）。
   - **GroupEncryptMulti.java**：使用 `u1:1` 身份密钥与同一 `distributionId` 调用 `GroupSessionBuilder.create` 产出 1 份 `SenderKeyDistributionMessage`（`96B`），分别用 `u1:2`、`u2:1`、`u3:1` 的 prekey-bundle 独立封装成 `PREKEY` 信封（各 `243B`）发送 `kind="SENDER_KEY"`（`202`，`envelopeCount=3`）；随后在同一 `store`/`distributionId` 上调用 `GroupCipher.encrypt` 生成 1 份真实 `SENDERKEY_TYPE`（`rawType=7`，`141B`）密文作为 3 份信封的共同载荷发送 `kind="DATA"`（`202`，`envelopeCount=3`）。
   - **GroupDecrypt.java**：从接收方本地状态文件（含 `IdentityKeyPair`、`SignedPreKeyRecord` 与全部 12 个 `PreKeyRecord`）重建 `InMemorySignalProtocolStore`，先用 `SessionCipher.decrypt(PreKeySignalMessage)` 解开所属设备的 `SENDER_KEY` 信封得到 SKDM，再执行 `GroupSessionBuilder.process(senderAddr, skdm)` 安装 SenderKey，最后执行 `GroupCipher.decrypt(groupCtBytes)` 还原明文；`u2` 与 `u3` 均成功解回 `sync-e2e-group-decrypt-msg-58954`（`32` 字节）且 `distributionId` 完全一致。

## 真实运行输出（47 PASS / 0 FAIL）

```text
[sync-e2e] 启动真服务端 port=58954 db=h2:mem log=/Users/xalor/Documents/Maodouchat/build/e2e-sync-server.log
PASS: 1. /health/ready -> 200 (poll #5, port=58954)
PASS: 2. 未鉴权 GET /api/v2/sync 与 POST /api/v2/sync/ack 均返回 401
PASS: 3. u1/u2/u3 登录 POST /api/auth/login -> 200 并取得非空 token
PASS: 4. 未绑定设备门控 -> 409 DEVICE_NOT_READY ({"error":"当前登录会话尚未绑定已确认设备","code":"DEVICE_NOT_READY"})
PASS: 5. u1/u2/u3 通过 POST /api/keys/upload 注册首设备并自确认 -> 200
INFO: 建会话后 created 事件 body={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"created","createdAt":1797971035297},{"pts":4,"kind":"CONVERSATION","conversationId":"c_51ba9476-ce55-4f2b-ab66-4475b8814761","payloadRef":"created","createdAt":1797971035343},{"pts":5,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"created","createdAt":1797971035382}],"nextPts":5,"hasMore":false}
PASS: 6d. 新会话进统一事件流：3 条 payloadRef=created 事件（chat1/chat2/grp1）
PASS: 6. 创建会话并触发 4 次会话变更产生 CONVERSATION 事件 (chat1=c_72c9cb37-bd27-4894-85b4-8163df2c5ab4, chat2=c_51ba9476-ce55-4f2b-ab66-4475b8814761, grp1=c_dc0847a3-7058-4c76-b3a3-9810e44ab79f)
INFO: sync_all={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"created","createdAt":1797971035297},{"pts":4,"kind":"CONVERSATION","conversationId":"c_51ba9476-ce55-4f2b-ab66-4475b8814761","payloadRef":"created","createdAt":1797971035343},{"pts":5,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"created","createdAt":1797971035382},{"pts":6,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035456},{"pts":7,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035472},{"pts":9,"kind":"CONVERSATION","conversationId":"c_51ba9476-ce55-4f2b-ab66-4475b8814761","payloadRef":"metadata_changed","createdAt":1797971035486},{"pts":10,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"metadata_changed","createdAt":1797971035500}],"nextPts":10,"hasMore":false}
PASS: 7. GET /api/v2/sync?since=0&limit=50 -> 200, count=7, pts=[2..10] 严格递增, nextPts=10, hasMore=false
INFO: page1={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"created","createdAt":1797971035297},{"pts":4,"kind":"CONVERSATION","conversationId":"c_51ba9476-ce55-4f2b-ab66-4475b8814761","payloadRef":"created","createdAt":1797971035343}],"nextPts":4,"hasMore":true}
INFO: page2={"events":[{"pts":5,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"created","createdAt":1797971035382},{"pts":6,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035456}],"nextPts":6,"hasMore":true}
PASS: 7b. 分页校验通过 (limit=2): page1 hasMore=true nextPts=4，两页拼接无重无漏
PASS: 8. POST /api/v2/sync/ack {pts:10} -> 200, response={"pts":10}
PASS: 9. 更小 pts=2 ack 不回退 -> 200, response={"pts":10}
INFO: resume_empty={"events":[],"nextPts":10,"hasMore":false}
INFO: resume_incremental={"events":[{"pts":11,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035694}],"nextPts":11,"hasMore":false}
PASS: 10. 无 since 续拉正确：先返回 []（nextPts=10），新增事件后仅返回 1 条 (pts=11 > 10)
INFO: filter_chat1={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"created","createdAt":1797971035297},{"pts":6,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035456},{"pts":7,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035472},{"pts":11,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035694}],"nextPts":11,"hasMore":false}
PASS: 11. conversationId=c_72c9cb37-bd27-4894-85b4-8163df2c5ab4 过滤 -> 200, count=4，全部归属 chat1
INFO: u2_sync={"events":[{"pts":1,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"created","createdAt":1797971035297},{"pts":8,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035472}],"nextPts":8,"hasMore":false}
INFO: u3_group_filter={"events":[],"nextPts":0,"hasMore":false}
PASS: 12. 隔离性通过：u2 仅见 chat1 共享事件 (count=2)，非群成员 u3 对 grp1 可见数为 0
PASS: 13. 非法参数 (since=-1 / since=notanumber / bad conversationId / pts=-5 / {}) 均返回 400
PASS: 14a. u1 WS 连接 ws://127.0.0.1:58954/ws 握手成功（Authorization: Bearer，state=OPEN）
INFO: u1_presence_14b={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"created","createdAt":1797971035297},{"pts":4,"kind":"CONVERSATION","conversationId":"c_51ba9476-ce55-4f2b-ab66-4475b8814761","payloadRef":"created","createdAt":1797971035343},{"pts":5,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"created","createdAt":1797971035382},{"pts":6,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035456},{"pts":7,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035472},{"pts":9,"kind":"CONVERSATION","conversationId":"c_51ba9476-ce55-4f2b-ab66-4475b8814761","payloadRef":"metadata_changed","createdAt":1797971035486},{"pts":10,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"metadata_changed","createdAt":1797971035500},{"pts":11,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035694},{"pts":12,"kind":"PRESENCE","payloadRef":"presence","createdAt":1797971035930}],"nextPts":12,"hasMore":false}
PASS: 14b. u1 sync 出现 PRESENCE 事件 (count=1, match={"count": 1, "pts": [12], "first": {"pts": 12, "kind": "PRESENCE", "payloadRef": "presence", "createdAt": 1797971035930}})
INFO: u1_presence_after_close={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"created","createdAt":1797971035297},{"pts":4,"kind":"CONVERSATION","conversationId":"c_51ba9476-ce55-4f2b-ab66-4475b8814761","payloadRef":"created","createdAt":1797971035343},{"pts":5,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"created","createdAt":1797971035382},{"pts":6,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035456},{"pts":7,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035472},{"pts":9,"kind":"CONVERSATION","conversationId":"c_51ba9476-ce55-4f2b-ab66-4475b8814761","payloadRef":"metadata_changed","createdAt":1797971035486},{"pts":10,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"metadata_changed","createdAt":1797971035500},{"pts":11,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035694},{"pts":12,"kind":"PRESENCE","payloadRef":"presence","createdAt":1797971035930}],"nextPts":12,"hasMore":false}
PASS: 14c. 断开 WS 后立即再拉 sync，未出现第二条 PRESENCE 事件（30s 节流生效，OK count=1 pts=[12]）
INFO: u2_presence_check={"events":[{"pts":1,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"created","createdAt":1797971035297},{"pts":8,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035472}],"nextPts":8,"hasMore":false}
PASS: 14d. u2 流中 PRESENCE 事件计数为 0（用户级隔离通过）
INFO: bot_created={"id": "bot_ab38c9d90aa54d68", "ownerUserId": "u1", "name": "Sync E2E Bot", "username": "sync_e2e_bot_58954", "description": "phase4 sync e2e bot", "tokenPrefix": "mdc_8c7d", "commandsJson": "[{\"command\":\"start\",\"description\":\"开始使用\"},{\"command\":\"help\",\"description\":\"帮助\"}]", "enabled": true, "createdAt": 1797971037084, "updatedAt": 1797971037084, "tokenOnce": "<redacted len=68>"}
PASS: 15a. u1 POST /api/bots -> HTTP 200, botId=bot_ab38c9d90aa54d68, username=sync_e2e_bot_58954, tokenPrefix=mdc_8c7d, tokenOnceLen=68
INFO: bot_added_to_grp1={"ok":true,"botId":"bot_ab38c9d90aa54d68"}
PASS: 15b. u1 POST /api/chats/c_dc0847a3-7058-4c76-b3a3-9810e44ab79f/bots -> HTTP 200, body={"ok":true,"botId":"bot_ab38c9d90aa54d68"}
INFO: grp1_sync_before_bot_msg={"events":[{"pts":5,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"created","createdAt":1797971035382},{"pts":10,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"metadata_changed","createdAt":1797971035500},{"pts":13,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"membership_changed","createdAt":1797971037143}],"nextPts":13,"hasMore":false}
INFO: bot_grp_send={"ok":true,"messageId":"bot_049b3929dee04302"}
PASS: 15c. bot POST /api/bot/sendMessage (grp1) -> HTTP 200, body={"ok":true,"messageId":"bot_049b3929dee04302"}
INFO: grp1_sync_after_bot_msg={"events":[{"pts":5,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"created","createdAt":1797971035382},{"pts":10,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"metadata_changed","createdAt":1797971035500},{"pts":13,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"membership_changed","createdAt":1797971037143},{"pts":14,"kind":"GROUP_MESSAGE","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"bot_049b3929dee04302","createdAt":1797971037202}],"nextPts":14,"hasMore":false}
PASS: 15d. u1 sync(grp1) 出现 GROUP_MESSAGE (pts=14 > prev_max=13, payloadRef=bot_049b3929dee04302)
INFO: u3_grp1_sync_after_bot_msg={"events":[],"nextPts":0,"hasMore":false}
PASS: 15e. 非群成员 u3 sync(grp1) 返回空，未泄露 GROUP_MESSAGE (pts=14, payloadRef=bot_049b3929dee04302)
INFO: bot_dm_created={"id":"c_b46dc4d8-ca0d-4fc8-9260-3c81cc7df35b","participants":[{"id":"u1","name":"陈亚历克斯","status":"在线"},{"id":"bot_ab38c9d90aa54d68","name":"Sync E2E Bot"}],"memberLimit":null,"memberLimitDefault":200}
INFO: dm_sync_before_bot_msg={"events":[{"pts":15,"kind":"CONVERSATION","conversationId":"c_b46dc4d8-ca0d-4fc8-9260-3c81cc7df35b","payloadRef":"created","createdAt":1797971037294}],"nextPts":15,"hasMore":false}
INFO: bot_dm_send={"ok":true,"messageId":"bot_6e258a26b2664791"}
INFO: dm_sync_after_bot_msg={"events":[{"pts":15,"kind":"CONVERSATION","conversationId":"c_b46dc4d8-ca0d-4fc8-9260-3c81cc7df35b","payloadRef":"created","createdAt":1797971037294},{"pts":17,"kind":"MESSAGE","conversationId":"c_b46dc4d8-ca0d-4fc8-9260-3c81cc7df35b","payloadRef":"bot_6e258a26b2664791","createdAt":1797971037357}],"nextPts":17,"hasMore":false}
PASS: 15f. u1 sync(bot_dm=c_b46dc4d8-ca0d-4fc8-9260-3c81cc7df35b) 出现 MESSAGE (pts=17 > prev_dm_max=15 / grp_msg_pts=14, payloadRef=bot_6e258a26b2664791)
INFO: e2ee_before u1_max_pts=11 u1_msg_cnt=0 u2_max_pts=8 u2_msg_cnt=0
INFO: u2_prekey_bundle={"registrationId":13764,"deviceId":1,"identityKey":"BWGm2IRT0mhNZpkJjrmRsvrJL8k/yrJdI0Xa2N49C2Jd","signedPreKeyId":1,"signedPreKey":"BQ3NfIXy973QskDK2dH+dxsmiifl9Kogbns3ezd6fINZ","signedPreKeySignature":"OMcr6xZQ9BSSxYm5IjLLL2H+9sVW6aRd7NPp92SHo1mgjkRLOQeLfzpoJwx1udpz65sdzilZfjTZn7DAiSC4iA==","preKeyId":1,"preKey":"BX3cWBViGvCoCNghT6pz9oY037pB8qXt2crZR+4D83Am"}
INFO: libsignal_encrypted={"ciphertextType":"PREKEY","rawType":3,"ciphertextBytes":162,"b64Len":216}
PASS: 16a. u1 拉取 u2 prekey-bundle 并用 libsignal 加密成功 (deviceId=1, preKeyId=1, ciphertextType=PREKEY, rawType=3, ciphertextBytes=162)
INFO: e2ee_send_resp={"messageId":"msg_ce3d79222add2022","serverTimestamp":1797971038736,"envelopeCount":1,"idempotentReplay":false}
PASS: 16b. u1 POST /api/v2/messages (kind=DATA, id=msg_ce3d79222add2022) -> HTTP 202, body={"messageId":"msg_ce3d79222add2022","serverTimestamp":1797971038736,"envelopeCount":1,"idempotentReplay":false}
INFO: u1_chat1_sync_after_e2ee={"events":[{"pts":2,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"created","createdAt":1797971035297},{"pts":6,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035456},{"pts":7,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035472},{"pts":11,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035694},{"pts":19,"kind":"MESSAGE","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"msg_ce3d79222add2022","createdAt":1797971038736}],"nextPts":19,"hasMore":false}
INFO: u2_chat1_sync_after_e2ee={"events":[{"pts":1,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"created","createdAt":1797971035297},{"pts":8,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035472},{"pts":18,"kind":"MESSAGE","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"msg_ce3d79222add2022","createdAt":1797971038736}],"nextPts":18,"hasMore":false}
PASS: 16c. u1/u2 sync(chat1) 双方均出现唯一 MESSAGE (payloadRef=msg_ce3d79222add2022, u1_pts=19 > 11, u2_pts=18 > 8)
INFO: u3_chat1_sync_after_e2ee={"events":[],"nextPts":0,"hasMore":false}
PASS: 16d. 非成员 u3 sync(chat1) 返回空，未泄露 MESSAGE (u1_pts=19, u2_pts=18, payloadRef=msg_ce3d79222add2022)
INFO: neg_empty_envelopes status=409 body={"error":"设备列表已变化，请刷新密钥后重试","code":"DEVICE_COVERAGE_MISMATCH"}
INFO: neg_omit_envelopes status=400 body={"error":"v2 消息参数无效","code":"INVALID_MESSAGE"}
INFO: neg_non_member_envelope status=409 body={"error":"设备列表已变化，请刷新密钥后重试","code":"DEVICE_COVERAGE_MISMATCH"}
PASS: 16e. 负向发送均被 4xx 拒绝且未新增 MESSAGE (empty=409, omit=400, non_member=409; u1/u2 MESSAGE 计数均保持 1)
INFO: u2_inbox_envelope={"envelopeId":"13722eea-2e49-4e75-aafa-ad1fef7583e0","sequence":3,"messageId":"msg_ce3d79222add2022","ciphertextType":"PREKEY","senderUserId":"u1","senderDeviceId":1,"ctB64Len":216}
PASS: 17a. u2 GET /api/v2/inbox -> 200，拿到 envelope (envelopeId=13722eea-2e49-4e75-aafa-ad1fef7583e0, messageId=msg_ce3d79222add2022, ciphertextType=PREKEY, sequence=3)
INFO: u2_decrypted={"plaintext":"sync-e2e-e2ee-msg-58954","plaintextBytes":23,"preKeyIdUsed":1,"signedPreKeyIdUsed":1}
PASS: 17b. u2 libsignal 解密成功，明文与 16a 原文一致 (plaintext="sync-e2e-e2ee-msg-58954", bytes=23)
INFO: u2_inbox_ack={"acknowledged":1}
INFO: u2_inbox_after_ack={"envelopes":[],"hasMore":false}
PASS: 17c. u2 POST /api/v2/inbox/ack -> 200 ({"acknowledged":1})，复查 inbox 不再返回 envelopeId=13722eea-2e49-4e75-aafa-ad1fef7583e0
INFO: grp1_snapshot_before_u2={"conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","isGroup":true,"memberRevision":3,"participantUserIds":["bot_ab38c9d90aa54d68","u1"],"targets":[]}
INFO: grp1_invite_u2={"id":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","participants":[{"id":"u1","name":"陈亚历克斯","status":"在线"},{"id":"bot_ab38c9d90aa54d68","name":"Sync E2E Bot"}],"lastMessageTime":1797971037202,"isGroup":true,"groupName":"sync-e2e-group-renamed","memberRevision":3,"chatType":"GROUP","memberLimit":null,"memberLimitDefault":200}
INFO: grp1_u2_accept={"status":"accepted","chatId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f"}
INFO: grp1_snapshot_after_u2={"conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","isGroup":true,"memberRevision":4,"participantUserIds":["bot_ab38c9d90aa54d68","u1","u2"],"targets":[{"userId":"u2","deviceId":1}]}
INFO: grp1_sender_key_send status=202 body={"messageId":"msg_1208890c25282f71","serverTimestamp":1797971041726,"envelopeCount":1,"idempotentReplay":false} distId=f715b0e3-ed7d-4de3-a540-17ec2181e910 skdmRawBytes=95 skdmCtType=PREKEY skdmCtBytes=227
INFO: grp1_data_send status=202 body={"messageId":"msg_32c2714281bfea12","serverTimestamp":1797971041781,"envelopeCount":1,"idempotentReplay":false} ctType=SENDER_KEY rawType=7 ctBytes=124
PASS: 18a. u1 在 grp1 (memberRevision=4, targets=u2:1) 先发 SENDER_KEY (202, id=msg_1208890c25282f71) 再发 DATA (202, id=msg_32c2714281bfea12, ctType=SENDER_KEY, 124B)
INFO: u1_grp1_sync_after_e2ee={"events":[{"pts":5,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"created","createdAt":1797971035382},{"pts":10,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"metadata_changed","createdAt":1797971035500},{"pts":13,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"membership_changed","createdAt":1797971037143},{"pts":14,"kind":"GROUP_MESSAGE","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"bot_049b3929dee04302","createdAt":1797971037202},{"pts":20,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"membership_changed","createdAt":1797971040368},{"pts":21,"kind":"GROUP_MESSAGE","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"msg_32c2714281bfea12","createdAt":1797971041781}],"nextPts":21,"hasMore":false}
INFO: u2_grp1_sync_after_e2ee={"events":[{"pts":20,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"membership_changed","createdAt":1797971040368},{"pts":21,"kind":"GROUP_MESSAGE","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"msg_32c2714281bfea12","createdAt":1797971041781}],"nextPts":21,"hasMore":false}
PASS: 18b. 成员 u1 与 u2 在 sync(grp1) 看到同一条 GROUP_MESSAGE 哨兵 (pts=21, payloadRef=msg_32c2714281bfea12，SENDER_KEY 未产生同步事件)
INFO: u3_grp1_sync_after_e2ee={"events":[],"nextPts":0,"hasMore":false}
PASS: 18c. 非成员 u3 sync(grp1) 返回空，未泄露 GROUP_MESSAGE 哨兵 (pts=21, payloadRef=msg_32c2714281bfea12)
INFO: neg_wrong_group_revision status=409 sentRev=1003 expectedRev=4 body={"error":"群成员版本已变化:4","code":"GROUP_REVISION_MISMATCH"}
PASS: 18d. 错误 groupRevision=1003 (期望 4) 被拒绝 -> HTTP 409 ({"error":"群成员版本已变化:4","code":"GROUP_REVISION_MISMATCH"})，且未产生新事件
INFO: u1_sessions dev1_sid=e14f4386-f13c-40f9-a9d8-3ea7d70988b1 dev2_sid=358daad7-67ab-4ce7-8513-5c575cb34400
PASS: 19a. u1 再次登录 POST /api/auth/login -> 200，取得独立新会话 (dev1_sid=e14f4386-f13c-40f9-a9d8-3ea7d70988b1, dev2_sid=358daad7-67ab-4ce7-8513-5c575cb34400)
INFO: dev2_upload status=200 body={"status":"ok"}; dev2_pending_sync={"error":"当前登录会话尚未绑定已确认设备","code":"DEVICE_NOT_READY"}; dev2_confirm status=200 body={"status":"ok"}
PASS: 19b. u1 deviceId=2 上传密钥 (HTTP 200)、确认前 409 DEVICE_NOT_READY、经 device 1 签名 POST /api/keys/devices/2/confirm -> HTTP 200 ({"status":"ok"})
INFO: multi_device_ack maxPts=21 dev1_ack={"pts":21} dev2_ack={"pts":2}
PASS: 19c. device 1 ack -> {"pts":21} (maxPts=21)，device 2 ack -> {"pts":2} (低水位=2)
INFO: dev1_sync_no_since={"events":[],"nextPts":21,"hasMore":false}
INFO: dev2_sync_no_since_count=15 nextPts=21 body={"events":[{"pts":4,"kind":"CONVERSATION","conversationId":"c_51ba9476-ce55-4f2b-ab66-4475b8814761","payloadRef":"created","createdAt":1797971035343},{"pts":5,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"created","createdAt":1797971035382},{"pts":6,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035456},{"pts":7,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035472},{"pts":9,"kind":"CONVERSATION","conversationId":"c_51ba9476-ce55-4f2b-ab66-4475b8814761","payloadRef":"metadata_changed","createdAt":1797971035486},{"pts":10,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"metadata_changed","createdAt":1797971035500},{"pts":11,"kind":"CONVERSATION","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"metadata_changed","createdAt":1797971035694},{"pts":12,"kind":"PRESENCE","payloadRef":"presence","createdAt":1797971035930},{"pts":13,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"membership_changed","createdAt":1797971037143},{"pts":14,"kind":"GROUP_MESSAGE","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"bot_049b3929dee04302","createdAt":1797971037202},{"pts":15,"kind":"CONVERSATION","conversationId":"c_b46dc4d8-ca0d-4fc8-9260-3c81cc7df35b","payloadRef":"created","createdAt":1797971037294},{"pts":17,"kind":"MESSAGE","conversationId":"c_b46dc4d8-ca0d-4fc8-9260-3c81cc7df35b","payloadRef":"bot_6e258a26b2664791","createdAt":1797971037357},{"pts":19,"kind":"MESSAGE","conversationId":"c_72c9cb37-bd27-4894-85b4-8163df2c5ab4","payloadRef":"msg_ce3d79222add2022","createdAt":1797971038736},{"pts":20,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"membership_changed","createdAt":1797971040368},{"pts":21,"kind":"GROUP_MESSAGE","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"msg_32c2714281bfea12","createdAt":1797971041781}],"nextPts":21,"hasMore":false}
PASS: 19d. 无 since 续拉验证独立水位：device 1 events=[] nextPts=21；device 2 返回 15 条且全部 pts>2, nextPts=21
INFO: dev2_ack_regress sent=1 resp={"pts":2}
PASS: 19e. device 2 ack 更小值 1 不回退 -> HTTP 200 ({"pts":2})
INFO: grp1_invite_u3 status=200 body={"id":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","participants":[{"id":"u1","name":"陈亚历克斯","status":"在线"},{"id":"bot_ab38c9d90aa54d68","name":"Sync E2E Bot"},{"id":"u2","name":"Alice Chen","status":"在线"}],"lastMessageTime":1797971041781,"isGroup":true,"groupName":"sync-e2e-group-renamed","memberRevision":4,"chatType":"GROUP","memberLimit":null,"memberLimitDefault":200}
INFO: grp1_u3_accept status=200 body={"status":"accepted","chatId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f"}
INFO: grp1_snapshot_after_u3={"conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","isGroup":true,"memberRevision":5,"participantUserIds":["bot_ab38c9d90aa54d68","u1","u2","u3"],"targets":[{"userId":"u1","deviceId":2},{"userId":"u2","deviceId":1},{"userId":"u3","deviceId":1}]}
PASS: 20a. u3 入群 grp1 成功 (invite=200, accept=200, members=4 [humans=3 + bot], memberRevision=4->5, targets=u1:2,u2:1,u3:1)
INFO: grp2_sender_key_send status=202 body={"messageId":"msg_29e9f5293402c187","serverTimestamp":1797971046343,"envelopeCount":3,"idempotentReplay":false} distId=ccf76fe7-2e58-41aa-b640-ac3eb0ae2495 skdmRawBytes=96 envs=u1:2:PREKEY:243B,u2:1:PREKEY:243B,u3:1:PREKEY:243B
INFO: grp2_data_send status=202 body={"messageId":"msg_c170bdaf3b4ab5ff","serverTimestamp":1797971046418,"envelopeCount":3,"idempotentReplay":false} ctType=SENDER_KEY rawType=7 ctBytes=141 distId=ccf76fe7-2e58-41aa-b640-ac3eb0ae2495
PASS: 20b. u1 在 grp1 (memberRevision=5) 向 3 个非发送方目标 (u1:2:PREKEY:243B,u2:1:PREKEY:243B,u3:1:PREKEY:243B) 先发 SENDER_KEY (202, id=msg_29e9f5293402c187) 再发 DATA (202, id=msg_c170bdaf3b4ab5ff, ctType=SENDER_KEY, 141B)
INFO: u1_grp1_20={"events":[{"pts":5,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"created","createdAt":1797971035382},{"pts":10,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"metadata_changed","createdAt":1797971035500},{"pts":13,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"membership_changed","createdAt":1797971037143},{"pts":14,"kind":"GROUP_MESSAGE","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"bot_049b3929dee04302","createdAt":1797971037202},{"pts":20,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"membership_changed","createdAt":1797971040368},{"pts":21,"kind":"GROUP_MESSAGE","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"msg_32c2714281bfea12","createdAt":1797971041781},{"pts":22,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"membership_changed","createdAt":1797971044750},{"pts":23,"kind":"GROUP_MESSAGE","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"msg_c170bdaf3b4ab5ff","createdAt":1797971046418}],"nextPts":23,"hasMore":false}
INFO: u2_grp1_20={"events":[{"pts":20,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"membership_changed","createdAt":1797971040368},{"pts":21,"kind":"GROUP_MESSAGE","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"msg_32c2714281bfea12","createdAt":1797971041781},{"pts":22,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"membership_changed","createdAt":1797971044750},{"pts":23,"kind":"GROUP_MESSAGE","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"msg_c170bdaf3b4ab5ff","createdAt":1797971046418}],"nextPts":23,"hasMore":false}
INFO: u3_grp1_20={"events":[{"pts":22,"kind":"CONVERSATION","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"membership_changed","createdAt":1797971044750},{"pts":23,"kind":"GROUP_MESSAGE","conversationId":"c_dc0847a3-7058-4c76-b3a3-9810e44ab79f","payloadRef":"msg_c170bdaf3b4ab5ff","createdAt":1797971046418}],"nextPts":23,"hasMore":false}
PASS: 20c. ≥3 人类成员 O(1) 扇出验证通过：u1/u2/u3 均看到同一条 GROUP_MESSAGE 哨兵 (pts=23, payloadRef=msg_c170bdaf3b4ab5ff，u3 未见入群前 pts=21，SENDER_KEY 未写同步事件)
INFO: u2_group_decrypted={"distributionId":"ccf76fe7-2e58-41aa-b640-ac3eb0ae2495","skdmRawBytes":96,"preKeyIdUsed":3,"signedPreKeyIdUsed":1,"plaintext":"sync-e2e-group-decrypt-msg-58954","plaintextBytes":32} skEnvId=3a374065-4636-40a3-8d13-1d3da32560fc dataEnvId=5efd6417-9db9-479d-915b-710026a8d36d
PASS: 20d. u2 接收侧 GroupCipher.decrypt 真解密成功 (skdmCtType=PREKEY, preKeyId=3, distId=ccf76fe7-2e58-41aa-b640-ac3eb0ae2495, plaintext="sync-e2e-group-decrypt-msg-58954", bytes=32)
INFO: u3_group_decrypted={"distributionId":"ccf76fe7-2e58-41aa-b640-ac3eb0ae2495","skdmRawBytes":96,"preKeyIdUsed":1,"signedPreKeyIdUsed":1,"plaintext":"sync-e2e-group-decrypt-msg-58954","plaintextBytes":32} skEnvId=eb975ab5-859a-47b7-b20f-2a7081e56df8 dataEnvId=67492c91-5ee9-488c-81bd-a8c304627c6a
PASS: 20e. u3 收件箱独立 SKDM 存在且 GroupCipher.decrypt 真解密成功 (skEnvId=eb975ab5-859a-47b7-b20f-2a7081e56df8, ctType=PREKEY, preKeyId=1, distId=ccf76fe7-2e58-41aa-b640-ac3eb0ae2495, plaintext="sync-e2e-group-decrypt-msg-58954", bytes=32)
[sync-e2e] DONE: passed=47 failed=0
[sync-e2e] cleanup 完成（port=58954, temp已清理）
```

服务端日志尾部（`/Users/xalor/Documents/Maodouchat/build/e2e-sync-server.log`）：

```text
04:24:04.710 [eventLoopGroupProxy-4-1] INFO  RequestObservability - http_request method=POST path=/api/chats/c_dc0847a3-7058-4c76-b3a3-9810e44ab79f/members status=200 durationMs=2 requestId=c00ea14c-43d1-40a4-9a1f-f38d2514faf4 slow=false
04:24:04.721 [eventLoopGroupProxy-4-2] INFO  RequestObservability - http_request method=GET path=/api/group-invitations status=200 durationMs=1 requestId=6b46fc84-8587-4781-b530-5c7d583cc6b2 slow=false
04:24:04.752 [eventLoopGroupProxy-4-3] INFO  RequestObservability - http_request method=POST path=/api/group-invitations/gi_d94bbacc-406c-434d-a13c-0b80432c82ae/accept status=200 durationMs=2 requestId=599ae53c-3204-4809-97ff-0a29c5c899e9 slow=false
04:24:04.762 [eventLoopGroupProxy-4-4] INFO  RequestObservability - http_request method=GET path=/api/v2/conversations/c_dc0847a3-7058-4c76-b3a3-9810e44ab79f/snapshot status=200 durationMs=1 requestId=f708669d-270a-4ada-ad58-4c94400b371a slow=false
04:24:04.806 [eventLoopGroupProxy-4-5] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=1 requestId=2f4a22e7-4339-40e3-9c66-61317da66f46 slow=false
04:24:04.835 [eventLoopGroupProxy-4-6] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=1 requestId=32123e5f-e412-49b5-93fb-b48302b7de96 slow=false
04:24:04.864 [eventLoopGroupProxy-4-7] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=1 requestId=ca76e765-a2b8-494a-896a-00c844067bf6 slow=false
04:24:04.894 [eventLoopGroupProxy-4-8] INFO  RequestObservability - http_request method=GET path=/api/keys/u1/devices/2/prekey-bundle status=200 durationMs=2 requestId=d5320ab7-e100-4065-bc1b-4a93c1af04c5 slow=false
04:24:04.923 [eventLoopGroupProxy-4-9] INFO  RequestObservability - http_request method=GET path=/api/keys/u2/devices/1/prekey-bundle status=200 durationMs=1 requestId=7c01a239-bc65-4ca9-b83e-9a327bf8a812 slow=false
04:24:04.953 [eventLoopGroupProxy-4-10] INFO  RequestObservability - http_request method=GET path=/api/keys/u3/devices/1/prekey-bundle status=200 durationMs=1 requestId=824812d7-8832-46d8-9312-9c3ce3b101bd slow=false
04:24:06.347 [eventLoopGroupProxy-4-1] INFO  RequestObservability - http_request method=POST path=/api/v2/messages status=202 durationMs=4 requestId=6a6d01dd-9eb1-46fc-9793-b74e113f0ad5 slow=false
04:24:06.419 [eventLoopGroupProxy-4-2] INFO  RequestObservability - http_request method=POST path=/api/v2/messages status=202 durationMs=3 requestId=b71b2571-d462-4535-b511-cea33d703265 slow=false
04:24:06.450 [eventLoopGroupProxy-4-3] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=1 requestId=4b97399f-b360-4ff3-b8d1-d69e61751c57 slow=false
04:24:06.479 [eventLoopGroupProxy-4-4] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=1 requestId=6f3ab8bf-96fb-4651-8c3f-31946feb23e9 slow=false
04:24:06.509 [eventLoopGroupProxy-4-5] INFO  RequestObservability - http_request method=GET path=/api/v2/sync status=200 durationMs=0 requestId=24e82f67-847e-45e5-90db-4c80cddf15a6 slow=false
04:24:06.541 [eventLoopGroupProxy-4-6] INFO  RequestObservability - http_request method=GET path=/api/v2/inbox status=200 durationMs=1 requestId=1565d1cc-daaa-4f65-b86b-e270396e1efb slow=false
04:24:07.797 [eventLoopGroupProxy-4-7] INFO  RequestObservability - http_request method=GET path=/api/v2/inbox status=200 durationMs=1 requestId=e059381a-72a6-4d7d-b8db-570794da31bd slow=false
04:24:10.100 [main] INFO  com.zaxxer.hikari.HikariDataSource - maodouchat-db - Shutdown initiated...
04:24:10.102 [main] INFO  com.zaxxer.hikari.HikariDataSource - maodouchat-db - Shutdown completed.
```

## 断言汇总表（总计 `47 PASS / 0 FAIL`）

| # | 验证项 | 状态 | 关键观察 |
|---|--------|------|----------|
| 1 | 启动 H2 非生产服务端并轮询 `/health/ready` | PASS | 第 5 次探测返回 `200`（端口 `58954`） |
| 2 | 未鉴权访问 `/api/v2/sync` 与 `/api/v2/sync/ack` | PASS | 均返回 `401` |
| 3 | `u1` / `u2` / `u3` 登录 `POST /api/auth/login` | PASS | 均返回 `200` 并取得非空 `token` |
| 4 | 未绑定设备访问 `/api/v2/sync` 与 `/ack` | PASS | 均返回 `409` `DEVICE_NOT_READY` |
| 5 | `POST /api/keys/upload` 首设备注册自确认 | PASS | `u1`/`u2`/`u3` 均返回 `200`（同步落盘身份密钥、signedPreKey 与 12 个 preKeys） |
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
| 14a | `u1` WS 连接 `ws://127.0.0.1:58954/ws`（`Authorization: Bearer`） | PASS | 握手成功，停留 `0.3s` 后仍为 `state=OPEN`（未被 `1008` 踢掉） |
| 14b | 轮询 `GET /api/v2/sync?since=0&limit=50` 读取 `PRESENCE` | PASS | 首轮即命中 `{"pts":12,"kind":"PRESENCE","payloadRef":"presence","createdAt":1797971035930}`（`count=1`） |
| 14c | 断开 WS（`markOffline`）后立即重拉 sync（30s 节流） | PASS | 仅返回 `pts=12`（`count=1`），未产生第二条 `PRESENCE` 事件 |
| 14d | 跨用户 `PRESENCE` 隔离（`u2` sync） | PASS | `u2` 流中仅含 `chat1` 的 `pts=1,8`，`kind="PRESENCE"` 计数为 `0` |
| 15a | `u1` `POST /api/bots` 创建机器人并取 `botId` 与 `tokenOnce` | PASS | `200`，`id=bot_ab38c9d90aa54d68`，`username=sync_e2e_bot_58954`，`tokenPrefix=mdc_8c7d`，`tokenOnceLen=68`（输出已脱敏） |
| 15b | `u1` `POST /api/chats/{grp1}/bots` 把 bot 拉进 `grp1` | PASS | `200`，`{"ok":true,"botId":"bot_ab38c9d90aa54d68"}`，产生 `membership_changed`（`pts=13`） |
| 15c | bot `POST /api/bot/sendMessage` 向 `grp1` 发文本 | PASS | `200`，`{"ok":true,"messageId":"bot_049b3929dee04302"}`（`Authorization: Bearer <tokenOnce>`） |
| 15d | `u1` `GET /api/v2/sync?since=0&limit=100&conversationId={grp1}` | PASS | 出现唯一 `GROUP_MESSAGE`（`pts=14 > prev_max=13`，`payloadRef=bot_049b3929dee04302`），`pts` 严格递增 |
| 15e | 非群成员 `u3` 用同一 `conversationId` 拉取 | PASS | `200`，`{"events":[],"nextPts":0,"hasMore":false}`，未泄露 `GROUP_MESSAGE`（`pts=14`） |
| 15f | `u1` 经 `POST /api/bots/{botId}/dm` 建 1:1 会话，bot 发消息后 `u1` 拉 sync | PASS | 建 DM `201`（`created` 在 `pts=15`）；sendMessage `200`（`bot_6e258a26b2664791`）；`u1` 出现唯一 `MESSAGE`（`pts=17 > prev_dm_max=15 / grp_msg_pts=14`） |
| 16a | `u1` 拉取 `u2` prekey-bundle 并用 `libsignal` 加密文本 | PASS | `GET /api/keys/u2/prekey-bundle` -> `200`（`deviceId=1, preKeyId=1`）；`EncryptMsg.java` 产出 `PREKEY`（`rawType=3, ciphertextBytes=162, b64Len=216`） |
| 16b | `u1` `POST /api/v2/messages`（`kind="DATA"`）发送密文信封 | PASS | `202`，`{"messageId":"msg_ce3d79222add2022","serverTimestamp":1797971038736,"envelopeCount":1,"idempotentReplay":false}` |
| 16c | `u1` 与 `u2` 各自 `GET /api/v2/sync?since=0&limit=100&conversationId={chat1}` | PASS | 双方均出现唯一 `MESSAGE`（`payloadRef=msg_ce3d79222add2022`），`u1` `pts=19 > 11`，`u2` `pts=18 > 8`，各自 `pts` 严格递增 |
| 16d | 非成员 `u3` 用同一 `conversationId` 拉取 | PASS | `200`，`{"events":[],"nextPts":0,"hasMore":false}`，未泄露 `u1_pts=19`/`u2_pts=18` 或 `msg_ce3d79222add2022` |
| 16e | 负向发送（空 `envelopes:[]` / 缺 `envelopes` 字段 / 非成员 `u3` 信封） | PASS | 分别返回 `409 DEVICE_COVERAGE_MISMATCH`、`400 INVALID_MESSAGE`、`409 DEVICE_COVERAGE_MISMATCH`；复查 `u1`/`u2` `MESSAGE` 计数均保持 `1` 且无被拒 `messageId` |
| 17a | `u2` `GET /api/v2/inbox?limit=100` 拉取 16b 密文信封 | PASS | `200`，命中 `envelopeId=13722eea-2e49-4e75-aafa-ad1fef7583e0`、`messageId=msg_ce3d79222add2022`、`ciphertextType=PREKEY`、`sequence=3`、`ctB64Len=216` |
| 17b | `u2` 用 `libsignal` 解密 envelope 并校验明文等于 16a 原文 | PASS | `DecryptMsg.java` 使用 `u2` 自身身份密钥 + `signedPreKeyId=1` + `preKeyId=1` 解出 `sync-e2e-e2ee-msg-58954`（`23` 字节），与 16a 原文完全一致 |
| 17c | `u2` `POST /api/v2/inbox/ack` 确认消费并复查 `GET /api/v2/inbox` | PASS | `ack` 返回 `200` `{"acknowledged":1}`；复查返回 `{"envelopes":[],"hasMore":false}`，该信封不再下发 |
| 18a | `u2` 接受邀请入群 `grp1`，`u1` 先发 `SENDER_KEY` 再发群 `DATA` | PASS | `grp1` `memberRevision: 3 -> 4`、`targets=[u2:1]`；`SENDER_KEY`（`PREKEY` 封装 `95B` SKDM→`227B`）`202`（`msg_1208890c25282f71`）；`DATA`（`SENDER_KEY` `rawType=7` `124B`）`202`（`msg_32c2714281bfea12`） |
| 18b | 成员 `u1` 与 `u2` 各自 `GET /api/v2/sync?conversationId={grp1}` | PASS | 双方均看到同一条 `GROUP_MESSAGE` 哨兵（`pts=21`, `payloadRef=msg_32c2714281bfea12`）；`SENDER_KEY` 未产生同步事件；`u2` 仅见入群后事件（`pts=20,21`），未泄露入群前历史（`pts=5,10,13,14`） |
| 18c | 非成员 `u3` 查同一 `conversationId` | PASS | `200`，`{"events":[],"nextPts":0,"hasMore":false}`，未泄露 `GROUP_MESSAGE`（`pts=21`） |
| 18d | 反例：错误 `groupRevision=1003`（期望 `4`）发送群 `DATA` | PASS | `409` `{"error":"群成员版本已变化:4","code":"GROUP_REVISION_MISMATCH"}`；复查 `u1`/`u2` `GROUP_MESSAGE` 计数均未新增且不含被拒 `messageId` |
| 19a | `u1` 再次登录 `POST /api/auth/login` 获取新 `auth_session_id` | PASS | `200`，取得与 device 1 不同的新 token 与会话 ID（`dev1_sid=e14f4386-f13c-40f9-a9d8-3ea7d70988b1`, `dev2_sid=358daad7-67ab-4ce7-8513-5c575cb34400`） |
| 19b | 上传 `u1` `deviceId=2` 密钥包并由 `deviceId=1` 签名确认 | PASS | `POST /api/keys/upload` -> `200 {"status":"ok"}`；确认前 `GET /api/v2/sync` -> `409 DEVICE_NOT_READY`；`ConfirmDeviceSign.java` 签发证明后 `POST /api/keys/devices/2/confirm` -> `200 {"status":"ok"}` |
| 19c | `device 1` ack 到 `maxPts=21`，`device 2` ack 到低水位 `2` | PASS | `device 1` -> `200 {"pts":21}`；`device 2` -> `200 {"pts":2}` |
| 19d | 双设备不传 `since` 调用 `GET /api/v2/sync` | PASS | `device 1` 返回 `events=[]`, `nextPts=21`；`device 2` 返回 `15` 条且全部 `pts>2`（`pts=[4..21]`），`nextPts=21`、`hasMore=false`（各自水位独立） |
| 19e | `device 2` ack 更小值 `1` 防回退校验 | PASS | `200 {"pts":2}`（单调不回退，保持 `device 2` 当前水位 `2`） |
| 20a | `u3` 接受邀请入群 `grp1`，断言成员达到 `u1 + u2 + u3 + bot` | PASS | `invite=200`, `accept=200`；`members=4`（`humans=3 + bot`），`memberRevision: 4 -> 5`，`targets=[u1:2, u2:1, u3:1]` |
| 20b | `u1` 向 `u1:2`/`u2:1`/`u3:1` 分发独立 SKDM（`PREKEY`）并发送群 `DATA`（`SENDER_KEY`） | PASS | `SENDER_KEY`（`96B` SKDM→各 `243B` `PREKEY`）`202`（`msg_29e9f5293402c187`, `envelopeCount=3`）；`DATA`（`SENDER_KEY` `rawType=7` `141B`）`202`（`msg_c170bdaf3b4ab5ff`, `envelopeCount=3`），`distId=ccf76fe7-2e58-41aa-b640-ac3eb0ae2495` |
| 20c | `u1`/`u2`/`u3` 各自 `GET /api/v2/sync?conversationId={grp1}` 验证 O(1) 扇出 | PASS | 三者均看到同一条 `GROUP_MESSAGE` 哨兵（`pts=23`, `payloadRef=msg_c170bdaf3b4ab5ff`）；`SENDER_KEY` 未写同步事件；`u3` 未见入群前 `pts=21` |
| 20d | `u2` `GET /api/v2/inbox` → `GroupSessionBuilder.process` → `GroupCipher.decrypt` 真解密 | PASS | `skEnvId=3a374065-4636-40a3-8d13-1d3da32560fc`（`PREKEY`, `preKeyIdUsed=3`, `signedPreKeyIdUsed=1`），`distId=ccf76fe7-2e58-41aa-b640-ac3eb0ae2495`，解出 `"sync-e2e-group-decrypt-msg-58954"`（`32B`）与发送原文逐字一致 |
| 20e | `u3` 收件箱存在独立 SKDM 信封（`PREKEY`）并同样执行 `GroupCipher.decrypt` | PASS | `skEnvId=eb975ab5-859a-47b7-b20f-2a7081e56df8`（`PREKEY`, 密文不同于 `u2`, `preKeyIdUsed=1`, `signedPreKeyIdUsed=1`），`distId=ccf76fe7-2e58-41aa-b640-ac3eb0ae2495`，解出 `"sync-e2e-group-decrypt-msg-58954"`（`32B`）与发送原文逐字一致 |

清理校验：`trap cleanup` 正常关闭 `WS_PID` 与服务端进程，临时目录已删除（服务端日志尾部 `HikariDataSource - Shutdown completed.`）。

## 缺陷排查结论

- `/api/v2/sync`、`/api/v2/sync/ack`、`/api/v2/inbox`、`/api/v2/inbox/ack`、真实 WebSocket `PRESENCE` → `/api/v2/sync` 链路（含 30s 写入节流与用户级隔离）、真实 Bot `POST /api/bots` → `POST /api/chats/{chatId}/bots` / `POST /api/bots/{botId}/dm` → `POST /api/bot/sendMessage` → `GROUP_MESSAGE` / `MESSAGE` 链路、真实 E2EE `libsignal` 1:1 加密 → `POST /api/v2/messages` → `u2` `GET /api/v2/inbox` → `libsignal` 解密还原原文 → `POST /api/v2/inbox/ack` 闭环，真实群聊邀请入群 → `SENDER_KEY` + `DATA` → `GROUP_MESSAGE` 共享哨兵 / 入群前历史隔离 / 非成员隔离 / `GROUP_REVISION_MISMATCH` 拦截，同账号多设备 `deviceId=2` 注册、经 `deviceId=1` 签名确认与独立 `user_sync_points` 游标续拉/防回退，以及 **≥3 人类成员（`u1 + u2 + u3 + bot`）O(1) 群哨兵扇出与 `u2`/`u3` 接收侧 `GroupCipher.decrypt` 真解密**均**未发现真实缺陷**。
- 注：kotlinx.serialization 默认省略值为 `null` 的字段，因此 `PRESENCE` 事件在线上 JSON 中表现为 `{"pts":12,"kind":"PRESENCE","payloadRef":"presence","createdAt":1797971035930}`（不含 `"conversationId": null` 键），断言侧以 `e.get("conversationId") is None` 兼容两种序列化形式。
- 注：15f 的 `dm_sync_before_bot_msg` 显示 `u1` 侧 `created` 为 `pts=15`、`MESSAGE` 为 `pts=17`（中间 `pts=16` 为私聊配对写给 bot 侧的 `created` 事件），`u1` 视角 `pts` 严格递增且未泄露对方专属事件。
- 注：16c 中 `u2` 的 `MESSAGE` 为 `pts=18`、`u1` 为 `pts=19`（同一 `createdAt=1797971038736`），符合 `MessageAdmissionPolicy.recordMessageSyncEventsInTx` 在单事务内按参与者列表逐人分配全局 `pts` 的设计。
- 注：18b 中 `u2` 拉取 `grp1` 仅见 `pts=20`（`membership_changed`）与 `pts=21`（`GROUP_MESSAGE`），不可见其入群前的 `pts=5,10,13,14`，符合 `UserSyncRepository.kt` 的 `user_events.created_at >= chat_participants.joined_at` 语义；且 `u1` 与 `u2` 的 `GROUP_MESSAGE` 共享同一条 `pts=21` 哨兵（O(1) 扇出）。
- 注：19d 中 `device 2` ack `pts=2` 后返回 `15` 条 `pts>2` 的事件（`4,5,6,7,9,10,11,12,13,14,15,17,19,20,21`），与全量 `u1` 事件去掉 `pts=2` 后逐条一致；`device 1` 同时刻不带 `since` 返回 `events=[]`、`nextPts=21`，证实 `user_sync_points(user_id, device_id, pts)` 按设备独立维护水位且互不覆盖。
- 注：20b 中因步骤 19 已确认 `u1:2`，`grp1` 快照 `targets` 为 `u1:2, u2:1, u3:1`（`MessageAdmissionPolicy` 仅剔除发送方自身设备 `u1:1`），`SENDER_KEY` 与 `DATA` 均精确覆盖全部 3 个非发送方设备（`envelopeCount=3`）。
- 注：20c 中 `u1`、`u2`、`u3` 均只见同一条 `pts=23` 的 `GROUP_MESSAGE` 哨兵（`payloadRef=msg_c170bdaf3b4ab5ff`），证明 ≥3 人类成员仍为 O(1) 写 1 条哨兵；且 `u3` 仅见 `pts=22`（`membership_changed`）与 `pts=23`，不可见入群前的 `pts=21` 等历史事件。
- 注：20d/20e 中 `u2`（`preKeyIdUsed=3`）与 `u3`（`preKeyIdUsed=1`）各自从收件箱取出属于自身设备的 `PREKEY` 封装 SKDM（密文互不相同），经 `GroupSessionBuilder.process` 安装 SenderKey 后用 `GroupCipher.decrypt` 均还原出完全一致的 `32B` 原文 `"sync-e2e-group-decrypt-msg-58954"` 与相同 `distributionId=ccf76fe7-2e58-41aa-b640-ac3eb0ae2495`。

## 未覆盖部分

- **Bot DM 的跨用户隔离与 `POST /api/chats` 带 bot 参与者**：15f 走的是专用路由 `POST /api/bots/{botId}/dm`，未测 `POST /api/chats` 直接传 `participantIds:[botId]`，也未额外断言 `u2`/`u3` 查 `BOT_DM_ID` 为空。
- **Bot 群消息拉黑排除边界**：已测 `u1` + `u2` + `u3` + `bot` 同群共享 `GROUP_MESSAGE` 哨兵；未测拉黑 bot 后 `deliveredRecipientUserIds` 过滤与空收件人跳过写事件。
- **Bot `X-Bot-Token` header 鉴权与 `30/min` 限流**：本次使用 `Authorization: Bearer <tokenOnce>` 验证鉴权，未单独测 `X-Bot-Token` 路径和限流触发。
- **`PRESENCE` 超过 30s 节流窗后的二次翻转与入站 `PRESENCE` 控制帧**：本次验证了建连（`false→true`）产生事件、立即断开（`true→false`）被 30s 节流抑制及跨用户隔离；未等待 >30s 验证再次翻转写入，也未发客户端 `PRESENCE` 控制帧。
- **PostgreSQL 真库与并发 ACK**：本次按任务约束使用 H2 内存库；未测 PG 下 `23505` 并发首插重试与 `FOR UPDATE` 锁语义。
- **`purgeEventsOlderThan` 过期清理与长期离线跳过行为**：未测保留期清理任务。
- **Android 真客户端联调**：本脚本为 bash + curl + python3 直打真服务端 HTTP/WS 接口，不含模拟器客户端 UI/本地数据库同步。
- **历史记录**：lead 在 `575eae84b` 复跑 `bash scripts/sync-http-e2e.sh` → `37 PASS / 0 FAIL`（含 17a–17c 与 18a–18d）；在 `ff35e7a88` 新增 19a–19e 并实跑 → `42 PASS / 0 FAIL`。本次在 `b7bf5778f` 新增 20a–20e 并实跑 → **`47 PASS / 0 FAIL`**（已补齐 ≥3 人类成员 O(1) 群哨兵扇出与群接收侧 `GroupCipher.decrypt` 真解密）。
