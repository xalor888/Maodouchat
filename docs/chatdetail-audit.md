# 聊天详情高危子簇审计（2026-12-02）

基线：`origin/main` @ `cf1b87104`，分支 `qa/chatdetail-audit`。
范围：转发 / 编辑 / @提及 / 已读回执 / 语音 / 贴纸 / 位置 / 文件 / 群公告 / 待发媒体条 / 出错提示。

## 结论

| 类别 | 条数 |
| --- | --- |
| 确认缺陷（已修，各带红→绿证据） | **3**（C1 转发批量提示、C2 编辑草稿截断、C3 错误原文直显） |
| 存疑 / 未复现（只记录，不改代码） | **7**（S1–S7） |
| 已审计未发现缺陷 | 见「已审计未发现缺陷」 |

三轮修复互不重叠，各自一个 commit，且都在 `ui/screen/chatdetail/**` 与对应测试内。

---

## 确认缺陷

### C1 · 批量转发「部分失败」被报成「聊天列表刷新失败」，整体抛错被报成「已转发」

- **现象**：转发同一条消息到 3 个会话，其中 1 个失败，顶部横幅显示
  「聊天列表刷新失败，已显示本地缓存」——与用户刚做的转发动作毫无关系。
  若 coordinator 整体抛错（结果集为空），横幅反而显示「已转发」：失败被报成成功。
- **根因（基线 `cf1b87104`）**：
  - `ui/screen/chatdetail/ChatDetailForwarding.kt:103-111` 把逐目标结果压成 5 个布尔；
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ForwardResultWarningKind.kt:21-24`
    在 `anyFailed` 时一律返回 `REFRESH_FAILED_CACHED`，无「部分成功」这一档；
    首行 `hasResults && !anyFailed -> FORWARDED`，结果集为空时落到 `else -> FORWARDED`；
  - 该枚举本就是给「列表刷新」用的，转发复用它属于语义错配。
- **修法**：新增纯函数 `forwardBatchOutcome(allResults, hasReliableAttachment)`，保留原有优先级
  （PIN 锁定/禁止 > 附件失败 > 失败），并补齐两档真实结果：
  `Partial(successCount, failedCount)` 与空结果 `Failed`。
  `forwardMessagesBatch` 只按 outcome 取文案；新增中英文案
  `chat_forward_partial` / `chat_forward_failed`（`values/strings.xml`、`values-en/strings.xml`）。
- **测试**：`app/src/test/java/com/maodouchat/ui/screen/chatdetail/ForwardBatchOutcomeTest.kt`（6 例）。
  红证据用一个逐字复刻基线表达式的探针测试（`ForwardBatchOutcomeRedProbeTest`，仅用于取证，不入库），
  绿证据为真实实现上的 6 例。
- **红→绿原始输出**：`docs/evidence/chatdetail-audit/forward-batch-red{,.log}.txt`、`forward-batch-green{,.log}.txt`（`.log` 供复跑，`.txt` 为入库副本，仓库忽略 `*.log`）

```
$ ./gradlew --offline :app:testDebugUnitTest --tests '...ForwardBatchOutcomeRedProbeTest'
ForwardBatchOutcomeRedProbeTest > partialSuccessShouldNotClaimChatListRefreshFailure FAILED
    org.junit.ComparisonFailure: expected:<chat_[forward_partial(2,1)]> but was:<chat_[refresh_failed_cached]>
ForwardBatchOutcomeRedProbeTest > emptyResultsShouldNotClaimForwarded FAILED
    org.junit.ComparisonFailure: expected:<chat_forward[_fail]ed> but was:<chat_forward[]ed>
2 tests completed, 2 failed
BUILD FAILED

$ ./gradlew --offline :app:testDebugUnitTest --tests '...ForwardBatchOutcomeTest'
BUILD SUCCESSFUL
tests="6" skipped="0" failures="0" errors="0"
```

### C2 · 编辑超过 2000 字的消息会被静默截断（数据丢失）

- **现象**：一条 3000 字的已发文本进入「编辑消息」后，只要改动任意一个字符，
  保存即只剩前 2000 字，尾部被静默丢弃，且没有任何提示。
- **根因（基线 `cf1b87104`）**：`ui/screen/chatdetail/ChatDetailMutationConfirmDialogs.kt:88`
  `onDraftChange = { drafts.editDraft = it.take(2000) }` 写死 2000；
  发送输入框上限是 `ComposerLengthPolicy.MAX_LENGTH = 4000`
  （`domain/messaging/.../ComposerLengthPolicy.kt:7`），服务端接受 16384
  （`server/src/main/kotlin/com/maodouchat/server/plugins/Validation.kt:8`），
  也就是说完全合法的 2001–4000 字消息在编辑时必然丢字。
- **修法**：抽出 `clipEditDraft(text)` 并改用 `ComposerLengthPolicy.MAX_LENGTH`，
  与发送侧共用同一上限，不再另立一个更小的隐式上限。
- **测试**：`app/src/test/java/com/maodouchat/ui/screen/chatdetail/EditDraftLengthTest.kt`
  （3000 字原样保留、4001 字截到 4000）。
- **红→绿原始输出**：`docs/evidence/chatdetail-audit/edit-draft-red{,.log}.txt`、`edit-draft-green{,.log}.txt`

```
$ ./gradlew --offline :app:testDebugUnitTest --tests '...EditDraftLengthTest'   # 修复前
EditDraftLengthTest > draftStillClipsAtComposerLimit FAILED
    java.lang.AssertionError: expected:<4000> but was:<2000>
EditDraftLengthTest > draftOverLegacyLimitKeepsAllCharacters FAILED
    java.lang.AssertionError: expected:<3000> but was:<2000>
2 tests completed, 2 failed
BUILD FAILED

$ ./gradlew --offline :app:testDebugUnitTest --tests '...EditDraftLengthTest'   # 修复后
BUILD SUCCESSFUL
tests="2" skipped="0" failures="0" errors="0"
```

### C3 · 13 处失败横幅直接把 `Throwable.message` 当用户文案（D2 同类）

- **现象**：聊天详情多个失败分支把内部信息原样贴到横幅：
  - 服务端内部码，例如 `secret_chat_disabled`（发起密聊被服务端拒绝时）；
  - 开发环境 StatusPages 拼进去的异常细节 `服务器内部错误: java.lang.IllegalStateException: …`
    （`server/src/main/kotlin/com/maodouchat/server/plugins/StatusPages.kt:58-60`）；
  - AI 链路 `模型接口 400: {"error":…}`（`AgentModelErrorPolicy.formatHttpError` 把原始 payload 拼进消息，
    `OpenAiCompatChatClient.kt:47-49` 原样放进 `IllegalStateException`）。
- **根因（基线 `cf1b87104`，均为 `error.message ?: 兜底` 形式）**：
  - `ChatDetailAiMediaAnalysis.kt:164`、`ChatDetailAiSummary.kt:145`、
    `ChatDetailAiVoiceAnalysis.kt:117`、`ChatDetailAiImageAnalysis.kt:144`、
    `ChatDetailAiGeneration.kt:306`（模型接口错误）；
  - `ChatDetailDisappearing.kt:101`、`:121`（服务端 `disappearing_messages_disabled` 等内部码）；
  - `ChatDetailSecretChat.kt:128`（服务端 `secret_chat_disabled`）；
  - `ChatDetailGroupAi.kt:100`、`:189`（群助手/语义检索）；
  - `ChatDetailDeps.kt:276`（已读回执加载，`ChatReadReceiptCoordinator` 的 errorMessage 注入点）；
  - `StarredMessagesViewModel.kt:153`（星标加载）；
  - `ChatDetailForwarding.kt:32-33`（转发目标加载；这里连兜底都没有，message 为 null 时是空横幅）。
  机制依据：`ApiExceptionModels.kt:4-17` 的 `Exception(serverMessage, cause)`，
  `ApiErrorBodyPolicy.parseErrorResponse` 直接把错误体 `error` 字段塞进 `serverMessage`。
- **修法**：新增 `userFacingErrorCopy(error, fallback)`（`ChatDetailErrorCopy.kt`）：
  只在 message 是「像人话」的短文案（≤160 字、含中文、不含 `Exception` / 原始 JSON / 开发环境前缀）时保留，
  否则一律回落到本场景已有的中英文兜底文案。13 处调用点统一替换。
  既保住 `AgentServiceMessagePolicy.MISSING_PROVIDER` 这类本来就可读的引导，
  又不再泄漏内部码与原始报文。
- **测试**：`app/src/test/java/com/maodouchat/ui/screen/chatdetail/ChatDetailErrorCopyTest.kt`（6 例：
  内部码、开发异常细节、模型 JSON、纯网络失败、可读服务端中文、未配置模型引导）。
  红证据探针逐字复刻基线 `error.message ?: fallback`（仅取证，不入库）。
- **红→绿原始输出**：`docs/evidence/chatdetail-audit/raw-error-copy-red{,.log}.txt`、`raw-error-copy-green{,.log}.txt`

```
$ ./gradlew --offline :app:testDebugUnitTest --tests '...RawErrorCopyRedProbeTest'   # 修复前
internalServerCodeMustNotReachUser:
  expected:<[无法完成操作，请稍后重试]> but was:<[secret_chat_disabled]>
developmentExceptionDetailMustNotReachUser:
  expected:<[无法完成操作，请稍后重试]> but was:<[服务器内部错误: java.lang.IllegalStateException: boom]>
modelGatewayJsonMustNotReachUser:
  expected:<[无法完成操作，请稍后重试]> but was:<[模型接口 400: {"error":{"message":"context_length_exceeded"}}]>
3 tests completed, 3 failed / BUILD FAILED

$ ./gradlew --offline :app:testDebugUnitTest --tests '...ChatDetailErrorCopyTest'    # 修复后
BUILD SUCCESSFUL
tests="6" skipped="0" failures="0" errors="0"
```

---

## 存疑 / 未复现

以下各条有明确代码依据，但本轮拿不到稳定「红」证据（依赖真实网络/双端/系统权限/大体量数据），
按交付规则**未改生产代码**，留待有环境时复现。

### S1 · 转发进行中切走会话，`isForwarding` 可能残留

- 代码：`ChatDetailForwarding.kt:108-155` 在 `viewModelScope.launch` 内置 `isForwarding=true`，
  结束再置回 false；`ChatSessionTeardownController` 没有这个字段。
- 为何存疑：VM 随会话销毁时该布尔已无观察者；只有「同一个 VM 被复用到另一个 chatId」才可见，
  而 `chatId` 是构造参数、`activeChatId` 只在 hydrate 时改写，未找到能稳定构造的导航路径。
- 未验证：需要真实导航栈（搜索结果跳转 + launchSingleTop 复用）。

### S2 · @提及已退群 / 被拉黑成员，发送后没有针对性提示

- 代码：候选来自 `state.chat?.participants`（`ChatDetailComposerSection.kt:241`）；
  `MentionPolicy.extractMentionIds`（`ChatSendGuard.kt:78`）只抽 id，
  `ChatSendGuard` 只校验「@所有人」权限，不校验成员在群/拉黑状态。
- 未验证：需要真实群 + 退群/拉黑双端操作，才能知道服务端拒绝后客户端横幅实际显示什么。
  本轮不重启 8080、不改库，无法造这个状态。

### S3 · 实时位置共享中权限被撤销，不会立刻停止

- 代码：`ChatDetailLiveLocationUpdates.kt:37-51` 的循环只检查会话 id 与到期时间（到期自动停已验证），
  `LocationProvider.requestUpdates`（`app/src/main/java/com/maodouchat/util/LocationProvider.kt:93,97`）
  在无权限/无 provider 时返回空 cancel，且已注册的 listener 不会因权限撤销收到回调；
  循环仍每 5 秒 tick 到到期才停。
- 未验证：Robolectric 不能模拟运行中撤销定位权限；需要真机。

### S4 · `geo:` 打开失败静默（无提示）

- 代码：`ui/component/MediaLocationStickerBubbles.kt:130-140` 的 `clickable` 内
  `runCatching { context.startActivity(...) }` 没有失败分支。
  设备没有地图 App / 无 `geo:` 处理者时用户点了没反应。
- 未验证：需要 Robolectric 构造无解析者的 PackageManager，并确认修复不会波及所有位置气泡；
  本轮未做。

### S5 · 已读回执长列表一次性组合全部行

- 代码：`ChatDetailReadReceiptsSheet.kt:144-205` 用 `Column + verticalScroll + forEach`，
  不是 `LazyColumn`；300+ 成员时仍一次性组合全部行（搜索已 `remember`）。
- 未验证：需要 300+ 成员群与真实回执数据做帧耗时对比；本轮无该数据集，未改。

### S6 · 贴纸「最近使用」在面板内是内存态

- 代码：`ExpressionStickerTab.kt:114-116` 点击后只 `StickerPolicy.pushRecent` 更新面板内存；
  持久化发生在 `ChatDetailMedia.kt:178-188` 的 `sendSticker` → `StickerPreferences.recordRecent`。
  点选即发送，所以实际路径会落盘，**不是缺陷**；只有「点选但不发送」的假设路径才丢。
- 结论：本轮改判为非缺陷，保留记录以防将来把「选中」与「发送」拆开。

### S7 · 多处 `catch Throwable` 只记日志、不留用户可见痕迹

- 代码：`ChatDetailSecretChat.kt:37-41`、`:48-50` 的 TTL / 缓存写入失败只 `Log.w`。
- 未验证：「写盘失败」在真机上难以稳定注入；且这些属于安全副作用，已有专门设计讨论（G328c）。
  本轮只记录，不改。

---

## 已审计未发现缺陷

- **转发入口可达**：长按菜单、删除确认里的「转发」、多选批量「转发」三条入口都调用
  `loadForwardTargets()`（`ChatDetailMessageManageActions.kt:40-47`、
  `ChatDetailMutationConfirmDialogs.kt:53-54`、`:74-75`、`ChatDetailSearchAndSelection.kt:143`），
  D1 修复后输入栏不再挤掉右侧按钮。
- **重复点击**：`forwardMessagesBatch` 以 `_uiState.value.isForwarding` 守卫
  （`ChatDetailForwarding.kt:117`），同一条消息连点两次不会发两遍；结果返回后弹层随
  `messagesToForward` 清空关闭（`ChatDetailLowerDialogHost.kt:189-204`）。
- **已读回执三态**：`ChatDetailReadReceiptsSheet.kt:120-205`
  加载中（转圈 + `chat_loading`）、0 人已读（`chat_no_read_receipts`）、
  全员已读（顶部比例 + 无未读徽标）分别渲染；`onDismiss` 同时清
  `messageForReadReceipts` 与 `clearReadReceipts()`（`ChatDetailLowerDialogHost.kt:169-180`）。
- **语音收敛**：无权限/会话过期都有可读提示；`<0.5s` 或 `>60min` 删除文件并提示
  `chat_voice_duration_invalid`；按住说话在协程取消时 `finally` 调 `onRecordCancel`
  （`ChatDetailVoiceAndSendBar.kt:201-208`）；`ChatSessionTeardownController.onCleared`
  也 `cancelRecording()`，麦克风有两条释放路径。
- **贴纸串味**：`PressScaleGlyphItem` 用独立 `MutableInteractionSource`，`onClick` 只捕获当前 item；
  快速连点不同贴纸不会互相覆盖。
- **文件文案**：`FileTransferTextMapping.kt` 7 个枚举全部映射到用户可读文案，
  无内部码直出。
- **待发媒体条**：`ChatDetailPendingMediaBar.kt` 在 `items.isEmpty()` 时直接 return；
  `add/remove/clear` 有 `ChatDetailMediaPickPolicyTest` 覆盖；`onSend` 先 `clear()` 再
  `sendMediaPicks`，同一批不会被重复发送。
- **群公告**：`ChatDetailBanners.kt:56-72` 仅在群聊且公告非空时渲染，弹窗可复制全文。

## 环境与证据

- 设备：`emulator-5554` 独占；服务端 `localhost:8080` 由另一 worker 使用，未重启、未改数据库。
- 命令：`export JAVA_HOME=$(/usr/libexec/java_home -v 21); ./gradlew --offline …`。
- 证据目录：`docs/evidence/chatdetail-audit/`。
- 全量门禁（见 PR 描述）：`:app:testDebugUnitTest`、`:app:lintDebug`、`:app:assembleDebug`、
  `:app:compileDebugAndroidTestKotlin` 全绿；`check_caps.py` mismatches=0。
