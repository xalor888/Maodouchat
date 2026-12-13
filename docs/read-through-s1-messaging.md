# Maodouchat 消息域与协议只读通读审计报告（切片 S1）

> **审计性质**：只读通读，未修改任何代码。  
> **审计基线**：分支 `xalor888/md-read-s1`，基线 commit `0f59d95e4`（与 `origin/main` 一致）。  
> **审计范围**：`domain/messaging/src/main/**`（实测 **573 个 Kotlin 文件 / 22,221 行生产代码**，全部平铺于 `com.maodouchat.domain.messaging` 包下）；跨模块集成契约按需核对了 `app/`、`core/crypto/`、`server/` 的对应接线点。  
> **去重声明**：已先核读 `docs/full-project-refactor-checklist.md` §6（M01–M11）、`docs/feature-inventory.md`、`docs/attachment-finalize-audit.md`、`docs/chatdetail-media-audit.md`，本文不重复这些文档已经落地或记录的结论，仅补充未覆盖的缺陷与对照差异。

---

## 1. 已有线索核实与全模块度量

| 线索 / 指标 | 实测结果 | 详细说明 |
| --- | --- | --- |
| 空 `catch` 块（全仓 21 处） | `domain/messaging` 占 **2 处** | 核实确为 `ChatAiOperationsController.kt:78`、`:84`（见确证缺陷 C-21）。线索中另 4 处（`ChatListLocalCleanupCoordinator.kt:78`、`ChatListMutationCoordinator.kt:107`、`ChatListMissedCallCoordinator.kt:117,130`）位于 `domain/conversation/`，不在 S1 范围。本轮全量扫描 `domain/messaging` 共 **59 处 `catch`** 与 **64 处 `runCatching`**，新检出多处 `CancellationException` 吞咽与错误静默伪装（见 C-05、C-06、C-09、C-10、C-24）。 |
| `!!` 非空断言 | 全仓生产代码 **209 处**；`domain/messaging` 仅占 **2 处** | 全仓分布：`app` 178、`server` 26、`domain/messaging` **2**、`domain/conversation` 2、`domain/calls` 1。`domain/messaging` 两处均在 `MessagingV2ContentPolicy.kt:29,31`，前一句已有 `?.isNotBlank() == true` 守卫（归入「取舍/低风险清理」）。 |
| `runBlocking` 追踪 | `domain/messaging` 自身 **0 处**；但存在 **1 条直接触发主线程 `runBlocking` 的下沉链** | 线索提及的 `app/.../ai/agent/LocalAiRoomAccess.kt:21` 是 `app` 侧 `internal object`，仅被 `LocalAiProviderCrud` / `LocalAiSessionStorage` 调用，**未**被 `domain/messaging` 直接调用。但通读发现另一条更直接的风险链：`ScheduledMessageController.kt:30-186` 暴露同步非 `suspend` 方法给 UI，迫使 `AndroidConversationScheduleBackend.kt:31` 在主线程执行 `runBlocking(Dispatchers.IO)`，且 `addScheduled`（`:59`）漏包 `onDb` 直接在主线程调用 `upsertBlocking`（见 C-12）。 |

---

## 2. 模块结构与依赖关系

### 2.1 Gradle 依赖边界

```text
:core:model ──┐
:core:crypto ─┤
:core:serialization ──┼──▶ :domain:messaging ◀── :app (implementation)
:core:session ────────┤                      ◀── :core:testing (testImplementation)
:core:realtime ───────┘                      ◀── :domain:conversation (testImplementation)
(+ coroutines-core, serialization-json, okhttp3, org.json)
```

- `:domain:messaging` 是纯 JVM 模块（无 Android SDK / Room / libsignal 直接依赖），靠构造参数注入函数端口或领域接口与 `:app` 的 Room DAO、SignalProtocol、Retrofit/ApiService、WorkManager 衔接。
- **结构性债务**：573 个文件**没有任何子包**，全部平铺在 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/`，其中至少 **25 个文件明显不属于消息域**（`Theme*`/`AccentColorKind`/`NightWindowPolicy`、`Login*`、`Totp*`、`DeveloperBots*`、`PublicNetworkDns`、`AnnouncementLevelKind`、`PostInteractionKind`、`ServerFeatureFlag*`、`FakeChatPolicy`、`Offline*Phrases`），增加了模块认知成本和边界漂移风险。

### 2.2 内部子域与关键类职责

| 子域 | 代表规模 | 关键类与职责 |
| --- | --- | --- |
| **AI / Agent / LocalAI** | ~183 文件 / 5,700+ 行 | `AgentSessionEngine`（工具轮次执行器）、`AgentTextCompletion`（单轮改写/翻译/摘要）、`OpenAiCompatChatClient` / `VisionClient` / `AudioClient`、`LocalAiProtocolCodec` / `LocalAiSseCodec`、`ChatAiOperationsController`、`ChatDetailAiBookkeeping`、`AiRetryThrottle`、`AiRequestGenerationGate` |
| **ChatDetail 编排控制器** | ~58 文件 / 4,200 行 | `ChatRealtimeController`、`ChatMessageLoadingController`、`ChatMessageMutationController`、`ChatMessageStatusObservationController`、`ChatComposerSendController`、`ChatInlineSendController`、`ChatRetrySender`、`ChatNudgeSender`、`ChatFileTransferController`、`ChatExportController`、`ChatGroupRevisionHandler`、`ChatSessionTeardownController`、`ChatVoicePlaybackReporter`、`ChatSessionCipherController`、`ChatOutgoingHydrationController`、`ChatMessagePreviewController` |
| **Messaging V2 协议与发送编排** | ~90 文件 / 3,400 行 | `ContentPayload` / `ContentPayloadCodec`、`MessagingV2ContentPolicy`、`DecryptedEnvelopeContent`、`DuplicateEnvelopeRecovery`、`ServiceEnvelopeContent`、`MessagePersistencePolicy`、`MessageTerminalStore`、`DefaultConversationCommandFacade`、`DefaultOutgoingConversationResolver`、`OutgoingMessageCoordinator`、`ChatOutgoingFacade`、`ConversationReactionCoordinator`、`OutboxFailurePolicy` / `OutboxRetryPolicy` / `OutboxGiveUpPolicy` |
| **附件加解密与传输策略** | ~65 文件 / 2,100 行 | `EncryptedAttachmentCrypto`、`AttachmentTransferStateMachine` / `TransferRepository` / `AttachmentIntentController`、`AttachmentWorkerPolicy`、`AttachmentFinalizePolicy`、`AttachmentFinalizeDispositionPolicy`、`AttachmentSendAfterUploadPolicy`、`AttachmentIntentPolicy` |
| **Signal / 身份核验 / 群 SenderKey** | ~30 文件 / 900 行 | `IdentityVerificationController`、`IdentitySafetyPolicy`、`SignalEnvelopeJson`、`SenderKeyRetryTaskQueue`、`SenderKeyRetryPolicy`、`SenderKeyRequestPolicy`（核心设备槽位恢复策略 `SignalDeviceIdRecoveryPolicy` 位于 `:core:crypto`，协调器位于 `:app`） |
| **转发 / 定时 / 密聊 / 快捷回复 / 输入态** | ~35 文件 / 1,500 行 | `DefaultConversationForwardCoordinator`、`ForwardPolicy`、`ForwardMetaPolicy`、`ScheduledMessageController`、`ScheduledTimeCalculation`、`ConversationPrivacyPolicy`、`SecretChatStateMachine`、`DisappearingMessagePolicy`、`QuickReplyPolicy`、`QuickReplyCommandHandler`、`TypingPresenceStore`、`RemoteTypingCoordinator` |
| **富文本 / 搜索 / 贴纸 / 链接 / 非消息域混入** | ~112 文件 / 4,400 行 | `MarkdownParser`、`MentionPolicy`、`LinkPreviewPolicy`、`MessageSafetyScanner`、`GlobalSearchTextHighlight`、`StickerCatalog`、`ChatDateDisplay`，以及 25 个非消息域策略/模型文件 |

---

## 3. 确证缺陷清单

> 以下全部为**代码本身即可证明**的缺陷，按六大重点检查域组织，标注严重度（P0 阻断/功能死链/隐私越权、P1 可靠性/数据一致性、P2 健壮性/清理）。

### 3.1 消息真相源、内容协议与回执/投影（Focus #1）

#### C-01 [P0] `PLAY_RECEIPT` 在内容策略白名单缺失，语音播放回执在入站线路层 100% 死链
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/MessagingV2ContentPolicy.kt:15-16,58-61`
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/DecryptedEnvelopeContent.kt:14-18`
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/DuplicateEnvelopeRecovery.kt:45`
  - 对应发送/投影点：`domain/messaging/.../OutboxReceiptEvents.kt:23-27`、`app/.../messaging/v2/MessagingV2Outbox.kt:150-168`、`app/.../messaging/v2/MessageEventProjector.kt:142`
- **问题**：发送端 `MessagingV2Outbox.enqueuePlayReceipt()` 使用 `kind = OutboxKind.RECEIPT` + `action = MessagingV2EventAction.PLAY_RECEIPT`；目标缺失策略 `MessageEventMissingTargetPolicy.kt:48` 与投影器 `MessageEventProjector.kt:142` 也都实现了 `PLAY_RECEIPT` 分支。然而接收端解码入口 `decryptedEnvelopeContent` 与 `decideDuplicateRecovery` 均经过 `MessagingV2ContentPolicy.accepts("RECEIPT", content)`，而 `RECEIPT_ACTIONS` 仅包含 `DELIVERY_RECEIPT` 和 `READ_RECEIPT`，**漏掉了 `PLAY_RECEIPT`**。
- **影响**：所有收到的语音播放回执信封都会在解密后被判无效（返回 `null`），进入失败/dead-letter，无法投影到 `MessagingV2ReceiptEntity.playedAt`；M06 声称的播放回执端到端永远不生效。
- **建议修法**：在 `MessagingV2ContentPolicy.RECEIPT_ACTIONS` 中加入 `MessagingV2EventAction.PLAY_RECEIPT`，并补一条 `decryptedEnvelopeContent("RECEIPT", ...)` 端到端单测。

#### C-02 [P1] V2 真实入站解码全部 `ignoreUnknownKeys = false` 且版本硬编码，前向兼容 fail-safe 未接通
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/DecryptedEnvelopeContent.kt:6`
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/DuplicateEnvelopeRecovery.kt:6`
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ServiceEnvelopeContent.kt:6`
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/MessagingV2ContentPolicy.kt:10-18,71`
  - 对照未接线实现：`domain/messaging/.../ContentPayload.kt:13,113-122`
- **问题**：三处生产入站反序列化器均硬编码 `Json { ignoreUnknownKeys = false }`；同时 `MessagingV2ContentPolicy` 限定 DATA 只接受 `version in setOf(1, 2)`、EVENT/RECEIPT/SERVICE 仅接受 `version == 1`。M01 验收引用的 `ContentEnvelope` + `decodeContentEnvelopeFailSafe` 在 `:app` 生产代码中**零引用**，真实 V2 链路传输的是 `MessagingV2Content`。
- **影响**：一旦未来新版本客户端在 `MessagingV2Content` 或 `MessageMeta` 中新增任何字段或升级 `version = 3`，旧客户端会直接反序列化失败并将消息丢弃/打入 poison 队列，破坏滚动升级兼容。
- **建议修法**：三处入站 `Json` 改为 `ignoreUnknownKeys = true`（可辅以结构化字段白名单校验），并对未来版本 DATA 设计显式降级占位而非直接拒收。

#### C-03 [P1] 已读回执入队失败的回滚逻辑无效：乐观写 `READ` 后永不重试
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatMessageStatusObservationController.kt:64-80,102-107`
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatReadWatermarkPolicy.kt:35-40`
- **问题**：在 `enqueueReadReceipt` 执行（甚至 `delay(500)`）之前，控制器第 64–70 行就已把 `uiState.messages` 中这批未读消息状态改为 `MessageStatus.READ`，第 71–80 行同时异步把 Room 里这批消息标为 `READ`（且无 `try/catch` 和二次 `sessionMayContinue` 检查）。当第 94 行 `enqueueReadReceipt` 失败进入第 102 行 `catch` 时，虽然注释（G67）试图通过 `rollbackAfterFailure(readSeenMessages, plan)` + `setLastMessagesSeen(null)` 触发下一轮重试，但 `ChatReadWatermarkPolicy.plan` 第 38 行过滤条件是 `message.status != MessageStatus.READ`——这些消息在内存和 DB 中都已经是 `READ`，下一轮永远不会被选中。
- **影响**：弱网/入队瞬时异常导致已读回执丢失后，即便后续 `uiState` 更新也永远不会重新入队。
- **建议修法**：将本地 `READ` 投影与回执水印跟踪分离（或以独立 `pendingReadReceiptMessageId` 持久化/重试），并在第 71 行 IO 协程内补齐 `sessionMayContinue` 与异常日志。

#### C-04 [P1] `ChatMessageLoadingController` 四重缺陷：分页空实现、非原子覆盖 `uiState`、兜底把 `chatId` 当 `messageId`、双次失效 SenderKey
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatMessageLoadingController.kt:93-95,126-131,148,171,175,209-213,228-232`
  - 关联：`domain/conversation/.../ChatDetailLoadCoordinator.kt:46,75`、`app/.../ChatDetailScrollEffects.kt:46`、`app/.../ChatDetailNavigationEffects.kt:51`
- **问题**：
  1. **分页被写死为空实现**（`:228-232`）：`loadOlderMessages()` 仅把 `hasMoreOlderMessages` 和 `isLoadingOlderMessages` 置为 `false`，从未查更早的历史消息。`HISTORY_PAGE_SIZE = 100` 以外的历史消息无法滚动加载，引用跳转（`ChatDetailNavigationEffects.kt:51`）翻页失效。
  2. **非原子状态覆盖**（`:148,171,175`）：在多次 `suspend` 调用后，先读 `uiState.value` 算 `plan` 再直接赋值 `uiState.value = plan.nextState`，覆盖期间并发到达的草稿、输入中、实时消息、AI 状态变更。
  3. **已读回执兜底传入错误 ID**（`:209-213`）：`historyPlan.readReceiptThroughMessageId ?: effectiveChatId`——注释写“破约时宁可少发一次回执”，实际代码却把 **`chatId` 当作 `throughMessageId`** 塞进了回执发件箱。
  4. **重复失效群 SenderKey**（`:126-131` 与 `:93-95`）：`loadChat()` 在第 129 行刚调用一次 `invalidateGroupSenderKey`，随后 `planChatLoad` 计算出相同的 `plan.shouldInvalidateSenderKey = true`，第 149 行 `applyLoadEffects` 第 94 行**紧接着再调用一次** `invalidateGroupSenderKey`。
- **影响**：长会话只能看最近 100 条；并发加载丢状态；破约时发脏回执；群成员变更打开会话时重复清空/重排群发件箱与附件。
- **建议修法**：恢复基于游标/时间戳的 Room 向前分页；改用 `uiState.update { ... }` 合并变更；`:209` 改为 `historyPlan.readReceiptThroughMessageId?.let { ... }`；删掉 `:126-131` 重复失效块，统一由 `applyLoadEffects` 执行一次。

#### C-05 [P2] `MessageTerminalStore.runAll` 吞咽 `CancellationException`
- **位置**：`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/MessageTerminalStore.kt:31-41`（生产接线：`app/.../ChatDetailDeps.kt:134-140`）
- **问题**：`runAll` 遍历多个 `suspend` 清理步骤，第 36 行 `catch (error: Exception)` 未优先重抛 `CancellationException`。若前一步已抛普通异常、后一步收到协程取消，取消会被降级为 `addSuppressed` 埋没；若第一步被取消，循环仍继续执行剩余的删缓存/删索引/删库步骤。
- **影响**：破坏协程结构化取消语义；ViewModel 销毁或账号切换取消时可能继续执行后续清理。
- **建议修法**：显式 `catch (error: CancellationException) { throw error }`（或删除清理本身应运行在 `NonCancellable` 边界内并由调用方声明）。

#### C-06 [P1] `ChatVoicePlaybackReporter`：吞咽 `CancellationException`、密聊泄露播放回执、入队失败后永不重试
- **位置**：`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatVoicePlaybackReporter.kt:25-62`
- **问题**：
  1. `:45` `catch (error: Exception)` 吞掉 `CancellationException`，只记 warning 不重抛。
  2. `:25-49` 完全未检查 `DisappearingMessagePolicy.shouldSkipReadReceipts(state.isSecretChat == true)`，与 `ChatMessageStatusObservationController.kt:83` 的密聊回执封堵不一致。
  3. `:57` 在 `markVoiceMessagePlayed` 入队成功之前就把 `messageId` 加入内存 `playedEnqueued` 集合（且即使消息当时不在 `currentState().messages` 或入队抛错也不移除）。
- **影响**：**密聊中播放语音会向对端发出 `PLAY_RECEIPT`，泄露阅读/播放侧信道**；普通聊天中首次入队失败后该条语音在当前会话生命周期内永不重报；协程取消不传播。
- **建议修法**：入口检查 `DisappearingMessagePolicy.shouldSkipReadReceipts(currentState().isSecretChat == true)`；显式重抛 `CancellationException`；仅在 `enqueuePlayReceipt` 成功后记入 `playedEnqueued`（或失败回滚）。

---

### 3.2 发送、重试、会话解析、转发与定时（Focus #2）

#### C-07 [P0] `OutboxFailurePolicy.isPermanentFailure` 误杀 `401` 与 `409 DEVICE_NOT_READY / DEVICE_IDENTITY_MISMATCH / ATTACHMENT_NOT_READY`
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/OutboxFailurePolicy.kt:14,17,51-57`
  - 消费点：`app/.../messaging/v2/OutboxFailureClassification.kt:29-34`、`app/.../messaging/v2/MessagingV2OutboxCoordinator.kt:154-174`
- **问题**：`isPermanentFailure` 将所有 `400..499`（仅排除 `408`、`429` 以及 `serverCode in {DEVICE_COVERAGE_MISMATCH, GROUP_REVISION_MISMATCH}`）一刀切判定为永久失败。`OutboxGiveUpPolicy.shouldGiveUp` 对 `permanentFailure == true` 在 **attempt = 1** 时即返回 `true`，`MessagingV2OutboxCoordinator` 立即调用 `terminalPort.failTerminal` **删除 outbox 行并将消息置为 `FAILED`**。
- **影响**：
  - 离线超过 access token 有效期（15 分钟）后重连，若刷 token 竞态或瞬时返回 **HTTP 401**，排队中的离线消息会在第一次 flush 就被永久放弃；
  - 处于 W26 设备槽位自愈/待确认窗口时，若接口返回 **409 `DEVICE_NOT_READY` / `DEVICE_IDENTITY_MISMATCH`** 或附件收尾竞态返回 **409 `ATTACHMENT_NOT_READY`**，同样会被第一次就判死刑，离线自动补发无法收敛。
- **建议修法**：将 `401`（鉴权待刷新/重登）及可恢复 409 码（`DEVICE_NOT_READY`、`DEVICE_IDENTITY_MISMATCH`、`ATTACHMENT_NOT_READY`）移出 `isPermanentFailure`；对 `401` 应暂停 flush 等待 token 刷新/重新登录后再重放，而非销毁发件箱行。

#### C-08 [P1] `ConversationCommandFacade` 幂等去重存在竞态/泄漏/每次新建失效，且主聊天发送绕过门面
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/DefaultConversationCommandFacade.kt:29-36,102-105,148-151`
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatOutgoingFacade.kt:33,50-64`
  - `app/.../MaodouchatApp.kt:187-205`、`app/.../ui/screen/chatdetail/ChatDetailDeps.kt:185-193`
- **问题**：
  1. **TOCTOU 竞态**：`send()` / `sendText()` / `sendInline()` 先查 `ConcurrentHashMap`，跨 `suspend gateway.stage()` 后才写入；两个带相同 `idempotencyKey` 的并发调用都会未命中并各自生成不同 `UUID` messageId，产出重复消息。
  2. **纯内存、无界、无账号隔离**：`idempotencyResults` / `stagedIdempotencyMap` 无容量上限、登出/换号不清理、key 不含 `ownerUserId`，且进程重启后全丢。
  3. **装配层每次新建实例**：`MaodouchatApp.kt:187-197` 将 `conversationCommandFacade` 与 `quickReplyUseCase` 定义为无缓存计算 `get()`，每次访问都 `new DefaultConversationCommandFacade(...)`，导致通知快捷回复/Widget/Worker 路径的幂等缓存**恒为空**。
  4. **主聊天页实际绕过门面**：`ChatDetailDeps.kt:192` 把 `commandFacade` 传给了 `ChatOutgoingFacade`，但 `ChatOutgoingFacade.kt:33` **从未调用它**，发送/内联/重试仍通过 `stageDurableMessage = messageGateway.stageAndEnqueue(...)` 直接旁路 `ConversationCommandFacade` 与 `ConversationCommandPrivacyPolicy`。
- **影响**：M05/M11 的跨入口幂等承诺与统一隐私准入并未真正生效；重复点击或并发通知回复仍可生成双消息。
- **建议修法**：将 `MaodouchatApp.conversationCommandFacade` 改为单例并在换号时清理；在持久化层（SQLCipher outbox/message 表）用 `(ownerUserId, idempotencyKey)` 或由 `idempotencyKey` 派生的确定性 `messageId` 实现真正跨进程幂等；将 `ChatOutgoingFacade` 收敛到 `commandFacade`。

#### C-09 [P1] `OutgoingMessageCoordinator` 在 durable 提交成功后仍可能被后续异常覆写为 `FAILED`
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/OutgoingMessageCoordinator.kt:55-73`
  - 调用方：`domain/messaging/.../ChatComposerSendController.kt:123-138,150-165`
- **问题**：
  1. 第 55–58 行 `durableOperation(...)` 成功后已设 `committed = true`，紧接着执行 `afterDurableCommit(conversation, durable)`。若 `afterDurableCommit` 抛出任何非 `CancellationException` 异常，第 66–72 行 `catch (error: Throwable)` **未判断 `if (!committed)`**，直接将消息改成 `MessageStatus.FAILED` 并调用 `persistFailedMessage(failed)` 覆写本地库，且 `ChatComposerSendController.kt:150-165` 也忽略 `result.committed` 将气泡标红。
  2. 第 70 行 `runCatching { persistFailedMessage(failed) }` 在 `suspend` 回调上使用 `runCatching`，会吞咽 `CancellationException`。
  3. 第 58 行 `afterDurableCommit`（即 `maybeForwardBotInbox`）在 第 59 行 `isOwnerSessionCurrent` 之前执行；若恰逢换号，`:127` 读到新账号 `token()` 把旧账号明文转发给 bot inbox。
- **影响**：已安全入 outbox 并即将送达的消息被错误标为 `FAILED`，诱导用户点击重发导致重复发送；换号竞态下存在跨账号 bot 转发风险。
- **建议修法**：`committed == true` 之后任何后置副作用异常必须单独捕获仅记 convergence warning，绝不得改消息状态为 `FAILED`；将 `isOwnerSessionCurrent` 移到 `afterDurableCommit` 之前；替换 `suspend` 上的 `runCatching` 以重抛 `CancellationException`。

#### C-10 [P1] `DefaultConversationForwardCoordinator` 吞咽取消、忽略 `idempotencyKey`、旧重载绕过隐私检查
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/DefaultConversationForwardCoordinator.kt:204-284,289-337`
  - 接线点：`app/.../ui/screen/chatdetail/ChatDetailDeps.kt:224-252`
- **问题**：
  1. **吞咽 `CancellationException`**（`:207`、`:253`）：`try { requireSession() } catch (e: Throwable)` 与 `try { resolveCurrentTargets(...) } catch (e: Throwable)` 均未重抛 `CancellationException`（其中 `resolveCurrentTargets` 内部在账号切换时会主动抛 `CancellationException("forward_session_changed")`）。
  2. **`ForwardRequest.idempotencyKey` 完全未使用**：全文件 408 行对 `request.idempotencyKey` **零引用**，每次调用都 `messageId()` 生成新 UUID，重复请求必然产生重复转发。
  3. **`forward(request)` 多目标与附带留言语义漏洞**：未对 `request.targetConversationIds` 去重（不同于 `forwardBatch` 第 302 行）；未检查目标会话是否 `isSecret`/PIN 锁（附件转发直接调 `attachmentIntentController.submit` 绕过 `commandFacade`）；第 269–279 行若消息转发成功而附带留言 `sendNoteResolved` 失败，整个目标会被标记为 `success = false`（与 `:326` 注释“转发已持久化，留言失败独立”矛盾）。
  4. **旧重载与接线绕过 `ForwardPolicy` 与 `commandFacade`**：`forward(target, ...)`（`:93`）和 `forwardBatch(targets, ...)`（`:289`）完全不调用 `ForwardPolicy.evaluate`；且 `ChatDetailDeps.kt:225-252` 未注入 `commandFacade`，仍走旧 `stageMessage` 路径并用 `MessageJsonPolicy.composeContentWithMeta` 拼 `<meta>`（`:140`）。
- **影响**：重复转发无去重；账号切换取消被吞并误报 `NOT_READY`；聊天页批量转发路径未经过统一的 `ForwardPolicy` 隐私/终态/PIN 锁校验。
- **建议修法**：在 `:207`/`:253` 显式重抛 `CancellationException`；基于 `request.idempotencyKey + targetId` 实现确定性去重；留言失败独立上报；统一所有入口走 `ForwardRequest` + `ForwardPolicy` + `commandFacade`。

#### C-11 [P2] 离线解析死分支、`QuickReplyCommandHandler` 竞态、`ChatInlineSendController` 并发状态错乱
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/DefaultOutgoingConversationResolver.kt:57-59,110-118`
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/QuickReplyCommandHandler.kt:27-30`
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatInlineSendController.kt:37-68,95,108,120`
- **问题**：
  1. `DefaultOutgoingConversationResolver.kt:57` 已在 `request.authToken.isBlank()` 时直接抛 `notLoggedIn`，导致 `:111` 离线回退条件 `error is IOException || request.authToken.isBlank()` 中后者永远不可达。
  2. `QuickReplyCommandHandler.kt:27-29` 先 `dedupe.isDuplicate(command)` 再 `suspend sender.send(command)` 后 `dedupe.remember(command)`，并发同内容快捷回复存在 TOCTOU 窗口。
  3. `ChatInlineSendController.sendInlineContent` 未走 `ChatSendGuard`（不检查拉黑/并发发送），多次快速发贴纸/位置并发执行时，先结束者将共享 `uiState.isSending` 置为 `false`，破坏重入锁。
- **影响**：并发快捷回复可重复发出；连续内联发送可能与文本发送互踩 `isSending`。
- **建议修法**：`QuickReplyCommandHandler` 改为原子 claim-before-send + 失败释放；`ChatInlineSendController` 改用飞行中计数或统一接入 `ChatSendGuard`。

#### C-12 [P1] `ScheduledMessageController` 同步 UI 契约导致主线程 `runBlocking` 与主线程直写 Room
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ScheduledMessageController.kt:30-186`
  - 对应后端实现：`app/.../scheduling/AndroidConversationScheduleBackend.kt:31-33,44-61`
- **问题**：`ScheduledMessageController` 所有公开方法（`refreshScheduledMessages`、`scheduleMessageAt`、`cancelScheduledMessage`、`sendScheduledNow`、`cancelAllScheduledMessages`、`rescheduleScheduledMessageAt`）均为同步非 `suspend` 方法，且 `ChatMessageLoadingController.kt:88` 与 Compose UI 回调直接在主线程调用。为迁就该同步接口，`AndroidConversationScheduleBackend.kt:31` 在每个方法内用 `runBlocking { withContext(Dispatchers.IO) { ... } }` 阻塞主线程；更严重的是 `addScheduled` 第 59 行 `scheduledMessageDao.upsertBlocking(item.toEntity())` **漏包 `onDb { ... }`**，直接在调用线程（主线程）执行同步 Room 写入。
- **影响**：打开聊天页与操作定时消息时主线程阻塞（SQLCipher IO 易触发 ANR）；新增定时消息在 Room 默认禁主线程查询配置下直接抛 `IllegalStateException` 崩溃（若开启 `allowMainThreadQueries` 则是主线程加密写盘卡顿）。
- **建议修法**：将 `ChatScheduleController` / `ConversationScheduleBackend` 升级为 `suspend` 接口，由 `ScheduledMessageController` 通过注入的 `scope.launch(ioDispatcher)` 异步调用，彻底消除 `runBlocking` 与 `upsertBlocking` 主线程调用。

---

### 3.3 Signal 密钥与设备槽位——`SignalKeyIdentityAudit` 配合核查（Focus #3）

#### C-13 [P0] W26 吊销/换槽自愈策略双端契约错配：`DEVICE_SESSION_CONFLICT` 死循环清库 + 重试次数大于服务端吊销阈值
- **位置**：
  - 服务端：`server/.../repository/SignalKeyPackageUploading.kt:58-81`、`server/.../repository/SignalKeyIdentityAudit.kt:43-82`、`server/.../service/IdentitySecurityEventPolicy.kt:19`
  - 客户端策略与协调器：`core/crypto/.../SignalDeviceIdRecoveryPolicy.kt:45-98`、`core/crypto/.../SignalProtocolConstants.kt:26`、`app/.../crypto/SignalDeviceIdCoordinator.kt:96-164,260-280`
- **问题**：对比 W26（commit `d31a402a2`）双端代码，发现三处确证错配：
  1. **`DEVICE_SESSION_CONFLICT` 换槽必然失败**：服务端在 `SignalKeyPackageUploading.kt:58-61` 仅在 `DEVICE_IDENTITY_MISMATCH` 分支（`:74-81`）调用 `recordIdentityMismatchAndEscalateSessionInTx` 释放 `auth_sessions.signal_device_id = null`；当命中 `boundDeviceId != null && boundDeviceId != deviceId`（`:59`）或 `revokedAt != null`（`:55`）返回 `DEVICE_SESSION_CONFLICT` 时，**服务端并不释放槽位绑定**。但客户端 W26 把 `DEVICE_SESSION_CONFLICT_CODE` 加入了 `SLOT_REALLOCATABLE_CODES`（`SignalDeviceIdRecoveryPolicy.kt:61`），收到冲突后 `SignalDeviceIdCoordinator` 反而分配一个**新的随机槽位 `Y`**（必然 `Y != boundDeviceId`，因为 `occupiedDeviceIds` 已排除 `boundDeviceId`），再去上传必然再次撞上 `boundDeviceId != Y` 返回 `DEVICE_SESSION_CONFLICT`。
  2. **`shouldRetryMigrationCandidate` 漏掉 `DEVICE_SESSION_CONFLICT_CODE`**：`SignalDeviceIdRecoveryPolicy.kt:89-97` 的白名单仅为 `setOf(DEVICE_ID_CONFLICT_CODE, DEVICE_IDENTITY_MISMATCH_CODE)`。进入第 2 次尝试（`migrationStarted == true`）收到 `DEVICE_SESSION_CONFLICT` 时直接返回 `false`，协调器第 142 行立刻包装为 `IdentityRecoveryFailedException` → `invalidatesLocalCrypto = true` 触发清库；且此前第 152 行 `switchLocalDeviceIdForRecovery` 已经改写并持久化了本地 `localDeviceId = Y` 与 `deviceIdMigrationPending = true`、标记全部会话需重建。
  3. **客户端重试预算（4 次）超出服务端吊销阈值（3 次）**：`MAX_DEVICE_ID_ALLOCATION_ATTEMPTS = 4`（`SignalProtocolConstants.kt:26`），而服务端 `MAX_CONSECUTIVE_IDENTITY_MISMATCHES = 3`（`IdentitySecurityEventPolicy.kt:19`）。若因并发抢槽或 `fetchOccupiedDeviceIds` 快照陈旧导致连续 3 次撞上 `DEVICE_IDENTITY_MISMATCH`（attempt 0/1/2），第 3 次时服务端 `SignalKeyIdentityAudit.kt:63-74` 已直接吊销 `AuthSessions` 及全部 `RefreshTokens`；客户端 attempt 3 继续拿已吊销会话重传，撞上 `SESSION_CONFLICT` 后触发清库且进入 401。
- **影响**：一旦触发 `DEVICE_SESSION_CONFLICT`（或连续 3 次 `DEVICE_IDENTITY_MISMATCH`），W26 设计的“不吊销/不清库换槽自愈”失效，仍会退化为清库或 401 风暴。
- **建议修法**：
  - 服务端将 `revokedAt != null` 与 `boundDeviceId != deviceId` 拆分为明确错误码（前者应回 `401 SESSION_REVOKED`，后者若允许同会话重绑需先安全校验证据或告知客户端绑定的 `boundDeviceId`，不可盲换随机槽）；
  - 客户端禁止在 `DEVICE_SESSION_CONFLICT` 时随机换新槽覆盖本地持久化 `localDeviceId`；
  - 将客户端身份不匹配换槽上限收紧至 `< MAX_CONSECUTIVE_IDENTITY_MISMATCHES`（或每次重试重新拉取 `occupiedDeviceIds`），避免由单次 bootstrap 循环亲自打爆 3 次吊销阈值。

#### C-14 [P2] `IdentityVerificationController.verifyAllDevices` 漏同步已核验指纹且无并发刷新取消
- **位置**：`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/IdentityVerificationController.kt:32-107,155-186`
- **问题**：对比单设备 `verifyAndTrustIdentity`（`:143-148`，会 `refreshIdentitySafetyState(contactId)?.join()` 并在 `deviceVerifyEnabled()` 时调用 `markFingerprintVerified(fp)`），一键验证 `verifyAllDevices`（`:183-184`）既未 `.join()` 也**完全漏掉 `markFingerprintVerified`**，且部分设备成功、部分失败时不刷新 UI；另外 `refreshIdentitySafetyState` 未取消前一次在途 `Job`，快速连点会产生响应乱序覆写。
- **影响**：开启设备核验开关（`dvz`）后，使用“一键验证所有设备”无法同步本地已核验指纹，下次进入仍触发未核验提示。
- **建议修法**：`verifyAllDevices` 复用刷新后同步指纹逻辑并在有任意设备成功时刷新 UI；控制器持有并取消上一次 `refreshJob`。

---

### 3.4 附件加解密与传输状态机（Focus #4）

#### C-15 [P1] `EncryptedAttachmentCrypto.isValidCachedPlaintext` 复用 `ThreadLocal<MessageDigest>` 漏调 `reset()`
- **位置**：`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/EncryptedAttachmentCrypto.kt:24-29,183-197`
- **问题**：文件顶部第 24–25 行明确写明不变量：“`MessageDigest` 非线程安全，`ThreadLocal` 每线程各备一个；异常路径走不到 `digest()`，所以每次取用前先 `reset`，否则残留状态会污染下一次计算。” `encryptToTarget`（`:60-61`）和 `decrypt`（`:145-146`）都调用了 `.reset()`，但 `isValidCachedPlaintext`（`:186`）直接 `val digest = plainSha256Digest.get()` **漏掉了 `.reset()`**。
- **影响**：若同一 IO 线程此前在加解密或缓存校验途中因 `IOException` / `CancellationException` 中断（未执行到 `.digest()`），残留字节会污染下一次 `isValidCachedPlaintext` 的 SHA-256 结果，把完好的本地缓存误判为损坏并反复重下/重解。
- **建议修法**：第 186 行改为 `val digest = plainSha256Digest.get().also { it.reset() }`。

#### C-16 [P1] `AttachmentTransferStateMachine` 转移表缺失且在生产代码完全未接入
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/AttachmentTransfer.kt:12-24`
  - 对照：`domain/messaging/.../AttachmentWorkerPolicy.kt:21-27`、`app/.../attachment/TransferRepository.kt:40-49`
- **问题**：
  1. `canTransition` 禁止 `FAILED -> CANCELLED`（用户无法取消失败任务），且 `FAILED` 只允许回 `PREPARING`、不允许直转 `FINALIZING`（与 `AttachmentWorkerPolicy.kt:21-27`“上传已完成时 `FAILED`/`PAUSED` 跳过上传直接 `PROMOTE_AND_FINALIZE`”矛盾）。
  2. 全仓 grep 证明 `AttachmentTransferStateMachine` **仅在单测中被调用**，`RoomTransferRepository.updateStatus`（`TransferRepository.kt:40-49`）未调用 `canTransition` 做守卫。
- **影响**：状态机契约与真实 Worker/Repository 行为漂移，非法状态跃迁（如终态被覆盖）无代码门禁拦截。
- **建议修法**：补齐 `FAILED -> CANCELLED` 及已完成上传时的 `FAILED/PAUSED -> FINALIZING` 合法转移，并在 `RoomTransferRepository.updateStatus`（及 `AttachmentTransferCoordinator`）接入统一校验。

#### C-17 [P1] `ChatFileTransferController.cancelFileTransfer` 存在离页中断、未查取消结果即删消息、权限泄漏与 `chatId` 错绑
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatFileTransferController.kt:144-179,180-193`
  - 接线点：`app/.../ui/screen/chatdetail/ChatDetailDeps.kt:788-789`
- **问题**：
  1. **取消结果未检查即删消息**（`:164-178`）：先读 UI 缓存态 `fileTransferStates[messageId]` 跳过 `READY/SENDING`，再切协程调用 `attachmentIntentController.cancel(messageId)` 后**不判断返回 Boolean**就直接 `deleteMessage(messageId)`。若检查与取消之间 Worker 已切入 `READY/SENDING`，`cancel()` 返回 `false` 且服务端仍会收到附件消息，但本地消息行已被删除。
  2. **协程作用域与调度器错配**：非准备态取消挂在 `scope`（`viewModelScope`，`:174`），用户点取消后立即返回列表会中断 `cancel()` 与 `deleteMessage()`；准备态取消挂在 `applicationScope`（`:156`）却**未指定 `ioDispatcher`**，且无条件重置全局 `isSending = false`（`:153`）。
  3. **URI 权限泄漏**：非准备态取消（`:174-178`）漏调 `releasePersistableReadPermission`。
  4. **批量重试/取消错用 `chatId`**（`ChatDetailDeps.kt:788-789`）：`ChatFileTransferController` 传入了 `activeChatId()`，但接线 lambda 忽略入参 `_` 硬编码 `host.chatId`（新建直聊首条消息前 `host.chatId` 为空）。
- **影响**：取消竞态可导致“对端收到附件但本端时间线无记录”；离页后取消任务半途中断；新建直聊批量重试/取消无效。
- **建议修法**：统一挂 `applicationScope + ioDispatcher`；仅当 `attachmentIntentController.cancel(messageId)` 返回 `true`（或确认终态）才删本地消息并释放 URI 权限；接线层改为使用传入的 `chatId`。

#### C-18 [P2] `AttachmentSendAfterUploadPolicy.isRetryable` 遗漏 HTTP `408` 与 `401`
- **位置**：`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/AttachmentSendAfterUploadPolicy.kt:35-43`
- **问题**：附件上传完成后的 finalize 失败重试判定只认 `429`、`>= 500`、`NETWORK/TIMEOUT` 和 `409 attachment not ready`，漏掉了 `408 Request Timeout` 与 `401`（鉴权刷新竞态），导致与 `OutboxFailurePolicy` 分类不一致。
- **影响**：附件上传 100% 完成后若 finalize 遭遇网关 `408` 或瞬时 `401`，直接被 `decideFinalizeFailure` 归为 `Failed` 而不走 Worker 自动重试。
- **建议修法**：在 `isRetryable` 中纳入 `statusCode == 408`（并对 `401` 做刷新后重试策略对齐）。

---

### 3.5 AI 收件箱、流式与模型调用守卫（Focus #5）

#### C-19 [P0] 第 27 轮流式改造尚未合入 `main`；且 Anthropic / OpenAI Responses 协议无工具流式在两分支均 100% 失败
- **位置**：
  - 当前 `main`：`OpenAiCompatChatClient.kt:28,45-58`、`AgentSessionEngine.kt:45-50`、`AgentChatStreamPolicy.kt:7-8`、`LocalAiChatCompletionsCodec.kt:25,32`、`LocalAiAnthropicEncode.kt:20`、`LocalAiResponsesEncode.kt:18`、`LocalAiSseCodec.kt:9-54`
  - 未合入分支对照：`origin/md-ai-loop-r16-ai-inbox`（commit `32a2285ca`，PR #2481）
- **核查结论（分两层）**：
  1. **当前 `main`（`0f59d95e4`）**：第 27 轮提交 `32a2285ca`（撤销第 26 轮双请求、改真流式 SSE + `tool_calls` 拼接）**尚未合入 `main`**。当前 `main` 上：
     - `OpenAiCompatChatClient.kt:45` 仍先 `response.body?.string()` 读完整个响应再调用 `parseSseChat`（**假流式**）；
     - `AgentSessionEngine.kt:49` 恒传 `onDelta = null`，且 `AgentChatStreamPolicy.kt:8` 要求 `tools.isNullOrEmpty()`，所以 Agent 会话在 `main` 上从未真正流式，单轮无工具调用时确实只调 1 次模型（因为第 26 轮双请求也未合入 `main`），但首字延迟等于整段生成时间。
  2. **跨分支共有的确证缺陷（`main` 与 `32a2285ca` 均存在）**：当用户配置 `ANTHROPIC_MESSAGES` 或 `OPENAI_RESPONSES` 协议且开启 `provider.stream = true`，执行无工具流式文本任务（草稿改写、回复建议、摘要等）时：
     - `LocalAiAnthropicEncode.kt:20` 与 `LocalAiResponsesEncode.kt:18` 均发出 `"stream": true`；
     - 响应进入 `OpenAiCompatChatClient.kt:51-58` → `LocalAiSseCodec.parseSseChat`（`32a2285ca` 为 `SseChatAccumulator.acceptLine`）；
     - `LocalAiSseCodec.kt:19-40` **只解析 OpenAI Chat Completions 的 `choices[0].delta.{content,reasoning_content}`**（以及无效的 `delta[0].text.text` / `delta.text[0].text` 兜底），完全不认 Anthropic 的 `{"type":"content_block_delta","delta":{"type":"text_delta","text":"..."}}`（`delta.text` 是字符串）和 OpenAI Responses 的 `{"type":"response.output_text.delta","delta":"..."}`（`delta` 是字符串）；
     - 结果必然返回 `LocalAiCompletion.Error("empty stream")`，接着回落 `parseByProtocol(provider.protocol, payload)` 尝试把整段多行 SSE `event: ...\ndata: ...` 当单个 JSON 解析，再次失败。
- **影响**：所有配置 Anthropic 或 OpenAI Responses 协议且开启流式的用户，其改写/摘要/回复流式功能 100% 报错不可用；同时第 27 轮单请求真流式守卫目前仅停留在未合并 PR #2481，未保护 `main`。
- **建议修法**：按协议分派 SSE 行解析器（分别支持 Chat Completions、Anthropic `content_block_delta`、Responses `response.output_text.delta`），或在该两种协议未实现真 SSE 解析前于 `AgentChatStreamPolicy.shouldStream` 直接返回 `false`；完成 PR #2481 合入。

#### C-20 [P1] AI HTTP 客户端阻塞 `execute()` 未挂接 `Call.cancel()`，协程取消无法中止在途请求
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/OpenAiCompatChatClient.kt:43-45`
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/OpenAiCompatVisionClient.kt:48-50`
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/OpenAiCompatAudioClient.kt:44-46`
- **问题**：三处均在 `withContext(Dispatchers.IO)` 中直接调用同步阻塞的 `newCall(...).execute()`，仅在拿到响应后才 `ensureActive()`。协程被用户取消（点停止生成/切换会话/离页）时，OkHttp `Call.cancel()` 从未被触发。
- **影响**：在慢速/流式模型响应期间点击取消，底层 TCP 连接与 IO 线程会持续阻塞直到 `readTimeout`（最长数十秒）且继续产生上游模型 token 费用。
- **建议修法**：封装统一的 `Call.awaitCancellable()`（`suspendCancellableCoroutine` + `invokeOnCancellation { call.cancel() }`，或协程取消回调触发 `call.cancel()`）。

#### C-21 [P2] `ChatAiOperationsController` 两处空 `catch`；`AgentSessionEngine` 多工具命中审批时丢失同轮前序结果
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatAiOperationsController.kt:74-85`
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/AgentSessionEngine.kt:70-122`
- **问题**：
  1. `ChatAiOperationsController.kt:78,84`（线索核实）：90 天过期摘要与已完成任务清理均已正确重抛 `CancellationException`（`:76,82`），但非取消异常被完全空 `catch (_: Exception) {}` 吞掉，无任何日志；若 Room/SQLCipher 出现表损坏或迁移异常会被彻底掩盖。
  2. `AgentSessionEngine.kt:70-98`：若模型单轮返回多个 `tool_calls`（如先读会话再发消息），前面 `Approval.ALLOW` 工具已执行并写入局部 `working`，遇到后续 `Approval.NEED_USER` 时立即 `emit(NeedsApproval)` + `return@flow`，既未落盘同轮已完成工具的结果，也丢弃了审批项之后的其余工具调用。
- **影响**：清理失败不可观测；多工具混排审批恢复后上下文断裂或工具漏执行。
- **建议修法**：为 `ChatAiOperationsController` 注入 `logWarning` 记录清理失败；`AgentSessionEngine` 在返回 `NeedsApproval` 时携带本轮已产生的 `assistant` + `tool` 消息及剩余队列，或在审批策略中明确单轮遇到 `NEED_USER` 的状态持久化。

---

### 3.6 阅后即焚、密聊隐私与协程/Flow 并发（Focus #6）

#### C-22 [P0] `ConversationPrivacyPolicy.allows` 对 `EXPORT / FORWARD / AI / SCREENSHOT / NOTIFICATION_PREVIEW` 均漏判 PIN 锁
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ConversationPrivacy.kt:16-25`
  - 直接受影响调用点：`domain/messaging/.../ChatExportController.kt:62-70,129-136`
- **问题**：
  ```kotlin
  fun allows(caps: ConversationPrivacyCapabilities, action: PrivacyAction): Boolean = when (action) {
      PrivacyAction.SEARCH -> !caps.isSecretChat && !caps.isLocked
      PrivacyAction.FORWARD,
      PrivacyAction.EXPORT,
      PrivacyAction.AI,
      PrivacyAction.SCREENSHOT,
      PrivacyAction.NOTIFICATION_PREVIEW -> !caps.isSecretChat
  }
  ```
  仅 `SEARCH` 检查了 `!caps.isLocked`，其余 5 类敏感动作（包含导出、转发、AI、通知预览）**完全忽略 `caps.isLocked`**！此外 `ChatExportController.kt:63-66,130-133` 在 `secretChatCapabilities(chat.id)` 返回 `null` 时回退到 `isLocked = false`（fail-open）。
- **影响**：PIN 锁定会话的统一能力策略存在越权缺口：直接依赖 `ConversationPrivacyPolicy.allows(caps, EXPORT/FORWARD/AI/NOTIFICATION_PREVIEW)` 的路径不会拦住未解锁的 PIN 会话（违背 M10 清单承诺与 `feature-inventory.md` PIN 锁契约）。
- **建议修法**：按动作逐一明确 `isLocked` 约束——`SEARCH` / `EXPORT` / `FORWARD` / `AI` / `NOTIFICATION_PREVIEW` 在 `caps.isLocked == true` 时一律返回 `false`；`ChatExportController` 在 capabilities 缺失时改为 fail-closed（`isLocked = true`）。

#### C-23 [P1] `TypingPresenceStore` 三重并发缺陷：重复 `start()` 泄漏收集器、定时器竞态误清活跃状态、群聊停打误杀他人
- **位置**：`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/TypingPresenceStore.kt:30-41,75-97`
- **问题**：
  1. `start()`（`:30-41`）直接 `scope.launch { dispatcher.typingEvents.collect { ... } }`，不保存也不取消旧 `Job`，重复调用会在进程级单例上叠加永久收集器。
  2. `expire(chatId)`（`:92-97`）不像 `RemoteTypingCoordinator.kt:53-62` 那样校验 generation/job 引用：若旧定时器刚过 `delay()` 正等待进入 `synchronized(lock)`，新事件进入 `renew()` 覆盖了 `expiryJobs[chatId]`，随后旧定时器进锁无条件 `expiryJobs.remove(chatId)` 与 `_typingByChat.value - chatId`，把新的活跃输入态瞬间清掉。
  3. `stop(chatId)`（`:86-90`）不比对 `userId`：群聊中 A、B 同时输入，A 停止输入会直接清掉当前显示的 B 的输入态。
- **影响**：会话列表“正在输入”闪烁丢失；长生命周期进程下重复启动造成事件重复处理。
- **建议修法**：单实例维护 `collectorJob` 并在重启前 cancel；为每条 `chatId` 定时器引入 generation/Job 身份校验；`stop(chatId, userId)` 仅在当前输入者匹配（或改为按 `(chatId, userId)` 集合维护）时移除。

#### C-24 [P1] `ChatExportController` 将 DB 异常伪装成“无消息”、漏做账号切换门禁、提示状态字段错位
- **位置**：`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatExportController.kt:58,68,76-87,88-110,161-163`
- **问题**：
  1. `:76-87` 读取近期消息时 `catch (_: Exception) { emptyList() }`，紧接着 `if (recent.isEmpty())` 提示 `EXPORT_EMPTY`（没有可导出消息），把 SQLCipher/Room 读取故障伪装成空会话。
  2. `exportChatHistory()`（`:54-112`）与同类的 `exportChatAsJson()`（`:123`）不同，全程**从未调用 `sessionMayContinue(ownerId)`**；若在 `getRecentMessages` 或 `writeExportFile` 挂起期间发生登出/换号，仍会继续写出并弹出系统分享旧账号的明文导出文件。
  3. `exportChatHistory()` 把提示写入 `uiState.infoMessage`，而本类的 `clearExportInfo()`（`:162`）清除的是 `uiState.exportInfoMessage`（两字段错位，虽 `infoMessage` 另有清除效果，但 `exportInfoMessage` 成为死字段）。
- **影响**：存储异常误导用户；登出/换号竞态下可能泄漏上一账号聊天明文文件。
- **建议修法**：DB 读取异常显式落 `EXPORT_FAILED`；在读库前、写文件前、分享前补齐 `sessionMayContinue(ownerId)` 校验（失败时删除临时导出文件）；统一提示字段。

#### C-25 [P2] `ChatRealtimeController` 直出服务端原始错误文案且串行阻塞事件流；`ChatSessionTeardownController` 仍捕获 `this` 且草稿落盘无异常兜底
- **位置**：
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatRealtimeController.kt:128-204,193-201`
  - `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatSessionTeardownController.kt:68-82,95-117`
- **问题**：
  1. `ChatRealtimeController.kt:198-200` 将 `WebSocketEvent.ServerError.message.take(120)` 原文直接赋给用户可见 `groupEncryptionWarning`，绕过全仓错误文案本地化/消毒规范（可能向英文界面直出服务端中文或内部错误描述）。
  2. `ChatRealtimeController.kt:128-204` 在单个 `realtime.events.collect` 中直接挂起等待 `onGroupRevisionChanged(event)`（含网络 `refreshMyMemberRole`、清理 IO 与 SenderKey 失效），期间会阻塞同一流上所有 `UserTyping`、`UserOnline`、`Connected/Disconnected` 事件。
  3. `ChatSessionTeardownController.kt:68-70` 注释明确为防 ViewModel 泄漏到 `applicationScope` 而提取局部变量 `val doPersist = persistDraft`，但同协程体 `:75` 仍捕获了成员 `sessionMayContinue`，`:99-114` 仍捕获了 `sessionToken`/`sessionUserId`/`enqueueReadReceipt`/`logWarning`（均间接持有 `ChatDetailViewModel`）；且 `persistDraftOnClear`（`:72-81`）缺少 `try/catch`，若登出清理瞬间 Room 关闭抛错将直接打到 `applicationScope`。
- **影响**：错误文案泄漏；群变更瞬间实时状态卡顿；离页收尾存在短暂 ViewModel 持有与未捕获异常风险。
- **建议修法**：`ServerError` 走稳定 `code` 映射到本地化文案；`onGroupRevisionChanged` 单独 `scope.launch` 避免阻塞事件收集循环；`ChatSessionTeardownController` 全部提取所需端口到局部变量并为 `persistDraftOnClear` 补 `try/catch`。

---

## 4. 疑似清单（需运行或真机验证）

| 编号 | 位置 | 疑似问题 | 需要的验证手段 |
| --- | --- | --- | --- |
| **S-01** | `MessagePersistencePolicy.kt:99,109` | `isReadablePlaintextForPersistence` 仍把所有 `"eyJ"` / `"MD:"` / `"SK:"` 前缀当作 wire 密文（尽管同文件 `:101-103` 注释已意识到用户可能发合法 JSON）。若用户发送 JWT token（`eyJ...`）或以 `MD:`/`SK:` 开头的文本，在 Room 并发 merge 时可能被另一份快照覆盖。 | 构造双端发送以 `eyJ...` 开头的文本消息，并在投递/编辑/回执同步时观察 Room merge 后正文是否保留。 |
| **S-02** | `MessagePersistencePolicy.kt:132-139` | `mergeDeliveryStatusForPersistence(FAILED, DELIVERED/READ)` 返回 `FAILED`（只允许 `FAILED -> SENDING/SENT`）。若发件箱在 ACK 丢失/重试边缘已成功送达服务端、本地因竞态标了 `FAILED`，随后收到对端 `DELIVERED`/`READ` 回执时，消息状态可能永远停在 `FAILED`。 | 注入 ACK 丢失 + 对端回执先到的故障测试，验证 `MessageReceiptProjector` 更新状态路径是否经过 `mergeDeliveryStatusForPersistence` 及最终 UI 状态。 |
| **S-03** | `SenderKeyRetryTaskQueue.kt:23-28,53` | 群 SenderKey 重试耗尽后写入 `nextAttemptAt = Long.MAX_VALUE`；后续同 epoch 再次 `enqueueLocked` 时执行 `maxOf(existing.nextAttemptAt, now + delayMs)`，仍为 `Long.MAX_VALUE`。若设备长时间断网导致 8 次耗尽，网络恢复后且群成员未变（epoch 不递增）时，可能永久不再补发 SenderKey。 | 在离线 8 次重试耗尽后恢复网络（不改群成员），触发群发送/前后台切换，验证 `SenderKeyRetryManager` 是否有额外重置路径解除 `Long.MAX_VALUE`。 |
| **S-04** | `ChatMessageLoadingController.kt:113-114,132,217` | `loadChat()` 在 `viewModelScope`（Main）直接调用 `getChatById`、`fetchChatById`、`cacheChats`、`refreshPinnedMessages`（仅消息历史加载块 `:180` 包了 `withContext(Dispatchers.IO)`）。虽然 Room suspend DAO 与 OkHttp 异步调用通常会切线程，但若任一回调内存在同步解码/偏好读写或阻塞操作会触发主线程卡顿。 | 在 Debug 包开启 Android `StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog()` 打开大群聊天页与切换会话验证。 |
| **S-05** | `ChatDateDisplay.kt:39-69` | `dateTimeFormatCache` / `monthDayTimeFormatCache` / `mediumDateFormatCache` 用 `ThreadLocal<MutableMap<Locale, DateFormat>>` 永久缓存 `SimpleDateFormat` 实例，未把 `TimeZone.getDefault()` 纳入缓存键。应用存活期间用户切换系统时区后，气泡外日期/定时提示可能继续按旧时区格式化。 | 进程保活下通过 `adb shell service call alarm` 或系统设置切换设备时区，观察聊天日期分隔与定时提示时间是否更新。 |
| **S-06** | `origin/md-ai-loop-r16-ai-inbox`（`32a2285ca`）`AgentSessionEngine.kt:100-101` & `LocalAiSseCodec.kt` | 第 27 轮 PR #2481 合入后：① `rewrite_text` 工具分支仍会在单轮内触发第二次 `complete(...)`（属工具内生模型调用，需产品确认是否符合“一次提问一次模型调用”口径）；② 真实第三方 OpenAI 兼容网关的流式 `tool_calls` chunk 变体（如省略 `index`、先发空 `arguments`、或 `finish_reason` 后附带 `usage` chunk）需联调实测。 | 合入 PR #2481 后针对 OpenAI / DeepSeek / OpenRouter / 本地 Ollama 四类真实网关跑流式文本 + 流式工具调用冒烟。 |

---

## 5. 取舍清单（有意为之，不列为缺陷）

| 位置 | 代码行为 | 为何属于有意取舍 |
| --- | --- | --- |
| `MessagingV2ContentPolicy.kt:29,31` | 对 `content.attributes[...]` 使用两处 `!!` | 紧邻前一行已有 `?.isNotBlank() == true` 且 `attributes` 为不可变 `Map<String, String>`；仅建议顺手改为局部变量判空以清零模块 `!!`，不构成实际崩溃缺陷。 |
| `ChatSendGuard.kt:37-41` | `canMentionEveryone` 在 `myRole == null` 时 fail-open | 注释明确说明为防止刚进群的管理员在成员列表未刷新前被误拦，且服务端仍做权威角色校验。 |
| `OutboxGiveUpPolicy.kt:73` | `DEVICE_COVERAGE_MISMATCH` 永不因次数放弃，8 次后转 15 分钟长退避 | 专用于对端尚未注册 CONFIRMED 设备的自愈等待（W83），保证对端一注册即可自动送达。 |
| `DisappearingMessagePolicy.kt:63-67` | 密聊 `shouldArmOnVisible = true`、`shouldSkipReadReceipts = true` | 钉钉式密聊设计边界：可见即起算 30s 销毁、刻意压制已读回执以防已读侧信道。 |
| `ChatMessagePreviewController.kt:90-103` | `allowsSearchIndex` 拒绝时跳过全文索引 | 密聊明文不进入本地搜索索引，避免被全局搜索暴露。 |

---

## 6. 与 `docs/full-project-refactor-checklist.md` §6（M01–M11）对照

| 条目 | 清单状态 | 实际代码现状 | 差异判定 |
| --- | --- | --- | --- |
| **M01 消息内容协议与模型** | `[x]` | `ContentPayloadCodec` 已支持 v2 结构化 `metadata`，但：① `MessageJsonPolicy.composeContentWithMeta` 仍被 20+ 生产写路径调用（`ChatComposerSendController.kt:79`、`ChatMessageMutationController.kt:148`、`DefaultConversationForwardCoordinator.kt:140`、`AttachmentFinalizeContent.kt:6` 等），**`<meta>` 并未真正停写**；② `ContentEnvelope` + `decodeContentEnvelopeFailSafe` 在 `:app` 生产代码零引用；③ 真实入站解码器 `DecryptedEnvelopeContent`/`DuplicateEnvelopeRecovery`/`ServiceEnvelopeContent` 全是 `ignoreUnknownKeys = false`（C-02）。 | **勾了未完全做完**（需回退为 `[~]` 或补齐停写与前向兼容） |
| **M02 Messaging V2 客户端运行时** | `[~]` | 出入箱、claim、projector、stale recovery、dead-letter 观测流均已就位；手动 repair/dead-letter UI 入口确实尚未补全；另存在 C-01（`PLAY_RECEIPT` 拦截）与 C-07（`401`/`409` 误判永久失败）。 | **标注 `[~]` 基本准确**（需补记 C-01 / C-07 阻塞） |
| **M03 Signal 直接会话与设备密码学** | `[x]` | 8 个领域服务拆解与 `SignalProtocol` 薄门面均已落地；但 W26 换槽自愈存在双端契约错配（C-13：`DEVICE_SESSION_CONFLICT` 换随机槽必败且漏白名单、重试 4 次 > 吊销阈值 3 次）。 | **主重构已完成，但 Gate 存在回归缺口**（C-13、C-14） |
| **M04 群 Sender Key 与离线群聊** | `[x]` | 群 SenderKey 与在线状态解耦、epoch 失效旧密文已落实；仅存在 `ChatMessageLoadingController` 加载时双次调用 `invalidateGroupSenderKey`（C-04）与长离线耗尽后同 epoch 恢复存疑（S-03）。 | **基本名实相符**（1 处重复调用待清） |
| **M05 普通发送、重试与会话解析** | `[x]` | `DefaultConversationCommandFacade` 与 `DefaultOutgoingConversationResolver` 已实现，但：① 聊天主发送/内联/重试仍经 `ChatOutgoingFacade -> messageGateway.stageAndEnqueue` **绕过 `commandFacade`**（`ChatOutgoingFacade.kt:33` 未使用注入字段）；② 幂等表纯内存且 `MaodouchatApp.kt:187` 每次新建实例（C-08）；③ `OutgoingMessageCoordinator` 后置异常会把已提交消息标 `FAILED`（C-09）。 | **勾了未真正收敛**（唯一入口与幂等键未闭环） |
| **M06 编辑、撤回、删除、回应、回执与消息状态** | `[x]` | 终态墓碑与 `MessagingV2MutationFacade` 已接入；但：① `PLAY_RECEIPT` 被 `MessagingV2ContentPolicy` 100% 拒收（C-01）；② 已读回执失败回滚因已改 `READ` 失效（C-03）；③ `MessageTerminalStore.runAll` 与 `ChatVoicePlaybackReporter` 吞咽 `CancellationException`（C-05、C-06）。 | **勾了存在死链与回归**（播放回执线上不可达） |
| **M07 附件、媒体上传与下载** | `[x]` | `AttachmentIntentController` / `PreparationService` / `TransferRepository` 已落地；但：`AttachmentTransferStateMachine` 转移表缺失且生产零调用（C-16）；`EncryptedAttachmentCrypto.isValidCachedPlaintext` 漏 `reset()`（C-15）；`ChatFileTransferController.cancelFileTransfer` 有竞态与作用域问题（C-17）。 | **主链路已落地，状态机门禁与取消竞态未闭环** |
| **M08 转发** | `[x]` | `DefaultConversationForwardCoordinator` 已承接，但：① `ForwardRequest.idempotencyKey` **完全未实现**；② `ChatDetailDeps.kt:225-252` 未注入 `commandFacade` 且旧重载绕过 `ForwardPolicy`；③ 两处 `catch (Throwable)` 吞咽 `CancellationException`（C-10）。 | **勾了未完全做完**（幂等键与唯一入口落空） |
| **M09 定时发送、重复任务与提醒** | `[x]` | Room 表、两阶段 `send-now`、DST 计算均已落地；但 `ScheduledMessageController` 同步接口导致主线程 `runBlocking` 且 `AndroidConversationScheduleBackend.kt:59` `addScheduled` 漏包 `onDb` 主线程直写 Room（C-12）。 | **主功能已做，存在主线程 IO 回归** |
| **M10 阅后即焚、密聊与本地隐私** | `[x]` | 密聊主状态机已接入，但核心策略 `ConversationPrivacyPolicy.allows`（`ConversationPrivacy.kt:17-24`）**仅对 `SEARCH` 检查了 `!caps.isLocked`**，对 `EXPORT`/`FORWARD`/`AI`/`NOTIFICATION_PREVIEW` 全部放行 PIN 锁会话；且 `ChatVoicePlaybackReporter` 未拦截密聊播放回执（C-06、C-22）。 | **勾了存在 P0 隐私缺口**（PIN 锁能力矩阵未落实） |
| **M11 快捷回复、Widget 与系统通知动作** | `[x]` | `QuickReplyUseCase` 与 `QuickReplyCommandHandler` 已落地，但 `MaodouchatApp.kt:187-205` 每次访问都新建 `DefaultConversationCommandFacade` 与 `DefaultQuickReplyUseCase`（幂等缓存归零，C-08），且 `QuickReplyCommandHandler.kt:27-29` 存在 TOCTOU 竞态（C-11）。 | **勾了但幂等去重未真正生效** |

> 注：清单中没有「实际已做完全闭环却完全未勾」的条目；相反，M01、M05、M06、M08、M10、M11 均存在**已勾 `[x]` 但关键不变量未闭环或存在 P0 缺口**的情况。

---

## 7. 这个模块最该先修的 3 件事

1. **优先修复 3 处 P0 门禁与协议缺口（止血、低改动高收益）**：
   - 在 `MessagingV2ContentPolicy.kt:58-61` 补入 `PLAY_RECEIPT`，并将三处入站 `Json`（`DecryptedEnvelopeContent`、`DuplicateEnvelopeRecovery`、`ServiceEnvelopeContent`）改为 `ignoreUnknownKeys = true`（C-01、C-02）；
   - 在 `ConversationPrivacyPolicy.allows`（`ConversationPrivacy.kt:17-24`）补齐 `isLocked` 对 `EXPORT`/`FORWARD`/`AI`/`NOTIFICATION_PREVIEW` 的拦截、`ChatExportController` 改为 fail-closed 并补 `sessionMayContinue`、在 `ChatVoicePlaybackReporter` 拦截密聊回执（C-22、C-24、C-06）；
   - 在 `OutboxFailurePolicy.kt:51-57`（及 `AttachmentSendAfterUploadPolicy.kt:35-43`）将 `401`、`408` 及可恢复 409（`DEVICE_NOT_READY`、`DEVICE_IDENTITY_MISMATCH`、`ATTACHMENT_NOT_READY`）移出永久放弃判定，防止离线恢复或设备自愈瞬间直接删光发件箱（C-07、C-18）。

2. **收口 W26 设备槽位自愈的双端契约（根除 401 风暴复发隐患）**：
   - 服务端区分 `revokedAt != null`（401）与 `boundDeviceId != deviceId`（槽位漂移），不再返回模糊的 `DEVICE_SESSION_CONFLICT`；
   - 客户端修正 `SignalDeviceIdRecoveryPolicy` 与 `SignalDeviceIdCoordinator`：禁止对未释放的 `DEVICE_SESSION_CONFLICT` 盲目换新随机槽位并提前改写本地持久化 `localDeviceId`，将身份不匹配重试上限与服务端 `MAX_CONSECUTIVE_IDENTITY_MISMATCHES = 3` 对齐，避免单次启动自愈把自己的会话打到吊销（C-13）。

3. **把发送/转发/AI 流式/分页四条“半收口”主路径真正闭环**：
   - 将 `MaodouchatApp.conversationCommandFacade` 改为单例并下沉持久化幂等键，收口 `ChatOutgoingFacade` 与 `DefaultConversationForwardCoordinator` 绕过门面及 `OutgoingMessageCoordinator` 提交后误标 `FAILED` 的问题（C-08、C-09、C-10）；
   - 推进 PR #2481（第 27 轮真流式）合入，并补齐 Anthropic / OpenAI Responses 的 SSE 解析与 OkHttp `Call.cancel()` 取消透传（C-19、C-20）；
   - 恢复 `ChatMessageLoadingController.loadOlderMessages()` 真实分页并消除 `ScheduledMessageController` → `AndroidConversationScheduleBackend` 的主线程 `runBlocking` / `upsertBlocking`（C-04、C-12）。
