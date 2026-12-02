# 附件上传完成后消息不落库：审计与修复

## 现象

`emulator-5554` 基线 `8ed0c82d0`（rebase 前）上，单聊和群聊都能复现：

- `+` → File → 选择 34 B 文本文件 → Send；
- 上传进度到 100%，随后附件气泡停在 spinner 或提示
  `Upload complete; message not sent`；
- 服务端没有新消息，会话列表 `lastMessageTime` 不变；
- 重试仍然失败；
- `adb logcat` 原先只有：

  ```
  I/AttachmentTransferWorker: doWork start: m_... attempt=0
  I/WM-WorkerWrapper: Worker result FAILURE ...
  ```

  没有任何失败分支、错误码或异常类型。

修复分支基于 `origin/main` 的 `d1813204a`（#2414），没有带入 #2413。

## 根因

1. **根因：陈旧本地 `Chat.participants` 缺少当前账号，硬校验误判。**

   基线 `app/src/main/java/com/maodouchat/attachment/AttachmentTransferFinalizer.kt:100`
   是：

   ```kotlin
   check(chat.participants.any { it.id == expectedOwnerUserId }) {
       "attachment_chat_owner_mismatch"
   }
   ```

   本地会话来自 `ChatEntity.toDomain()`：`participantIds` 是逗号分隔的缓存列
   （`app/src/main/java/com/maodouchat/data/local/entity/ChatEntity.kt:39,51`），
   `ChatRepository.getChatById()` 直接用它组装 `Chat`
   （`app/src/main/java/com/maodouchat/data/repository/ChatRepository.kt:46-51`）。
   历史缓存（#2404 之前“单聊只留对方”的写法）可能只有一个 peer，不含自己；
   这时上传已完成、附件已在服务端就绪，但 finalize 在发送前被本地硬校验拒绝。
   2026-12-02 19:18 真机复现拿到确切分支：

   ```
   W/AttachmentFinalize: finalize_failed: message=m_08cf9b40... code=SEND_IllegalStateException
   W/AttachmentFinalize: java.lang.IllegalStateException:
       attachment_chat_owner_mismatch: chatType=DIRECT isGroup=false participants=1
   ```

2. **放大因素：原 `resolveChatForFinalize` 只要缓存非空就直接返回，永远不会用
   服务端权威成员修复陈旧缓存。**

   基线 `AttachmentTransferFinalizer.kt:193-199` 的逻辑是
   `chatRepo.getChatById(chatId)?.let { return it }`，因此上面的陈旧数据没有机会
   被 `getChats` 的正确 participants 覆盖；重试仍然走同一份坏缓存。

3. **诊断盲区：8 个失败分支全部静默。**

   基线 `fail()`（`AttachmentTransferFinalizer.kt:224-243`）只写失败码，不写日志；
   catch 的 `Failed` 分支（同文件 `182-187`）也没有日志。于是 `Worker result FAILURE`
   看不到是哪一个门禁失败。

## 修复

- `domain/messaging/.../AttachmentFinalizePolicy.kt`
  - 新增 `isFinalizeChatOwnerConsistent`：单聊/密聊（`DIRECT`/`SECRET` 且非群）允许
    “只有一个非空 peer”的历史缓存形态；群聊/频道仍必须显式包含当前账号，不放宽
    群成员归属校验。
  - 新增 `resolveFinalizeChat`：**缓存一致时直接返回，零网络**；只有缓存缺失或
    属主不一致才调用 `loadRemote`（`ApiService.getChats`），远端一致时标记回写。
  - `chooseFinalizeChat`：优先一致缓存，其次把权威远端快照回填缓存，最后保留原
    缓存交给上层明确报错。
- `app/.../AttachmentTransferFinalizer.kt`
  - `resolveChatForFinalize` 改为调用 `resolveFinalizeChat`；只有
    `chosen.refreshCache` 为真才 `cacheChats` 回写，修复后续 finalize 与详情页的
    陈旧 `participantIds`。
  - 用 `isFinalizeChatOwnerConsistent` 替代无条件 `check(...)`，但仍保留失败断言：
    不满足时抛 `attachment_chat_owner_mismatch` 并进入失败处置。
  - 8 类失败分支都补 `Log.w("AttachmentFinalize", ...)`，并把失败原因压缩为
    `attachment_*` / `api_http_<status>` / 异常类名：
    - 不输出 serverMessage、文件内容、密钥或用户 PII；
    - `catch` 路径的 `reason=finalizeFailureReason(error)` 同样只保留内部 code；
    - 失败码仍通过既有 `sendFailureCode(error)` 落到 attachment transfer 行。
  - `finalize_sent` 日志前移到 `AttachmentTransferCoordinator.complete()` 之前，
    保证图片路径在 Work 被正常取消前也能留下成功证据。

离线/性能语义（本次评审重点）：

- 缓存一致（含单聊仅含 peer 的合法形态）→ `resolveFinalizeChat` 直接返回，
  **不执行 `getChats`，无额外网络请求**，弱网/断网仍可进入 finalize 的后续步骤；
- 只有缓存缺失、群聊缺 owner、或属主确实不一致时才拉一次全量会话列表；
- 远端结果只有通过同一属主校验才回写缓存，避免用不可信快照覆盖本地。

## 红 → 绿

### RED

- `docs/evidence/attachment-finalize/red-device-owner-mismatch.log`
  - 基线真机：`attachment_chat_owner_mismatch: chatType=DIRECT ... participants=1`，
  - 紧接着 `Worker result FAILURE`；对应截图 `red-device-owner-mismatch.png`。
- `docs/evidence/attachment-finalize/red-owner-policy.log`
  - 旧严格 owner 策略下运行新增 policy 测试：13 tests，3 failed；
  - 失败正是“单聊/密聊只有 peer”和“direct cache missing owner”被拒绝。
- `docs/evidence/attachment-finalize/red-cache-first-policy.log`
  - 临时去掉 cache-first guard 后：15 tests，1 failed；
  - `consistent cache is finalizable without any remote lookup` 触发
    `remote lookup must not run`，证明网络回归测试能抓住“每次拉 getChats”。

### GREEN

- `docs/evidence/attachment-finalize/green-final-focused-tests.log`
  - finalize 定向测试通过。
- `docs/evidence/attachment-finalize/green-final-full-gates.log`
  - rebase 后 `:app:compileDebugKotlin :app:testDebugUnitTest
    :app:compileDebugAndroidTestKotlin :app:assembleDebug`：
    `BUILD SUCCESSFUL in 8m 22s`。
- `docs/evidence/attachment-finalize/green-final-test-counts.txt`
  - `xml=306 tests=5423 failures=0 errors=0 skipped=0`。
- `docs/evidence/attachment-finalize/green-final-caps.txt`
  - `entries=54 mismatches=0`。
- `docs/evidence/attachment-finalize/green-final-string-parity.txt`
  - `zh=2770 en=2770 only_zh=0 only_en=0`。
- `docs/evidence/attachment-finalize/green-final-mainactivity-diff.txt`
  - 0 字节；`MainActivity.kt` 与 `origin/main` 无差异（调试后门已删除）。

新增/加强的测试：

- `domain/messaging/.../AttachmentFinalizeChatPolicyTest.kt`（17 tests）
  - 单聊/密聊仅 peer 可判定 owner；群聊/频道缺 owner 拒绝；
  - 一致缓存零远端调用；陈旧群缓存远端修复并回写；缺失缓存回填；
  - `DIRECT + isGroup` 等非法形态仍拒绝。
- `domain/messaging/.../AttachmentFinalizeDispositionPolicyTest.kt`
  - 终态/AlreadyClaimed 永远不作为失败；
  - 失败原因不泄漏 serverMessage / 任意异常 message。
- `app/src/test/java/com/maodouchat/attachment/AttachmentTransferFinalizeClaimTest.kt`
  - 真实 Room：claim/release/错误 owner/重复 claim；`AlreadyClaimed` 不误报失败。
- `app/src/test/java/com/maodouchat/data/ChatRepositoryFinalizeCacheRepairTest.kt`
  - 真实 Room：陈旧 `participantIds` 被权威 owner+peer 覆盖。

## 真机证据

设备：`emulator-5554`，账号 `qamedia-c-163100@media.test`
（`u_579bc9fc-c18a-4ba0-9cd6-a42c72f98174`），对端 `u1`。

### rebase 前最终 APK（20:41–20:43）

- 单聊 34 B 文件：`m_29229495-d5e4-4b7a-85da-1e748e80a082`，
  `20:42:15 finalize_sent type=FILE`；UI 20:42 单勾；server
  `lastMessageTime=20:42:17`。
- 群聊同一文件：`m_50af62bd-8e1a-42ac-9357-0510fc14f030`，
  `20:41:12 finalize_sent type=FILE`；UI 20:41 单勾。
- 群聊图片：`m_38f64e72-0720-41ce-9bb8-faad210fdc15`，
  `20:43:09 finalize_sent type=IMAGE`；UI 20:43 单勾。
- 双方只读 `GET /api/chats`（文件含 account）：
  `green-final-server-chats-qc.json`、`green-final-server-chats-u1.json`；
  group 20:43:11 / direct 20:42:17，participants=2。
- 截图/logcat：`green-final-direct-file.*`、`green-final-group-file.*`、
  `green-final-group-image.*`、`green-final-chat-list.png`。

### rebase 后最终源码（21:01 重装 `d1813204a` + 本分支改动后复跑）

- 单聊文件：`m_505430d0-3537-48b9-83f1-8b53e8cb6e6f`，
  `20:57:41 finalize_sent type=FILE`；UI 20:57 无 spinner；
  server direct `lastMessageTime=20:57:43`（20:57:43 CST）。
  证据：`post-rebase-direct-file.logcat`、`post-rebase-direct-file.png`。
- 群聊文件：`m_1b8649dc-5c70-4b50-8bf4-966a9a9f9110`，
  `21:01:51 finalize_sent type=FILE`；UI 21:01 无 spinner；
  server group `lastMessageTime=21:01:53`（21:01:53 CST）。
  证据：`post-rebase-group-file.logcat`、`post-rebase-group-file.png`。
- 双方只读 API 复查：`post-rebase-server-chats-qc.json` /
  `post-rebase-server-chats-u1.json`，direct 20:57:43、group 21:01:53，
  participants=2；会话列表截图 `post-rebase-chat-list.png` 显示 direct/group
  分别更新到 20:57 / 21:01。

### 关于 `WM-WorkerWrapper CancellationException`

成功日志里会看到：

```
I/AttachmentFinalize: finalize_sent: ...
I/WM-WorkerWrapper: Work [...] was cancelled
java.util.concurrent.CancellationException: Task was cancelled.
```

这是 `AttachmentTransferCoordinator.complete()` 成功收尾时主动取消当前 Work
（`AttachmentTransferScheduler: cancel attachment work ...`）造成的，时序在
`finalize_sent` 之后；不是 finalize 失败。基线失败日志则是
`Worker result FAILURE` 且没有 `finalize_sent`，两者可明确区分。

## 影响面

`RELIABLE_ATTACHMENT_TYPES`（`domain/messaging/.../AttachmentTypeSets.kt`）为
`FILE / IMAGE / GIF / VIDEO / VOICE`，它们都走同一个
`AttachmentTransferWorker → AttachmentFinalizeUseCase` 收尾路径：

- 文件：真机单聊+群聊已验证修复；
- 图片：真机群聊已验证（`type=IMAGE`，无回归）；
- GIF / 视频 / 语音：同一路径，单测/编译覆盖，真机未逐项测试（见未覆盖）。

## 未覆盖

- 真机未单独发送 GIF/视频/语音；它们与 FILE/IMAGE 共用同一 finalize 代码路径，
  但本轮没有各自的设备证据。
- 未在真机做飞行模式/断网实测；“一致缓存不调用 `getChats`”由 policy 单测
  （含 cache-first RED 回归）证明，但没有设备级断网日志。
- rebase 后复跑覆盖了单聊/群聊文件；图片证据来自 rebase 前同代码逻辑的 APK
  （仅 #2414 合入差异，finalize 路径无变化），未在 rebase 后 APK 重发图片。
