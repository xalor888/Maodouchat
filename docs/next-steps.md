# Maodouchat 全码通读汇总与下一步计划

> **基线**：`origin/main` @ `0f59d95e4`（2026-12-13 复核）
> **输入**：S1 `docs/read-through-s1-messaging.md`（PR #2485）、S2 `docs/read-through-s2-domain.md`（PR #2486）、S3 `docs/read-through-s3-app.md`（PR #2487）、S4 `docs/read-through-s4-app-ui.md`（PR #2489）、S5 `docs/read-through-s5-server.md`（PR #2488）。
> **性质**：只读审计汇总。没有修改任何生产代码、测试、构建文件或主题 token；没有运行 Gradle、设备、模拟器或真实 PostgreSQL。
> **证据口径**：下文所有 `file:line` 均来自五份切片报告或对 `origin/main` 对应文件的只读复核。跨切片合并的条目同时列出全部来源位置。
>
> **2026-12-28 阅读提示**：这是 2026-12-13 的历史审计快照，不是当前待办清单。后续多轮已修复/重构其中的消息投影、会话搜索隐私、账号隔离、数据库迁移、路由边界与同步事务等问题，也新增了联邦、OIDC、Inline Query、Mini App、Topics/Stories 客户端原型等能力。当前优先级以 `docs/rescue-roadmap.md`、`docs/telegram-t3-plan.md` 和 `docs/full-project-refactor-checklist.md` 的校正段落为准；引用本文件前必须先在当前源码复核，不能按旧行号直接施工。

---

## 0. 总览

### 0.1 五切片规模

| 切片 | 覆盖范围 | Kotlin 文件 | 生产代码行数 | 确证缺陷 | P0 | 报告 / PR |
|---|---|---:|---:|---:|---:|---|
| S1 messaging | `domain/messaging/src/main/**` | 573 | 22,221 | 25 | 5 | `docs/read-through-s1-messaging.md` / #2485 |
| S2 domain | `domain/conversation` + `groups` + `contacts` + `calls` | 408 | 23,821 | 25 | 4 | `docs/read-through-s2-domain.md` / #2486 |
| S3 app 非 UI | `app/src/main/**` 排除 `com/maodouchat/ui/**` | 472 | 49,409 | 24 | 8 | `docs/read-through-s3-app.md` / #2487 |
| S4 app UI | `app/src/main/java/com/maodouchat/ui/**` | 536 | 86,530 | 22（5 P0 + 9 P1 + 8 P2 组） | 5 | `docs/read-through-s4-app-ui.md` / #2489 |
| S5 server | `server/src/main/kotlin/**` | 1,073 | 66,333 | 32 | 3 | `docs/read-through-s5-server.md` / #2488 |
| **合计** | | **3,062** | **248,314** | **128** | **25** | |

> 说明：S4 报告将 8 组 P2 合并叙述（C-15–C-22），按“确证缺陷条目”计 22；其余切片按 C 编号计。合计 128 是原始条目数，不是全仓唯一根因数。

### 0.2 去重结果与计数

原始 128 条（P0 25 / P1 65 / P2 38）。跨切片按“同一根因、同一修复面”合并后为 **120 条独立项：P0 23 / P1 61 / P2 36**。

| 类别 | 原始 | 去重后 | 合并关系 |
|---|---:|---:|---|
| P0 | 25 | 23 | S4 C-02、C-03、C-04 三条同属“密聊 UI 防线击穿”，合并为 P0-02（-2） |
| P1 | 65 | 61 | S4 C-06（原 P1）并入 P0-22，由 P0-22 承载（-1）；S1 C-12 + S2 C-09 同属定时消息主线程阻塞（-1）；S2 C-14 + S3 C-04 同属群成员缓存跨号残留（-1）；S1 C-15 + S3 C-22 同属 `ThreadLocal<MessageDigest>` 漏 `reset()`（-1） |
| P2 | 38 | 36 | S1 C-18 并入 P0-11 的 401/408 重试分类（-1）；S1 C-21 + S2 C-22 同属空 `catch` 清理（-1） |
| **合计** | **128** | **120** | 净减 8 条 |

**P0 原始编号 → 汇总编号**（证明 25 条全部有落点，且合并后为 23）：

| 切片 | 原始 P0 | 汇总 |
|---|---|---|
| S1 | C-01 / C-07 / C-13 / C-19 / C-22 | P0-19 / P0-11 / P0-01 / P0-20 / P0-04 |
| S2 | C-01 / C-02 / C-03 / C-04 | P0-16 / P0-03 / P0-17 / P0-21 |
| S3 | C-01 / C-02 / C-03 / C-05 / C-09 / C-12 / C-16 / C-17 | P0-10 / P0-09 / P0-08 / P0-05 / P0-15 / P0-14 / P0-13 / P0-22 |
| S4 | C-01 / C-02 / C-03 / C-04 / C-05 | P0-12 / P0-02 / P0-02 / P0-02 / P0-23 |
| S5 | C-01 / C-02 / C-03 | P0-18 / P0-06 / P0-07 |

### 0.3 审计方法与局限

- **只读静态审计**：五份报告都没有改生产代码，也没有运行 `./gradlew`、仪器测试或设备/模拟器。S1、S2、S5 声称逐文件读完 `src/main`；S3 逐行细读约 120+ 个高风险文件（约 24,000 行），其余做静态扫描与热点复核；S4 逐行细读约 120+ 个核心 UI 文件，其余 380+ 个拆分文件做全量静态扫描。
- **未跑真实并发**：S5 没有启动 Ktor、没有 PostgreSQL 16 压测、没有死锁/32,767 参数/OOM 复现；S1–S4 没有双账号双设备、Doze、Telecom、API 34 通知动作、折叠屏/双栏真机验证。
- **未读测试与资源**：`app/src/test`、`app/src/androidTest`、`server/src/test`、`core/**/src/test`、`domain/**/src/test` 共 2,416 个测试源文件 / 540,251 行（实测），除 S4 的 `SemanticsAuditTest.kt` 与抽检 `ClientArchitectureTest.kt` 外未读；`app/src/main/res/**` 未读；`server/src/main/resources/**` 只抽核了 `admin.js`。
- **严重度沿用切片口径**：P0 = 主流程断裂、安全/密聊隐私实质击穿、数据丢失或确定性崩溃；P1 = 核心体验/数据一致性/安全门禁缺口；P2 = 健壮性、性能、无障碍/国际化、死代码与机械清理。

---

## 1. P0 止血清单

> 排序原则：先按“用户可感知损害”排，隐私与不可逆数据损失优先于单点功能死链；同等级内优先低改动、高确定性的修复。每条均给出全部来源 `file:line`。

### P0-01 W26 设备槽位自愈双端契约错配

**证据**
- `server/src/main/kotlin/com/maodouchat/server/repository/SignalKeyPackageUploading.kt:58-81`
- `server/src/main/kotlin/com/maodouchat/server/repository/SignalKeyIdentityAudit.kt:43-82`
- `server/src/main/kotlin/com/maodouchat/server/service/IdentitySecurityEventPolicy.kt:19`
- `core/crypto/src/main/kotlin/com/maodouchat/core/crypto/SignalDeviceIdRecoveryPolicy.kt:45-98`
- `core/crypto/src/main/kotlin/com/maodouchat/core/crypto/SignalProtocolConstants.kt:26`
- `app/src/main/java/com/maodouchat/crypto/SignalDeviceIdCoordinator.kt:96-164,260-280`

**影响**：`DEVICE_SESSION_CONFLICT` 时客户端换随机新槽位，但服务端不释放旧绑定，下一次上传必然再冲突；`shouldRetryMigrationCandidate` 又漏掉该码，第二次尝试直接清库；客户端 4 次预算大于服务端 3 次吊销阈值，单次启动自愈就可能把自己的会话打到吊销，表现为 401 风暴、强制重新登录、本地加密库被清。

**修法要点**：服务端把 `revokedAt != null` 与 `boundDeviceId != deviceId` 拆成明确错误码（前者 401 `SESSION_REVOKED`，后者返回绑定槽位或安全重绑流程）；客户端禁止在未释放的 `DEVICE_SESSION_CONFLICT` 上随机换槽并提前改写 `localDeviceId`；把换槽上限收紧到 `< 3`，或每次重试重新拉 `occupiedDeviceIds`。S3 复核确认 app 侧没有额外缓解。

**切片**：S1 C-13；S3 C-06 驳回“app 侧已缓解”；S5 B03 确认服务端 3 次吊销阈值。
**改动面/风险**：`server/repository/SignalKey*` + `core/crypto` + `app/crypto` 三处联动，必须同一 owner；需要双设备/重置会话 E2E，不能只跑纯策略单测。

### P0-02 密聊/PIN 的 UI 防线被成组击穿

**证据**
- 媒体中心首帧抹掉密聊标记：`app/src/main/java/com/maodouchat/ui/screen/chatdetail/MediaCenterScreen.kt:81,84,104,135,142,181-198,234-239`；`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/MediaCenterModels.kt:42`
- 媒体外跳：`app/src/main/java/com/maodouchat/ui/screen/chatdetail/MediaCenterContentGrid.kt:90-91,127-137`；`app/src/main/java/com/maodouchat/ui/screen/chatdetail/MediaCenterCategoryLists.kt:77,252`；`app/src/main/java/com/maodouchat/ui/screen/chatdetail/MediaCenterCategoryContent.kt:140-158,162-170`
- 全屏查看器无 `FLAG_SECURE`/无水印/明文落盘：`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:71-95,215-244`；`app/src/main/java/com/maodouchat/ui/component/FullscreenMediaGalleryDialog.kt:123-134,152-157`；`app/src/main/java/com/maodouchat/ui/component/ZoomableAsyncImage.kt:110-118`；`app/src/main/java/com/maodouchat/ui/component/OwnerScopedImageKeys.kt:68-72`
- 复制旁路：`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailMessageCopyActions.kt:200-210`；`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTimelineSection.kt:126-130`；`app/src/main/java/com/maodouchat/ui/screen/chatdetail/StarredMessagesScreen.kt:117-124,212-216`
- `ChatLockGate` 漏挂防截屏：`app/src/main/java/com/maodouchat/ui/screen/chatdetail/MediaCenterScreen.kt:241-260`；`app/src/main/java/com/maodouchat/ui/screen/chatdetail/AiTasksScreen.kt:99-118`

**影响**：密聊媒体中心的 `isSecretChat` 在首个 Room emission 后被重置为 `false`，防导出、盲水印、Coil 禁盘缓存同时失效；视频/文件仍可经 `FileProvider` 交给第三方应用；两套全屏查看器可截屏/录屏，且 `FullscreenMediaGalleryDialog` 关闭时会误清宿主 Activity 的 `FLAG_SECURE`；密聊语音转写与星标消息可直接复制；PIN 输入页可被录屏。

**修法要点**：`app/src/main/java/com/maodouchat/ui/screen/chatdetail/MediaCenterScreen.kt:181-198` 改为 `it.copy(...)` 保留 `isSecretChat`；密聊禁止 `openLocalContent` 外跳、链接走 `SECRET_EXTERNAL_LINK_BLOCK`；两套 Dialog 在 `DialogWindowProvider.window` 上统一 `FLAG_SECURE`，并透传 `secretPayload` 给 `OwnerScopedImageKeys.request`；`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailMessageCopyActions.kt:172-187` 的纯文本分享入口先过 `WireEnvelopePreviewPolicy.redactedIfWire`（`isMessageCopyable` 已覆盖的复制/媒体分享不动）；语音转写/星标复制纳入 `SECRET_COPY_BLOCK`；`notifyChatLockSurfaceChanged` 下沉到 `ChatLockGate` 内部统一回退。

**切片**：S4 C-02 + C-03 + C-04（原三条 P0 合并）；S1 C-22 是其策略层根因（见 P0-04）。
**改动面/风险**：`chatdetail/`、`ui/component/` 多个共享文件，和暗色模式、媒体查看器性能波次冲突；需要真机截屏/录屏/相册/第三方播放器验收。

### P0-03 会话列表搜索泄露密聊内容、草稿与真实身份

**证据**
- `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListVisibleChats.kt:46-64`

**影响**：在密聊文件夹搜索时只对 `lockedChatIds` 隐藏正文/草稿命中，未检查 `chat.isSecret` 或 `secretChatIds`；密聊 `lastMessage`、本地 `drafts`、FTS `messageMatchedChatIds`、参与者真实姓名/备注/邮箱全部参与匹配，且未排除当前用户自己。用户可逐字探测密聊对象邮箱/姓名、草稿与最后一条消息。

**修法要点**：对 `chat.isSecret || chat.id in secretChatIds` 单独分支，禁止匹配 `lastMessage`/`drafts`/FTS/未脱敏 `email`；`participants.any` 排除 `currentUserId`；补纯策略测试，覆盖“自己排在 participants[0]”与“密聊标题命中”。

**切片**：S2 C-02；S4 C-09 的长按菜单泄密同属列表隐私家族（P1-PRIV-06）。
**改动面/风险**：单文件纯策略，低风险；但必须先确定“密聊标题是否允许搜索”的产品口径。

### P0-04 PIN 锁能力矩阵漏判

**证据**
- `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ConversationPrivacy.kt:16-25`
- `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatExportController.kt:62-70,129-136`

**影响**：`ConversationPrivacyPolicy.allows` 只有 `SEARCH` 检查 `!caps.isLocked`，`FORWARD/EXPORT/AI/SCREENSHOT/NOTIFICATION_PREVIEW` 全部只判 `!isSecretChat`，PIN 锁会话在未解锁时可导出、转发、喂 AI、生成通知预览；`ChatExportController` 在 capabilities 缺失时又回退 `isLocked=false`，属于 fail-open。

**修法要点**：逐动作判断 `isLocked`；`EXPORT/FORWARD/AI/SCREENSHOT/NOTIFICATION_PREVIEW` 在锁定时一律拒绝；`ChatExportController` capabilities 缺失时 fail-closed；补“PIN 锁定 + 普通会话”矩阵测试。

**切片**：S1 C-22；S1 C-24 的导出门禁部分并入本项（其余见 P1-PRIV-02）。
**改动面/风险**：纯策略 + 导出接线，低改动；但要核对 Widget/通知/AI 的既有调用方是否会因此从“可用”变“拒绝”，需要产品确认通知预览降级文案。

### P0-05 新会话首条入站消息外键违约，导致收件箱队头阻塞

**证据**
- `app/src/main/java/com/maodouchat/data/local/entity/MessageEntity.kt:14-23`
- `app/src/main/java/com/maodouchat/messaging/v2/MessagingV2TimelineProjector.kt:72-95`
- `app/src/main/java/com/maodouchat/messaging/v2/MessagingV2InboxSynchronizer.kt:54-91`
- `app/src/main/java/com/maodouchat/messaging/v2/MessagingV2ArrivalNotifier.kt:26`

**影响**：`messages.chatId` 对 `chats.id` 有严格外键。对端新建单聊/群聊后发首条消息，本端若尚未拉过 `/api/chats`，`insertMessage` 必然抛 `SQLiteConstraintException`；`processAvailable` 遇重试失败直接 `return false`，阻塞后续全部信封；8 次后打入 dead-letter 并 ACK 服务端，消息永久丢失且 `getChatById ?: return` 还会静默丢通知。

**修法要点**：写入前检查 `chatDao().getChatById(projected.chatId)`；缺失时先拉会话元数据，或用 `conversationId`/`senderId` 建最小占位 `ChatEntity` 并异步补齐参与者/群名；投影事务内处理“占位行已存在”的幂等；接收程序不要把单条外键失败升级为全队列停摆。

**切片**：S3 C-05。
**改动面/风险**：`MessagingV2TimelineProjector` + `ChatDao` + 会话同步；涉及 Room 事务与外键，必须配合真实旧库/新库迁移测试。风险点是占位会话的名称/参与者短期不完整，需要 UI 回退。

### P0-06 账号注销/删除存在确定性外键 500 与 PII/凭据残留

**证据**
- `server/src/main/kotlin/com/maodouchat/server/service/AccountLifecycleService.kt:58,80-82,92-99,111-125`
- `server/src/main/kotlin/com/maodouchat/server/service/AccountChatsCleanup.kt:111-157`
- `server/src/main/kotlin/com/maodouchat/server/service/AccountOwnedBotsCleanup.kt:106-110`
- `server/src/main/kotlin/com/maodouchat/server/service/ProfileService.kt:53-59`
- `server/src/main/kotlin/com/maodouchat/server/repository/BotLifecycleState.kt:135-140`

**影响**：先删 `PostComments` 再删 `CommentLikes`，任何被点赞评论都会让注销/管理员删号 500；空群拆除时未先删 `GroupInvitations`，有第三人历史邀请行的空群也会 FK 失败；注销后 `Users.username`、`totpSecret`、`totpBackupCodes` 未清，`findByUsername` 也不过 `deletedAt`，已注销账号仍可用 `@username` 查到；`BotWebhookOutbox` 未清，Bot 删除还会漏 `DirectChatPairs/SecretChatPairs`。

**修法要点**：按“先收集所有待删 commentIds → 删 CommentLikes → 删 PostComments”的顺序；`tearDownEmptyChat` 删 `Chats` 前先删 `GroupInvitations`；注销事务内置空 `username/totpSecret/totpEnabled/totpBackupCodes`，`findByUsername` 加 `deletedAt.isNull()` 并清用户名缓存；Bot 清理补 `BotWebhookOutbox`、配对表与空单聊回收。必须补真实 PostgreSQL 集成测试，覆盖“被点赞评论 + 第三人邀请 + 有 Webhook 的 Bot”。

**切片**：S5 C-02；S5 B02/B03/B04/B12 的 `[~]/[x]` 链路均受影响。
**改动面/风险**：删除顺序影响面大，必须在 PG 测试上验证；不要用 H2 代替外键行为。

### P0-07 `RouteParsing.parseJson` 把明文凭据写入 WARN 日志

**证据**
- `server/src/main/kotlin/com/maodouchat/server/plugins/RouteParsing.kt:20-32`

**影响**：`receiveJson<T>()` 是登录、注册、重置密码、刷新令牌、改密、删号、设备重置、开发者登录的共用入口；任一字段缺失/类型不匹配时，`text.take(200)` 会把明文密码、`refreshToken`、`totpCode`、邮箱验证码写进生产 WARN 与集中日志。

**修法要点**：删除 `body head` 原始内容；只记录 `T::class.simpleName`、异常类型和脱敏后的字段路径；不要打印可能含原始输入的 `e.message`；补一条“畸形登录 JSON 不产生请求体日志”的测试。

**切片**：S5 C-03。
**改动面/风险**：单文件低风险；但日志脱敏属于安全回归，需要在发布前 grep 所有 `parseJson` 调用方确认没有第二份请求体输出。

### P0-08 `MaodouAgentService` 跨账号泄漏 AI 对话与审批

**证据**
- `app/src/main/java/com/maodouchat/ai/agent/MaodouAgentService.kt:32-54,130-190`
- `app/src/main/java/com/maodouchat/security/SecureSessionManager.kt:81-420`

**影响**：`sessions`、`messages`、`pendingApproval`、`turnJob` 都是进程级单例缓存；登出/换号完全不清理。账号 A 用过 AI 后，账号 B 的 `init()` 因 `sessions` 非空直接跳过加载，原样展示 A 的历史与待审批工具；B 发送首条消息会把含 A 历史的 `sessions` 写进 B 的 `agent_sessions`；A 的在途 `turnJob` 还会用 B 的 live token 继续执行工具。

**修法要点**：记录 `loadedOwnerUserId`，提供 `resetForAccountChange()`（取消 `turnJob`、清空 sessions/messages/pendingApproval/streamingText、复位 ballState），在 `SecureSessionManager.purgeLocalSessionLocked` 调用；`runEngine` 捕获 `expectedOwnerUserId`，每次工具调用/落盘前过 `BackgroundSessionGate.mayContinue`。

**切片**：S3 C-03；S3 P06 的 `[~]` 链路。
**改动面/风险**：AI UI 全局单例 + 登出流程；需要 A-B-A 同进程换号测试，不能只测单账号。

### P0-09 `rebuildLocalStorage()` 后 V2 Runtime 永久未启动、lazy 仓库持有已关闭库

**证据**
- `app/src/main/java/com/maodouchat/MaodouchatApp.kt:162-171,223,230-236,300,327,501-520`
- `app/src/main/java/com/maodouchat/messaging/v2/MessagingV2Runtime.kt:124-126,153-176,233-247`
- `app/src/main/java/com/maodouchat/data/repository/NotificationCenterRepository.kt:54,113-118,336-343,362-366`

**影响**：`messagingV2Runtime.start()` / `senderKeyRetryManager.start()` 只在 `onCreate` 调一次；换号/删库重建后 `_messagingV2Runtime=null`，新实例 `started=false`，`syncNow/wakeTransport` 直接 return，V2 收发管线在同进程内 100% 瘫痪直到杀进程；`notificationCenter/userRepository/chatRepository` 是 `by lazy`，继续持有已关闭的 SQLCipher/DAO，写盘静默失败或抛 `SQLiteDatabase is closed`。

**修法要点**：在懒创建处或登录成功后的统一生命周期钩子自动 `start()`；`notificationCenter.database` 改为每次 `databaseProvider()`；`userRepository/chatRepository` 随 `_database` 重置或改为动态取 DAO；`rebuildLocalStorage` 内按“停 runtime → 停 worker → 关库 → 清引用 → 新库 → 重启 runtime”排序。

**切片**：S3 C-02；S3 C-04 的清理顺序问题同源。
**改动面/风险**：`MaodouchatApp` 生命周期核心，和 P0-10 多进程、P0-08 Agent 清理共用热点；必须一个 owner 串行改。

### P0-10 `:pushdaemon` 独立进程执行全量 `MaodouchatApp.onCreate()`

**证据**
- `app/src/main/AndroidManifest.xml:240-243`
- `app/src/main/java/com/maodouchat/MaodouchatApp.kt:245-359`
- `app/src/main/java/com/maodouchat/push/PushDaemonService.kt:17-27`

**影响**：Android 拉起 `:pushdaemon` 时会实例化 `MaodouchatApp` 并跑完整 `onCreate()`，同一 SQLCipher 文件、第二份 `PersistentSignalProtocolStore`、第二套 `MessagingV2Runtime`、第二条 WS、`SenderKeyRetryManager` 同时运行；Signal Double Ratchet 与 SQLCipher 双进程并发推进，可能造成棘轮分叉（永久 `Duplicate/BadMac`）、`SQLITE_BUSY`、双 WS 互踢；`PushKeepAlive.suppressResurrection` 是进程内变量，跨进程恒失效。

**修法要点**：优先移除 `:pushdaemon` 独立进程，回到 WorkManager/`START_STICKY` 回退；若必须保留，在 `MaodouchatApp.onCreate()` 最顶部判断 `Application.getProcessName() != packageName` 立即早退，禁止子进程初始化 DB/Crypto/WS/Runtime。

**切片**：S3 C-01；S3 P07、S5 B08 的多实例假设也受影响。
**改动面/风险**：推送保活行为变化，需要真机 Doze/后台/杀进程验证；低代码改动、高收益。

### P0-11 发件箱把 401/408/可恢复 409 判成永久失败

**证据**
- `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/OutboxFailurePolicy.kt:14,17,51-57`
- `app/src/main/java/com/maodouchat/messaging/v2/OutboxFailureClassification.kt:29-34`
- `app/src/main/java/com/maodouchat/messaging/v2/MessagingV2OutboxCoordinator.kt:154-174`
- `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/OutboxGiveUpPolicy.kt:65-76`
- `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/AttachmentSendAfterUploadPolicy.kt:35-43`

**影响**：`isPermanentFailure` 把所有 4xx（排除 408/429 与两个覆盖码）判永久；`shouldGiveUp` 对 `permanentFailure=true` 在 attempt=1 即放弃，`MessagingV2OutboxCoordinator` 删除 outbox 行并把消息标 `FAILED`。离线超过 15 分钟 token 过期后首次 flush 撞 401，或 W26 自愈窗口撞 409 `DEVICE_NOT_READY/DEVICE_IDENTITY_MISMATCH`、附件 finalize 撞 409 `ATTACHMENT_NOT_READY`，排队消息会被第一次就判死刑；S3 还指出 app 侧先判 permanent、且只取顶层 `ApiException.serverCode`，嵌套 `SignalExchangeException` 时连 `DEVICE_COVERAGE_MISMATCH` 豁免也会丢。

**修法要点**：把 401、408 与三类可恢复 409 移出永久失败；401 暂停 flush 等 token 刷新/重登，不要删 outbox；`OutboxFailureClassification` 先判 transient/recoverable 再判 permanent；`MessagingV2OutboxCoordinator` 沿 `cause` 链提取 `ApiException.serverCode`；`AttachmentSendAfterUploadPolicy` 同步纳入 401/408。

**切片**：S1 C-07；S3 C-06 放大；S1 C-18 并入本项。
**改动面/风险**：`OutboxFailurePolicy` 是发件箱核心分类，改错会让坏消息重试 24 小时；需要网络故障注入 + 401/409 矩阵测试，并确认 `OutboxGiveUpPolicy` 的 24h 绝对年龄仍回退。

### P0-12 来电接听后立即自动退出并挂断

**证据**
- `app/src/main/java/com/maodouchat/ui/navigation/CallNavigation.kt:53,72,95-98`
- 对照 `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/IncomingCallCoordinator.kt:22-37,60-67`

**影响**：`incomingCall` 每次重组直接 `IncomingCallCoordinator.peekPending()`，无 `remember`；点击接听后 `LaunchedEffect(pendingAccept)` 调 `answerCall` 并 `consumePending()`，随后 `callState` 变 `CONNECTING/CONNECTED` 触发重组，`:53` 读到 `null`，命中 `:95-98` `popBackStack()`，销毁 `CallViewModel` 并挂断刚接通的通话；来电页还缺 `BackHandler`。

**修法要点**：用 `remember(entry.id) { peekPending() }` 固定路由生命周期快照，或只在 `callState == IDLE && !pendingAccept` 且 `incomingCall == null` 时 pop；补 `BackHandler` 与“接听成功后不 pop”的 Compose 测试。

**切片**：S4 C-01；S2 P03 的 `[~]` 状态。
**改动面/风险**：导航/通话状态机；需要真机 Telecom 与普通来电两条路径。

### P0-13 `MaodouchatConnection` 35 秒振铃定时器在应用内接听时不取消

**证据**
- `app/src/main/java/com/maodouchat/telecom/MaodouchatConnectionService.kt:50-61,130-150,184,218-219`
- `app/src/main/java/com/maodouchat/call/IncomingCallWatcher.kt:383-387`
- `app/src/main/java/com/maodouchat/ui/screen/call/CallViewModel.kt:304`

**影响**：来电响铃创建 `MaodouchatConnection`，`init` 挂 35 秒 `ringTimeoutRunnable`；应用内来电页接听不经过 `onAnswer()`，没有任何路径 `setActive()` 或移除回调。通话接通后第 35 秒定时器触发 `CallActionBus.requestHangUp(callId, notifyPeer=true)`，正常通话被强行挂断。即使调用 `finishConnection(callId)`，也只是 `setDisconnected/destroy`，未设 `finished`、未移除回调。

**修法要点**：新增 `markAnswered(callId)`（`setActive()` + 移除回调），由 `CallViewModel` 接听成功调用；`finishConnection` 改走 `conn.finish(DisconnectCause.LOCAL)` 统一清标志/回调/引用；补 35 秒边界测试或 Telecom 真机验证。

**切片**：S3 C-16；S4 C-01/P03 同一通话链路。
**改动面/风险**：Telecom self-managed 生命周期；需要 Android 12+ 真机，不能用纯 JVM 单测替代。

### P0-14 Android 14+ 通知栏快捷回复/标已读 100% 死链

**证据**
- `app/src/main/java/com/maodouchat/quickreply/NotificationQuickReplyReceiver.kt:34-45,62-98`
- `app/src/main/java/com/maodouchat/notification/MessageNotificationService.kt:127-179`
- 对照已修复 `app/src/main/java/com/maodouchat/widget/ConversationWidgetProvider.kt:65-92`
- `app/src/main/AndroidManifest.xml:188-196,223-231`

**影响**：Manifest 与 Widget 已记录 API 34+ `getSentFromUid()` 在未 `setShareIdentityEnabled` 时对本应用 PendingIntent 返回 `INVALID_UID(-1)`；Receiver 仍按 `senderUid != null && != myUid && != SYSTEM_UID` 直接 return，导致所有通知栏“回复/标为已读”动作被丢弃。即使放行，`onReceive` 未 `goAsync()`，后台协程可被冻结；失败 Toast 在 `Dispatchers.IO` 调用无 Looper 异常并被吞。

**修法要点**：按 Widget 修复放行 `INVALID_UID(-1)`（`exported=false` 已回退）；`onReceive` 用 `goAsync()` 并在 `finally` finish；Toast 切 `Dispatchers.Main`；补 API 34 仪器测试。

**切片**：S3 C-12；S3 P07/M11。
**改动面/风险**：单 Receiver + 通知构造；API 34 真机/仪器验证必须。

### P0-15 WebSocket 刷新未传失败 JWT，401/1008 死循环

**证据**
- `app/src/main/java/com/maodouchat/network/WebSocketTransport.kt:221-224,235-238,259-263,298-318`
- `app/src/main/java/com/maodouchat/network/ApiService.kt:214-241,311-319`

**影响**：WS 握手 401/403 或 1008 时，`refreshTokenThenReconnect()` 调 `refreshAccessTokenForCurrentSession()`，后者 `refreshAccessToken(expectedUserId=userId)` 的 `failedAccessToken` 默认 null；只要本地 `diskExp > now + 5s`，短路分支直接返回刚被 WS 拒绝的旧 JWT，完全不请求 `/api/auth/refresh`。WS 拿同一失效 token 重连再 401，形成高频死循环；该协程还未存入 `reconnectJob`，无防重入。

**修法要点**：`refreshAccessTokenForCurrentSession(failedAccessToken)` 接收 `authToken.get()` 并透传；`refreshTokenThenReconnect()` 的协程赋给 `reconnectJob`/独立 `refreshJob`；补“本地 token 未过期但服务端拒绝”的测试。

**切片**：S3 C-09；S3 A02/A05 `[x]` 虚勾。
**改动面/风险**：`WebSocketTransport` + `ApiService` 共享刷新语义；和 P0-01 W26 的 401 处理有交互，需同一 auth owner 复核。

### P0-16 `domain/contacts` 跨账号门禁参数恒真

**证据**
- `domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/DefaultContactsRealtimeSyncCoordinator.kt:37-46`
- `domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/DefaultContactMutationUseCase.kt:58,101,140`
- `domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/DefaultFriendRequestUseCase.kt:41,132,198,265,315`
- 接线：`app/src/main/java/com/maodouchat/contacts/sync/ContactsRealtimeSyncGateways.kt:26-28`；`app/src/main/java/com/maodouchat/contacts/AndroidContactUseCasesWiring.kt:28-34,56-66`；`app/src/main/java/com/maodouchat/security/BackgroundSessionGate.kt:23-32`

**影响**：三处把 `expectedOwnerUserId` 同时作为 `expectedUserId` 与 `liveUserId` 传给三参 `mayContinue`，该重载不读 `CurrentSession`，账号一致性恒真；`handleEvent` 在 `syncMutex.withLock` 挂起点后不再复检；好友请求接受/删除在登出清库期间仍写 Room/`FriendCacheStore`，会把旧账号的实时好友/在线事件写进新账号或正在清理的库。

**修法要点**：端口收窄为单参 `sessionMayContinue(expectedOwnerUserId)`，app 侧绑定无参实时读取重载；在 `withLock` 内和 API 返回后复检；补切号/清库并发测试。

**切片**：S2 C-01；S2 A04（报告口径）门禁问题。
**改动面/风险**：`domain/contacts` 端口签名 + app 接线；纯 JVM 测试可覆盖策略，A-B-A 需集成测试。

### P0-17 会话列表过期请求反向抛出异常导致闪退

**证据**
- `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListLoadCoordinator.kt:237-249`

**影响**：连续两次 `loadChats()` 时，前一个过期请求（`requestId != loadChatsRequestId`）若抛 `IOException/SocketTimeout/HTTP 500`，`:242` 直接 `throw error` 到 `viewModelScope.launch` 顶层，无默认 `CoroutineExceptionHandler`，App 崩溃；`:243` 的 `runCatching` 还会吞 `CancellationException`。

**修法要点**：过期请求直接 `return@launch`，不要抛；`runCatching` 改显式 `try/catch` 并先重抛取消；补并发刷新/断网测试。

**切片**：S2 C-03。
**改动面/风险**：单文件低风险。

### P0-18 管理后台排名接口 100% 500

**证据**
- `server/src/main/kotlin/com/maodouchat/server/service/OperationsRankingQueries.kt:25`
- `server/src/main/kotlin/com/maodouchat/server/db/MessagingV2Tables.kt:14`
- `server/src/main/kotlin/com/maodouchat/server/db/SchemaMigrationMessaging.kt:97`

**影响**：`MessagingV2Messages.senderUserId` 为普通 varchar，为兼容 `"system"` 已无 `Users.id` 外键；Exposed 无参 `innerJoin` 依赖列级 ForeignKey 推导连接条件，无外键直接抛 `IllegalStateException`，`GET /api/admin/ranking` 必然 500。

**修法要点**：改显式 `MessagingV2Messages.join(Users, JoinType.INNER, MessagingV2Messages.senderUserId, Users.id)`；补路由/仓储集成测试（H2 不够，需 PG）。

**切片**：S5 C-01；S5 B13 `[x]` 子项。
**改动面/风险**：单查询低风险；但必须确认真实 PG 上 `senderUserId` 的类型/索引与旧库一致。

### P0-19 `PLAY_RECEIPT` 被内容策略 100% 拒收

**证据**
- `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/MessagingV2ContentPolicy.kt:15-16,58-61`
- `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/DecryptedEnvelopeContent.kt:14-18`
- `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/DuplicateEnvelopeRecovery.kt:45`
- 发送/投影：`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/OutboxReceiptEvents.kt:23-27`、`app/src/main/java/com/maodouchat/messaging/v2/MessagingV2Outbox.kt:150-168`、`app/src/main/java/com/maodouchat/messaging/v2/MessageEventProjector.kt:142`

**影响**：发送端入队 `PLAY_RECEIPT`，投影器也有分支，但接收端 `RECEIPT_ACTIONS` 只有 `DELIVERY_RECEIPT/READ_RECEIPT`，所有语音播放回执解密后被判无效并进 dead-letter，`playedAt` 永不投影，M06 的播放回执端到端永远不生效。

**修法要点**：加入 `MessagingV2EventAction.PLAY_RECEIPT`；补 `decryptedEnvelopeContent("RECEIPT", PLAY_RECEIPT)` 端到端单测；顺手检查 `DuplicateEnvelopeRecovery` 同一路径。

**切片**：S1 C-01；S1 M06 `[x]`。
**改动面/风险**：单策略低风险，但需要协议回归测试防止把其他 receipt 类型误放行。

### P0-20 AI 流式在 Anthropic/OpenAI Responses 下 100% 失败

**证据**
- `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/OpenAiCompatChatClient.kt:28,45-58`
- `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/AgentSessionEngine.kt:45-50`
- `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/AgentChatStreamPolicy.kt:7-8`
- `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/LocalAiChatCompletionsCodec.kt:25,32`
- `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/LocalAiAnthropicEncode.kt:20`
- `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/LocalAiResponsesEncode.kt:18`
- `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/LocalAiSseCodec.kt:9-54`
- 对照未合入 `origin/md-ai-loop-r16-ai-inbox`（`32a2285ca`，PR #2481）

**影响**：当前 `main` 仍是“读完整个响应再 parseSSE”的假流式，Agent 恒传 `onDelta=null`；Anthropic/Responses 协议发出 `"stream":true` 后，`LocalAiSseCodec` 只认 OpenAI Chat Completions 的 `choices[0].delta`，完全不认 `content_block_delta` / `response.output_text.delta`，必然 `empty stream` 再回落整段多行 SSE 解析，两次失败；配置这两种协议且开流式的改写/摘要/回复 100% 报错。

**修法要点**：按协议分派 SSE 行解析器（Chat Completions / Anthropic `content_block_delta` / Responses `response.output_text.delta`）；未实现前让 `AgentChatStreamPolicy.shouldStream` 对这两种协议返回 false；推进 PR #2481 合入并在真实 OpenAI/DeepSeek/OpenRouter/Ollama 网关做流式与 tool_calls 冒烟。

**切片**：S1 C-19；S3 AI 相关 C-23 的 `[~]`。
**改动面/风险**：协议解析 + PR 合入；需要真实网关，单测只能覆盖已知 chunk 变体。

### P0-21 WebRTC `.so` 下载源站校验可被 URL 权威段绕过

**证据**
- `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/WebRtcNativeDownloadPolicy.kt:18-32`

**影响**：`isOriginTrusted` 用 `substringAfter("://").substringBefore('/').substringBefore(':')` 手工截主机，未处理 `userinfo@`、query、fragment：`https://chat.mdou.me:443@evil.com/lib.so` 被判可信而 OkHttp 实际连 `evil.com`；`https://evil.com?.mdou.me`、`http://127.0.0.1:80@evil.com` 同样绕过。该函数保护的是动态下载并 `System.load` 的可执行 `.so`，一旦 URL 可注入即为代码执行边界。

**修法要点**：改 `java.net.URI`：`userInfo == null`、`host` 非空且无空白/反斜杠；仅 `https` 精确匹配白名单/`.mdou.me` 后缀；本地回环仅 `10.0.2.2/localhost/127.0.0.1` 且无 userinfo；补恶意 URL 表单测。

**切片**：S2 C-04；S3 C-10 的 WebRTC loader 重定向复核同源。
**改动面/风险**：纯策略低风险，但必须同时修 `WebRtcNativeLibraryLoader` 的最终 `response.request.url` 复核，否则重定向仍可绕过。

### P0-22 通话画中画不可达且 `autoEnterEnabled` 永不复位

**证据**
- `app/src/main/java/com/maodouchat/MainActivity.kt:238-245,353-374`
- `app/src/main/java/com/maodouchat/navigation/NavRoutes.kt:23`
- `app/src/main/java/com/maodouchat/ui/screen/call/CallScreen.kt:211-228`
- S4 C-06 交叉：`app/src/main/java/com/maodouchat/MainActivity.kt:363-371`

**影响**：`currentNavRoute` 是填充后的 `"call/u1/Bob/VIDEO"`，而 `Routes.CALL` 是模式串 `"call/{contactId}/{contactName}/{callType}"`，等值比较恒 false，通话中按 Home 永远进不了 PiP；只有无参 `INCOMING_CALL` 能命中。Android 12+ 一旦来电页 `setAutoEnterEnabled(true)`，离开通话页从不 `setAutoEnterEnabled(false)`，之后在聊天/设置/密聊/登录按 Home 都会误进 PiP。

**修法要点**：保存 `routePattern` 或用 `route == INCOMING_CALL || route.startsWith("call/")`；随路由实时调用 `setPictureInPictureParams(...setAutoEnterEnabled(inCall))`，离开通话页置 false；`CallScreen` 的显式入口同样在 `onDispose` 复位。

**切片**：S3 C-17 + S4 C-06（原 P0 + P1 合并）。
**改动面/风险**：`MainActivity` 与通话页共享 PiP 状态，必须一个 owner；真机 Android 12+ 验证进入/退出/挂断三段。

### P0-23 双栏/跳密聊复用旧 `ChatDetailViewModel`

**证据**
- `app/src/main/java/com/maodouchat/ui/navigation/MainContainerRoute.kt:229`
- `app/src/main/java/com/maodouchat/ui/navigation/AdaptiveChatDetailDestination.kt:33-59,75`
- `app/src/main/java/com/maodouchat/ui/navigation/TwoPaneDetailHost.kt:75-128`
- `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailScreen.kt:23`
- `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailViewModel.kt:36`

**影响**：Navigation Compose 2.7.7 + 同路由模式 `chat/{chatId}` + `launchSingleTop=true` 会复用栈顶 `NavBackStackEntry` 与 `ViewModelStore`；`ChatDetailScreen` 用无 key 的 `viewModel()`，VM 只在 init 读一次 `chatId`。双栏点会话 B 右栏仍显示 A 的消息/发送目标；手机端“发起密聊”跳同路由时复用普通单聊 VM，用户以为进密聊实际发到普通会话。双栏还丢 `messageId`、`onOpenProfile`、`onOpenCallHistory`。

**修法要点**：`viewModel(key = chatId)` 或对同路由不同 `chatId` 改用 `popUpTo` 非复用导航；双栏路由补 `messageId` 与两个回调；补双栏切会话/单聊转密聊的 Compose 测试。

**切片**：S4 C-05；S4 U01/U02。
**改动面/风险**：导航参数与 VM 作用域，容易引入返回栈回归；需要手机/平板双形态验证。

---

## 2. P1 清单

> 按域分组。每条给出合并编号、来源、证据与修法要点；同一域内按“先止血、后收敛”排序。

### 2.1 消息协议、发送与自愈

- **P1-MSG-01 V2 入站前向兼容未接通**：证据 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/DecryptedEnvelopeContent.kt:6`、`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/DuplicateEnvelopeRecovery.kt:6`、`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ServiceEnvelopeContent.kt:6`、`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/MessagingV2ContentPolicy.kt:10-18,71`。三处 `Json { ignoreUnknownKeys=false }`，DATA 只收 v1/v2、EVENT/RECEIPT/SERVICE 只收 v1，`ContentEnvelope/decodeContentEnvelopeFailSafe` 在 app 生产零引用。改为忽略未知键 + 对未知高版本降级占位，补跨版本兼容单测。S1 C-02。
- **P1-MSG-02 已读回执失败后永不重试**：证据 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatMessageStatusObservationController.kt:64-80,102-107`、`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatReadWatermarkPolicy.kt:35-40`。本地先写 `READ`，入队失败的回滚仍按 `status != READ` 过滤，下一轮永远选不中。把“本地已读投影”与“待入队回执水印”分离持久化。S1 C-03。
- **P1-MSG-03 `ChatMessageLoadingController` 四重缺陷**：证据 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatMessageLoadingController.kt:93-95,126-131,148,171,175,209-213,228-232`。`loadOlderMessages` 是空实现；多次 suspend 后直接覆盖 `uiState.value`；回退把 `chatId` 当 `throughMessageId`；群 SenderKey 双次失效。恢复游标分页、`uiState.update`、修正 ID、删重复失效块。S1 C-04。
- **P1-MSG-04 发送命令门面幂等与唯一入口未闭环**：证据 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/DefaultConversationCommandFacade.kt:29-36,102-105,148-151`、`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatOutgoingFacade.kt:33,50-64`、`app/src/main/java/com/maodouchat/MaodouchatApp.kt:187-205`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailDeps.kt:185-193`、`app/src/main/java/com/maodouchat/ai/agent/AgentMessagingSendTools.kt:20-49`。幂等表 TOCTOU、纯内存/无界/无账号键、每次新建实例；主聊天与 Agent 发送绕过门面。改为单例 + 持久化 `(owner,idempotencyKey)` 幂等 + 统一 `ChatOutgoingFacade/AgentSend` 入口。S1 C-08；S3 C-23 的 Agent 绕过部分并入。
- **P1-MSG-05 durable 提交后被后置异常覆写为 FAILED**：证据 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/OutgoingMessageCoordinator.kt:55-73`、`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatComposerSendController.kt:123-138,150-165`。`committed=true` 后 `afterDurableCommit` 异常仍走失败分支，`runCatching { persistFailedMessage }` 还吞取消；换号时 `afterDurableCommit` 早于 `isOwnerSessionCurrent`。提交后副作用只记 convergence warning，不再改状态。S1 C-09。
- **P1-MSG-06 转发协调器：吞取消、忽略幂等键、旧重载绕过隐私**：证据 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/DefaultConversationForwardCoordinator.kt:204-284,289-337`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailDeps.kt:224-252`。`ForwardRequest.idempotencyKey` 全文件零引用；`forward(request)` 未去重目标、未查密聊/PIN、附件转发绕过 `commandFacade`；旧重载不走 `ForwardPolicy`。统一 `ForwardRequest + ForwardPolicy + commandFacade`，按 `idempotencyKey+target` 确定性去重。S1 C-10。
- **P1-MSG-07 定时消息计数/控制器主线程阻塞**：证据 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ScheduledMessageController.kt:30-186`、`app/src/main/java/com/maodouchat/scheduling/AndroidConversationScheduleBackend.kt:31-33,44-61`、`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListLocalProjectionCoordinator.kt:64-85,111-118,195-218`。同步非 suspend 接口迫使 `runBlocking(Dispatchers.IO)`；`addScheduled` 的 `upsertBlocking` 漏包 `onDb`；`observeReceipts` 每次 `chatsFlow` 做 O(N) 查询并吞取消。改 suspend/`scope.launch(ioDispatcher)`，聚合已读查询。S1 C-12 + S2 C-09。
- **P1-MSG-08 `ThreadLocal<MessageDigest>` 漏 `reset()`（附件 + 官方 APK）**：证据 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/EncryptedAttachmentCrypto.kt:24-29,183-197`、`app/src/main/java/com/maodouchat/update/OfficialApkInstaller.kt:30-32,61-94,186-190,206-224`、`app/src/main/java/com/maodouchat/update/AppUpdateDownloadWorker.kt:32-36`。两处都直接 `digest.get().digest(...)`；异常路径残留会污染下一次摘要，导致缓存误判损坏或合法 APK 签名校验失败。统一 `get().also { it.reset() }`；同时重抛取消、加下载上限，后台安装改通知 `PendingIntent`。S1 C-15 + S3 C-22。
- **P1-MSG-09 附件状态机转移表缺失且生产未接入**：证据 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/AttachmentTransfer.kt:12-24`、`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/AttachmentWorkerPolicy.kt:21-27`、`app/src/main/java/com/maodouchat/attachment/TransferRepository.kt:40-49`。`canTransition` 禁止 `FAILED->CANCELLED`、不允许 `FAILED/PAUSED->FINALIZING`；状态机只在单测调用。补转移并在 `updateStatus` 统一守卫。S1 C-16。
- **P1-MSG-10 `cancelFileTransfer` 离页中断/未查结果即删/URI 权限泄漏/chatId 错绑**：证据 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatFileTransferController.kt:144-179,180-193`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailDeps.kt:788-789`。统一 `applicationScope + ioDispatcher`，只在 `cancel()` 返回 true 才删消息并释放权限，接线用传入 `chatId`。S1 C-17。
- **P1-MSG-11 AI HTTP 取消未挂接 `Call.cancel()`**：证据 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/OpenAiCompatChatClient.kt:43-45`、`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/OpenAiCompatVisionClient.kt:48-50`、`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/OpenAiCompatAudioClient.kt:44-46`。三处 `execute()` 阻塞，协程取消后连接仍读到 readTimeout。封装 `Call.awaitCancellable()`。S1 C-20。
- **P1-MSG-12 `TypingPresenceStore` 三重并发缺陷**：证据 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/TypingPresenceStore.kt:30-41,75-97`。重复 `start()` 叠加 collector；旧定时器无条件清新的 `expiryJobs[chatId]`；`stop(chatId)` 不比 userId，A 停打会清掉 B 的输入态。保存 `collectorJob`、generation/Job 校验、按 `(chatId,userId)` 维护。S1 C-23。
- **P1-MSG-13 多端“取消标未读”永久死锁/批量已读不回写服务端**：证据 `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListUnreadPolicy.kt:42-52`、`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListRemoteMergePolicy.kt:47-56`、`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListUnreadBatchCoordinator.kt:71-103`。`localMarked=true` 无条件覆盖服务端 false，无视 `settingsUpdatedAt`；批量已读只改本地，不 `updateChatSettings(markedUnread=false)`；回执循环无 try/catch/逐条门禁。删无条件保真分支，批量已读同步服务端。S2 C-06。
- **P1-MSG-14 会话列表/群详情实时收集器一次异常永久断流**：证据 `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListRealtimeCoordinator.kt:203-213`、`domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupDetailRealtimeObserver.kt:46-56,100-111`。collect 内 Room 写/SenderKey 失效无 try/catch，`GroupDetailRealtimeObserver:48` 未切 IO。每条事件包 `try/catch`（先重抛取消），写入切 IO。S2 C-07。
- **P1-MSG-15 `MessagingV2Runtime` 冷启动固化空 ownerUserId**：证据 `app/src/main/java/com/maodouchat/messaging/v2/MessagingV2Runtime.kt:40-43,190`。`outbox/deadLetterCount` 在未登录时构造，永久查询 `ownerUserId=""`，登录后计数恒 0。改 `sessionContexts.flatMapLatest` 动态绑定。S3 C-06（outbox 分类部分已并入 P0-11）。
- **P1-MSG-16 `MessageEventProjector` 吞取消且撤回预览早发**：证据 `app/src/main/java/com/maodouchat/messaging/v2/MessageEventProjector.kt:103-106,158-172,191-217`。`step` 捕获 `Exception` 不先重抛取消；`applyRevoke` 在外层事务未提交时 `emitChatListPreviewRefresh`，列表可能读到旧正文。重抛取消，预览移到事务返回后。S3 C-07。
- **P1-MSG-17 `AttachmentTransferFinalizer` 取消释放锁必失效/重试耗尽未标 FAILED**：证据 `app/src/main/java/com/maodouchat/attachment/AttachmentTransferFinalizer.kt:186-193,298-310`、`app/src/main/java/com/maodouchat/attachment/AttachmentTransferUseCase.kt:183-198`。取消态直接调用 suspend `releaseSending` 会在第一挂起点再抛；重试耗尽只改 `attachment_transfers` 不改 `messages.status`。释放锁包 `NonCancellable`，耗尽同步标 `FAILED`。S3 C-08。
- **P1-MSG-18 切服事务先清 Token/回滚丢 refreshToken/吞取消**：证据 `app/src/main/java/com/maodouchat/settings/server/ServerSwitchTransaction.kt:38-74`、`app/src/main/java/com/maodouchat/network/ApiService.kt:441-458`。先 `tokenManager.clear()` 导致服务端 logout/退推/停定位读不到 token；回滚只恢复 accessToken/userId，丢 refreshToken/expiry；`executeForText` 20+ 端点直抛原始 HTTP body。删提前 clear，复用原子 `ApiConfig.switchServer`，`executeForText` 走 `ApiHttpErrors.apiExceptionFromHttp`。S3 C-11。

### 2.2 隐私与密聊

- **P1-PRIV-01 密聊语音播放回执泄露 + 入队失败不重试**：证据 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatVoicePlaybackReporter.kt:25-62`。未检查 `shouldSkipReadReceipts`，密聊播放语音会向对端发 `PLAY_RECEIPT`；入队前就记 `playedEnqueued`，失败永不重报；`catch(Exception)` 吞取消。入口加密聊门禁、成功后记账、先重抛取消。S1 C-06。
- **P1-PRIV-02 `ChatExportController` DB 异常伪装空会话/漏切号门禁/字段错位**：证据 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatExportController.kt:58,68,76-87,88-110,161-163`。读库异常 `emptyList()` 后提示 `EXPORT_EMPTY`；`exportChatHistory` 全程不 `sessionMayContinue`；提示写 `infoMessage` 而清理读 `exportInfoMessage`。异常落 `EXPORT_FAILED`，读/写/分享前复检，统一字段。S1 C-24（PIN 策略部分见 P0-04）。
- **P1-PRIV-03 创建密聊漏挂起后切号门禁/透传内部码**：证据 `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListMutationCoordinator.kt:291-354`。`createChatRemote` 成功后 `touchSecretChat/cacheChats/setCreatedSecretChatId` 不复检；`runCatching` 吞取消；`error.message` 直出。成功后复检、显式 try/catch、错误码枚举映射。S2 C-05。
- **P1-PRIV-04 `DefaultSecretConversationController` 冷启动主线程 fail-open 丢 `FLAG_SECURE`**：证据 `app/src/main/java/com/maodouchat/security/DefaultSecretConversationController.kt:46-98,163-187,210-224`、`app/src/main/java/com/maodouchat/MainActivity.kt:273-283`、`app/src/main/java/com/maodouchat/MaodouchatApp.kt:519`。`capabilities()` 在 Main 线程同步查库，Room 抛 `IllegalStateException` 被 `getOrDefault(false)` 吞成“非密聊/未锁”，MainActivity 立即撤掉乐观 `FLAG_SECURE`；`init` 两路无限 collect 无 close，`rebuildLocalStorage` 只置空引用，旧收集器泄漏。改 suspend/IO 或 fail-closed，持可取消 Job，8 处 catch 重抛取消。S3 C-19。
- **P1-PRIV-05 换卡看门狗不擦磁盘密聊媒体/阅后即焚登出不取消且 REPLACE 推迟**：证据 `app/src/main/java/com/maodouchat/security/SecretSurfaceWatchdogWorker.kt:34-38`、`app/src/main/java/com/maodouchat/security/SecretChatSession.kt:20-33`、`app/src/main/java/com/maodouchat/security/DisappearingMessageDestructionWorker.kt:31-35,76-80`、`app/src/main/java/com/maodouchat/security/DefaultSecretConversationController.kt:143-148`。SIM 变更只清内存 surface，不删磁盘媒体/索引；登出不取消 `disappearing_messages`；`liveUserId=null` 仍继续扫描；`armOnRead` 用 `REPLACE` 按 chatId 覆盖，持续收消息可无限推迟旧消息销毁。换卡走 `MediaCache.deleteAllSecretChatMedia` + 全量 `listSecretChatIds`；登出 `cancelAllWorkByTag`; 登出早退；按最早到期调度。S3 C-20。
- **P1-PRIV-06 会话列表长按菜单对密聊/PIN 泄密 + E2EE 标记取错参与者**：证据 `app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListScreenDialogs.kt:111-160,224-239`、`app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListContent.kt:385`。长按可复制真实名称、查看真实资料、清空本地历史不验 PIN/不走 `SensitiveActionGate`；`identityChanged` 用 `participants.firstOrNull()` 而非 `ChatPeerPolicy.peer`。按 `isSecret/isLocked` 收敛菜单，清空历史走 PIN/敏感门禁；改用 `ChatPeerPolicy.peer`。S4 C-09；S2 C-19 的 `firstOrNull` 家族见 P2-UI-02。

### 2.3 通话

- **P1-CALL-01 出站信令共享游标但并发无序发送**：证据 `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallSignalingSender.kt:51-73`、`domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallSignalingOrderPolicy.kt:11-15`、`domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallSignalingIngressController.kt:200,246-248`、`server/src/main/kotlin/com/maodouchat/server/service/CallSignalValidation.kt:50-68`。调用线程先分配 `(epoch,sequence)`，每条信令独立 `scope.launch`；`offer/answer` 走 REST 时后发的 ICE 可先到，把水位推高，晚到的 `offer/answer` 被判 `CALL_SIGNAL_STALE`/`DROP`；群呼所有成员共享一个游标，服务端水位又不含 `toUserId`，成员 B 的 seq=2 会杀掉成员 A 的 seq=1。按 `(callId,toUserId)` 分配并与服务端三元组对齐；同目标串行/单消费者 Channel；补弱网/群呼测试。S2 C-15。
- **P1-CALL-02 单聊通话中第三方 `offer` 静默丢弃不回 busy**：证据 `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallSignalingAdmissionPolicy.kt:24-40`。`shouldAcceptSignal(false,"B","C")` 返回 false 后直接 `DROP`，走不到 `BUSY_REJECT`；主叫 C 只能空响 30 秒。先规范化类型，`!shouldAcceptSignal && type=="offer" && fromUserId` 时 `BUSY_REJECT`，其余 DROP。S2 C-16。
- **P1-CALL-03 群呼绕过开关且丢 `callLogOwnerUserId`**：证据 `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallOutgoingCallController.kt:151-183`、`domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallSessionResetController.kt:28-35`、`app/src/main/java/com/maodouchat/call/CallLogStore.kt:36-41`。`startGroupCall` 不查 `callsEnabled`/`callTypeEnabled`；`resetForNewGroupCall` 不设 `callLogOwnerUserId`，`endCall` 又不复位，换号后群呼记录被静默拒绝或绕过切号守卫。补入口守卫、快照/复位 owner。S2 C-17。
- **P1-CALL-04 `CallIceRecovery` 用实时 session 而非快照 + 原生线程竞态**：证据 `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallIceRecovery.kt:23-26,80-96`。`delay(5000)` 后 `callSessionGate.isCurrent(activeCallSession())` 恒真；非 volatile `iceReconnectJob` 与主线程 `endCall` 竞态可产生不可取消孤儿协程，并误伤下一通。launch 前捕获 session，统一主线程/串行作用域操作 job/attempts。S2 C-18。
- **P1-CALL-05 `IncomingCallWatcher` 固化 owner/响铃前全量拉用户目录**：证据 `app/src/main/java/com/maodouchat/call/IncomingCallWatcher.kt:57-70,345-357`、`app/src/main/java/com/maodouchat/ui/navigation/CallNavigation.kt:36-45`。`signalOwnerUserId` 只在启动读一次，冷启动可能为空/旧号，永久丢弃后续来电信令；`resolveCallerAndNavigate` 在 `setPending/navigate` 前走网络 `UserNetworkRepository().users()` 拉全量用户，弱网 30s 超时会拖死响铃。每条事件动态读 `CurrentSession.ownerUserId`，先查本地 `userDao().getUserById` 立即响铃，昵称异步回填。S3 C-18。

### 2.4 通知与后台

- **P1-NOTIF-01 通知中心群邀请条目点击无响应**：证据 `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/NotificationCenterOpenController.kt:47-74`、`app/src/main/java/com/maodouchat/notification/SocialNotificationService.kt:185`、`core/model/src/main/kotlin/com/maodouchat/core/model/AppLinkSanitizers.kt:54`。`when(dest)` 漏 `GroupInvitesTab`，且无 `GROUP_INVITE` 空 deeplink 回退，全部落 `None`。补分支导航群邀请/联系人页。S2 C-08。
- **P1-NOTIF-02 `QuickReplyPolicy` 把 `elapsedRealtime()` 持久化，重启后负差丢消息**：证据 `app/src/main/java/com/maodouchat/quickreply/QuickReplyPolicy.kt:109-119`、`app/src/main/java/com/maodouchat/quickreply/DefaultQuickReplyUseCase.kt:78-81`。重启后 `now-last` 为负，`< 5s` 成立，常见短语被静默当重复丢弃数天。改 `last>0 && now>=last && now-last<window`，或改纯内存/墙钟校验。S3 C-13。
- **P1-NOTIF-03 `PushKeepAliveService` 缺 Android 15 `dataSync` `onTimeout`/断网不解绑/销毁不取消**：证据 `app/src/main/AndroidManifest.xml:73,235-238`、`app/src/main/java/com/maodouchat/push/PushKeepAliveService.kt:46,84-104,163-178,200-219`。`targetSdk=36` 的 `dataSync` FGS 每 24h 限 6h，超时未 `stopSelf` 会 `ForegroundServiceDidNotStopInTimeException`；`onLost` 从不 `bindProcessToNetwork(null)`；`onDestroy` 不 `scope.cancel()`。补 `onTimeout` 立即停止、精确解绑、取消协程。S3 C-14。
- **P1-NOTIF-04 登出清理顺序/Worker 重排/前台状态/小组件/群成员缓存**：证据 `app/src/main/java/com/maodouchat/security/SecureSessionManager.kt:93,210-218,392-396`、`app/src/main/java/com/maodouchat/MainActivity.kt:156,158`、`app/src/main/java/com/maodouchat/MaodouchatApp.kt:226-228`、`domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupMembershipStore.kt:65-72`。先删库后停 Runtime/Worker；周期 Worker 只 onCreate 注册，登出再登录不重排；`appInForeground=false` 让同进程重登录后前台消息误弹托盘；小组件不刷新；`clear()` 只清 Map 不置空已派发 `MutableStateFlow`，订阅者保留旧账号群成员。先停再删，登录成功重排，移除无条件 false，登出刷新 Widget，`clear()` 先 `values.forEach { it.value=null }`。S3 C-04 + S2 C-14。

### 2.5 服务端鉴权与事务

- **P1-SRV-01 频道只读被 70+ Bot 发送端点绕过**：证据 `server/src/main/kotlin/com/maodouchat/server/plugins/BotCoreSendRoutes.kt:59`、`server/src/main/kotlin/com/maodouchat/server/plugins/BotServiceMessagePublishing.kt:16-53`、`server/src/main/kotlin/com/maodouchat/server/repository/ServiceMessagePublishing.kt:39,102`。仅 `sendMessage` 检查 `CHANNEL`，底层 `insert/publish` 不查，非频道主 Bot 可经媒体/贴纸/投票/转发等全部广播。把 `ChatType.CHANNEL` 权限下沉到 `ServiceMessageRepository.publish/insert` 事务内。S5 C-04。
- **P1-SRV-02 Sealed-Sender 证书不校验 deviceId 范围与归属**：证据 `server/src/main/kotlin/com/maodouchat/server/plugins/SignalSealedSenderRoutes.kt:20-38`。端点直接信任 query `deviceId`，不校验 `1..255`、不查 `SignalDevices.CONFIRMED`、不比对 JWT 绑定 `signalDeviceId`。从会话绑定取 deviceId，或强制范围+归属+状态。S5 C-05。
- **P1-SRV-03 附件上传/下载四重漏洞**：证据 `server/src/main/kotlin/com/maodouchat/server/plugins/AttachmentDirectDownloadRoutes.kt:37-54`、`server/src/main/kotlin/com/maodouchat/server/plugins/AttachmentUploadSessionQueryRoutes.kt:41-44`、`server/src/main/kotlin/com/maodouchat/server/plugins/AttachmentUploadSessionChunkRoutes.kt:53-56`、`server/src/main/kotlin/com/maodouchat/server/service/UploadSessionCreation.kt:35-55,100-120`、`server/src/main/kotlin/com/maodouchat/server/plugins/RateLimitInstall.kt:55-79`。过期检查在 `COMMITTED`/`isParticipant` 前，且无视 `removeUncommitted()` 返回值直接删 Blob，竞态可销毁已提交附件；常规客户端上传不查 `isMediaUploadEnabled()`；不查 `CHANNEL`/1:1 拉黑；IP 黑名单在附件/WebRTC/APK 路径提前 return。权限前置、仅在 `removeUncommitted()==true` 时删、补开关/频道/拉黑、黑名单移到豁免前。S5 C-06。
- **P1-SRV-04 开发者认证接口 `Cache-Control: public`**：证据 `server/src/main/kotlin/com/maodouchat/server/plugins/Caching.kt:18-19,34-42`。`/api/developer/health` 返回 botId/webhookUrl/pendingUpdates 等私有元数据，却发 `public,max-age=60`，CDN/共享代理可把 Bot A 的状态分发给他人。鉴权接口统一 `private,no-store` + `Vary: Authorization, X-Bot-Token`。S5 C-07。
- **P1-SRV-05 认证防爆破/验证码锁定/开发者登录三缺口**：证据 `server/src/main/kotlin/com/maodouchat/server/service/EmailVerificationSend.kt:36-44,48,86`、`server/src/main/kotlin/com/maodouchat/server/service/EmailVerificationCore.kt:36-40`、`server/src/main/kotlin/com/maodouchat/server/plugins/DeveloperAccountSessionLoginRoutes.kt:45-70`、`server/src/main/kotlin/com/maodouchat/server/plugins/SignalKeyDeviceResetRoutes.kt:32-65`、`server/src/main/kotlin/com/maodouchat/server/plugins/AccountSecurityPasswordRoutes.kt:18-35`、`server/src/main/kotlin/com/maodouchat/server/plugins/AccountSecurityDeleteRoutes.kt:29-76`。重发旧验证码复用同码却清零 `attemptCounter` 并延长 TTL；开发者登录无 `LoginAttemptGate`，且在检查白名单前返回 `requiresTotp`，成 2FA 预言机；改密/删号/设备重置无账号级频控。重发不重置计数/TTL，开发者登录先白名单后 2FA，三处敏感校验加低阈值频控。S5 C-08。
- **P1-SRV-06 4 处跨表 AB-BA 行锁反转**：证据 `server/src/main/kotlin/com/maodouchat/server/service/UploadSessionCreation.kt:36,43,101,108` vs `server/src/main/kotlin/com/maodouchat/server/messaging/v2/MessageAdmissionPolicy.kt:38,49`；`server/src/main/kotlin/com/maodouchat/server/repository/StarMessageRepository.kt:35-41` vs `server/src/main/kotlin/com/maodouchat/server/db/MessagingV2Tables.kt:68-70`；`server/src/main/kotlin/com/maodouchat/server/repository/GroupInvitationResponding.kt:18-33` vs `server/src/main/kotlin/com/maodouchat/server/repository/GroupInvitationIssuing.kt:27-29,79-99`；`server/src/main/kotlin/com/maodouchat/server/repository/GroupMemberAdditions.kt:99-100` vs `server/src/main/kotlin/com/maodouchat/server/service/AccountLifecycleService.kt:56-58`。统一全局锁序（Users→BotApps→Chats→Participants/Invitations/Messages），高竞争事务补 `withSerializationRetry`。S5 C-09。
- **P1-SRV-07 无界 `IN (...)` / 全表扫描**：证据 `server/src/main/kotlin/com/maodouchat/server/db/MessagingV2Tables.kt:64-97`、`server/src/main/kotlin/com/maodouchat/server/repository/StarMessageRepository.kt:97-99,107-109`、`server/src/main/kotlin/com/maodouchat/server/repository/UserTagAssignment.kt:28-33,39-40`。超过 32,767 行/参数时 PG `Bind` 报 out-of-range，退群/解散/注销永久 500；收藏消息每次拉全平台全部 SECRET chatId 拼 `NOT IN`；标签列表无 limit。改 chunk/`JOIN`/`EXISTS`/SQL 侧 limit。S5 C-10。
- **P1-SRV-08 无界内存/CPU/连接池/WS 放大**：证据 `server/src/main/kotlin/com/maodouchat/server/plugins/RateLimitInstall.kt:125,139`、`server/src/main/kotlin/com/maodouchat/server/service/TurnCredentialService.kt:22,58` + `server/src/main/kotlin/com/maodouchat/server/service/CallSignalSend.kt:49`、`server/src/main/kotlin/com/maodouchat/server/service/OperationsRankingQueries.kt:98-100`、`server/src/main/kotlin/com/maodouchat/server/plugins/SocketInbound.kt:55-63`、`server/src/main/kotlin/com/maodouchat/server/plugins/RealtimePublisher.kt:20-41`、`server/src/main/kotlin/com/maodouchat/server/plugins/PollPlayShared.kt:65-73`、`server/src/main/kotlin/com/maodouchat/server/plugins/AdminExportsWatermarkRoutes.kt:21-35` + `server/src/main/kotlin/com/maodouchat/server/watermark/AdminWatermarkExtractor.kt:51-94`。`rateLimitLogTimes`/`revokedCallKeys` 永不淘汰；管理存储全表读内存；PING/PRESENCE 无限流；`broadcastUserStatus` 5,000 次 N+1；群玩法每成员并发 async 抢连接池；水印 413 死代码且超时不能中止 CPU 线程。加有界 LRU/过期、SQL 聚合、WS 限流、批量可见性、Semaphore、协作取消。S5 C-11。
- **P1-SRV-09 `RuntimeConfigService` 空表穿透/锁外 clear+putAll/口径漂移**：证据 `server/src/main/kotlin/com/maodouchat/server/service/RuntimeConfigService.kt:293-311`、`server/src/main/kotlin/com/maodouchat/server/plugins/HealthInfoRoutes.kt:55`、`server/src/main/kotlin/com/maodouchat/server/plugins/ServerStatusRoutes.kt:129`、`server/src/main/kotlin/com/maodouchat/server/plugins/DeveloperPortalCapabilitiesRoutes.kt:58`、`server/src/main/kotlin/com/maodouchat/server/plugins/AdminSystemQueryRoutes.kt:170`、`server/src/main/kotlin/com/maodouchat/server/plugins/BotMemberRestrictBanRoutes.kt:87-88`。空表时 `cache.isNotEmpty()` 恒 false，每请求打库；`cache.clear()` 到 `putAll` 间读者看到空表，维护模式/IP 黑名单/注册开关回退默认；多处读静态 `allowRegistration` 或未钳位 `KEY_MAX_GROUP_SIZE`。改 `@Volatile Map` 原子替换，`loadedAt>0` 判加载，统一 getter。S5 C-12。
- **P1-SRV-10 管理安全快照键名错位，在线人数恒 `undefined`**：证据 `server/src/main/kotlin/com/maodouchat/server/plugins/AdminSystemQueryRoutes.kt:103`、`server/src/main/resources/admin/admin.js:394-395,475`。后端 `"ConnectionRegistry.onlineUsers"`，前端读 `s.onlineUsers`。改回 `onlineUsers` 并加字段断言。S5 C-13。
- **P1-SRV-11 AI 审核审计写入非法外键 `userId="moderation"` 恒失败**：证据 `server/src/main/kotlin/com/maodouchat/server/service/AiGatewayRequest.kt:99-110`、`server/src/main/kotlin/com/maodouchat/server/db/ModerationTables.kt:51`。`AiAuditLogs.userId` 外键 `Users.id`，不存在 `"moderation"`；双层 `runCatching` 吞掉，管理员永远看不到内容审核用量。传真实作者 ID，或迁移为可空并区分系统调用；至少 WARN 不再静默。S5 C-14。
- **P1-SRV-12 动态删除/评论变更 WS 无视可见性与拉黑全服广播**：证据 `server/src/main/kotlin/com/maodouchat/server/plugins/RealtimePublisher.kt:45-73`。`POST_DELETED`/评论变更向全部在线用户发 postId，PRIVATE/CONTACTS/拉黑关系全不看。PRIVATE 只发作者，CONTACTS 发作者+非拉黑好友，PUBLIC 剔除双向拉黑。S5 C-15。
- **P1-SRV-13 8 处用户/通话/打字/管理/审核门禁或清理缺口**：证据 `server/src/main/kotlin/com/maodouchat/server/plugins/SocialPostManageRoutes.kt:44-54`、`server/src/main/kotlin/com/maodouchat/server/plugins/AccountAvatarRoutes.kt:68-77`、`server/src/main/kotlin/com/maodouchat/server/plugins/CallSignalingIceRoutes.kt:15-19`、`server/src/main/kotlin/com/maodouchat/server/plugins/TypingService.kt:15-29`、`server/src/main/kotlin/com/maodouchat/server/repository/ReportModeration.kt:18`、`server/src/main/kotlin/com/maodouchat/server/plugins/AdminReportActionRoutes.kt:82,121`、`server/src/main/kotlin/com/maodouchat/server/plugins/AdminBulkBanRoutes.kt:37`/`server/src/main/kotlin/com/maodouchat/server/plugins/AdminBulkSuspendRoutes.kt:33,65`/`server/src/main/kotlin/com/maodouchat/server/plugins/AdminBulkSessionRoutes.kt:44,94`/`server/src/main/kotlin/com/maodouchat/server/plugins/AdminUserSessionRevokeRoutes.kt:73,109`、`server/src/main/kotlin/com/maodouchat/server/repository/UserBulkTotp.kt:28-31`/`server/src/main/kotlin/com/maodouchat/server/repository/UserModeratorAdmin.kt:35-38`、`server/src/main/kotlin/com/maodouchat/server/repository/GroupMemberAdministration.kt:110-118`。编辑动态漏禁发/频控；删头像漏封禁；ICE 漏封禁/禁消息；Typing 漏开关/密聊/禁言；举报状态无 `forUpdate` 可覆写已处置；审核删动态漏广播；批量封禁/禁言/撤销漏清 PushTokens，关 TOTP 漏清恢复码；群主可转给 Bot。逐条补门禁；批量统一 `revokeAllUserSessions`；`disableTotp` 清备份码；`updateReportStatus` 加锁；转让拒绝 Bot。S5 C-16。
- **P1-SRV-14 Bot 生态逻辑/频控/开关**：证据 `server/src/main/kotlin/com/maodouchat/server/plugins/BotGeoMiscPinRoutes.kt:54-95`、`server/src/main/kotlin/com/maodouchat/server/plugins/BotMediaGroupMemberRoleRoutes.kt:91-99`、`server/src/main/kotlin/com/maodouchat/server/plugins/BotInteractionCallbackRoutes.kt:26-85`、`server/src/main/kotlin/com/maodouchat/server/plugins/BotMediaVideoAnimationRoutes.kt:23-113`、`server/src/main/kotlin/com/maodouchat/server/plugins/BotGeoLocationRoutes.kt:75-115`、`server/src/main/kotlin/com/maodouchat/server/plugins/BotPollEditOpsRoutes.kt:52-70`。`unpinChatMessage` 事务外读再 toggle，竟争反置顶且响应硬编码 `pinned:false`；`setChatPermissions` 无 30 天上限；`bot-callback` 无限流；`sendVideo/animation/venue/editCaption` 漏开关。原子 `unpin`，统一 `MAX_MUTE_DURATION_MS`，接 60/min 限流，补 4 开关。S5 C-17。
- **P1-SRV-15 后台任务生命周期泄漏与 `BotWebhookOutbox` 重放缺陷**：证据 `server/src/main/kotlin/com/maodouchat/server/Application.kt:80-94`、`server/src/main/kotlin/com/maodouchat/server/service/BotWebhookOutbox.kt:73-96`、`server/src/main/kotlin/com/maodouchat/server/service/BotWebhookService.kt:45`、`server/src/main/kotlin/com/maodouchat/server/service/AiGatewayService.kt:42,111`。`MailboxRetentionService` 野协程无 Job/lease/健康探针、吞取消；`replayStalePending` 无 LIMIT、不查 Bot enabled/owner 封禁、忽略 DEAD 回退、无历史清理；`BotWebhookService.fallbackScope` 与 `AiGatewayService HttpClient` 未在 `ApplicationStopped` 关闭。迁 `MaintenanceRunner`，加分页/复核/DEAD/清理，关闭回调释放。S5 C-18。

### 2.6 UI 状态与安全门禁

- **P1-UI-01 举报/拉黑/置顶切号早退永久卡 loading + 星标持久化缺异常保护**：证据 `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatModerationController.kt:56,99,165-190`、`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatPinStarController.kt:95,181,243,272-293`。`!sessionActive` 早退不复位 `isReporting/isBlockingContact/isTogglingPin`；批量置顶 `onFailure={}`；`persistMessage` 无 try/catch，取消会回滚 UI 但服务端已成功。`finally` 复位，独立捕获非取消异常，原始错误枚举化。S2 C-10。
- **P1-UI-02 `ContactsLoadController` 反向守卫向新账号写 SESSION_EXPIRED**：证据 `domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/ContactsLoadController.kt:46-59`、`domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/ContactsRepository.kt:23-24`。`sessionMissing=true` 使 `!isCurrent && !sessionMissing` 被绕过，旧账号在途加载把 `SESSION_EXPIRED` 写到新账号 UI；每次 reload 还重建 `observeFriendsStream`。改 `if (!isCurrent) return@launch`，流只在会话变化/未启动时重建。S2 C-11。
- **P1-UI-03 `UserMergePolicy` 在线态单向棘轮 + `lastSeen` 丢失**：证据 `domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/UserMergePolicy.kt:10-18`、`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListRemoteMergePolicy.kt:19-28`。`isOnline = if (incoming.isOnline) true else existing?.isOnline` 让离线用户永不回落；会话列表构造 `User` 漏 `lastSeen`。区分轻量参与者 DTO 与权威用户同步，权威同步允许翻 false；补 `lastSeen`。S2 C-12。
- **P1-UI-04 群审计失败伪装空页/群详情无并发取消/切号后仍失效 SenderKey**：证据 `domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupAuditLoadController.kt:29-51`、`domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupDetailLoader.kt:116-160`、`domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupLifecycleCoordinator.kt:59-66`。`.getOrNull().orEmpty()` 把 403/500/超时变“没有更多”，切号早退不复位 `isLoadingMoreAudit`；`GroupDetailLoader` 无 `loadJob`/请求号，`updateState` 外读 `prevInvite` 可覆盖并发邀请；`GroupLifecycleCoordinator` 在不 current 时仍 `invalidateEpoch`。`fold` 区分失败，`loadJob`/请求号 + `updateState { current -> }`，`invalidateEpoch` 前复检。S2 C-13。
- **P1-SEC-01 动态图片下载向任意 URL 附带 Bearer JWT + WebRTC loader 不复核重定向**：证据 `app/src/main/java/com/maodouchat/network/api/MediaDownloadApiClient.kt:87-109`、`app/src/main/java/com/maodouchat/call/WebRtcNativeLibraryLoader.kt:85-89,129-155`。`downloadPostImage` 不校验 host 就加 `Authorization`，且无体积上限；loader 自动重定向但不校验最终 `response.request.url`，并吞取消。仅同源/白名单附 JWT + 25MB 上限；重抛取消、挂 `Call.cancel()`、校验最终 URL。S3 C-10。
- **P1-SEC-02 `ChatLockRepository` 限流器按实例新建 + `redistributeNow` 漏 processMutex**：证据 `app/src/main/java/com/maodouchat/data/repository/ChatLockRepository.kt:13-16,30-35`、`app/src/main/java/com/maodouchat/chatdetail/ChatDetailDataAccess.kt:74-75`、`app/src/main/java/com/maodouchat/crypto/SenderKeyRetryManager.kt:147-175,241-244`。每次进会话新建 `RateLimiter`，输错 5 次后退出重进即清零，可无限暴破 4–6 位 PIN；手动重发群 SenderKey 未与后台循环/Worker 共用 `processMutex`。限流器进程级/持久化，`redistributeNow` 整段加锁。S3 C-21。
- **P1-UI-05 深浅色双面文字不可读**：证据 `app/src/main/java/com/maodouchat/ui/component/MediaVoiceBubble.kt:284,433`、`app/src/main/java/com/maodouchat/ui/component/FileMessageRenderer.kt:138`、`app/src/main/java/com/maodouchat/ui/component/MediaLocationStickerBubbles.kt:154`、`app/src/main/java/com/maodouchat/ui/component/TextMessageBubble.kt:214,224,426,520,553,594-649`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatSearchBar.kt:109-110`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailMessageDialogs.kt:100-101`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailSafetyCode.kt:166-167`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailReadReceiptsSheet.kt:175-176`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTextAssistDialogs.kt:89-90`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailAiSummaryDialogs.kt:152,231-232`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailComposerMessageDialogs.kt:78,92-93`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailComposerTimingDialogs.kt:75,152`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailContactCards.kt:283`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailScheduleDialogs.kt:158`、`app/src/main/java/com/maodouchat/ui/component/BubbleTimeHelpers.kt:58`。14 文件 import 静态浅色 `OnSurface=0xFF191C1D`，深色黑字压黑底；浅色模式气泡外底栏误用 80% 白字。全部换 `MaterialTheme.colorScheme.onSurface`/`LocalChatPalette.textHint`，补深/浅截图测试。S4 C-07。
- **P1-UI-06 `MainTabPager` 捕获陈旧 `selectedTab`，底栏卡死/设置页锁手势**：证据 `app/src/main/java/com/maodouchat/ui/navigation/MainTabPager.kt:69-73`、`app/src/main/java/com/maodouchat/ui/navigation/MainContainerRoute.kt:265`。`LaunchedEffect(pagerState)` 只启动一次，`selectedTab` 固定为初始 0；左滑回 Chats 时 `page==selectedTab` 跳过回调，高亮卡旧 Tab；`selectedTab=SETTINGS` 时 `userScrollEnabled=false` 锁死。`rememberUpdatedState(selectedTab)` 比较当前值。S4 C-08。
- **P1-SEC-03 TOTP 双 UI 冲突/禁用 2FA 绕过敏感门禁/敏感复制无 `EXTRA_IS_SENSITIVE`**：证据 `app/src/main/java/com/maodouchat/ui/screen/settings/SettingsAccountSecurityScreen.kt:174,219`、`app/src/main/java/com/maodouchat/ui/screen/settings/SettingsTotpDialog.kt:104,139,203-214`、`app/src/main/java/com/maodouchat/ui/screen/settings/SettingsTotpSection.kt:148,170`、`app/src/main/java/com/maodouchat/ui/screen/settings/DeveloperBotsScreen.kt:216`。同页两套独立 TOTP UI，均绕过 `TotpCoordinator`；`TotpSetupDialog` 禁用按钮不 `SensitiveActionGate` 也不校验 confirmCode 长度；TOTP 密钥/URI/恢复码/Bot token 明文进剪贴板，全 app 0 `EXTRA_IS_SENSITIVE`。收敛到 `TotpCoordinator`，敏感剪贴板统一封装。S4 C-10。
- **P1-UI-07 `LoginViewModel` 后置初始化被 `viewModelScope` 取消**：证据 `app/src/main/java/com/maodouchat/ui/screen/login/LoginViewModel.kt:314-328`。`isLoggedIn=true` 后导航 `popUpTo(LOGIN){inclusive=true}` 立即销毁 VM，推送注册/保活/AI 提醒/附件对账/SenderKey 重试在挂起点被取消，`runCatching` 把取消吞成 Log.w。迁 `applicationScope`/登录完成协调器，重抛取消。S4 C-11。
- **P1-UI-08 扫码页后台不释放相机 + 相册选图强拉 1600×1600**：证据 `app/src/main/java/com/maodouchat/ui/screen/contacts/ScanScreen.kt:150-178`、`app/src/main/java/com/maodouchat/ui/screen/contacts/ScanScreenState.kt:221-225`。只 `onDispose` pause，无 LifecycleObserver；`setTargetSize(1600,1600)` 破坏纵横比，长截图二维码识别失败，Bitmap 未 recycle。补 ON_PAUSE/ON_RESUME，按 `info.size` 等比，识别后 recycle。S4 C-12。
- **P1-UI-09 阅后即焚视频重下 + `file://` 分享静默失败**：证据 `app/src/main/java/com/maodouchat/ui/component/MediaVideoBubble.kt:85-93`、`app/src/main/java/com/maodouchat/ui/component/MediaImageVideoBubbles.kt:103-105`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailMessageCopyActions.kt:109-117,172-187`。`needsDownload` 漏 `!viewOnceLocked`，销毁后立刻重下；`:109-117` 的媒体分享用 `contentUri.toUri()` 未走 FileProvider，Android 7+ `FileUriExposedException` 被 `runCatching` 吞；`:172-187` 的纯文本分享入口在 `isMessageCopyable` 块外，跳过 `WireEnvelopePreviewPolicy.redactedIfWire`，解密失败可分享密文；两个分享入口文案相近。补锁守卫、统一走 `MediaExport.share`/FileProvider + 脱敏，并合并入口。S4 C-13。
- **P1-UI-10 多处主线程同步 IO/位图 + SAF 导出失败误报成功**：证据 `app/src/main/java/com/maodouchat/ui/screen/explore/ExploreImageViewer.kt:121-155,180`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:167,205,273`、`app/src/main/java/com/maodouchat/ui/screen/call/CallHistoryScreen.kt:91`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/group/GroupInviteQrScreen.kt:232-234`、`app/src/main/java/com/maodouchat/ui/screen/settings/ThemeEditorScreen.kt:80-100`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailComposerSection.kt:151`。保存/分享/视频存相册/通话记录读盘/720 QR/`.attheme` 导入导出均在主线程；`ThemeEditorScreen` 失败仍 `exportDone=true`；两处无 `inSampleSize` 解码大图。全部切 IO + 采样上限，`exportDone` 仅成功置 true，空内容关闭移 `LaunchedEffect`。S4 C-14。

---

## 3. P2 清理清单

> P2 以“可批量、可机械验证、不改变产品行为”为原则。每条仍给出真实 `file:line`；同一批次可一个 PR，但不要和 P0/P1 混提。

### 3.1 批量批次总表

| 批次 | 汇总编号 | 来源 | 证据 | 机械动作 |
|---|---|---|---|---|
| CATCH-01 空 catch/取消吞咽 | P2-CATCH-01 | S1 C-21 + S2 C-22 | `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatAiOperationsController.kt:74-85`、`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/AgentSessionEngine.kt:70-122`；`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListLocalCleanupCoordinator.kt:78`、`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListMutationCoordinator.kt:107`、`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListMissedCallCoordinator.kt:117,130`、`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListUnreadBatchCoordinator.kt:87`、`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/SecretChatActivityHeartbeatPolicy.kt:34`、`domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/DefaultContactsRealtimeSyncCoordinator.kt:102` | 每处补 `catch(CancellationException){throw}`，非取消异常至少 `logWarning`；纯注释空块删除或加 reason |
| MSG-01 消息清理/离线分支 | P2-MSG-01 / P2-MSG-02 | S1 C-05 / C-11 | `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/MessageTerminalStore.kt:31-41`；`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/DefaultOutgoingConversationResolver.kt:57-59,110-118`、`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/QuickReplyCommandHandler.kt:27-30`、`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatInlineSendController.kt:37-68,95,108,120` | `runAll` 先重抛取消；删 `authToken.isBlank()` 死分支；QuickReply 改原子 claim；Inline 改飞行计数/接 `ChatSendGuard` |
| MSG-02 会话内搜索漏 Markdown | P2-MSG-03 | S2 C-21 | `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatSearchModel.kt:11-18` | 把 `MessageType.MARKDOWN` 纳入搜索构建器，补 fuzz/纯策略用例 |
| PRIV-01 文件夹密聊/updatedAt/拖拽 | P2-PRIV-01 | S2 C-20 | `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatFolderController.kt:42-74`、`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatFolderDragPreviewPolicy.kt:9-13`、`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListVisibleChats.kt:140-142` | 同步过滤 secretChatIds；按 `updatedAt` 合并；空列表/越界早退；角标口径统一 |
| CALL-01 通话错误/轮询/群呼初始化/错放 handler | P2-CALL-01 | S2 C-25 | `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallErrorReason.kt:20-23`、`domain/calls/src/main/kotlin/com/maodouchat/domain/calls/WebRTCSignalingMapping.kt:79`、`app/src/main/java/com/maodouchat/ui/screen/call/CallScreen.kt:195`、`domain/calls/src/main/kotlin/com/maodouchat/domain/calls/PolledIncomingBatchPolicy.kt:61-71`、`app/src/main/java/com/maodouchat/call/IncomingCallWatcher.kt:298-319`、`domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallOutgoingCallController.kt:215-232`、`domain/calls/src/main/kotlin/com/maodouchat/domain/calls/DirectChatRequestHandler.kt:12-33` | 错误文案改资源/枚举；轮询 pending 用 CAS；群呼初始化失败落 IDLE；`DirectChatRequestHandler` 迁回 conversation |
| CONTACT-01 好友缓存/二维码/邀请/实时流 | P2-CONTACT-01 | S2 C-24 | `domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/DefaultFriendRequestUseCase.kt:32-33`、`domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/MyQrCodeLoadPolicy.kt:17-19`、`domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/ContactsGroupInviteController.kt:61-71`、`domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/ContactsRealtimeController.kt:30-49` | 缓存按 owner 隔离；修正 QR 布尔；邀请按钮 `finally` 复位；实时流持 Job 取消 |
| GRP-01 群契约/禁言/内部码/邀请 | P2-GRP-01 | S2 C-23 | `domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupMutationController.kt:217-226` + `domain/groups/src/main/kotlin/com/maodouchat/domain/groups/DefaultGroupLifecycleService.kt:71-78`；`domain/groups/src/main/kotlin/com/maodouchat/domain/groups/SenderKeyMaintenanceController.kt:148-151` + `domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupSenderKeyMaintenanceCoordinator.kt:43,71`；`domain/groups/src/main/kotlin/com/maodouchat/domain/groups/JoinGroupInviteUseCase.kt:28-30`；`domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupInviteBotController.kt:33-35`；`domain/groups/src/main/kotlin/com/maodouchat/domain/groups/ChatBotGroupActionController.kt:72,158-189,248` | `muteAll` 用策略时长；SenderKey 内部码改稳定错误；join 邀请先重抛取消；Bot 邀请 `finally` 复位 |
| SEC-01 身份核验/Token sleep/门闩/口令/OCR | P2-SEC-01 / P2-SEC-02 | S1 C-14 / S3 C-24 | `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/IdentityVerificationController.kt:32-107,155-186`；`app/src/main/java/com/maodouchat/network/TokenManager.kt:72-86,103-121,229-235`、`app/src/main/java/com/maodouchat/MaodouchatApp.kt:267`、`app/src/main/java/com/maodouchat/notification/NotificationIntentConsumer.kt:64-67`、`app/src/main/java/com/maodouchat/data/repository/AiProfileRepository.kt:67-70`、`app/src/main/java/com/maodouchat/ai/ImageOcrScan.kt:24-32` | `verifyAllDevices` 同步指纹/取消旧刷新；Token 主线程 sleep 移 IO；消费/删除死门闩；passphrase `fill(0)`；OCR 锁表异常 fail-closed |
| NOTIF-01 Widget 闹钟/跨号通知/后台 Toast | P2-NOTIF-01 | S3 C-15 | `app/src/main/java/com/maodouchat/widget/ConversationWidgetData.kt:197-202`、`app/src/main/java/com/maodouchat/util/ScheduledMessageWorker.kt:152-193`、`app/src/main/java/com/maodouchat/notification/MessageNotificationService.kt:278-290`、`app/src/main/java/com/maodouchat/widget/ConversationWidgetProvider.kt:192-215` | `ELAPSED_REALTIME` 加 `SystemClock.elapsedRealtime()`；失败通知过 owner 门禁；Toast 切 Main |
| AI-01 Agent 主线程/切会话/卡 RUNNING/OkHttp | P2-AI-01 | S3 C-23 | `app/src/main/java/com/maodouchat/ai/agent/MaodouAgentService.kt:50,68-75,91,118,130-190`、`app/src/main/java/com/maodouchat/ai/agent/LocalAiRoomAccess.kt:21-23`、`app/src/main/java/com/maodouchat/ai/agent/LocalAiTextTasks.kt:24,34,53,69,86` | 切会话先 cancel；`runEngine` `try/finally` 复位；persist 异步；OkHttp 按超时桶缓存（发送门面已并入 P1-MSG-04） |
| UI-01 错误文案/实时串行/Teardown | P2-UI-01 | S1 C-25 | `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatRealtimeController.kt:128-204,193-201`、`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ChatSessionTeardownController.kt:68-82,95-117` | ServerError 走 code 映射；群变更 `scope.launch`；Teardown 端口全提局部变量 + `persistDraftOnClear` try/catch |
| UI-02 `participants.firstOrNull()` 三处名称策略 | P2-UI-02 | S2 C-19 | `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatCopyableName.kt:10`、`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatSuggestion.kt:8-10`、`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/GlobalSearchNamePolicy.kt:16` | 三处名称策略加 `currentUserId` 取 peer（E2EE 标记问题见 P1-PRIV-06） |
| UI-03 8 处状态所有权/交互 Bug | P2-UI-03 | S4 C-19 | `app/src/main/java/com/maodouchat/ui/screen/contacts/ContactsListScreen.kt:148-150`、`app/src/main/java/com/maodouchat/ui/screen/settings/SettingsScreen.kt:111-116`、`app/src/main/java/com/maodouchat/ui/screen/settings/DeveloperBotsScreen.kt:61-494`、`app/src/main/java/com/maodouchat/ui/component/MediaInteractiveCards.kt:66,94-102,182`、`GroupPollViewModel`/`GroupCheckinViewModel`/`GroupChainViewModel`/`GroupPkViewModel`、`app/src/main/java/com/maodouchat/ui/component/FullscreenMediaGalleryDialog.kt:288-333`、`app/src/main/java/com/maodouchat/ui/screen/call/CallHistoryScreen.kt:224,298,338`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTimelineItems.kt:266-271`、`app/src/main/java/com/maodouchat/ui/component/MarkdownMessage.kt:128`、`app/src/main/java/com/maodouchat/ui/navigation/NavGraph.kt:105-116` | 角标用未过滤总数；Snackbar 不清弹窗错误；Bot 页加 VM/`rememberSaveable`；卡片读仓库移 VM；4 个 GroupPlay VM `_uiState.update`+try/catch；视频页 `rememberUpdatedState`+error listener；通话历史按 group；复制去双 Toast；补 linkColor；更新查询按进 MAIN 去重 |
| UI-04 Liquid Glass 防自采样 | P2-UI-04 | S4 C-20 | `app/src/main/java/com/maodouchat/ui/theme/BackdropScope.kt:17-42`、`app/src/main/java/com/maodouchat/ui/theme/GlassPrimitives.kt:458`、`app/src/main/java/com/maodouchat/ui/component/FloatingGlassTopBar.kt:100-112`、`app/src/main/java/com/maodouchat/ui/navigation/MainContainerRoute.kt:251,339`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailContentPane.kt:156` | 所有 `layerBackdrop/drawBackdrop` 统一检查 `LocalBackdropLayerScope`，需要处 provide true |
| PERF-01 每帧重组/绘制分配 | P2-PERF-01 | S4 C-15 | `app/src/main/java/com/maodouchat/ui/theme/Theme.kt:332-336`、`app/src/main/java/com/maodouchat/ui/component/MediaVoiceBubble.kt:111,115,156` + `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailComposerExtras.kt:118`、`app/src/main/java/com/maodouchat/ui/component/ZoomableAsyncImage.kt:49-55,61-106`、`app/src/main/java/com/maodouchat/ui/screen/ai/MaodouAgentBubbles.kt:181-198` + `app/src/main/java/com/maodouchat/ui/screen/ai/MaodouAgentScreen.kt:41-44`、`app/src/main/java/com/maodouchat/ui/component/ChatBackgroundPattern.kt:29-56`、`app/src/main/java/com/maodouchat/ui/component/Avatar.kt:121-159` + `app/src/main/java/com/maodouchat/ui/component/MediaLocationStickerBubbles.kt:112-117` | `veilAlpha` 下推 graphicsLayer；语音订阅拆最小范围；缩放图 `LaunchedEffect` 去每帧重启；AI 光标按帧/减动效；底纹缓存 Path；头像复用 painter |
| PERF-02 嵌套滚动/TextMessageBubble 硬编码 | P2-PERF-02 | S4 C-16 | `app/src/main/java/com/maodouchat/ui/screen/chatdetail/GroupDetailScreen.kt:135,348-360`、`app/src/main/java/com/maodouchat/ui/component/TextMessageBubble.kt:250-421,431,618` | 群详情媒体 Tab 去同轴嵌套；GroupPlay 分支抽 remember/资源；`LazyColumn` key 保持 |
| A11Y-01 无障碍 | P2-A11Y-01 | S4 C-17 | `app/src/main/java/com/maodouchat/ui/theme/liquidglass/LiquidNavigation.kt:114-138,202-219`、`app/src/main/java/com/maodouchat/ui/component/NavigationRailBar.kt:162-167`、`app/src/main/java/com/maodouchat/ui/screen/lock/FakeChatScreen.kt:164-177`、`app/src/main/java/com/maodouchat/ui/screen/groupplay/GroupPlayComponents.kt:61,98-108`、`app/src/main/java/com/maodouchat/ui/screen/settings/DeveloperBotsScreen.kt:61-494`、`app/src/main/java/com/maodouchat/ui/layout/AdaptiveLayout.kt:220-241` | 底栏 `clearAndSetSemantics`；Rail 加 Tab 语义；按钮命名；`imePadding`；TalkBack 真机回归 |
| I18N-01 硬编码中英文/系统取消 | P2-I18N-01 | S4 C-18 | `app/src/main/java/com/maodouchat/ui/screen/lock/FakeChatScreen.kt:211-219`、`app/src/main/java/com/maodouchat/ui/component/MediaInteractiveCards.kt:135`、`app/src/main/java/com/maodouchat/ui/component/TextMessageBubble.kt:250-421`、`app/src/main/java/com/maodouchat/ui/screen/settings/DeveloperBotsScreen.kt:489` | 9 条假聊天中文入 `strings.xml`；GroupPlay 英文入资源；统一 `common_cancel` |
| DESIGN-01 Elevation 语义错位/Mochi 分裂 | P2-DESIGN-01 | S4 C-21 | `app/src/main/java/com/maodouchat/ui/screen/contacts/ContactsListScreen.kt:223,322`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/DeviceIdentityResetCard.kt:148`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/GroupDetailScreen.kt:137`、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTimelineItems.kt:181`、18 处 `CircularProgressIndicator(strokeWidth=Elevation.card)` | 33 处按语义换 `Spacing/strokeWidth`；5 个次域逐步接 `ui.component.mochi.*`，先保留视觉 |
| DEAD-01 死代码 | P2-DEAD-01 | S4 C-22 | `app/src/main/java/com/maodouchat/ui/theme/tokens/MaodouDesignTokens.kt`（56 行）、`app/src/main/java/com/maodouchat/ui/theme/LiquidPress.kt`（162）、`app/src/main/java/com/maodouchat/ui/component/SwipeActionButton.kt`（64）、`app/src/main/java/com/maodouchat/ui/component/UnifiedBubbleChrome.kt`（280）、`app/src/main/java/com/maodouchat/ui/component/AnimatedMessageBubble.kt`（40+）、`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailGlassBars.kt`（185）；`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailMessageActionsDialog.kt`；`app/src/main/java/com/maodouchat/ui/theme/Motion*Transitions.kt` 49 个未用转场；174 个 0 生产引用顶层声明 | 先 `rg` 复核零引用，整文件删除；不可达弹窗删；未用转场/原语分批删；每批只删不迁 |
| SRV-01 CORS 丢端口 | P2-SRV-01 | S5 C-19 | `server/src/main/kotlin/com/maodouchat/server/plugins/CORS.kt:29-32` | 用 `hostWithPortIfSpecified` |
| SRV-02 Bot 路由重复挂载 | P2-SRV-02 | S5 C-20 | `server/src/main/kotlin/com/maodouchat/server/plugins/BotCoreRouting.kt:57,115`、`server/src/main/kotlin/com/maodouchat/server/plugins/BotMemberRouting.kt:23`、`server/src/main/kotlin/com/maodouchat/server/plugins/BotMemberPromotionRouting.kt:19` | 删重复注册，路由表快照测试 |
| SRV-03 用户名缓存 | P2-SRV-03 | S5 C-21 | `server/src/main/kotlin/com/maodouchat/server/plugins/AccountUsernameRoutes.kt:46,62` | 改名/删除同步失效旧 key |
| SRV-04 公告更新校验 | P2-SRV-04 | S5 C-22 | `server/src/main/kotlin/com/maodouchat/server/plugins/AnnouncementCrudWriteRoutes.kt:97-102` | 复用创建校验（level 枚举/长度） |
| SRV-05 邀请取消假广播 | P2-SRV-05 | S5 C-23 | `server/src/main/kotlin/com/maodouchat/server/plugins/GroupInvitationDecisionRoutes.kt:108-115`、`server/src/main/kotlin/com/maodouchat/server/repository/GroupInvitationIssuing.kt:128` | 仅条件更新影响行数 >0 时成功+广播 |
| SRV-06 群资料 viewerId | P2-SRV-06 | S5 C-24 | `server/src/main/kotlin/com/maodouchat/server/plugins/GroupAdminProfileTextRoutes.kt:85` | `getById(chatId, viewerId=userId)` |
| SRV-07 22 个非原子 Bot 发送 | P2-SRV-07 | S5 C-25 | `server/src/main/kotlin/com/maodouchat/server/plugins/BotPollSendRoutes.kt:59-61`、`server/src/main/kotlin/com/maodouchat/server/plugins/SecretSurfaceHintRoutes.kt:73-84`、`server/src/main/kotlin/com/maodouchat/server/repository/ServiceMessagePublishing.kt:19-21` + 20 个发送路由 | 全部收敛 `publishBotServiceMessage`；`BotPollSend` 检查 insert 返回值 |
| SRV-08 旧投票限流/群主豁免 | P2-SRV-08 | S5 C-26 | `server/src/main/kotlin/com/maodouchat/server/plugins/PollLegacyManageRoutes.kt:23-89`、`server/src/main/kotlin/com/maodouchat/server/repository/PollGuards.kt:37-46` | 接现有 limiter；`isMuted` 豁免 `ROLE_OWNER` |
| SRV-09 Exposed 默认时间冻结 | P2-SRV-09 | S5 C-27 | `server/src/main/kotlin/com/maodouchat/server/db/IdentityTables.kt:15` 等 21 处 `.default(System.currentTimeMillis())`、`server/src/main/kotlin/com/maodouchat/server/service/CredentialRegistration.kt:26-37` | 改 `clientDefault { ... }`，注册处显式写 `lastSeen` |
| SRV-10 首用户管理员内存态 | P2-SRV-10 | S5 C-28 | `server/src/main/kotlin/com/maodouchat/server/config/AdminAccess.kt:15-30`、`server/src/main/kotlin/com/maodouchat/server/service/CredentialRegistration.kt:40-44` | 事务提交后授予；集合求并集；启动日志提示 `MASTER_ADMINS` |
| SRV-11 密钥强度校验 | P2-SRV-11 | S5 C-29 | `server/src/main/kotlin/com/maodouchat/server/config/ServerConfig.kt:138-142,218-254,278-290` | 校验 `SEALED_SENDER_SECRET`/`DEVELOPER_SESSION_SECRET` 长度与独立性，生产也校验 `PUSH_HMAC_SECRET` |
| SRV-12 更新制品原子性/文档 | P2-SRV-12 | S5 C-30 | `server/src/main/kotlin/com/maodouchat/server/update/AppUpdateStorage.kt:43-87,104-130` | 唯一 tmp + 文件锁串行 + 版本化不可变 APK；修 B14 HMAC 文档 |
| SRV-13 通话信令 0/0 水位 | P2-SRV-13 | S5 C-31 | `server/src/main/kotlin/com/maodouchat/server/service/CallSignalingOrderPolicy.kt:12-16`、`server/src/main/kotlin/com/maodouchat/server/repository/SignalingStore.kt:174-180` | 退场 0/0 兼容；消费后保留短期幂等键 |
| SRV-14 运维一致性 7 项 | P2-SRV-14 | S5 C-32 | `server/src/main/kotlin/com/maodouchat/server/service/FileStorageService.kt:11`、`server/src/main/kotlin/com/maodouchat/server/service/OperationsTrendQueries.kt:25-32,76,92`、`server/src/main/kotlin/com/maodouchat/server/service/MfaTotpLifecycle.kt:30-65`、`server/src/main/kotlin/com/maodouchat/server/repository/AuthTokenIssuing.kt:49-60`、`server/src/main/kotlin/com/maodouchat/server/plugins/AdminExportsIdentityRoutes.kt:41-63`、`server/src/main/kotlin/com/maodouchat/server/plugins/AdminExportsChatRoutes.kt:24-56`、`server/src/main/kotlin/com/maodouchat/server/repository/AdminExportDevices.kt:20-33`、`server/src/main/kotlin/com/maodouchat/server/repository/AdminExportIdentityActivity.kt:53`、`server/src/main/kotlin/com/maodouchat/server/repository/AdminManagementAudit.kt:21-48`、`server/src/main/kotlin/com/maodouchat/server/plugins/AdminBulkSuspendRoutes.kt:26`、`server/src/main/kotlin/com/maodouchat/server/plugins/DeveloperSessionAuth.kt:51`、`server/src/main/kotlin/com/maodouchat/server/db/LegacyMessagingRetirement.kt:51-58`、`server/src/main/kotlin/com/maodouchat/server/db/SchemaMigrationIndexes.kt:69-70`、`server/src/main/kotlin/com/maodouchat/server/db/AdminTables.kt:135-136`、`server/src/main/kotlin/com/maodouchat/server/bot/BotCommandPolicy.kt:9-10,30` | 头像上限接配置；趋势按注册时间且去重；`disableTotp` 接恢复码；淘汰会话清 Push/WS；5 导出补审计；截断 detail；365 天对齐；`@Volatile`; schema 过滤；去重索引；Bot 命令 lower-case |

### 3.2 P2 计数

上述批次覆盖 **P2 36 条**：原始 P2 为 38 条（S1 6、S2 7、S3 3、S4 8、S5 14）；S1 C-18 并入 P0-11（-1），S1 C-21 与 S2 C-22 合并为 CATCH-01（-1）。其中 `MSG-01` 与 `SEC-01` 两行各承载两个独立编号，合计 36 个 P2 编号。

---

## 4. 建议的修复波次

> 原则：一个波次一个 owner；每波 3–5 项；先做“不可逆损害”再做大扫除。热点文件不能并行改。

| 波次 | 项目 | 依赖 / 顺序 | 热点与并行约束 |
|---|---|---|---|
| W1 服务端止血 | P0-07 日志脱敏、P0-06 注销 FK/PII、P0-18 管理排名、P1-SRV-10 安全快照键名 | 先日志（低风险）→ 注销（需 PG 测试）→ 排名/快照 | 热点 `RouteParsing.kt`、`AccountLifecycleService.kt`、`AccountChatsCleanup.kt`、`OperationsRankingQueries.kt`、`AdminSystemQueryRoutes.kt`。W1 内部可并行，但 `AccountLifecycleService` 与 W2 的 W26 都会碰 `AuthSessions/RefreshTokens`，**不能与 W2 并行** |
| W2 账号/设备/多进程生命周期 | P0-01 W26、P0-10 pushdaemon、P0-09 rebuildLocalStorage、P0-08 Agent 换号、P0-16 contacts 门禁 | W26 先定服务端错误码/客户端策略；再改 `MaodouchatApp/SecureSessionManager`；最后补 A-B-A 测试 | 热点 `SignalKey*`、`SignalDeviceId*`、`MaodouchatApp.kt`、`SecureSessionManager.kt`、`MessagingV2Runtime.kt`、`MaodouAgentService.kt`、`domain/contacts`。**必须单 owner 串行**；`MaodouchatApp` 与 W3 的 runtime/outbox 也冲突 |
| W3 消息不丢/不断流 | P0-05 新会话 FK、P0-11 outbox 分类、P1-MSG-05 提交后误标、P1-MSG-02 已读回执、P1-MSG-17 附件 finalize | W3 先修“丢消息”再修“状态错”；W3 与 W2 共享 `MessagingV2Runtime/Outbox`，**不能并行** | 热点 `MessagingV2TimelineProjector.kt`、`MessagingV2InboxSynchronizer.kt`、`OutboxFailurePolicy.kt`、`OutboxFailureClassification.kt`、`AttachmentTransferFinalizer.kt`。数据库/外键改动需真实旧库 fixture |
| W4 密聊/PIN 隐私 | P0-02 UI 防线、P0-03 搜索、P0-04 PIN 能力矩阵、P1-PRIV-06 列表长按、P1-PRIV-04 冷启动 fail-open | 先策略（P0-04）→ UI 表面（P0-02）→ 列表/冷启动；先统一能力查询再做页面门禁 | 热点 `ConversationPrivacy.kt`、`MediaCenterScreen.kt`、`FullscreenMediaGalleryDialog.kt`、`ChatDetailFullscreenMedia.kt`、`ZoomableAsyncImage.kt`、`ChatListScreenDialogs.kt`、`DefaultSecretConversationController.kt`。**不能与 W8 UI 状态/暗色并行**（共享 chatdetail/组件） |
| W5 通话/通知/WS 可用性 | P0-12 接听 pop、P0-13 35s、P0-22 PiP、P0-14 通知快捷回复、P0-15 WS 刷新 | 先接听/35s/PiP，再通知/WS；W5 与 W2 的 `WebSocketTransport`/auth 有交叉，WS 部分等 W2 的 token 错误码确定 | 热点 `CallNavigation.kt`、`CallViewModel.kt`、`MaodouchatConnectionService.kt`、`MainActivity.kt`、`NotificationQuickReplyReceiver.kt`、`WebSocketTransport.kt`、`ApiService.kt`。**单 owner**；真机验证 |
| W6 协议/AI/转发 | P0-19 PLAY_RECEIPT、P0-20 AI 流式、P1-MSG-04 命令门面、P1-MSG-06 转发、P1-MSG-08 digest reset | 先 PLAY_RECEIPT/digest（低风险）→ 命令门面/转发（共享 facade）→ AI 流式（PR #2481） | 热点 `MessagingV2ContentPolicy.kt`、`DefaultConversationCommandFacade.kt`、`ChatOutgoingFacade.kt`、`DefaultConversationForwardCoordinator.kt`、`OpenAiCompat*`、`LocalAiSseCodec.kt`。与 W3 共享消息核心，**不能并行** |
| W7 服务端 P1 鉴权/事务 | P1-SRV-01 频道、P1-SRV-03 附件、P1-SRV-05 认证、P1-SRV-06 锁序、P1-SRV-07 无界 IN | 先锁序/无界（基础设施）→ 频道/附件→ 认证 | 热点 `ServiceMessagePublishing.kt`、`UploadSessionCreation.kt`、`RateLimitInstall.kt`、`EmailVerification*`、`MessagingV2Tables.kt`、`StarMessageRepository.kt`。与 W1 共享 `Users/AuthSessions`，**不能并行**；W7 内部按文件拆分可并行 |
| W8 客户端 P1 UI/状态 | P1-UI-05 深浅色、P1-UI-06 Tab、P1-UI-10 主线程 IO、P1-SEC-03 TOTP、P1-UI-01 加载态 | 先静态色/Tab（机械）→ 主线程 IO→ TOTP/加载态 | 热点 14 个浅色 `OnSurface` 文件、`MainTabPager.kt`、`ExploreImageViewer.kt`、`ChatDetailFullscreenMedia.kt`、`SettingsTotp*`、`ChatModerationController.kt`。**不能与 W4 并行** |
| W9 P2 机械清理 | 按 §3 批次，一次 3–5 批 | W9 必须最后；先 CATCH/DEAD/DESIGN 低行为风险，再 UI-03/PERF/A11Y/I18N | 热点分散；DEAD 批次会删 `ui/component` 文件，必须等 W4/W8 的引用稳定后再删。SRV-07/12 与 W7 共享 Bot/更新路由，需等 W7 合入 |

**波次依赖结论**
- **W1 与 W2 不可并行**：都改 `AuthSessions/RefreshTokens` 相关语义（注销与 W26）。
- **W2 与 W3/W6 不可并行**：共享 `MessagingV2Runtime`、`Outbox`、`MaodouchatApp`。
- **W3 与 W6 不可并行**：共享消息 facade/outbox/protocol。
- **W4 与 W8 不可并行**：共享 `chatdetail/` 与全屏媒体组件。
- **W5 与 W2 的 WS/auth 部分需串行**：`WebSocketTransport` 的 401 语义依赖 W26/Token 刷新结论。
- **W7 与 W1 不可并行**：共享 `Users/AuthSessions` 锁序与删除路径。

---

## 5. 与 `docs/full-project-refactor-checklist.md` 的对照结论

> 先说明两处编号漂移，避免把报告口径当成清单原文：
> 1. S2 报告的 `A02–A05` 实际指 §4.1 的“纯领域模块”统项；清单原文的 A02–A05 是“账号/登录、Room、网络 API、WebSocket”。清单原文该项是 `[~]`，不是四个 `[x]`。S2 报告的分包/门禁问题仍成立，但不能按 A02–A05 回填为“清单虚勾”。
> 2. S2 报告的 `M01–M05 / M06–M08 / M09–M11` 不是清单 §6 的 M01–M11（消息协议/发送/回执等），而是它自己的“会话/联系人/群成员”分组。下表按**内容**对应到真实清单编号，不照抄 S2 的 M 编号。

### 5.1 客户端 `[x]` 未闭环

| 清单编号 | 清单原文位置 | 报告的未闭环证据 | 建议 |
|---|---|---|---|
| **A02** Token refresh single-flight `[x]` | `docs/full-project-refactor-checklist.md:282` | S3：`TokenRefreshSingleFlight` 在 `app/src/main/**` 0 调用，`ApiService` 仍自维护 `refreshMutex`，`WebSocketTransport` 漏传失败 token（P0-15） | 回退该子项为 `[~]`，先让 `ApiService/WebSocketTransport` 接入 single-flight |
| **A03** 登出清理覆盖审计 `[x]` | `docs/full-project-refactor-checklist.md:296` | S3 C-02/C-03/C-04：换号不重启 V2 runtime、Agent 不清理、先删库后停 runtime、漏 Widget/群成员缓存（P0-09/P0-08/P1-NOTIF-04） | 回退为 `[~]`；补 A-B-A 同进程换号 E2E |
| **A04** 网络 API 与错误模型 `[x]` | `docs/full-project-refactor-checklist.md:311` | S3 C-10/C-11：`executeForText` 直抛原始 body；切服事务先清 token/回滚丢 refreshToken；动态图 URL 带 JWT；AI 每次新建 OkHttp（P1-SEC-01/P1-MSG-18/P0-20） | 回退为 `[~]`；先统一 `ApiException` 与切服原子性 |
| **A05** WebSocket 与实时事件 `[x]` | `docs/full-project-refactor-checklist.md:324` | S3 C-01/C-09：`:pushdaemon` 第二 WS；WS 刷新 401/1008 死循环（P0-10/P0-15） | 回退为 `[~]`；与 W2/W5 一起修 |
| **M01** 消息内容协议与模型 `[x]` | `docs/full-project-refactor-checklist.md:339` | S1：`<meta>` 仍被 20+ 写路径调用；`ContentEnvelope/decodeContentEnvelopeFailSafe` 生产零引用；三处入站 `ignoreUnknownKeys=false`（P1-MSG-01） | 回退为 `[~]`；停写 `<meta>` + 接 fail-safe |
| **M03** Signal 直接会话与设备密码学 `[x]` | `docs/full-project-refactor-checklist.md:364` | S1 C-13：W26 双端契约错配，`DEVICE_SESSION_CONFLICT` 换槽必败、重试 4 > 吊销 3（P0-01） | 保留主体 `[x]`，但 Gate 未过；建议回退为 `[~]` 直到 W26 修复 |
| **M04** 群 Sender Key 与离线群聊 `[x]` | `docs/full-project-refactor-checklist.md:377` | S1 C-04：`ChatMessageLoadingController` 双次 `invalidateGroupSenderKey`；S-03 长离线耗尽后同 epoch 恢复存疑 | 基本闭环；可保留 `[x]`，但把 C-04 重复失效列入 W6 |
| **M05** 普通发送、重试与会话解析 `[x]` | `docs/full-project-refactor-checklist.md:390` | S1 C-08/C-09：主聊天绕过 commandFacade；幂等纯内存且每次新建；提交后异常误标 FAILED（P1-MSG-04/05） | 回退为 `[~]`；唯一入口与幂等键未闭环 |
| **M06** 编辑/撤回/删除/回执/状态 `[x]` | `docs/full-project-refactor-checklist.md:402` | S1 C-01/C-03：`PLAY_RECEIPT` 100% 拒收；已读回执失败回滚无效（P0-19/P1-MSG-02） | 回退为 `[~]`；播放回执线上不可达 |
| **M07** 附件/媒体上传下载 `[x]` | `docs/full-project-refactor-checklist.md:415` | S1 C-15/C-16/C-17：状态机生产零调用；`isValidCachedPlaintext` 漏 reset；取消竞态（P1-MSG-08/09/10） | 回退为 `[~]`；状态机门禁与取消未闭环 |
| **M08** 转发 `[x]` | `docs/full-project-refactor-checklist.md:428` | S1 C-10：`idempotencyKey` 零引用；旧重载绕过 `ForwardPolicy`（P1-MSG-06） | 回退为 `[~]` |
| **M09** 定时发送/提醒 `[x]` | `docs/full-project-refactor-checklist.md:440` | S1 C-12 + S2 C-09：主线程 `runBlocking`/`upsertBlocking`（P1-MSG-07） | 回退为 `[~]`；主功能在，但有主线程 IO 回归 |
| **M10** 阅后即焚/密聊/本地隐私 `[x]` | `docs/full-project-refactor-checklist.md:452` | S1 C-22 + S4 C-02/03/04 + S2 C-02：PIN 能力矩阵漏判、密聊搜索泄露、UI 防线击穿（P0-02/03/04） | 回退为 `[~]`；存在 P0 隐私缺口 |
| **M11** 快捷回复/Widget/通知动作 `[x]` | `docs/full-project-refactor-checklist.md:464` | S1 C-08/C-11 + S3 C-12/C-13：facade 每次新建；QuickReply TOCTOU；API 34 通知动作死链；`elapsedRealtime` 重启丢消息（P0-14/P1-MSG-04/P1-NOTIF-02） | 回退为 `[~]`；幂等与系统动作均未闭环 |
| **U01** Chat Detail 状态与用例编排 `[x]` | `docs/full-project-refactor-checklist.md:478` | S4 C-05：双栏/跳密聊复用旧 VM；扩展文件仍直建 `*NetworkRepository()`（P0-23） | 保留主体，但 Gate 未过；建议 `[~]` 直到按 chatId 建 VM |
| **U02** Chat Detail Compose 页面 `[x]` | `docs/full-project-refactor-checklist.md:490` | S4 C-03/C-07/C-22：全屏查看器破 `FLAG_SECURE`、10 个弹窗深色不可读、死弹窗（P0-02/P1-UI-05/P2-DEAD-01） | 回退为 `[~]`；存在 P0 隐私回归 |
| **U03** 消息气泡与内容渲染 `[x]` | `docs/full-project-refactor-checklist.md:507` | S4 C-07/C-13/C-15/C-16/C-22：4 个气泡文件浅色 `OnSurface`、阅后即焚重下、语音每 tick 全列表重组、170 行未缓存英文分支、死代码 | 回退为 `[~]` |
| **U04** Composer、草稿、回复、提及 `[x]` | `docs/full-project-refactor-checklist.md:520` | S4：`app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailComposerExtras.kt:118` 裸 `collectAsState`；粘贴图无 `inSampleSize`（P1-UI-10） | 基本闭环；可保留 `[x]`，把 2 处列入 W8 |
| **U05** Chat List、文件夹、搜索、通知中心 `[x]` | `docs/full-project-refactor-checklist.md:532` | S4 C-09 + S2 C-02：密聊/PIN 长按泄密、绕过 `SensitiveActionGate`、E2EE 标记 `firstOrNull`（P0-03/P1-PRIV-06） | 回退为 `[~]` |
| **U07** 媒体中心、星标、搜索、导出、链接预览 `[x]` | `docs/full-project-refactor-checklist.md:557` | S4 C-02/C-03/C-04：`MediaCenterScreen` 抹 `isSecretChat`、视频/文件外跳、星标复制无门禁（P0-02） | 回退为 `[~]`；严重虚勾 |
| **P01** 通讯录、好友申请、备注、二维码 `[x]` | `docs/full-project-refactor-checklist.md:571` | S4 C-12/C-19：扫码页后台不释放相机、相册 1600×1600、搜索过滤把真实好友角标清零（P1-UI-08/P2-UI-03） | 基本闭环；可保留 `[x]`，2 项列 W8 |
| **P02** Explore、动态、评论、作者页 `[x]` | `docs/full-project-refactor-checklist.md:583` | S4 C-14：`ExploreImageViewer` 主线程保存/分享、临时文件泄漏、无采样解码（P1-UI-10） | 基本闭环；列 W8 |
| **P04** 设置、主题、语言与多端偏好 `[x]` | `docs/full-project-refactor-checklist.md:608` | S4：`MaodouDesignTokens.kt` 0 生产引用；`DeveloperBotsScreen` 无 VM/6 处直调仓库；`ThemeEditorScreen` 主线程 SAF 且失败误报；`SettingsScreen` Snackbar 误清；33 处 Elevation 误用（P1-UI-10/P2-DESIGN-01/P2-UI-03/P2-DEAD-01） | 回退为 `[~]`；多项宣称未落地 |
| **P05** 安全中心、应用锁、PIN、TOTP、设备 `[x]` | `docs/full-project-refactor-checklist.md:621` | S3 C-19/C-21 + S4 C-04/C-10：`DefaultPinLockRepository`/`DeviceRevocationCoordinator`/`TotpCoordinator` 0 生产调用；`ChatLockRepository` 限流器可绕过；`EXTRA_IS_SENSITIVE` 0 处；`ChatLockGate` 漏 `FLAG_SECURE`（P1-PRIV-04/P1-SEC-02/P1-SEC-03/P0-02） | 回退为 `[~]`；重大名实不符 |
| **P09** Widget、应用更新、安装与发布渠道 `[x]` | `docs/full-project-refactor-checklist.md:678` | S3 C-15/C-22 + S3 C-24：`OfficialApkInstaller` 漏 reset/吞取消/BAL；Widget `ELAPSED_REALTIME` 首触发错；通知 Intent 丢认证门闩结果（P1-MSG-08/P2-NOTIF-01/P2-SEC-02） | 基本闭环；列 W9 |

### 5.2 服务端 `[x]` 未闭环

| 清单编号 | 清单原文位置 | 报告的未闭环证据 | 建议 |
|---|---|---|---|
| **B05** 群成员/角色/邀请/审计/群玩法 `[x]` | `docs/full-project-refactor-checklist.md:758` | S5 C-09/C-16/C-23/C-26：2 处 AB-BA 死锁；群主可转 Bot；取消终态邀请发假广播；旧投票路由无限流（P1-SRV-06/13/14/P2-SRV-05/08） | 回退为 `[~]` |
| **B06** Messaging V2 admission/metadata/邮箱 `[x]` | `docs/full-project-refactor-checklist.md:771` | S5 C-09/C-10/C-18：`deleteMessagingV2*` 无界 IN 超 32,767；`MessageAdmissionPolicy` 与上传会话 AB-BA；`MailboxRetentionService` 野协程无 lease（P1-SRV-06/07/15） | 回退为 `[~]` |
| **B07** 附件、Blob、上传会话与 GC `[x]` | `docs/full-project-refactor-checklist.md:785` | S5 C-06：已提交 Blob 竞态销毁、无视媒体开关/频道/拉黑、绕过 IP 黑名单（P1-SRV-03） | 回退为 `[~]` |
| **B10** 好友/社交图/动态/可见性 `[x]` | `docs/full-project-refactor-checklist.md:824` | S5 C-10/C-15/C-16：收藏消息全平台 SECRET 全表扫描；动态 WS 越权广播；编辑动态漏禁发/频控（P1-SRV-07/12/13） | 回退为 `[~]` |
| **B11** 举报/审核/内容治理 `[x]` | `docs/full-project-refactor-checklist.md:837` | S5 C-14/C-16：AI 审核审计 FK 恒失败；`updateReportStatus` 无 `forUpdate` 可覆写已处置；删动态漏广播（P1-SRV-11/13） | 回退为 `[~]` |
| **B12** Bot/Developer/Webhook/服务消息 `[x]` | `docs/full-project-refactor-checklist.md:849` | S5 C-04/C-07/C-08/C-17/C-18/C-25：70+ 频道绕过；`Cache-Control: public`；开发者登录 2FA 预言机；Bot 生态多处；Webhook 重放；22 路由非原子（P1-SRV-01/04/05/14/15/P2-SRV-07） | 回退为 `[~]` |
| **B13** Admin/运行配置/运营统计/审计 `[~]` 但子项 `[x]` | `docs/full-project-refactor-checklist.md:864` | S5 C-01/C-10/C-11/C-13/C-22/C-32：`/api/admin/ranking` 500；安全快照键名错；`storage` 全表读内存；导出缺审计/公告更新缺校验（P0-18/P1-SRV-08/10/P2-SRV-04/14） | 子项回退为 `[~]`；`OperationsQueryService` 与安全快照不能算完成 |
| **Q01** 单元与架构测试 `[x]` | `docs/full-project-refactor-checklist.md:919` | S3/S5：客户端 8 条 P0 全落在装配边界；服务端 1,634 个 `@Test` 仅 19 个跑真 PG，排名/注销/快照/频道缺路由集成测试 | 保留 `[x]` 但补“集成覆盖不足”注记；Q01 不应当作 P0 已验收 |

### 5.3 已确认基本闭环、不应回退的 `[x]`

- **M04**：群 SenderKey/离线群聊主体已落地；只剩 `ChatMessageLoadingController` 双次失效（P1-MSG-03）与 S-03 存疑，建议保留 `[x]` 并在 W6 清重复。
- **U04**：Composer/草稿/回复/提及主体已完成；只有 `collectAsState` 与粘贴图采样 2 处轻度问题，保留 `[x]`，列 W8。
- **P01/P02/P09**：主功能已落地，剩余是相机/主线程/更新安装等 P1/P2，保留 `[x]` 但列 W8/W9。
- **§10 旧实现退役**：`ChatDetailScreen` 42 行、`AppNotifier` 删除、`ApiService` 拆分、`Routing.kt` 零 endpoint、`Database.kt` 47 行等均与 S1–S5 复核一致，保留 `[x]`。

---

## 6. 明确没读到的部分

- **测试代码未读**：`app/src/test/**`、`app/src/androidTest/**`、`server/src/test/**`、`core/**/src/test/**`、`domain/**/src/test/**` 共 **2,416 个源文件 / 540,251 行**（`origin/main` 实测：`find` + `wc -l`）。本次只精读了 S4 的 `SemanticsAuditTest.kt` 和抽检 `ClientArchitectureTest.kt`；没有评估测试断言强度、mock 与真实装配的偏差。
- **资源与前端未读**：`app/src/main/res/**`（`strings.xml` 中英文漏翻、主题 XML、`file_paths.xml`、Manifest 细节）没有逐文件读；`server/src/main/resources/**` 25 个文件只抽核了 `admin.js`，未做 XSS/CSRF/前端鉴权审计。
- **真实设备/系统集成未做**：没有运行模拟器、Compose 截图/TalkBack、折叠屏/双栏、Android 12+ PiP、Telecom 接听、API 34 通知动作、Doze/后台 FGS、换卡/SIM 变更、Keystore 失效。S3/S4 的 S-01–S-07 全部仍是“需真机/运行验证”，不能当已确证缺陷。
- **真实 PostgreSQL/并发未做**：没有启动 Ktor、没有跑 `:server:postgresIntegrationTest`，没有复现 AB-BA 死锁、32,767 参数上限、慢查询/OOM、WS 5,000 人 fanout。S5 的 C-09/C-10/C-11 都是静态推理 + 代码契约，需 PG 压测确认。
- **第三方依赖与密码学深度未审**：没有跑 SBOM/CVE/依赖漏洞扫描；没有对 `watermark/` 的 DWT/SVD、DCT-QIM 做抗攻击数学验证；没有审计 libsignal 原生库/WebRTC `.so` 供应链（只审了下载源站校验）。
- **S3/S4 的非逐行边界**：S3 逐行约 120+ 个核心文件（约 24,000 行），其余薄 Entity/DAO、迁移脚本、API endpoint 拼接、AI 工具拆分文件只做静态扫描；S4 逐行约 120+ 个核心 UI 文件，其余 380+ 个拆分子文件只做 token/引用/IO/Intent/无障碍扫描，不能声称 536 文件 100% 人工逐行。

---

## 7. 一页纸结论：如果只做三件事

1. **先把密聊/PIN 的“能力矩阵 + UI 表面”做成一套门禁**：P0-02（媒体中心/全屏查看器/复制/外跳/`FLAG_SECURE`）+ P0-03（搜索泄露）+ P0-04（PIN 能力矩阵）。这是不可逆的隐私损害，且修复集中在 `ConversationPrivacy.kt` 与 `chatdetail/ui/component`，可以一个 owner 串行收口；先统一能力查询，再逐页接入，最后补真机截屏/录屏/相册/第三方播放器验收。

2. **再把账号/设备/多进程生命周期做成一条可回滚的链路**：P0-01（W26 双端契约）+ P0-10（`:pushdaemon`）+ P0-09（换号/删库后 V2 runtime）+ P0-08（Agent 跨号）+ P0-06/P0-07（服务端注销与凭据日志）。这条链路决定“会不会突然掉登录/清库/丢历史/把密码写进日志”，必须服务端+core+crypto+app 同一 owner，先错误码/日志止血，再生命周期重建，最后跑 A-B-A 与双设备。

3. **最后把“消息必达/主流程死链”一次修透**：P0-05（新会话首消息外键）+ P0-11（401/409 误杀发件箱）+ P0-12/P0-13（来电接听/35 秒）+ P0-14（通知快捷回复）+ P0-15（WS 401 循环）。先把“消息不丢、发件箱不自杀”修绿，再修来电/通知/WS 这些每天都会遇到的死链；这几项跨 `MessagingV2*`、`CallViewModel/MaodouchatConnectionService`、`NotificationQuickReplyReceiver`、`WebSocketTransport`，必须按 W3/W5 串行，不能并行抢热点文件。

> 如果三件事只能选一件：先做第 1 件。密聊/PIN 的截图、导出、复制、搜索泄露一次就不可逆；第 2、3 件可以按波次随后补，但第 1 件不应等。
