# 清单 `[~]` 项按 origin/main 实测审计（2026-12-05）

- 基线：`origin/main` @ `0d126768ebb6a35213ef62e72bea72340cb4aeb3`（2026-12-05 拉取）。
- 范围：`docs/full-project-refactor-checklist.md` 中全部 `- [~]` 行，共 **62** 条。
- 方法：纯静态核对。行数用 `git show origin/main:<path> \| wc -l`，符号用 `git grep`，测试只核对文件存在与 `@Ignore`。**未执行任何 Gradle 任务**，因此“测试通过/设备行为”不在本表断言范围。
- 判定口径：`已完成（清单过期）` = 条目点名的产物已存在且与清单声称不符（通常是清单落后）；`部分完成` = 清单自述的“仍缺/仍待/仍 app 侧”在 main 上仍成立，或只完成了一部分；`仍然未做` = 没有找到清单要求的产物；`无法静态判定` = 需要运行构建、设备或外部环境才能判定。
- 统计：**已完成（清单过期）21 条；部分完成 41 条；仍然未做 0 条；无法静态判定 0 条。**
- 读法：本轮没有“仍然未做”，因为清单对 `[~]` 的定义本身就是“已有新基础”；真正零进度的条目在清单里是 `[ ]`，不在本次 62 条范围内。

## 重点过期基线

- §U06（行 552）：`util/GroupPlayPolicy.kt` 已不存在；实际 `domain/groups/.../GroupPlayPolicy.kt` 为 **616 行 / 386 个声明起始行（按行首声明关键字计）/ 10 行 Checkin·Chain·Pk·Poll 命中**，不再是清单写的 2298 / 986 / 25。
- §U04（行 904）：`ChatListViewModel.kt` 已是 **455 行**，不是清单写的 578；9 个 coordinator 都在 `domain/conversation` 且有测试。
- §11（行 926）：热点棘轮已是 **262 / 641 / 442**，不是 5061 / 3131 / 2298；UI 直连持久层两张表都已清空。
- §11（行 929/930）：`SignalMessagingV2EnvelopePreparerTest` 已有 **12** 个 `@Test`、`SignalMessagingV2EnvelopeProcessorTest` 已有 **15** 个，均 0 `@Ignore`，不是“processor 仍零测试”。

| 行号 | 原文摘要 | 清单声称 | 实测 | 判定 |
|---|---|---|---|---|
| 101 | 服务端设备邮箱；presence 不参与可发送判断 | 已按设备邮箱持久化，presence 不参与 | `MessagingV2RepositoryTest` 23 个 `@Test`、0 个 `@Ignore`；`send requires every current group device without checking online presence` 与 `snapshot includes offline confirmed devices...` 各命中 1 次 | 已完成（清单过期） |
| 102 | metadata 与全部目标设备 envelopes 同事务 | 同一服务端事务提交 | 同文件 `v2 send commits uploaded attachment atomically`、`a failed attachment commit rolls back metadata and every envelope` 各命中 1 次 | 已完成（清单过期） |
| 103 | 客户端先持久化 inbox，再解密/投影，可恢复 ACK | 已实现该顺序与恢复 ACK | `MessagingV2InboxSynchronizerTest` 的 `an envelope is persisted before it is decrypted, by the single coordinator`、`an acknowledgement that stays pending is re-sent idempotently` 各命中 1 次 | 已完成（清单过期） |
| 104 | ACK、send、pull、mutation、receipt 幂等 | 五项都必须幂等 | ACK/send 有 `MessagingV2RepositoryTest#same encrypted request is idempotent...` 与 `MessagingV2InboxSynchronizerTest#an acknowledgement...`；mutation 有 `MessageMutationGateTest#duplicate terminal events are idempotent`；receipt 走 `MessageReceiptProjector.persistReceipt` 的 `dao.upsertReceipt`；pull 是只读 GET | 已完成（清单过期） |
| 105 | 群 Sender Key 分发/缺钥修复经持久化加密邮箱 | 不要求成员同时在线 | `MessagingV2RepositoryTest#durable sender key request is accepted for groups and rejected for direct chats` 命中 1 次 | 已完成（清单过期） |
| 106 | 群成员 revision 变更使旧预制群密文失效 | 旧密文必须失效并重新准备 | `MessagingV2GroupControlPolicyTest#user data is re-prepared rather than discarded` 与 `GroupMessagingCoordinatorTest#epoch invalidation orders durable rows before key and attachment reconciliation` 各命中 1 次 | 已完成（清单过期） |
| 241 | `:core:model` 纯模型迁移（长日志） | 大量会话/消息/AI/通话模型已迁入 `core:model`；自述“余模型仍在 app 侧，未标 [x]” | `core/model/src/main` 有 165 个 `.kt`；`Message` 已在 `core:model/Message.kt`；但 app 仍有 43 个 `*Models.kt`，且 `SessionSnapshot` 实际在 `domain:messaging` 而非 `core:model`；自述的剩余项仍在 | 部分完成 |
| 243 | `:core:network` HTTP client、认证拦截、错误映射、分域 API | 分域 API 契约（含 SocialApi/ApiSurface）已迁入；HTTP client 等未在注记中声明迁完 | `core/network/src/main` 仅 5 个文件（`Api*Contracts.kt`、`NetworkResult.kt`），无 `OkHttpClient`/`Interceptor`；app `network/` 仍有 30 个文件，含 `HttpClients.kt`、`TokenManager.kt` | 部分完成 |
| 244 | `:core:realtime` WebSocket 生命周期、事件总线、连接状态 | 断连/事件策略、事件桥、连接管理器已迁入；自述“WebSocket 传输与 UI 控制器仍在 app 侧” | `core/realtime/src/main` 有 8 个文件（含 `RealtimeConnectionManager.kt`、`WebSocketEventBridge.kt`）；app 仍有 `WebSocketClient.kt`、`WebSocketTransport.kt` | 部分完成 |
| 245 | `:core:crypto` libsignal 存储适配与密码学原语 | 多批策略/模型已迁入；自述“libsignal 存储适配仍在 app 侧，未标 [x]” | `core/crypto/src/main` 有 29 个文件，`ConfirmedDevicePolicy`、`SignalPreKeyIdPolicy`、`SenderKeyCoveragePolicy` 等均存在；app `crypto/` 仍有 25 个文件，含 `PersistentSignalProtocolStore.kt`、`SignalProtocol.kt` | 部分完成 |
| 246 | `:core:session` 认证会话、账号世代、凭据库、安全销毁 | 多批策略/模型已迁入；自述“TokenManager 绑定实现仍在 app 侧” | `core/session/src/main` 有 36 个文件，`AuthSessionSnapshot`、`PinSecurityPolicy`、`SensitiveActionPolicy` 等存在；`app/network/TokenManager.kt` 仍 411 行 | 部分完成 |
| 248 | `:domain:messaging/conversation/groups/calls` 纯领域模块 | 大量实现已迁入；自述“其余领域模块仍在 app 侧，未标 [x]” | `domain/` 下 messaging 573、conversation 190、groups 84、calls 87 个 `.kt`；app 仍有 conversation 3、messaging 17、group 2、call 9 个 `.kt` | 部分完成 |
| 275 | 禁止 ViewModel/Composable 依赖 DAO/API/Application | 模块级 `checkArchitecture` + ArchUnit 已建；该规则“待代码迁移时启用” | `ClientArchitectureTest` 36 个 `@Test`；`frozenUiDirectPersistence`、`frozenComposableDirectPersistence`、`frozenUiApiCallers`、`frozenUiDaoImporters`、`frozenUiAppDatabaseGrabbers` 均为空名单，新增即红 | 已完成（清单过期） |
| 277 | 模块级测试任务、Lint、API visibility 规则 | JVM `useJUnitPlatform` 已接，Android lint 由 AGP 自带；逐模块 Lint/visibility 待补 | `domain/messaging/build.gradle.kts` 有 `useJUnitPlatform()`；仅 `app/build.gradle.kts` 有 `lint {}`；全部模块 build 文件无 `apiValidation`/`explicitApi` | 部分完成 |
| 278 | 共享接口先冻结；typed payload 待 M01 | clock/id/dispatcher/SessionContext/NetworkResult/MaodouJson 已冻结；typed payload 待定义 | `NetworkResult` 在 `core/network`，`MaodouJson` 在 `core/serialization`，`AuthSessionSnapshot` 在 `core/session`，`ContentPayload`/`ContentEnvelope` 在 `domain/messaging` | 已完成（清单过期） |
| 287 | 建 AuthRepository、CredentialVault、SessionCoordinator、DeviceSessionRepository | 仅 `SessionCoordinator` 接口已建，其余待实现 | `SessionCoordinator` 只有接口、0 个实现；`AuthRepository`、`CredentialVault`、`DeviceSessionRepository` 全仓 0 命中 | 部分完成 |
| 290 | 后台任务和本地行按账号与 account generation 隔离 | `AccountGeneration` 值类已建 | `AccountGeneration` 仅出现在自身文件与 fuzz 测试，生产调用方 0；没有后台任务/本地行接线 | 部分完成 |
| 291 | Session 变化通过稳定状态流通知消息/Push/Widget/AI | `SessionCoordinator.changes: Flow` 已声明 | `SessionCoordinator` 只有接口，`changes` 已声明；实现与消费者均为 0 | 部分完成 |
| 292 | 删除 ViewModel/Composable 对 Token/Application/WebSocket 直连 | 目标删除直连 | `frozenUiApiCallers` 0；`frozenUiDirectPersistence` 0；`frozenUiTokenReaders` 仍有 2 个（`LoginViewModel.kt`、`LoginSessionRestore.kt`） | 部分完成 |
| 359 | poison/dead letter/stale claim/repair bypass 观测与操作入口 | 基础设施+观测已就位；手动 repair UI 待补 | `recoverStaleInboxClaims` 3 个文件、`recoverStaleOutboxClaims` 3 个、`MessagingV2InboxFailurePolicy` 6 个、`deadLetterCount` 1 个；app UI 中无 dead-letter/repair 入口 | 部分完成 |
| 552 | 签到/接龙/PK/投票拆独立 feature | `util/GroupPlayPolicy.kt` 2298 行/986 声明/25 处引用；四策略文件合计 154 行；四 Screen 已落地 | `util/GroupPlayPolicy.kt` 已不存在；实际 `domain/groups/.../GroupPlayPolicy.kt` 616 行、386 个声明起始行（按行首声明关键字计）、10 行 Checkin/Chain/Pk/Poll 命中；四策略 29+20+69+134=252 行；四 Screen 405/282/365/378 行；`TextMessageBubble.kt` 仍 import `GroupPlayPolicy` | 部分完成 |
| 600 | Direct/Group Mesh/媒体采集/音频路由/ICE 恢复/系统集成分层 | `CallSystemIntegration`/`CallMediaBridge` 已承接部分；ICE restart/群 peer 仍经 ViewModel→manager | `CallSystemIntegration` 仅 5 个公开方法（FGS/lock/Telecom/register）；`CallViewModel.kt:169` 仍是 `restartIce = { webRTCManager?.restartIce() }`，群网格仍在 VM 内 | 部分完成 |
| 603 | FGS、Telecom、锁屏、权限生命周期进 `CallSystemIntegration` | FGS/Telecom/锁屏已接入；通话中权限请求仍按入口触发 | `CallSystemIntegration` 覆盖 FGS/Telecom/锁屏；`CallPermissionGate` 仍在 `CallDestinations.kt`、`CallNavigation.kt`、`ChatDetailIntents.kt` 入口调用 | 部分完成 |
| 641 | AI 拆 Provider、Credential、Context Builder、Tool Registry、Approval、Audit、Executor | 待拆 | `LocalAiProviderStore`、`AgentToolHost`、`AgentToolPorts`、`PendingAgentApproval` 存在；`AgentToolRegistry`、`AgentToolAudit`、`AgentToolExecutor`、`ContextBuilder` 全仓 0 命中 | 部分完成 |
| 655 | 统一 `PushTransport`；前台 WS 与后台推送分离 | `PushTransport`/`PushTransportController` 已冻结 + 单测；后台渠道与保活语义仍待收敛 | `PushTransport.kt` 在 domain/conversation，有 `PushTransportControllerTest`；app 仍有 `PushKeepAliveService.kt` 等保活实现，后台渠道未统一 | 部分完成 |
| 656 | 推送只唤醒 inbox/sync，不携带聊天敏感正文 | 客户端 `PushWakePayloadPolicy` 拒绝 body/preview/plaintext；服务端 `enqueuePostInteraction` 停写 preview | `PushWakePayloadPolicy` 及测试存在；`FcmPushEnqueue.enqueuePostInteraction` 的 `preview` 参数标注 `@Suppress("UNUSED_PARAMETER")` 并只打包路由元数据；`FcmPushService` 已无 HTTP 传输 | 已完成（清单过期） |
| 669 | MainActivity 外部深链迁移到 `AppLinkRouter.parseDeepLink` | 手写截取删除；四 ID 严格清洗；系统入口/Widget/Telecom/邀请码/网页链接/legacy 已统一 | `parseDeepLink`、`parseLegacyCenterDeeplink`、`sanitizeChatInviteToken`、`sanitizeInviteCode`、`resolveUserFacingUrl`、`ExternalUrl`、`AppLinkOpener` 均存在；`AppLinkRouterTest` 30 个 `@Test` + fuzz 6 个，0 `@Ignore`；MainActivity 已无 `parseDeepLink` 分支 | 已完成（清单过期） |
| 671 | 通知、来电、Widget、二维码、邀请、网页链接统一经 `AppLinkRouter` | 各入口已统一 | `AppLinkDestination` 覆盖 ChatDetail、AiTasksChat、PublicProfile、PostDetail、GroupInvite、NotificationCenter、CallHistory；`AppLinkRouter` 在 5 个 app 文件被调用；Widget 用 `sanitizeChatIdStrict`；NotificationIntentConsumer 用严格清洗 | 已完成（清单过期） |
| 672 | Deep link 参数先认证/权限/数据校验 | `AppLinkAuthGate`、未登录 pending、`NotificationTargetReplayPolicy` 已就位；权限/数据校验仍待按目标补齐 | `AppLinkAuthGate` 与 `NotificationTargetReplayPolicyTest`（15 个 `@Test`）存在；清单自述的“权限/数据校验仍待”未在 main 上被推翻 | 部分完成 |
| 673 | MainActivity 宿主收敛 | 通知/窗口隐私/前后台/App 门禁/锁屏/权限/回放已交控制器；ActivityResult 与 Compose 宿主仍在 Activity | `MainActivity.kt` 497 行，引用 `NotificationIntentConsumer`、`WindowPrivacyController`、`AppForegroundLifecycleController`、`AppSurfaceGateController`、`CallLockScreenFlagController`、`StartupPermissionPolicy`、`NotificationTargetReplayPolicy`；`registerForActivityResult` 仍在 | 部分完成 |
| 711 | Server 每领域独立 schema/table 文件，Database 只管 datasource | 表已拆；`Database.kt` 仅留 `createSchemaTables`；生产只调 `runDatabaseMigrations` | `server/.../db/` 有 15 个 `*Tables.kt`；`Database.kt` 仅 `createSchemaTables`；`Application.kt:76` 只调 `runDatabaseMigrations()` | 已完成（清单过期） |
| 725 | 拆 `PrivacyService`、`BlockService`、`AccountLifecycleService` | 三个均已拆；`UserRepository` 保留薄委托 | 三个 service 文件均存在；`UserRepository` 导入并实例化三者 | 已完成（清单过期） |
| 726 | 登录失败、验证码、limiter 使用可共享 store，支持多实例 | `EmailVerificationCodeContractTest` 3 例；`EmailService` 进程内存储迁移需 Redis/DB | 契约测试 3 个 `@Test`；`EmailService` 仍用 `ConcurrentHashMap` 的 `codeCache`/`attemptCounter`/`cacheKeyLocks`，无共享 store | 部分完成 |
| 727 | DeviceSession 绑定 auth session、Signal device、push token | `DeviceSessionBinding` 已收敛 V2 四处设备门；push installationId 与 Signal deviceId 映射仍专项 | `DeviceSessionBinding` 在 `CallPrincipal.kt`；`PushTokenRepository` 的 `deviceId` 是 `String`，Signal device 是 `Int`，未找到映射实现 | 部分完成 |
| 728 | 注销使用可重试编排器和删除清单 | 删除清单已补；`withSerializationRetry` + `TransactionRetryTest` 4 例；分步可恢复编排待做 | `withSerializationRetry` 在 `TransactionRetry.kt`；`TransactionRetryTest` 4 个 `@Test`；未找到分步可恢复编排器 | 部分完成 |
| 751 | `ConversationQueryService` 只做授权后的 metadata 查询 | `ConversationQueryRepository` 已存在 | `ConversationQueryService` 全仓 0 命中；`ConversationQueryRepository` 有 1 个类定义 | 部分完成 |
| 803 | Redis/pub-sub 或等价总线支持跨节点 fanout | 目标总线 | `RealtimeBus` 只有接口，`LocalRealtimeBus` 是本地实现；server 依赖中无 Redis/pub-sub 客户端 | 部分完成 |
| 815 | `CallSignalingService` 使用统一 call session 状态机 | 领域门面 + 终端清理已有；完整会话状态机仍待 | `CallSignalingService` 仅 21 行持有仓储/限流器；发送/校验拆在 `CallSignalSend.kt`、`CallSignalValidation.kt`，未找到完整 call session 状态机 | 部分完成 |
| 818 | TURN 凭据短期、限用户/会话、可撤销 | 用户+可选 callId 绑定；挂断撤销后不再签发；已发凭据受 TTL | `TurnCredentialService` TTL 300–86400 秒，username 为 `expiry:userId[:callId]`，`revokeForCall` 阻止后续签发；已发出凭据仍只能等 TTL；5 个 `@Test` | 部分完成 |
| 875 | 管理/运维/开发者 route 面 route→service→repository | G4/G5 历史称路由层事务已归零；仍剩 BotRepository 对象调用与 Admin 子路由直接持 repo | `plugins/` 内 `transaction {` 0 处、Exposed import 0；`AdminExports*` 拆成 11 文件/793 行；`BotRepository.get/authenticate` 命中 0；Admin 子路由仍以参数持 `AdminManagementRepository`/`PostRepository` 等并直接调用 | 部分完成 |
| 890 | 静态/官网资源与 API route 分离部署和缓存 | 缓存策略已落地；分离部署属 nginx/CDN 运维配置 | `Caching.kt` 与 `PublicSiteAsset*` 有 `Cache-Control`（含 no-cache、max-age=3600 等）；`deploy/Caddyfile` 仍是单 host 反代 server:8080，未见静态/API 分离部署 | 部分完成 |
| 904 | `ChatListViewModel.kt` 瘦身 | 9 个 coordinator/ports 已抽；ViewModel 1772→578 行；全局单例直连已迁出 | `ChatListViewModel.kt` 455 行；9 个 `ChatList*Coordinator` 均在 `domain/conversation` 且有测试；VM 内 `MaodouchatApp`/`ApiService`/`TokenManager`/`.database.` 命中 0 | 已完成（清单过期） |
| 905 | `SignalProtocol.kt` 宽 facade 拆薄委托 | M03/M04 领域服务就位；调用方迁完后删除 facade | `SignalProtocol.kt` 仍 419 行，14 个文件 import 它、2 个文件直接调用；facade 未删除 | 部分完成 |
| 924 | messaging-v2 26 条不变量逐条可执行追溯 | 26 条均有 `→ 验证/→ 缺口`；门禁冻结 26、pending 为空；仍 [~] 因“追溯≠约束” | `MessagingInvariantTraceabilityTest` 12 个 `@Test`，断言 `26`、`(1..26)`、`emptyList()`，0 `@Ignore` | 部分完成 |
| 926 | 架构测试禁止 UI→infrastructure、domain→Android/Ktor | 客户端 ArchUnit + 根 `checkArchitecture`；服务端 2 条绝对不变量 + 5 条棘轮；热点 5061/3131/2298、持久层 38/200 | `ClientArchitectureTest` 36 个 `@Test`，`frozenHotspotLineCaps` 为 262/641/442，持久层名单为空；`ServerArchitectureTest` 8 个 `@Test`，`frozenRouteTransactions`/`frozenPluginsImportingExposed` 等为空；`ClientHotspotRatchetTest` 类已并入 `ClientArchitectureTest` | 已完成（清单过期） |
| 927 | E2EE 命门有可执行证据 | `ServerPlaintextSweepTest` 扫真正提交的载荷，带正对照；边界仅 H2/repository | `ServerPlaintextSweepTest` 2 个 `@Test`（载荷扫描 + 正对照）；测试代码只覆盖进程内 H2 与 repository 路径 | 部分完成 |
| 928 | 双账号双设备离线 E2E | `MessagingV2TwoDeviceDeliveryTest` 首个服务端切片；未覆盖真实客户端/UI | `MessagingV2TwoDeviceDeliveryTest` 现位于 `MinimalRouteTest.kt:3198`，1 个 `@Test`（`an offline device pulls the exact ciphertext and its ack keeps the sibling copy`） | 部分完成 |
| 929 | 客户端加密路径有证据 | `SignalMessagingV2EnvelopePreparer` 7 个 JVM 单测；解密路径当时仍零测试 | `SignalMessagingV2EnvelopePreparerTest` 12 个 `@Test`、0 `@Ignore`；`SignalMessagingV2EnvelopeProcessorTest` 也已存在（15 个 `@Test`） | 已完成（清单过期） |
| 930 | 客户端解密路径有证据 | `SignalMessagingV2EnvelopeProcessor` 11 个 JVM 单测 | `SignalMessagingV2EnvelopeProcessorTest` 15 个 `@Test`、0 `@Ignore` | 已完成（清单过期） |
| 931 | 真实加密往返有 on-device 证据 | `SignalE2eeRoundTripTest` 5 例；完整装配/跨进程双设备未覆盖 | `SignalE2eeRoundTripTest` 5 个 `@Test`、0 `@Ignore`；`SignalDirectCipher` 完整装配与跨进程双设备仍无测试 | 部分完成 |
| 932 | 生产 store + 跨重启有 on-device 证据 | `PersistentSignalStoreRoundTripTest`；完整装配/跨进程未覆盖 | `PersistentSignalStoreRoundTripTest` 6 个 `@Test`、0 `@Ignore`；完整 `SignalDirectCipher` 装配与跨进程双设备仍无测试 | 部分完成 |
| 933 | 群消息 SenderKey 真往返有 on-device 证据 | `SignalGroupSenderKeyRoundTripTest`；网络扇出/完整装配/跨进程未覆盖 | `SignalGroupSenderKeyRoundTripTest` 7 个 `@Test`、0 `@Ignore`；网络/多设备扇出与完整装配仍无测试 | 部分完成 |
| 934 | 解密契约的畸形输入矩阵 | `SignalDecryptInputMatrixTest`；`decryptContentEnvelope` 的 AssertionError catch 是防御性 | `SignalDecryptInputMatrixTest` 3 个 `@Test`、0 `@Ignore`；矩阵入口覆盖存在 | 已完成（清单过期） |
| 939 | Android 每支持旧版本→当前版本迁移测试 | `AppDatabaseMigrationTest` 已修复；CI 有 instrumented job；仍缺真实旧版本 fixture/故障注入 | `AppDatabaseMigrationTest` 14 个 `@Test`；覆盖 16→17/18/19/20、16→20、25→26、16→26、25→30、31→32、34→35、33→34、36→40、40→41、41→42，未覆盖每个中间版本；CI `instrumented` 跑 `connectedDebugAndroidTest` | 部分完成 |
| 940 | Server 空库/最后生产版本/重复/中断/回滚 migration 测试 | `PostgresMigrationMatrixTest` 5 例 + 备份恢复脚本；仍缺“最后生产版本”真实旧库 fixture | `PostgresMigrationMatrixTest` 5 个 `@Test`（`@Tag("postgres")`）；`scripts/rehearse-pg-restore.sh` 存在；未找到真实生产旧库 fixture | 部分完成 |
| 941 | PostgreSQL 是并发/约束真源，H2 只做快速测试 | PG 侧有并发/矩阵/带数据升级；但 414 个 H2 用例仍是主体 | server 测试源静态计数 1634 个 `@Test` 行，其中 `@Tag("postgres")` 文件内 19 个，非 PG/H2 1615 个；H2 仍是绝对主体 | 部分完成 |
| 947 | Chat/List/Contacts/Explore/Call/Settings Compose 测试 | 七入口全覆盖（含五屏幕本体）；Chat 仅 `ChatDetailDialogsUiTest`；仍无 ChatDetail 屏幕本体 | 8 个测试文件均存在：ChatDetailDialogs 18、ContactsRows 10、ExploreLikers 7、ContactsScreen 7、ExploreScreen 4、Call 8、Settings 6、ChatList 3，0 `@Ignore`；无 `ChatDetailScreenUiTest` | 部分完成 |
| 948 | 截图覆盖浅/深色、手机/平板、横屏、大字体、RTL、中英文 | RTL/fontScale 4 例；像素/浅深色/平板/横屏/中英文仍未做 | `ConfigRobustnessTest` 8 个 `@Test`；全仓无 paparazzi/roborazzi/`captureToImage` 截图基建 | 部分完成 |
| 949 | 通知/Widget/深链/权限/FGS/更新器仪器测试 | 六项均有测试；更新器/通知/Widget/权限/FGS 共 36+4 例 | 8 个仪器测试文件均存在，合计 49 个 `@Test`、0 `@Ignore` | 已完成（清单过期） |
| 969 | CI 运行 JVM/Lint/Room instrumentation/Compose/Server PG/E2E | 三 job 全绿；G3 增 `instrumented`；未运行 Compose/截图/Macrobenchmark/真机 | `ci.yml` 有 server、android、instrumented、docker-config 四个 job；android 跑 `:app:testDebugUnitTest`、`checkArchitecture`、lint、assemble；instrumented 跑 `connectedDebugAndroidTest` + `two-device-http-e2e.sh`；server 跑 `postgresIntegrationTest` + 三套浏览器 E2E | 已完成（清单过期） |
| 975 | Release 依赖同 commit 全门禁成功 | `verify-ci` job + `release needs: verify-ci`；required-check 未做 | `release.yml` 有 `verify-ci`，`release` 声明 `needs: verify-ci`，按同 `github.sha` 查 `ci.yml` 成功 run | 已完成（清单过期） |
| 979 | 上线前 backup→upgrade→rollback/restore 演练 | 本地/CI 演练通过；生产机真实演练仍缺 | `scripts/rehearse-pg-restore.sh` 193 行，`backup-production.sh` 212 行，`restore-production.sh` 237 行；无生产演练证据；`HealthProbeRoutes` 已含 `migrations`/`backgroundTasks` checks | 部分完成 |

## 2026-12-27 后续变更补记（相对于 2026-12-05 基线）

上表保留 2026-12-05 `origin/main` 静态审计快照不改写；截至 2026-12-27（`main` @ `420644881`），多项条目已进一步演进（详见 `docs/full-project-refactor-checklist.md`）：

- **模块合并**：`settings.gradle.kts` 已收口为 4 个模块（`:app`、`:core`［`core/model`，合并原 `model`/`platform`/`testing`］、`:domain:core`［合并 5 个 domain］、`:feature:matrix`）；原空壳 `:core:database`、`:feature:chat/contacts/explore/settings` 及零引用的 `core/util`、`core/serialization`（含 `MaodouJson`）已移除。
- **客户端热点与架构测试**：`ClientArchitectureTest.kt` 已废除 `frozenHotspotLineCaps` 零余量行数棘轮（现 21 `@Test`）；`ChatDetailViewModel.kt` 570 行、`ChatDetailRoute.kt` 262 行、`CallViewModel.kt` 441 行、`MainActivity.kt` 460 行；`core/model/src/main` 现有 262 `.kt`（`app` `*Models.kt` 43→23）。
- **AI 审计与数据层**：`AgentToolAuditDao`/`AgentToolAuditLog`/`AgentToolAuditPolicy`/`AiToolAudit`/`AgentToolReceiptRoomStore` 已落地；`AppDatabase` 升至 v51（`app/schemas/` 含 `16.json`–`51.json`），`AppDatabaseMigrationTest` 14→22 `@Test`。
- **服务端**：`AccountDeletionOrchestrator` + `PostgresAccountDeletionOrchestratorTest`（4 `@Test`）与 `TransactionRetryTest`（7 `@Test`）已落地（B02 注销编排完成）；`ConversationQueryService` 已新建并接入 `RoutingServiceAssembly`（但 `plugins/` 仍有 64 文件引用 `ConversationQueryRepository`）；`RedisRealtimeBus`（Lettuce pub/sub）+ `RedisRealtimeBusTest`/`RealtimeBusFactoryTest` 已进 CI；`plugins/bot/routes/` 已表驱动收敛为 2 文件（`table/` 38 文件）；`@Tag("postgres")` 文件内 `@Test` 从 19 增至 **73**（26 文件）。
- **测试与 CI**：`SignalMessagingV2EnvelopePreparerTest` 12→18、`SignalMessagingV2EnvelopeProcessorTest` 15→25；协议 fuzz 测试现共 51 个 `*Fuzz*.kt`（`:core` 6 / `:domain:core` 21 / `server` 24）；通知/Widget/深链/权限/FGS/更新器仪器测试 10 文件共 56 `@Test`；`ci.yml` 现含 7 个 job（含 `redisIntegrationTest`、`lite-compose-e2e.sh`、`sync-http-e2e.sh`、`two-device-http-e2e.sh`、`oidc-browser-handoff-e2e.sh`）。

