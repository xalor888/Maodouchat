# 通讯录交互审计（W32）

- 日期：2026-12-02
- 基线：`origin/main` @ `cf1b87104`
- 分支：`qa/contacts-interactions`
- Worktree：`/Users/xalor/orca/workspaces/Maodouchat/md-contacts-audit`
- 环境：本地服务端 `localhost:8080`（只读/公开 API 调用，未重启、未改配置）；`emulator-5554` 全程被其他 worker 占用（最后一次检查 `topResumedActivity=com.maodouchat/.MainActivity`），因此**没有 UI 截图**，交互结论以代码路径、Robolectric/Room 测试和真实 API 响应为准。
- 未运行 `connectedDebugAndroidTest`（按要求）。

## 结论总览

| # | 项目 | 结论 | 是否改码 |
|---|---|---|---|
| 1 | 备注改名同步 | 验证通过：通讯录、会话列表、聊天详情读取同一份 `users.nickname`，杀进程重启仍在 | 否 |
| 2 | 拉黑 / 取消拉黑 | 服务端强制；双向拒发、解封恢复均有代码与既有 E2E 覆盖 | 否 |
| 3 | 分组 | **产品未实现**（现有 `grouped` 只是首字母索引） | 否 |
| 4 | 举报 | **确认缺陷**：失败时直显内部码/服务端中文；已修复并红→绿 | 是 |
| 5 | 二维码 | 验证通过：600×600、ZXing 解码回同一 payload、PNG round-trip 不丢内容 | 否 |
| 6 | 会话列表单聊标题（超范围发现） | **确认缺陷**：非创建者视角取到自己的名字 | 否（超出允许路径，建议转交） |

统计：**确认 2 条 / 未实现 1 条 / 存疑 2 条**。存疑项见第 2、1 节末尾。

---

## 1. 备注改名同步（验证通过）

### 现象与期望

通讯录 → 联系人 → Contact actions → Set nickname → 保存后，通讯录列表、会话列表、聊天详情标题都应显示备注名；杀进程重启后仍是备注名。

### 数据链路

1. `ContactsDialogs.kt:181-203`：备注对话框，保存调用 `viewModel.setContactNickname(user, draft)`。
2. `ContactsViewModel.kt:201`：直接委托 `friendActionController.setContactNickname`。
3. `ContactsFriendActionController.kt:95-107`：调用 `contactMutationUseCase.setNickname`。
4. `DefaultContactMutationUseCase.kt:25-44`：校验会话与 userId 后调用 `setNicknameLocal(targetId, cleanNickname)`。
5. `UserRepository.kt:52-54`：`setNickname` 空串转 `null`，调用 `userDao.setNickname`。
6. `UserDao.kt:26-27`：`UPDATE users SET nickname = :nickname WHERE id = :userId`，**落 Room**。

读取侧：

- 通讯录列表：`UserDao.getAllUsers()` → `User.displayName`（`nickname` 优先）。
- 会话列表：`ChatRepository.getActiveChats()` 把 `ChatEntity.participantIds` 与 `UserDao` 合并（`ChatRepository.kt:25-29`），`ChatListDisplayNamePolicy.kt:18` 取单聊参与者 `displayName`。
- 聊天详情：`ChatDetailLoadCoordinator.kt:80` 用 `firstOrNull { it.id != currentUserId }` 选对方，`ChatDetailTopBar.kt:95` 显示 `state.contact.displayName`。
- 服务端同步不会覆盖本地备注：`ChatRepository.cacheChats` 用 `UserMergePolicy.merge` 保留已有 nickname（`ChatRepository.kt:56-70`）。

### 测试

`app/src/test/java/com/maodouchat/ui/screen/contacts/ContactNicknameSyncTest.kt`

- `nickname persists and shows in contacts list and chat list title`
- `nickname survives a process restart`（关闭并重开同一个 file-backed Room 数据库）
- `clearing a nickname falls back to the original name`

3/3 通过。说明：测试直接覆盖数据层与两个读取策略；聊天详情标题的选取逻辑由 `ChatDetailLoadCoordinator.kt:80` 一行保证（排除自己），本测试已断言 `chat.participants` 中对方的 `displayName` 为备注名。

### 存疑

- 已经打开的聊天详情页不会监听备注变更；从通讯录改完备注再重新进入聊天页会读到新值，但“详情页保持打开时实时刷新”未实测。该路径涉及 `ui/screen/chatdetail/**`，不在本次允许修改范围。
- 因模拟器被占用，未做人眼截图验证。

---

## 2. 拉黑 / 取消拉黑（服务端强制）

### 代码路径

- 入口：`ContactsDialogs.kt:112-170`（Contact actions → 拉黑确认）；`ContactsFriendActionController.kt:62-66` 调 `blockUser`。
- 客户端 API：`DefaultContactMutationUseCase.kt:86` → `ModerationNetworkRepository.blockUser` → `ApiService.blockUser`。
- 服务端写：`server/.../service/BlockUserMutations.kt:19-49`
  - 写 `BlockedUsers`；
  - 删除双方 `Friendships`（33-36）；
  - 把双方 PENDING 好友请求置为 `CANCELLED`（37-46）。
- 服务端读/拦截：`ConversationVisibility.kt:12-18` 让双方互相看不到会话；发送侧 `MessageAdmissionPolicy.kt:108-112` 检测到屏蔽关系即抛 `MessagingV2BlockedConversationException`；`MessagingV2SendRoutes.kt:139-142` 映射为 HTTP 403 `CONVERSATION_BLOCKED`（“存在屏蔽关系，无法发送消息”）。
- 取消拉黑：`BlockUserMutations.kt:51-57` 删除 `BlockedUsers` 行；客户端 `DefaultContactMutationUseCase.kt:129` 调用 `unblockUser`，`ChatModerationController.kt` 刷新 `isContactBlocked`。

### 客户端提示

- 自己拉黑对方后：`ChatSendGuard.kt:71` 直接拒绝发送，`ChatComposerSendController.kt:186` 显示带联系人名的 `chat_blocked_user_status`，不是静默失败。
- 对方拉黑自己（或本地状态未刷新）时：服务端返回 403 `CONVERSATION_BLOCKED`，但 `SendFailurePresenter.kt` 只分类 `CRYPTO_NOT_READY / NETWORK / UNKNOWN`，会落到通用 `chat_send_failed`。**有失败提示，但不是“被对方拉黑”的专用提示**。

### 既有测试

`app/src/androidTest/java/com/maodouchat/e2e/ContactsHttpE2ETest.kt` 覆盖双向拒发与解封恢复；本次只编译（`:app:compileDebugAndroidTestKotlin` 绿），未运行 connected 测试。

### 存疑

- 拉黑后的聊天页提示粒度：如上，状态新鲜时是专用提示，状态过期时是通用失败提示；因模拟器被占用，未做 UI 实测。涉及 `ui/screen/chatdetail/**`、`domain/messaging/**`，不在允许修改范围。

---

## 3. 分组（产品未实现）

- 通讯录里没有联系人分组/标签的数据模型、接口或入口。
- `ContactsUiModels.kt:48-49` 的 `grouped: Map<String, List<User>>` 是**首字母索引**（A/B/C…），不是用户可管理分组。
- 结论：**产品未实现**，不新增功能、不伪造分组。

---

## 4. 举报（确认缺陷，已修复）

### 现象

通讯录 → 联系人 → Contact actions → Report → 选理由 → Submit。失败时界面直接显示服务端原文：

- 功能被管理员关闭：英文界面弹出 `block_report_disabled`；
- 触发限流：英文界面弹出 `举报过于频繁，请稍后再试`。

成功时 `chat_report_submitted` 会通过 `ContactsDialogs.kt:48-67` 的提示对话框显示，成功反馈本身存在。

### 根因

- 旧代码 `ContactsViewModel.kt:199-216`（`HEAD` 版本）在 `onFailure` 使用
  `errorMessage = error.message ?: text(R.string.chat_report_failed)`（旧文件 211-213 行）。
  `ApiException.message` 就是服务端 `error` 字段，因此内部码/中文原文被直接塞进 UI。
- 服务端响应：
  - `server/.../plugins/ReportUserReportRoutes.kt:23-25`：功能关闭 → 403 `{"error":"block_report_disabled"}`；
  - `ReportUserReportRoutes.kt:28-30`：5 次/分钟限流 → 429 `{"error":"举报过于频繁，请稍后再试"}`；
  - `ReportSubmission.kt:33-38`：目标不存在等业务失败 → 400 中文消息。

真实响应见 `docs/evidence/contacts-audit/2026-12-02-report-error-code-probe.log`（注册测试账号后实测）：400 `用户不存在`、429 `举报过于频繁，请稍后再试`、403 `block_report_disabled`。

### 修法

1. 新增 `domain/contacts/.../ContactsReportPort.kt`：
   - `ContactsReportPort` 隔离网络调用；
   - `ContactsReportFailurePolicy.classify(statusCode, serverCode, serverMessage)` 把失败归为
     `FEATURE_DISABLED_BY_ADMIN / RATE_LIMITED / UNKNOWN`；
   - 识别 `block_report_disabled`（服务端没有独立 code 字段）、429、`RATE_LIMITED`/`TOO_MANY_REQUESTS`、已知中文限流文案。
2. `ContactsViewModel.kt:203-226` 改为通过 `reportPort.submit`；`reportFailureText`（229-240）只映射到已有本地化资源：
   - 功能关闭 → `feature_disabled_by_admin`
   - 限流 → `settings_server_error_rate_limited`
   - 其他 → `chat_report_failed`
3. `ContactsViewModel.kt:261-279` 增加生产装配 `AndroidContactsReportPort`，仍调用原 `ModerationNetworkRepository.createReport`。

未新增文案：中英资源已存在（`values/strings.xml:2458/2858`、`values-en/strings.xml:2473/2896`），中英同步要求满足。

### 防重复提交

- 服务端：`ReportSubmission.kt:80-93` 对同一举报人、同一目标、24h 内已有 `OPEN` 举报直接返回已有记录；路由层另有 5 次/分钟限流（`ReportUserReportRoutes.kt:28`）。
- 客户端：对话框提交后立即关闭（`ContactsDialogs.kt:131-139`），没有独立的 in-flight 锁，但服务端去重+限流兜底。

### 测试与红→绿

- 红（修复前）：
  `docs/evidence/contacts-audit/2026-12-02-report-copy-red.log`
  ```
  FAIL ContactsViewModelTest#reportUser_rateLimited_replacesServerChineseWithLocalizedCopy
       java.lang.AssertionError: 英文兜底文案不应再夹带中文：举报过于频繁，请稍后再试
  FAIL ContactsViewModelTest#reportUser_disabledFeature_doesNotLeakServerCodeIntoTheBanner
       java.lang.AssertionError: 内部错误码不得直显到界面：block_report_disabled
  8 tests completed, 2 failed
  ```
- 绿（修复后）：
  `docs/evidence/contacts-audit/2026-12-02-report-copy-green.log`
  ```
  PASS ContactsViewModelTest tests=8 failures=0
  PASS ContactsReportFailurePolicyTest tests=3 failures=0
  PASS ContactsReportFailureLiveProofTest tests=1 failures=0
  ```
- 新增/修改测试：
  - `ContactsViewModelTest.kt:406/444`：内部码不直显、限流不夹带中文；
  - `ContactsReportFailurePolicyTest.kt`：策略 3 例；
  - `ContactsReportFailureLiveProofTest.kt`：真实打 `localhost:8080` 的 429 响应，服务端不可达时 `assumeTrue` 跳过。

---

## 5. 二维码（验证通过）

### 现象与期望

`MyQrCodeScreen` 保存到相册的 PNG 必须能扫回当前账号的 userId。

### 数据与保存链路

- payload：`QrPayloadCodec.kt:8/13` → `maodouchat:user:<userId>`。
- userId 来源：`MyQrCodeViewModel.kt:40-41` 从 `CurrentSession.ownerUserId()` 取；`currentUser()` 成功时用 `me.id` 覆盖（75-84），生成时再取 `state.userId.ifBlank { userId }`（94-97）。
- 生成：`QrCodeGenerator.kt:63-77`，ZXing QR，600×600，`MARGIN=1`、纠错级别 M、UTF-8。
- 保存：`MyQrCodeScreen.kt:277-295` → `MediaExport.saveBitmapToGallery`；`MediaExport.kt:79-96` 用 `Bitmap.compress(PNG, 100)` 后写入 MediaStore。

### 测试

`app/src/test/java/com/maodouchat/ui/screen/contacts/MyQrCodeBitmapScanabilityTest.kt`

1. `a generated user qr decodes back to the same user payload`：生成 600×600 bitmap，用扫码端同款 ZXing `MultiFormatReader` 解码，断言文本等于 payload，且 `QrPayloadParser` 识别为 `User` 且 userId 一致。
2. `a qr survives a png round trip without losing its payload`：PNG 100% 编码 → `BitmapFactory` 解码 → 再 ZXing 解码，payload 不变；PNG 字节数 > 1000，排除空白图。

2/2 通过。未用第二台物理设备实扫，但走的是与扫码页相同的 ZXing 解码路径，满足“可扫描性”的最低验证要求。

---

## 6. 超范围确认：单聊 `participants` 顺序导致非创建者会话标题取错

> 该缺陷确认存在，但修复需要改 `domain/conversation/**` 与 `ui/screen/chatlist/**`，均不在本 worker 允许修改的路径内，因此只记录并建议转交。

### 现象（真实 API）

`docs/evidence/contacts-audit/2026-12-02-participant-order-probe.log`：

```
A=u_abd2f695-...  B=u_b70f8475-...
A 创建与 B 的单聊：
A 视角 participants = [B, A]   → 标题取 B（正确）
B 视角 participants = [B, A]   → 标题取 B（自己，错误；应为 A）
B 再打开同一会话：participants 顺序仍为 [B, A]
```

### 根因

- 服务端创建单聊时把“请求参与者”放前、创建者放后：
  `ConversationCreationNormalize.kt:34` `allParticipants = (participantIds + actorId).distinct()`；
  `ConversationCreationTypes.kt:16` 以 `allParticipantIds[0], allParticipantIds[1]` 建会话；
  `ConversationPairShared.kt:36-43` 按该顺序插入 `ChatParticipants`。
- 读取端没有排除当前用户，直接信任“第一个就是对方”：
  - `ChatListDisplayNamePolicy.kt:18` `chat.participants.firstOrNull()?.displayName`；
  - `ChatListAvatarPolicy.kt:11/14` 头像/在线点同样取 `firstOrNull()`；
  - `ChatListVisibleChats.kt:48-49` 搜索显示名同样取 `firstOrNull()`；
  - `ChatListScreenDialogs.kt:93/149` 资料入口/动作目标同样取 `firstOrNull()`。

创建者视角恰好正确，所以只影响**对方**（非创建者）；一对一聊天详情页用 `firstOrNull { it.id != currentUserId }`（`ChatDetailLoadCoordinator.kt:80`）不受影响，进一步说明问题在会话列表的解析口径。

### 建议修法（未实施）

让策略接收 `ownerUserId`，单聊取 `firstOrNull { it.id != ownerUserId }`；`ChatListAvatarPolicy`、`ChatListVisibleChats`、`ChatListScreenDialogs` 同步改为排除自己。需要补 domain 单测覆盖“participants 顺序颠倒”的场景。因涉及禁止路径，建议另开任务处理。

---

## 验收

命令（`JAVA_HOME` 指向 JDK 21，Gradle `--offline`）：

```sh
./gradlew --offline :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:compileDebugAndroidTestKotlin
python3 /tmp/md/check_caps.py /Users/xalor/orca/workspaces/Maodouchat/md-contacts-audit
```

结果：

- 上述 4 个 Gradle 任务：**BUILD SUCCESSFUL**（完整日志见 `docs/evidence/contacts-audit/2026-12-02-acceptance.log`；用例统计见 `2026-12-02-test-results-summary.txt`，287 个结果文件、5321 tests、0 failures / 0 errors）。
- `:domain:contacts:test`：**BUILD SUCCESSFUL**（含 `ContactsReportFailurePolicyTest` 3/3）。
- `check_caps.py`：`entries=54 mismatches=0`。
- `connectedDebugAndroidTest`：未运行（任务明确禁止）。

## 变更文件

- `app/src/main/java/com/maodouchat/ui/screen/contacts/ContactsViewModel.kt`
- `app/src/test/java/com/maodouchat/ui/screen/contacts/ContactsViewModelTest.kt`
- `app/src/test/java/com/maodouchat/ui/screen/contacts/ContactNicknameSyncTest.kt`（新增）
- `app/src/test/java/com/maodouchat/ui/screen/contacts/MyQrCodeBitmapScanabilityTest.kt`（新增）
- `app/src/test/java/com/maodouchat/ui/screen/contacts/ContactsReportFailureLiveProofTest.kt`（新增）
- `domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/ContactsReportPort.kt`（新增）
- `domain/contacts/src/test/kotlin/com/maodouchat/domain/contacts/ContactsReportFailurePolicyTest.kt`（新增）
- `docs/contacts-audit.md`（本文件）
- `docs/evidence/contacts-audit/**`（探针与红/绿日志）

## 未覆盖 / 风险

- 模拟器被其他 worker 占用，所有 UI 交互未截图；结论基于代码、单测和真实 API。
- 拉黑后的聊天页提示只做了代码审计，未实机验证“状态过期时显示通用失败”的实际观感。
- 会话列表参与者顺序缺陷已确认但未修（超出允许路径）。
