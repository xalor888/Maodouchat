# Maodouchat 服务端只读通读审计报告（切片 S5）

> **审计基线**：`origin/main` @ `0f59d95e4`（分支 `xalor888/md-read-s5`）
> **审计性质**：纯静态只读通读审计。未修改任何生产代码、测试、迁移或配置；未启动服务端进程；未运行测试套件。
> **通读范围**：`server/src/main/kotlin/**` 全部 **1,073** 个 `.kt` 文件 / **66,333** 行生产代码（逐文件读到）；按需只读抽核 `server/src/main/resources/admin/admin.js` 与 `docs/` 基线文档。
> **去重基线**：已通读 `docs/full-project-refactor-checklist.md` §9（B01–B14）与 §11（Q01–Q06）、`docs/server-authz-matrix.md`、`docs/server-migration-expand-contract.md`、`docs/docker-deployment.md`、`docs/feature-inventory.md`、`docs/defects-audit.md`、`docs/messaging-v2-architecture.md`、`origin/xalor888/md-read-s1:docs/read-through-s1-messaging.md`；已有结论不重复，仅核实漂移并补充未覆盖缺陷。

---

## 1. 已有线索核实与全模块度量

### 1.1 代码规模与包级分布（实测）

测量命令：
```bash
find server/src/main/kotlin -name '*.kt' | wc -l
find server/src/main/kotlin -name '*.kt' | xargs wc -l | tail -n 1
find server/src/main/resources -type f | wc -l
```

实测结果：`server/src/main/kotlin/**` 共 **1,073 个 `.kt` 文件 / 66,333 行**（`wc -l` 口径）；`server/src/main/resources/**` 共 **25 个资源文件**（含 8 个管理后台前端文件、1 个 `logback.xml`、16 个官网与开发者门户静态文件）。按 `com.maodouchat.server.*` 一级子包拆分如下（`wc -l` 实测）：

| 子包 / 文件 | 文件数 | 行数（`wc -l`） | 占比 | 核心职责 |
|---|---:|---:|---:|---|
| `plugins/` | 609 | 34,543 | 52.1% | Ktor HTTP/WS 路由、鉴权、限流、CORS、缓存、实时广播与子路由簇（其中 Bot/Developer 路由 285 文件、Admin 路由 92 文件） |
| `repository/` | 224 | 14,700 | 22.2% | Exposed SQL 读写边界、用户/群/动态/附件/Bot/管理导出仓储 |
| `service/` | 153 | 9,616 | 14.5% | 认证凭据、MFA、账号注销、邮箱验证、运行时配置、Webhook 投递、通话信令、TURN、AI 网关、后台清理调度 |
| `db/` | 29 | 2,334 | 3.5% | Exposed 表定义、Schema 索引与约束、版本化迁移 `MigrationRunner`（v1–v7） |
| `model/` | 19 | 1,431 | 2.2% | API/WS/Admin/Social/Poll/Bot/Call 序列化 DTO |
| `messaging/` | 11 | 1,177 | 1.8% | Messaging V2 准入策略、设备快照、设备邮箱存储、元数据、服务消息发布、邮箱保留期清理 |
| `watermark/` | 11 | 1,092 | 1.6% | 盲水印嵌入/提取（DWT+SVD / DCT-QIM） |
| `common/` | 8 | 532 | 0.8% | 事务重试、限流器、哈希、时间/参数工具 |
| `config/` | 2 | 329 | 0.5% | `ServerConfig` 启动配置、`AdminAccess` 动态主管理员集 |
| `update/` | 2 | 227 | 0.3% | 应用更新制品落盘、清单发布策略 |
| `Application.kt` | 1 | 188 | 0.3% | 应用装配、迁移触发、插件安装、优雅关闭钩子 |
| `auth/` | 2 | 90 | 0.1% | `JwtConfig` JWT 签发与校验 |
| `bot/` | 2 | 74 | 0.1% | Bot 命令校验策略 |
| **合计** | **1,073** | **66,333** | **100.0%** | |

### 1.2 静态风险模式基线（实测）

使用 Python 剥离注释与字符串字面量后，对 `server/src/main/kotlin/**` 的高频风险模式做静态扫描：

| 模式 | 实测命中 | 核实结论 |
|---|---:|---|
| 路由层 `plugins/` 内直接 `transaction {` | **0** | B13 棘轮已清零（与 `docs/full-project-refactor-checklist.md` 一致） |
| 路由层 `plugins/` 直接 `import org.jetbrains.exposed.*` | **0** | 路由与 SQL 解耦已达成，但多数 Admin/Bot 路由仍直接注入 `*Repository` 而非 `*Service` |
| 全模块 `transaction {` 调用行 | **464** | 集中在 `repository/`、`service/`、`messaging/`、`db/` |
| 全模块裸 `exec(` 调用行 | **55** | 集中在 `db/` 迁移与 PostgreSQL 方言索引/回填 |
| 全模块 `!!` 非空断言（纯代码） | **19**（12 文件） | 未发现可由外部输入直接触发的 NPE |
| 全模块 `runCatching` 调用行 | **191** | 多处吞掉 `CancellationException` 或掩盖真实 SQL 失败（见 C-14、C-18、C-32） |
| 裸 `call.receive*` 调用 | **1** | 仅 `InternalAppUpdateRoutes.kt:49` `call.receiveStream()`，内部由 `AppUpdateStorage` 做字节上限与 ZIP 校验 |

### 1.3 既有文档线索核实与去重说明

1. **已核实且不再重复列为新缺陷的既有结论**：
   - 单实例进程内状态边界（`LocalRealtimeBus`、进程内 `EmailService` 验证码缓存、`BoundedRateLimiter`、`ConnectionRegistry`）已在 `docs/docker-deployment.md` 与清单 B02/B08 显式登记；本次仅补充未登记的**内存无界泄漏**与**锁/缓存竞态**缺陷（C-11、C-12）。
   - `FcmPushService` 已移除真实 FCM HTTP v1（`service/FcmPushEnqueue.kt:3-4` 明确标注“这里不做任何真实远端推送”），Messaging V2 不调 `FcmPushService` 属于有意取舍（归入 §5），不误报为缺陷。
   - `admin-jwt` 与 `auth-jwt` 的 issuer/audience 隔离、`SignalKeyRepository` 的 OTPK 行锁原子消费与 W26 3 次错配吊销阈值、Bot `editOwn`/`deleteOwn` 事务内成员校验均已核实成立，无回退。
2. **核实发现的文档与代码漂移**（对应缺陷已在 §3 展开）：
   - `docs/full-project-refactor-checklist.md` B14 仍声称应用更新使用 `HMAC-SHA256` 签名（key=`JWT_SECRET`），但当前 `update/AppUpdateStorage.kt` 与 `PublicUpdateRoutes.kt` 实际为纯 SHA-256 + JSON manifest，无 HMAC 字段（见 C-30）。
   - `docs/docker-deployment.md` 声称安全密钥启动期校验完备，但 `ServerConfig.validate()` 未校验 `SEALED_SENDER_SECRET` / `DEVELOPER_SESSION_SECRET` 的长度与独立性，且常规生产模式跳过 `PUSH_HMAC_SECRET` 校验（见 C-29）。
   - `docs/full-project-refactor-checklist.md` B13 将 `OperationsQueryService` 与安全快照标为完成，但 `GET /api/admin/ranking` 在真实库上 100% 抛 `IllegalStateException`（C-01），`GET /api/admin/security-snapshot` 返回键名拼写错位导致管理后台在线数恒为 `undefined`（C-13）。

---

## 2. 模块结构与依赖关系

### 2.1 分层拓扑

```mermaid
flowchart TD
    HTTP["Ktor Netty HTTP / WebSocket<br/>(Application.kt + plugins/*)"]
    MW["全局插件层<br/>RateLimitInstall / Caching / CORS / Authentication / StatusPages"]
    RT["领域路由簇 (plugins/, 609 文件)<br/>Auth/Account / Chat/Group / MessagingV2 / Attachment / Call / Social / Bot(285) / Admin(92)"]
    SVC["应用服务层 (service/ 153 + messaging/ 11 + update/ 2 + watermark/ 11)<br/>AccountLifecycle / Credential / RuntimeConfig / UploadSession / CallSignaling / BotWebhook / AiGateway / MailboxRetention"]
    REPO["仓储层 (repository/, 224 文件)<br/>User / Conversation / Group / SignalKey / Post / Bot / Report / AdminExport"]
    DB["数据与迁移层 (db/, 29 文件)<br/>Exposed Tables + MigrationRunner (v1..v7)"]
    BUS["实时内存总线<br/>ConnectionRegistry + LocalRealtimeBus + RealtimePublisher"]
    BLOB["本地磁盘存储<br/>BlobStore / FileStorageService / AppUpdateStorage"]

    HTTP --> MW --> RT
    RT --> SVC
    RT -.->|"大量 Admin/Bot/Chat 路由直连"| REPO
    RT --> BUS
    SVC --> REPO
    SVC --> DB
    SVC --> BLOB
    REPO --> DB
    SVC -.->|"反向依赖: BotWebhook/CallSignaling/OrphanGc"| RT
```

### 2.2 关键入口与结构特征

- **启动与关闭边界（`Application.kt`）**：`Database.init()` → `runDatabaseMigrations()`（v1–v7）→ 启动未受管的 `MailboxRetentionService` 协程（见 C-18）→ 装配 Repositories / Services → `configureRouting(...)` → `MaintenanceRunner` 周期清理（11 项 6h 任务 + 1 项 15m 任务，经 `JobLease` 抢占）→ `ApplicationStopped` 回调关闭 HikariCP、`MaintenanceRunner` 等（漏关 `MailboxRetentionService`、`BotWebhookService.fallbackScope`、`AiGatewayService.client`）。
- **认证体系四分立**：
  1. `auth-jwt`（`plugins/Authentication.kt`）：常规客户端与 WebSocket 鉴权，每次请求查 `Users.accessTokenVersion` + `deletedAt` + `suspendedUntil`；
  2. `admin-jwt`（5 分钟短 TTL）：管理后台独立签发，校验 `AdminAccess.isAdmin(userId)` 或 `Users.isModerator`；
  3. `Bot Token`（`X-Bot-Token` / URL `/bot<token>/...`）：经 `BotRepository.authenticate` 比对 SHA-256 哈希；
  4. `Developer Session Token`（`plugins/DeveloperSessionAuth.kt`）：开发者控制台独立会话令牌，受 `ServerConfig.developerUserIds` 白名单控制。
- **核心事务与锁序约定**：注释多处约定 `Users -> Chats -> ChatParticipants` 或 `owner -> bot -> chat` 全局锁序，但静态通读发现 4 条未按约定上锁的跨表路径（见 C-09），且均未包裹 `withSerializationRetry`。

---

## 3. 确证缺陷清单

> 严重度定义：**P0** = 确定性 500 崩溃 / 外键破坏 / 凭据或敏感隐私直接泄露；**P1** = 越权或业务门禁绕过 / 数据毁坏 / 死锁 / 拒绝服务（OOM、CPU 或连接池耗尽）/ 核心功能失效；**P2** = 边界校验缺失 / 状态或缓存不一致 / 运维与配置隐患。

### 3.1 数据完整性、崩溃与敏感日志（P0）

#### C-01 [P0] `GET /api/admin/ranking` 对无外键表做隐式 `innerJoin`，触发 100% 运行时 500

- **位置**：`server/src/main/kotlin/com/maodouchat/server/service/OperationsRankingQueries.kt:25`；`server/src/main/kotlin/com/maodouchat/server/db/MessagingV2Tables.kt:14`；`server/src/main/kotlin/com/maodouchat/server/db/SchemaMigrationMessaging.kt:97`
- **关键代码**：
```kotlin
// service/OperationsRankingQueries.kt:23-26
fun OperationsQueryService.ranking(topN: Int): AdminRankingResponse = transaction {
    val msgCount = MessagingV2Messages.senderUserId.count()
    val topMessagers = (MessagingV2Messages innerJoin Users)
        .slice(MessagingV2Messages.senderUserId, Users.name, Users.avatar, msgCount)
```
- **成因与影响**：`MessagingV2Messages.senderUserId` 为普通 `varchar("sender_user_id", 64)`，为兼容 `"system"` 发件人已无指向 `Users.id` 的外键（旧库外键亦在 `SchemaMigrationMessaging.kt:97` 主动删除）。Exposed 的无参中缀 `innerJoin` 依赖列级 ForeignKey 元数据推导连接条件，无外键时直接抛出 `IllegalStateException: Cannot join with Users as there is no matching primary key/ foreign key pair`。管理后台调用 `/api/admin/ranking` 必然 500。
- **修复建议**：改用显式 `MessagingV2Messages.join(Users, JoinType.INNER, MessagingV2Messages.senderUserId, Users.id)`，并补一条路由集成测试覆盖 `/api/admin/ranking`。

#### C-02 [P0] 账号注销/删除存在两处确定性外键约束违例（500），并遗留已注销 `@username`、明文 `totpSecret` 与 `BotWebhookOutbox`

- **位置**：
  - `server/src/main/kotlin/com/maodouchat/server/service/AccountLifecycleService.kt:92-99,111-125`
  - `server/src/main/kotlin/com/maodouchat/server/service/AccountChatsCleanup.kt:111-157`
  - `server/src/main/kotlin/com/maodouchat/server/service/AccountOwnedBotsCleanup.kt:106-110`
  - `server/src/main/kotlin/com/maodouchat/server/service/ProfileService.kt:53-59`
  - `server/src/main/kotlin/com/maodouchat/server/repository/BotLifecycleState.kt:135-140`
- **关键代码**：
```kotlin
// service/AccountLifecycleService.kt:92-99
PostLikes.deleteWhere { PostLikes.userId eq userId }
PostComments.deleteWhere { PostComments.authorId eq userId }      // <-- 评论仍被 CommentLikes 引用！
CommentLikes.deleteWhere { CommentLikes.userId eq userId }       // <-- 仅删本人点赞，未删他人对该用户评论的点赞
val authoredPostIds = Posts.selectAll().where { Posts.authorId eq userId }.map { it[Posts.id] }
if (authoredPostIds.isNotEmpty()) {
    PostLikes.deleteWhere { PostLikes.postId inList authoredPostIds }
    PostComments.deleteWhere { PostComments.postId inList authoredPostIds } // <-- 同样未先删 CommentLikes！
    PostImageClaims.deleteWhere { PostImageClaims.postId inList authoredPostIds }
}
```
```kotlin
// service/AccountChatsCleanup.kt:152-155
ChatUserSettings.deleteWhere { ChatUserSettings.chatId eq chatId }
GroupAuditLogs.deleteWhere { GroupAuditLogs.chatId eq chatId }
ChatParticipants.deleteWhere { ChatParticipants.chatId eq chatId }
Chats.deleteWhere { Chats.id eq chatId }  // <-- 未删 GroupInvitations（FK chatId -> Chats.id）
```
```kotlin
// service/AccountLifecycleService.kt:111-125
Users.update({ Users.id eq userId }) {
    it[Users.name] = DELETED_USER_NAME
    it[Users.email] = deletedEmail
    it[passwordHash] = deletedHash
    ... // 漏清 Users.username、Users.totpSecret、Users.totpEnabled、Users.totpBackupCodes
    it[deletedAt] = now
}
```
- **成因与影响**：
  1. **评论点赞 FK 崩毁**：`CommentLikes.commentId` 带有指向 `PostComments.id` 的外键（`PostTables.kt:69`）。只要待注销用户发过任意被点赞的评论，或其动态下存在被点赞的评论，账号自助注销与管理员删号均会触发 FK 违例 500，用户永远无法注销。
  2. **群邀请 FK 崩毁**：`AccountLifecycleService.kt:58` 先执行 `removeUserFromAllChats` -> `tearDownEmptyChat` 删除 `Chats`，而 `GroupInvitations` 清理排在第 80 行且仅按 `userId/inviterId` 过滤；只要该空群存在第三人发出的历史 `GroupInvitations` 行（`ChatAuditTables.kt:20` 有 FK `chatId -> Chats.id`），删 `Chats` 必然触发 FK 违例。
  3. **PII 与凭据残留**：注销后 `Users.username` 未置 `null`（永久霸占用户名），且 `ProfileService.findByUsername`（`ProfileService.kt:57`）未过滤 `Users.deletedAt.isNull()`，已注销账号仍可通过 `@username` 公开查出，且 `AccountSecurityDeleteRoutes` / `AdminUserDeleteRoutes` 未清 `user_profile:<username>` 缓存；同时 `totpSecret`/`totpBackupCodes` 未清除，敏感 MFA 种子长期滞留数据库。
  4. **Bot 级联不完整**：`AccountOwnedBotsCleanup.kt:106-110` 与 `BotLifecycleState.kt:135-140` 均未删除 `BotWebhookOutbox`；`BotRepository.delete` 亦遗漏 `DirectChatPairs`/`SecretChatPairs` 与空单聊回收。
- **修复建议**：
  1. 在删 `PostComments` 之前，收集所有将删除的 `commentIds`（用户所发评论 ∪ 用户所发动态下的评论）先删 `CommentLikes`；
  2. 在 `tearDownEmptyChat` 删 `Chats` 前先 `GroupInvitations.deleteWhere { GroupInvitations.chatId eq chatId }`；
  3. `Users.update` 同步置空 `username = null`、`totpSecret = null`、`totpEnabled = false`、`totpBackupCodes = null`，在 `ProfileService.findByUsername` 补充 `Users.deletedAt.isNull()` 并在删号路由清缓存；
  4. Bot 清理同步删除 `BotWebhookOutbox` 与空单聊配对表。

#### C-03 [P0] `RouteParsing.parseJson` 在 JSON 解析失败时把请求体前 200 字符写入 `WARN` 日志，泄露明文密码/刷新令牌/验证码

- **位置**：`server/src/main/kotlin/com/maodouchat/server/plugins/RouteParsing.kt:20-32`
- **关键代码**：
```kotlin
// plugins/RouteParsing.kt:20-31
internal inline fun <reified T> parseJson(text: String): T? = try {
    if (text.isBlank()) null
    else routingJson.decodeFromString<T>(text)
} catch (e: Exception) {
    // 9.4xx：不再静默吞掉解析失败——记录类型与错误摘要（正文截断，避免日志膨胀/泄密）
    routingParseLogger.warn(
        "JSON parse failed for {}: {} (body head: {})",
        T::class.simpleName,
        e.message.orEmpty(),
        text.take(200).replace('\n', ' ')
    )
    null
}
```
- **成因与影响**：`receiveJson<T>()` 是全局共享的请求解码入口，直接服务于 `/api/auth/login`、`/api/auth/register`、`/api/auth/register-with-code`、`/api/auth/reset-password`、`/api/auth/refresh`、`/api/users/change-password`、`/api/users/me`（带密码注销）、`/api/keys/devices/reset` 与 `/api/developer/session/login`。这些接口的 JSON 请求体通常不足 200 字符，一旦任一字段缺失、类型不匹配或格式轻微畸形（例如缺少可选字段、编码差异或客户端 bug），完整明文密码、`refreshToken`、`totpCode` 或邮箱验证码会被原样写入生产 `WARN` 日志与集中日志系统。
- **修复建议**：彻底移除 `body head` 原始内容输出，仅记录 DTO 类名 `T::class.simpleName`、异常类型和字段路径（且不打印 `e.message` 中可能包含原始输入值的片段，或对 `SerializationException` 做脱敏摘要）。

---

### 3.2 鉴权、对象级授权与业务门禁绕过（P1）

#### C-04 [P1] 频道 `ChatType.CHANNEL` 只读广播约束被约 70+ 个 Bot 发送端点全部绕过

- **位置**：`server/src/main/kotlin/com/maodouchat/server/plugins/BotCoreSendRoutes.kt:59`；`server/src/main/kotlin/com/maodouchat/server/plugins/BotServiceMessagePublishing.kt:16-53`；`server/src/main/kotlin/com/maodouchat/server/repository/ServiceMessagePublishing.kt:39,102`
- **关键代码**：
```kotlin
// plugins/BotCoreSendRoutes.kt:59（仅 sendMessage 有此检查）
if (chatType == ChatType.CHANNEL && !isChannelOwner) { ... }

// plugins/BotServiceMessagePublishing.kt:40-48（其余所有发送路由共用路径：无 CHANNEL 检查）
val result = serviceMessageRepository.publish(
    id = messageId,
    chatId = chatId,
    botUserId = botId,
    content = content,
    timestamp = timestamp,
    type = type,
    recipientUserIds = recipients,
)
```
- **成因与影响**：频道的核心策略是“仅群主/频道主可发消息，普通成员（含非频道主 Bot）只读”。目前仅 `POST /api/bot/sendMessage` 在路由层做了 `CHANNEL` 校验；底层的 `ServiceMessageRepository.insert()`、`ServiceMessageRepository.publish()` 和路由助手 `publishBotServiceMessage()` 均未检查 `Chats.chatType == ChatType.CHANNEL`。因此频道内的任意非主 Bot 均可通过 `sendPhoto`、`sendVideo`、`sendAnimation`、`sendVoice`、`sendAudio`、`sendDocument`、`sendSticker`、`sendLocation`、`sendVenue`、`sendContact`、`sendMarkdown`、`sendMessageSilent`、`sendCode`、`sendQuote`、`sendNudge`、`sendPoll`、`sendPollQuiz`、`sendDice`、`sendChecklist`、`forwardMessage`、`copyMessage` 以及全部富卡片/提示类端点向频道广播消息。
- **修复建议**：将 `ChatType.CHANNEL` 写入权限检查下沉至 `ServiceMessageRepository.publish()` 与 `insert()` 事务内（与 `ChatParticipants` 校验同处一事务），形成单一不可绕过的强门禁。

#### C-05 [P1] Sealed-Sender 证书签发未校验 `deviceId` 合法范围与设备归属

- **位置**：`server/src/main/kotlin/com/maodouchat/server/plugins/SignalSealedSenderRoutes.kt:20-38`
- **关键代码**：
```kotlin
// plugins/SignalSealedSenderRoutes.kt:20-31
get("/api/e2ee/sealed-sender/certificate") {
    val userId = call.requireUserId()
    if (!RuntimeConfigService.isSealedSenderEnabled()) { ... }
    val deviceId = parseIntOrDefault(call.request.queryParameters, "deviceId", 1)
    val issued = SealedSenderCertificateService.issue(userId, deviceId) ?: run { ... }
```
- **成因与影响**：端点直接信任查询参数 `deviceId`，既未校验 `deviceId in 1..255`，也未查询 `SignalDevices` 确认该设备属于 `userId` 且状态为 `CONFIRMED`，更未核对当前 JWT 会话绑定的 `signalDeviceId`。任意已登录会话（包括 `PENDING` 未批准设备或越界/负数 `deviceId`）均可获签有效服务端签名证书。
- **修复建议**：优先从当前认证会话绑定的 `DeviceSessionBinding` 取 `deviceId`；若保留查询参数则强制校验 `deviceId in 1..255`、与当前会话绑定一致且在 `SignalDevices` 中处于 `CONFIRMED` 状态。

#### C-06 [P1] 附件上传/下载链路存在四重漏洞：已提交 Blob 竞态销毁、无视 `isMediaUploadEnabled` 与频道/拉黑策略、绕过 IP 黑名单

- **位置**：
  - `server/src/main/kotlin/com/maodouchat/server/plugins/AttachmentDirectDownloadRoutes.kt:37-54`
  - `server/src/main/kotlin/com/maodouchat/server/plugins/AttachmentUploadSessionQueryRoutes.kt:41-44`
  - `server/src/main/kotlin/com/maodouchat/server/plugins/AttachmentUploadSessionChunkRoutes.kt:53-56`
  - `server/src/main/kotlin/com/maodouchat/server/service/UploadSessionCreation.kt:35-55,100-120`
  - `server/src/main/kotlin/com/maodouchat/server/plugins/RateLimitInstall.kt:55-79`
- **关键代码**：
```kotlin
// plugins/AttachmentDirectDownloadRoutes.kt:37-46
if (record.expiresAt != null && record.expiresAt <= System.currentTimeMillis()) {
    encryptedAttachmentRepo.removeUncommitted(attachmentId, record.uploaderId) // 忽略 Boolean 返回值！
    BlobStore.delete(attachmentId)                                            // 无条件删物理文件！
    call.respond(HttpStatusCode.Gone, ErrorResponse("附件已过期"))
    return@get
}
if (record.status != AttachmentStatus.COMMITTED.dbValue) { ... }
// ... 直到第 51 行才校验 isParticipant！
```
```kotlin
// plugins/RateLimitInstall.kt:55-60,71-78
val isAttachmentUploadBody = (method == "POST" || method == "PUT" || method == "PATCH") &&
    (path.startsWith("/api/attachment-uploads") || path == "/api/attachments" || path.matches(attachmentChunkPathRegex))
if (isAttachmentUploadBody) return@intercept   // <-- 在第 72 行 isIpBlocked(clientIp) 之前提前放行！
```
- **成因与影响**：
  1. **未授权/竞态物理删除 Blob**：`AttachmentDirectDownloadRoutes.kt:37-40` 在校验 `COMMITTED` 和 `isParticipant` 之前检查 `record.expiresAt <= now`，且无视 `removeUncommitted()` 的 `Boolean` 返回值直接执行 `BlobStore.delete(attachmentId)`。同样模式也出现在 `AttachmentUploadSessionQueryRoutes.kt:41-44` 与 `AttachmentUploadSessionChunkRoutes.kt:53-56`。一旦出现“上传提交与过期边界竞态”或非参与者探测即将过期的附件 ID，已提交附件的底层 Blob 文件会被物理销毁，DB 仍显示 `COMMITTED` 导致永久损毁。
  2. **运营开关失效**：全仓检索 `RuntimeConfigService.isMediaUploadEnabled()` 仅在 Bot 媒体路由被调用；常规客户端直传（`AttachmentDirectUploadRoutes`）与分片上传（`AttachmentUploadSessionCreateRoutes`/`UploadSessionCreation`）均未检查 `isMediaUploadEnabled()`，管理员在后台关闭媒体上传开关对主 App 完全无效。
  3. **频道只读与单聊拉黑缺失**：`UploadSessionCreation.kt` 校验了群禁言，但未校验 `ChatType.CHANNEL` 只读及 1:1 `BlockedUsers`，被拉黑方或频道只读成员仍可往目标 `chatId` 持续创建上传会话并占用存储。
  4. **IP 黑名单被提前 return 绕过**：`RateLimitInstall.kt:55-66` 对附件上传、`/api/webrtc/lib*`、`/api/public/app-update/latest.apk` 提前 `return@intercept`，位于第 72 行 `RuntimeConfigService.isIpBlocked(clientIp)` 之前，被封禁 IP 仍可访问这些带宽/存储敏感接口。
- **修复建议**：
  1. 仅当 `removeUncommitted(...)` 返回 `true` 时才调用 `BlobStore.delete(attachmentId)`，并将 `GET /api/attachments/{id}` 的成员权限检查前置（或只允许 GC 任务/上传者本人清理未提交记录）；
  2. 在 `UploadSessionCreation` 事务内补齐 `isMediaUploadEnabled()`、`ChatType.CHANNEL` 与 1:1 `BlockedUsers` 校验；
  3. 将 `RuntimeConfigService.isIpBlocked(clientIp)` 移到 `RateLimitInstall.kt` 所有路径豁免逻辑之前。

#### C-07 [P1] 认证接口 `/api/developer/health` 与 `/api/developer/capabilities` 响应 `Cache-Control: public`

- **位置**：`server/src/main/kotlin/com/maodouchat/server/plugins/Caching.kt:18-19,34-42`
- **关键代码**：
```kotlin
// plugins/Caching.kt:18-19,34-41
routeTtls["/api/developer/capabilities"] = 300_000L // 5min
routeTtls["/api/developer/health"] = 60_000L        // 1min
...
val directive = if (ttl <= 60_000L) {
    "public, max-age=$maxAge"
} else {
    "public, max-age=$maxAge, must-revalidate"
}
call.response.header(HttpHeaders.CacheControl, directive)
```
- **成因与影响**：`GET /api/developer/health` 返回当前认证 Bot 的私有元数据（`botId`、`webhookUrl`、`pendingUpdates`、`totalCommands`），`Caching.kt` 虽然在 8.47 禁止了对该路径的 ETag 304 短路，但仍无条件发出 `Cache-Control: public, max-age=60`。在 CDN 或共享反向代理前部署时，代理可将 Bot A 的私有健康状态与 Webhook 地址缓存并分发给其他请求者。
- **修复建议**：对所有鉴权接口（`/api/developer/*`）统一改为 `private, no-store` 或至少 `private, max-age=...`，并附 `Vary: Authorization, X-Bot-Token`。

#### C-08 [P1] 认证防爆破、验证码锁定与开发者登录存在三处安全缺口

- **位置**：
  - `server/src/main/kotlin/com/maodouchat/server/service/EmailVerificationSend.kt:36-44,48,86`；`service/EmailVerificationCore.kt:36-40`
  - `server/src/main/kotlin/com/maodouchat/server/plugins/DeveloperAccountSessionLoginRoutes.kt:45-70`
  - `server/src/main/kotlin/com/maodouchat/server/plugins/SignalKeyDeviceResetRoutes.kt:32-65`；`plugins/AccountSecurityPasswordRoutes.kt:18-35`；`plugins/AccountSecurityDeleteRoutes.kt:29-76`
- **关键代码**：
```kotlin
// service/EmailVerificationSend.kt:42,48 + EmailVerificationCore.kt:36-40
codeToSend = existing.first // 有效期内复用同一个 6 位数字验证码
...
withCacheKeyLock(cacheKey) { storeCode(cacheKey, codeToSend) }
// storeCode 内部：
codeCache[cacheKey] = Pair(code, System.currentTimeMillis() + CODE_EXPIRE_MS) // 重置 5 分钟 TTL！
attemptCounter.remove(cacheKey)                                                // 清零失败尝试计数！
```
```kotlin
// plugins/DeveloperAccountSessionLoginRoutes.kt:45-68
val loginResult = userRepo.loginWithFactors(email, password, totpCode)
when {
    !loginResult.passwordOk -> call.respond(HttpStatusCode.Unauthorized, ...)
    loginResult.totpEnabled && !loginResult.totpOk -> call.respond(DevLoginResponse(requiresTotp = true, ...)) // 先暴露 2FA 状态！
    loginResult.user != null -> {
        if (user.id !in ServerConfig.developerUserIds) { // 密码+TOTP 均通过后才校验白名单
            call.respond(HttpStatusCode.Forbidden, ...)
```
- **成因与影响**：
  1. **6 位邮箱验证码 5 次锁定可被重发无限清零**：攻击者猜错 4 次后再次调用重发验证码，`EmailVerificationSend` 在有效期内复用**同一个 6 位验证码**，但随后调用 `storeCode` 既把 `attemptCounter` 清零又把 5 分钟过期时间延长，使得 5 次锁定防爆破机制在邮箱注册与密码重置场景失效。
  2. **开发者登录缺少 `LoginAttemptGate` 锁定且存在非开发者密码/2FA 预言机**：`DeveloperAccountSessionLoginRoutes` 未接入账号级失败锁定（`LoginAttemptGate`），且在检查 `user.id !in ServerConfig.developerUserIds` 之前就返回 200 `{requiresTotp: true}`，允许对任意普通用户撞库并探测其是否启用 TOTP。
  3. **敏感凭据验证端点无账号级限流/锁定**：改密（`AccountSecurityPasswordRoutes`）、密码确认删号（`AccountSecurityDeleteRoutes`）与密码重置设备密钥（`SignalKeyDeviceResetRoutes`）均未设每用户密码校验频控或 `LoginAttemptGate`，在全局 1,800 次/分钟用户额度内可对已登录会话反复枚举明文密码。
- **修复建议**：
  1. 复用旧验证码重发时**不得**清零 `attemptCounter` 也不得延长原始 `expiresAt`（仅当旧码过期重新生成新码时重置）；
  2. `DeveloperAccountSessionLoginRoutes` 接入 `LoginAttemptGate`，并在校验密码前或返回 `requiresTotp` 前检查开发者白名单（非白名单统一返回 403 或 401，不泄露 TOTP 状态）；
  3. 为改密、删号、设备重置三处敏感密码校验统一增加低阈值账号级频控（如 5 次/分钟）并联动 `LoginAttemptGate`。

---

### 3.3 并发、事务死锁与扩展性/可用性风险（P1）

#### C-09 [P1] 4 处跨表 AB-BA 行锁顺序反转（无 `withSerializationRetry` 兜底）

- **位置**：
  1. `service/UploadSessionCreation.kt:36,43,101,108`（`Users -> Chats`） vs `messaging/v2/MessageAdmissionPolicy.kt:38,49`（`Chats -> Users`）
  2. `repository/StarMessageRepository.kt:35-41`（`MessagingV2Messages -> Chats`） vs `db/MessagingV2Tables.kt:68-70` / `ConversationStateDeletion`（`Chats -> MessagingV2Messages`）
  3. `repository/GroupInvitationResponding.kt:18-33`（`GroupInvitations -> Users -> Chats`） vs `repository/GroupInvitationIssuing.kt:27-29,79-99`（`Users -> Chats -> GroupInvitations`）
  4. `repository/GroupMemberAdditions.kt:99-100`（`BotApps -> Chats`） vs `service/AccountLifecycleService.kt:56-58`（`Users -> BotApps -> Chats`）及 `BotRepository` / 群操作（`Chats -> BotApps`）
- **关键代码**：
```kotlin
// service/UploadSessionCreation.kt:36-43（锁序: Users -> Chats）
val user = Users.selectAll().where { Users.id eq uploaderId }.forUpdate().limit(1).firstOrNull()
val chat = Chats.selectAll().where { Chats.id eq chatId }.forUpdate().firstOrNull()

// messaging/v2/MessageAdmissionPolicy.kt:38-49（锁序: Chats -> Users）
val chat = Chats.selectAll().where { Chats.id eq conversationId }.forUpdate().firstOrNull()
...
val sender = Users.selectAll().where { Users.id eq senderUserId }.forUpdate().firstOrNull()
```
- **成因与影响**：在真实 PostgreSQL 并发场景下，同一用户一边上传附件（或接受群邀请/收藏消息）一边在同一会话收发 V2 消息、发出群邀请或解散会话，必然形成经典 AB-BA 死锁（SQLSTATE `40P01`）。上述路径均未套用 `withSerializationRetry`，死锁后直接返回 HTTP 500。
- **修复建议**：制定并由架构/评审规则强制全服单一全局锁序（建议 `Users (按 id 升序) -> BotApps -> Chats -> ChatParticipants / GroupInvitations / MessagingV2Messages`），先统一上述 4 条反转路径，并在高竞争事务外层补 `withSerializationRetry`。

#### C-10 [P1] 无界 `IN (...)` 列表在 PostgreSQL 下超过 32,767 参数直接崩溃 / 全局全表扫描

- **位置**：
  - `server/src/main/kotlin/com/maodouchat/server/db/MessagingV2Tables.kt:64-97`
  - `server/src/main/kotlin/com/maodouchat/server/repository/StarMessageRepository.kt:97-99,107-109`
  - `server/src/main/kotlin/com/maodouchat/server/repository/UserTagAssignment.kt:28-33,39-40`
- **关键代码**：
```kotlin
// db/MessagingV2Tables.kt:68-77
val messageIds = MessagingV2Messages.select(MessagingV2Messages.id)
    .where { MessagingV2Messages.conversationId eq conversationId }
    .forUpdate().map { it[MessagingV2Messages.id] }
StarMessages.deleteWhere { StarMessages.messageId inList messageIds } // 超 32,767 行即触发 PG Bind 参数上限异常！
```
```kotlin
// repository/StarMessageRepository.kt:97-99,107-109
val secretChatIds = Chats.select(Chats.id)
    .where { Chats.chatType eq ChatType.SECRET }
    .mapTo(linkedSetOf()) { it[Chats.id] } // 每次 GET /api/messages/starred 全表拉出全平台所有密聊 ID！
if (secretChatIds.isNotEmpty()) {
    condition = condition and (MessagingV2Messages.conversationId notInList secretChatIds.toList())
}
```
- **成因与影响**：PostgreSQL 线协议的 `Bind` 参数个数为 16 位有符号/无符号上限（JDBC 驱动在 >32,767 参数时报错 `Tried to send an out-of-range integer as a 2-byte value`）。
  1. 活跃群超过 32,767 条消息后，**退群、解散群、注销账号** 调用 `deleteMessagingV2ConversationInTx` / `deleteMessagingV2ParticipantStateInTx` 将永久 500 失败；
  2. `StarMessageRepository.getStarredMessages` 每次查询都加载全平台全部 `SECRET` 聊天 ID 并拼入 `NOT IN (...)`，既随平台密聊总数线性放大内存与 SQL 体积，又会在全服累计超过 32,767 个密聊后让所有用户的“收藏消息”接口永久 500；
  3. `UserTagAssignment.listUsersByTag` 同样无 `.limit()` 加载全部模糊匹配 `Users.id` 拼 `inList`。
- **修复建议**：
  1. `deleteMessagingV2ConversationInTx` / `deleteMessagingV2ParticipantStateInTx` 改用 `messageIds.chunked(1000)` 分批删或 `DELETE ... USING` / `EXISTS` 子查询；
  2. `StarMessageRepository.getStarredMessages` 直接 `innerJoin Chats` 并加条件 `Chats.chatType neq ChatType.SECRET`；
  3. `UserTagAssignment.listUsersByTag` 改用 `UserTagAssignments innerJoin Users` 在 SQL 侧直接 `WHERE` + `LIMIT/OFFSET`。

#### C-11 [P1] 多处无界内存增长、CPU/连接池耗尽与 WS 未限流放大面

- **位置**：
  1. `plugins/RateLimitInstall.kt:125,139`：`rateLimitLogTimes = ConcurrentHashMap<String, Long>()`
  2. `service/TurnCredentialService.kt:22,58` + `service/CallSignalSend.kt:49`
  3. `service/OperationsRankingQueries.kt:98-100`
  4. `plugins/SocketInbound.kt:55-63`
  5. `plugins/RealtimePublisher.kt:20-41`
  6. `plugins/PollPlayShared.kt:65-73`
  7. `plugins/AdminExportsWatermarkRoutes.kt:21-35` + `watermark/AdminWatermarkExtractor.kt:51-94`
- **关键代码**：
```kotlin
// plugins/RealtimePublisher.kt:34-40
val onlineIds = ConnectionRegistry.onlineUsers.keys.filter { it != userId }
val blockedIds = try { userRepo.blockedEitherWayIdsInTx(userId, onlineIds) } catch (_: Exception) { emptySet() }
onlineIds.forEach { uid ->
    if (uid !in blockedIds && userRepo.shouldShowOnlineTo(userId, uid)) { // <-- 每次循环开 1 个 DB 事务！
        LocalRealtimeBus.publish(uid, msg)
    }
}
```
```kotlin
// plugins/PollPlayShared.kt:65-73
coroutineScope {
    members.map { uid ->
        async {
            val payload = payloadForViewer(uid) ?: return@async // 500 人群并行开 500 个协程并发抢 DB 连接池！
            runCatching { LocalRealtimeBus.publish(uid, groupPlayWsMessage(event, payload)) }
        }
    }.forEach { it.await() }
}
```
```kotlin
// plugins/AdminExportsWatermarkRoutes.kt:21-25,31-35
val bodyText = runCatching { call.receiveBoundedText(MAX_ADMIN_WATERMARK_BODY_CHARS) }.getOrNull().orEmpty()
if (bodyText.length > MAX_ADMIN_WATERMARK_BODY_CHARS) { // 死分支：receiveBoundedText 超限直接返回 null -> ""
    return@post call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse("请求体过大"))
}
val result = withContext(Dispatchers.Default) {
    withTimeoutOrNull(WATERMARK_EXTRACT_TIMEOUT_MS) {
        AdminWatermarkExtractor.extractFromBase64(imageB64) // 纯同步阻塞计算，无 ensureActive()，超时无法中止线程！
    }
}
```
- **成因与影响**：
  1. **OOM 泄漏（`rateLimitLogTimes` & `revokedCallKeys`）**：`rateLimitLogTimes` 以 `"$budgetKey|$path"` 为键永不淘汰，攻击者触发 429 后变换路径即可耗尽 JVM 堆；`TurnCredentialService.revokedCallKeys` 亦永不清理，每次挂断持续增长（另 `CallSignalSend.kt:49` 在多人 Mesh 通话中单人挂断即撤销 `toUserId` 整场 `callId` 的 TURN 签发权，误伤其余仍在通话中的对端）。
  2. **管理后台 OOM**：`OperationsQueryService.storage()` 将全表 `COMMITTED` `EncryptedAttachments` 全部 `.toList()` 读入 JVM 内存做求和与分组。
  3. **WebSocket 未限流放大**：`SocketInbound.kt:55-63` 的 `PING`（原样回显最大 4MB 帧）与 `PRESENCE`（直接写 `Users` 表并触发 `broadcastUserStatus`）完全没有速率限制。
  4. **在线状态广播严重 N+1**：`RealtimePublisher.broadcastUserStatus` 虽在 8.48 批量化了拉黑查询，但第 37 行对多达 `PRESENCE_FANOUT_CAP`（5,000）名在线用户逐个调用 `userRepo.shouldShowOnlineTo(userId, uid)`，单次上下线触发多达 **5,000 次独立 DB 事务**。
  5. **群玩法连接池打满**：`PollPlayShared.broadcastGroupPlayUpdate` 为每个群成员并发启动 `async` 协程调用 `payloadForViewer(uid)`（内含 DB 查询），500 人大群单次打卡/投票即瞬间抢占全部 HikariCP 连接。
  6. **水印提取超时失效 & 413 死代码**：`receiveBoundedText` 超限时返回 `null`，被 `.orEmpty()` 吞成空串导致 413 永远不可达（误回 400）；且 `AdminWatermarkExtractor` 内无协程取消检查，`withTimeoutOrNull(30s)` 返回 504 后后台 `Dispatchers.Default` 线程仍被死锁式占满直到计算结束（16MP 图像峰值堆约数百 MB）。
- **修复建议**：
  1. 给 `rateLimitLogTimes` 增加上限/周期清理（或换有界 LRU）；`revokedCallKeys` 改为 `ConcurrentHashMap<String, Long>` 按 TURN 最大 TTL 过期淘汰，且 Mesh 通话挂断仅撤销离开方自身；
  2. `OperationsQueryService.storage()` 改用 SQL `COUNT(*)` / `SUM(cipher_size)` 聚合；
  3. `PING` 限制 payload 长度（如 ≤64B）并与 `PRESENCE` 均接入 `BoundedRateLimiter`；
  4. `broadcastUserStatus` 按 `userId` 的隐私模式一次性算出可见集合（`EVERYONE` 无需再查、`CONTACTS` 一次查好友 ID 集合、`NOBODY` 已提前返回）；
  5. `broadcastGroupPlayUpdate` 一次批量查询视图数据后内存拼装（或用 `Semaphore(8)` 限并发）；
  6. `AdminWatermarkExtractor` 拆出 `shouldCancel: () -> Boolean` / `ensureActive()` 协作取消点，并修正 `receiveBoundedText` 区分超限与空体。

#### C-12 [P1] `RuntimeConfigService` 存在空表穿透打库、锁外 `clear()+putAll()` 竞态及多处配置口径漂移

- **位置**：
  - `server/src/main/kotlin/com/maodouchat/server/service/RuntimeConfigService.kt:293-311`
  - `server/src/main/kotlin/com/maodouchat/server/plugins/HealthInfoRoutes.kt:55`
  - `server/src/main/kotlin/com/maodouchat/server/plugins/ServerStatusRoutes.kt:129`；`plugins/DeveloperPortalCapabilitiesRoutes.kt:58`；`plugins/AdminSystemQueryRoutes.kt:170`；`plugins/BotMemberRestrictBanRoutes.kt:87-88`
- **关键代码**：
```kotlin
// service/RuntimeConfigService.kt:293-310
private fun refreshIfStale() {
    val now = System.currentTimeMillis()
    if (now - loadedAt.get() < CACHE_TTL_MS && cache.isNotEmpty()) return // 空表时 cache 恒为空 -> 每次读全穿透打库！
    synchronized(this) {
        if (now - loadedAt.get() < CACHE_TTL_MS && cache.isNotEmpty()) return
        val rows = try { transaction { SystemSettings.selectAll().associate { ... } } } catch (e: Exception) { return }
        cache.clear()      // <-- 无锁读者此刻读到空 Map，维护模式/IP黑名单/开关瞬间回退默认值！
        cache.putAll(rows)
        loadedAt.set(System.currentTimeMillis())
    }
}
```
- **成因与影响**：
  1. **缓存闪烁绕过安全开关**：所有读取方无锁访问 `cache[key]`。每 5 秒刷新执行 `cache.clear()` 后至 `cache.putAll(rows)` 完成前的窗口内，并发请求读到空表，`maintenance_mode`、`ip_blocklist`、`allow_registration` 等关键开关瞬间回退为开放默认值。
  2. **空表锁竞争打库**：默认新部署下 `system_settings` 为空，导致 `cache.isNotEmpty()` 恒为 `false`，每个 HTTP 请求（含每个 IP 黑名单与开关判定）都进入 `synchronized(this)` 并执行一次全表 SQL 查询。
  3. **口径漂移**：`HealthInfoRoutes.kt:55` 读静态 `ServerConfig.allowRegistration` 而非 `RuntimeConfigService.isRegistrationAllowed()`；`ServerStatusRoutes.kt:129`、`DeveloperPortalCapabilitiesRoutes.kt:58`、`AdminSystemQueryRoutes.kt:170` 与 `BotMemberRestrictBanRoutes.kt:87-88`（`unbanChatMember`）均读未钳位的 `KEY_MAX_GROUP_SIZE`（上限 5000）而非 `effectiveGroupMaxMembers()`（硬上限 500）。
- **修复建议**：将 `cache` 改为 `@Volatile private var cache: Map<String, String> = emptyMap()`，刷新时整体引用原子替换（`cache = rows`），以 `loadedAt > 0L`（而非 `cache.isNotEmpty()`）判断是否已加载；统一所有调用方使用 `RuntimeConfigService.isRegistrationAllowed()` 与 `effectiveGroupMaxMembers()`。

---

### 3.4 隐私、审核治理、管理后台与后台任务缺陷（P1）

#### C-13 [P1] 管理后台安全快照返回错位 JSON 键名 `"ConnectionRegistry.onlineUsers"`，在线人数恒为 `undefined`

- **位置**：`server/src/main/kotlin/com/maodouchat/server/plugins/AdminSystemQueryRoutes.kt:103`；`server/src/main/resources/admin/admin.js:394-395,475`
- **关键代码**：
```kotlin
// plugins/AdminSystemQueryRoutes.kt:101-104
buildJsonObject {
    put("generatedAt", now)
    put("ConnectionRegistry.onlineUsers", online) // 重构查找替换误改了 JSON 键名！
    put("usersTotal", users)
```
- **成因与影响**：管理后台前端 `admin.js` 读取 `s.onlineUsers`，而后端 `GET /api/admin/security-snapshot` 实际发出 `"ConnectionRegistry.onlineUsers"`，导致管理控制台在线用户数指标恒定缺失/显示异常。
- **修复建议**：将键名改回 `put("onlineUsers", online)`，并在管理路由测试中断言该字段存在。

#### C-14 [P1] AI 内容审核审计日志因写入非法外键 `userId = "moderation"` 永远失败并被静默吞掉

- **位置**：`server/src/main/kotlin/com/maodouchat/server/service/AiGatewayRequest.kt:99-110`；`server/src/main/kotlin/com/maodouchat/server/db/ModerationTables.kt:51`
- **关键代码**：
```kotlin
// service/AiGatewayRequest.kt:99-110
runCatching {
    auditRepository.recordAudit(
        userId = "moderation", // 违反 AiAuditLogs.userId -> Users.id 外键约束！
        chatId = null,
        feature = "MODERATE_CONTENT", ...
    )
}
```
- **成因与影响**：`AiAuditLogs.userId` 声明为外键引用 `Users.id`，数据库中不存在 `id = "moderation"` 的用户行。每次 AI 内容审核成功后的审计写入必然触发外键异常，且被 `AiAuditWrite.kt:45` 与 `AiGatewayRequest.kt:99` 双层吞掉，导致管理员在 `/api/admin/ai-usage` 中永远看不到内容审核的 LLM 令牌消耗与审计记录。
- **修复建议**：将发帖/评论用户的真实 `authorId` 传入审核链路记录审计，或通过新迁移将 `AiAuditLogs.userId` 改为可空列以区分系统调用，且不再静默吞掉写入异常（至少记录 `WARN` 日志）。

#### C-15 [P1] 动态删除/评论变更 WS 事件无视可见性与拉黑关系向全服在线用户广播

- **位置**：`server/src/main/kotlin/com/maodouchat/server/plugins/RealtimePublisher.kt:45-73`
- **关键代码**：
```kotlin
// plugins/RealtimePublisher.kt:52-56（broadcastPostCommentsChanged:68-72 同构）
val message = wsJson.encodeToString(
    WsMessage.serializer(),
    WsMessage("POST_DELETED", wsJson.encodeToString(PostDeletedPayload.serializer(), PostDeletedPayload(postId)))
)
ConnectionRegistry.onlineUserIds().forEach { LocalRealtimeBus.publish(it, message) }
```
- **成因与影响**：哪怕动态可见性为 `PRIVATE` 或 `CONTACTS`，或双方已拉黑，删除动态或增删评论时都会向全服最多 5,000 名在线用户广播 `postId`，泄露私有/联系人动态 ID 与作者及评论活跃时间线。
- **修复建议**：`PRIVATE` 动态仅发给作者本人；`CONTACTS` 动态仅发给作者与非拉黑好友；`PUBLIC` 动态剔除与作者双向拉黑的在线用户。

#### C-16 [P1] 多条用户/通话/打字/管理/审核路由漏做封禁、禁言、开关或推送清理

汇总静态逐路由核对中发现的 8 处同类门禁与处置缺口：

1. **编辑动态漏检禁发动态与频控**（`plugins/SocialPostManageRoutes.kt:44-54`）：`PUT /api/posts/{id}` 缺少 `rejectIfPostRestricted(userRepo, userId)` 与 `postRateLimiter`，被限制发动态的用户仍可无限编辑旧动态并无上限触发 AI 审核上游调用。
2. **删头像漏检封禁**（`plugins/AccountAvatarRoutes.kt:68-77`）：`DELETE /api/users/avatar` 缺少 `rejectIfSuspended(userRepo, userId)`。
3. **ICE/TURN 配置漏检封禁与禁发消息**（`plugins/CallSignalingIceRoutes.kt:15-19`）：`GET /api/calls/ice-config` 缺少 `rejectIfSuspended` / `rejectIfMessageRestricted`，受限用户仍可刷取有效 TURN 凭据。
4. **WS `TypingService` 无视全局开关与密聊/禁言策略**（`plugins/TypingService.kt:15-29`）：未检查 `RuntimeConfigService.isTypingIndicatorsEnabled()`、密聊 `secretTypingBlockEnabled`（或密聊禁打字隐私策略）以及群成员禁言状态。
5. **举报状态更新缺行锁导致已处置状态可被竞态覆写**（`repository/ReportModeration.kt:18`）：`updateReportStatus` 读取 `Reports` 未加 `.forUpdate()`，而 `executeActionAfterBusinessSuccess`（`:65`）有 `.forUpdate()`；两者并发时可先读到 `actionTaken == null` 随后把已执行封禁/删帖的 `RESOLVED` 覆写回 `REJECTED`，击穿 8.34 不可变防线。
6. **审核删动态漏发 WS 广播**（`plugins/AdminReportActionRoutes.kt:82,121`）：`DELETE_CONTENT` 对 `COMMENT` 调用 `broadcastPostCommentsChanged`，对 `POST` 却遗漏 `broadcastPostDeleted(pending.targetId)`，在线客户端时间线残留已删违规动态。
7. **批量封禁/禁言/撤销会话遗漏清理 `PushTokens`；管理员关 TOTP 遗漏清 `totpBackupCodes`**（`plugins/AdminBulkBanRoutes.kt:37`、`AdminBulkSuspendRoutes.kt:33,65`、`AdminBulkSessionRoutes.kt:44,94`、`AdminUserSessionRevokeRoutes.kt:73,109` 直接调 `authTokenRepo.rotateAccessTokenVersion(id)` 而非 `sessionService.revokeAllUserSessions(id)`；`repository/UserBulkTotp.kt:28-31` 与 `repository/UserModeratorAdmin.kt:35-38` 清空 `totpSecret`/`totpEnabled` 但漏清 `totpBackupCodes`，用户仍可用旧恢复码绕过 TOTP 状态）。
8. **转让群主未阻止转给 Bot 账号**（`repository/GroupMemberAdministration.kt:110-118`）：只校验目标未注销，未查 `BotApps`，群主可把群所有权转给 Bot 导致无人类可管理该群。

- **修复建议**：逐条补齐对应门禁检查；批量处置统一经 `sessionService.revokeAllUserSessions(id)`；`disableTotp` 同步置 `totpBackupCodes = null`；`updateReportStatus` 补 `.forUpdate()`；`transferOwnership` 拒绝 `BotApps` 目标。

#### C-17 [P1] Bot 生态多处逻辑/频控/开关缺陷：`unpinChatMessage` 竞态反置顶、`setChatPermissions` 无时长上限、`bot-callback` 无限流、4 处漏检运行开关

- **位置**：
  - `server/src/main/kotlin/com/maodouchat/server/plugins/BotGeoMiscPinRoutes.kt:54-95`
  - `server/src/main/kotlin/com/maodouchat/server/plugins/BotMediaGroupMemberRoleRoutes.kt:91-99`
  - `server/src/main/kotlin/com/maodouchat/server/plugins/BotInteractionCallbackRoutes.kt:26-85`
  - `server/src/main/kotlin/com/maodouchat/server/plugins/BotMediaVideoAnimationRoutes.kt:23-113`；`plugins/BotGeoLocationRoutes.kt:75-115`；`plugins/BotPollEditOpsRoutes.kt:52-70`
- **关键代码**：
```kotlin
// plugins/BotGeoMiscPinRoutes.kt:55,67-77,95
val before = pinnedMessageRepo.list(chatId).any { it.messageId == messageId } // 事务外检查
...
val outcome = pinnedMessageRepo.toggle(...) // 并发退避/二次取消时 toggle 会把它重新置顶！
when (outcome.result) {
    PinResult.UNPINNED,
    PinResult.PINNED -> { ... put("pinned", false) ... } // 结果为 PINNED 仍谎报 pinned=false！
```
- **成因与影响**：
  1. **`unpinChatMessage` TOCTOU 反置顶**：先读 `list` 再调 `toggle`，两次并发取消置顶时第二次把消息重新置顶，却在响应里硬编码 `"pinned": false`。
  2. **`setChatPermissions` 绕过 30 天禁言上限**：`restrictChatMember` 强制钳制 `MAX_MUTE_DURATION_MS`（30 天），但 `setChatPermissions` 未加任何上限，Bot 可把全群非管理员禁言至 `Long.MAX_VALUE`。
  3. **`bot-callback` 无用户级限流**：`POST /api/chats/{chatId}/bot-callback` 缺少与 `bot-inbox`（60 次/分）等价的限流器，任意成员可按 1,800 次/分全局配额向外部 Bot Webhook 与 `BotUpdates` 发起放大洪泛。
  4. **功能开关遗漏**：`sendVideo` 漏检 `isVideoSendEnabled()`、`sendAnimation` 漏检 `isGifSendEnabled()`、`sendVenue` 漏检 `isStaticLocationEnabled()`、`editMessageCaption` 漏检 `isMessageEditEnabled()`。
- **修复建议**：在 `PinnedMessageRepository` 增加原子 `unpin(chatId, messageId, ...)`；`setChatPermissions` 统一使用 `MAX_MUTE_DURATION_MS`；为 `bot-callback` 接入 60 次/分限流器；补齐 4 处运行开关校验。

#### C-18 [P1] 后台任务生命周期泄漏与 `BotWebhookOutbox` 重放缺陷

- **位置**：
  - `server/src/main/kotlin/com/maodouchat/server/Application.kt:80-94`
  - `server/src/main/kotlin/com/maodouchat/server/service/BotWebhookOutbox.kt:73-96`；`service/BotWebhookService.kt:45`
  - `server/src/main/kotlin/com/maodouchat/server/service/AiGatewayService.kt:42,111`
- **关键代码**：
```kotlin
// Application.kt:80-94
kotlinx.coroutines.CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
    ...
    while (true) {
        kotlinx.coroutines.delay(3_600_000L)
        runCatching { ... } // 未存 Job、ApplicationStopped 未 cancel、吞 CancellationException、无 JobLease、不在 BackgroundTaskHealth
    }
}
```
```kotlin
// service/BotWebhookOutbox.kt:75-96
val stale = transaction {
    BotWebhookOutbox.selectAll().where {
        (BotWebhookOutbox.status eq "PENDING") and ((BotWebhookOutbox.leaseUntil lessEq now) or BotWebhookOutbox.leaseOwner.isNull())
    }.map { ... } // 无 LIMIT；未查 BotApps.enabled/owner 封禁；未清理历史 DELIVERED/DEAD 行
}
stale.forEach { entry ->
    enqueue { deliverWebhook(entry.id, entry.url, entry.body, entry.ts, entry.tokenHash, entry.botId) } // 忽略 DeliveryOutcome.DEAD（未回退 bot inbox）
}
```
- **成因与影响**：
  1. `MailboxRetentionService` 跑在野 `CoroutineScope` 中：关闭时不取消、吞 `CancellationException`、未纳入 `MaintenanceRunner` 的 `JobLease` 与 `BackgroundTaskHealth` 探针，滚动发布或测试多实例启停时会泄漏协程且无健康观测；
  2. `BotWebhookOutbox.replayStalePending()` 无分页上限全量捞取 `PENDING` 行；用投递前快照 `url`/`tokenHash` 直接外发，即使 Bot 已被禁用/删号或所有者已封禁仍会继续对外发包；忽略 `DeliveryOutcome.DEAD` 返回值导致重放死信丢失 `BotUpdates` 兜底；且 `BotWebhookOutbox` 没有任何周期清理任务，表体积无限膨胀；
  3. `BotWebhookService.fallbackScope` 与 `AiGatewayService` 的 `HttpClient(CIO)` 均未在 `ApplicationStopped` 回调关闭，造成线程与连接资源泄漏。
- **修复建议**：将 `MailboxRetentionService` 迁入 `MaintenanceRunner` 统一受 `JobLease` + `BackgroundTaskHealth` + `ApplicationStopped` 管控；`replayStalePending` 加 `.limit(200)`、投递前复核 `BotApps.enabled`/owner 状态、处理 `DEAD` 回退、并新增 `BotWebhookOutbox` 过期行清理任务；在 `ApplicationStopped` 显式关闭 `BotWebhookService` 与 `AiGatewayService`。

---

### 3.5 一致性、边界校验与运维配置缺陷（P2）

#### C-19 [P2] `CORS` 同源放行丢失 `BASE_URL` 非默认端口，定制端口管理后台浏览器请求必 403

- **位置**：`server/src/main/kotlin/com/maodouchat/server/plugins/CORS.kt:29-32`
- **关键代码**：
```kotlin
runCatching { io.ktor.http.Url(ServerConfig.baseUrl) }
    .onSuccess { url ->
        allowHost(url.host, schemes = listOf(url.protocol.name)) // 漏掉 url.port（应为 url.hostWithPort）！
    }
```
- **影响与建议**：生产未配 `CORS_ORIGINS` 且 `BASE_URL` 带非默认端口（如 `https://chat.example.com:8443` 或 `http://host:8080`）时，浏览器同源 `Origin` 含端口，Ktor 拒绝匹配返回 403。改为仅在非默认端口时传 `"${url.host}:${url.port}"`（即 `url.hostWithPortIfSpecified`）。

#### C-20 [P2] `BotCoreRouting` 重复挂载 `restrictChatMember` / `banChatMember` / `unbanChatMember`

- **位置**：`server/src/main/kotlin/com/maodouchat/server/plugins/BotCoreRouting.kt:57,115`；`plugins/BotMemberRouting.kt:23`；`plugins/BotMemberPromotionRouting.kt:19`
- **影响与建议**：同一批 3 个端点被 `BotMemberRouting` 与 `BotMemberPromotionRouting` 重复注册进 Ktor 路由树，造成路由表冗余与维护歧义；删除 `BotMemberPromotionRouting.kt:19` 处重复调用。

#### C-21 [P2] 用户名修改/清除缓存失效不完整

- **位置**：`server/src/main/kotlin/com/maodouchat/server/plugins/AccountUsernameRoutes.kt:46,62`
- **影响与建议**：`PUT /api/users/me/username` 仅失效新用户名缓存而未失效旧用户名缓存；`DELETE /api/users/me/username` 完全未清缓存，导致改名/删除后在缓存 TTL 内旧 `@username` 仍可被解析。改为在事务前后记录旧用户名并同步 `invalidate`。

#### C-22 [P2] `PUT /api/admin/announcements/{id}` 缺少 `level` 枚举与 `content` 长度校验

- **位置**：`server/src/main/kotlin/com/maodouchat/server/plugins/AnnouncementCrudWriteRoutes.kt:97-102`
- **影响与建议**：创建公告时校验了 `level` 与长度上限，但更新路由直接透传，允许写入非法 `level` 或超大正文。复用创建时的统一校验函数。

#### C-23 [P2] 取消已接受/已拒绝群邀请返回成功并广播虚假 `CANCELLED` 事件

- **位置**：`server/src/main/kotlin/com/maodouchat/server/plugins/GroupInvitationDecisionRoutes.kt:108-115`；`repository/GroupInvitationIssuing.kt:128`
- **影响与建议**：对非 `PENDING` 邀请执行取消时仍返回成功并向被邀请人推送 `CANCELLED` 实时事件，误导客户端 UI 状态。仅当条件更新 `status = PENDING -> CANCELLED` 影响行数 `> 0` 时返回成功并广播。

#### C-24 [P2] 群资料更新路由回查会话未传 `viewerId`，响应 `participants` 泄露拉黑用户

- **位置**：`server/src/main/kotlin/com/maodouchat/server/plugins/GroupAdminProfileTextRoutes.kt:85`（及同簇部分群资料路由）
- **影响与建议**：调用 `queryRepository.getById(chatId)` 未传 `viewerId = userId`，绕过了拉黑参与者过滤。统一传 `viewerId = userId`。

#### C-25 [P2] ~22 个旧 Bot 发送与密聊提示路由仍用非原子两步写入，`BotPollSendRoutes` 忽略落库失败继续广播

- **位置**：`server/src/main/kotlin/com/maodouchat/server/plugins/BotPollSendRoutes.kt:59-61`；`plugins/SecretSurfaceHintRoutes.kt:73-84`；`repository/ServiceMessagePublishing.kt:19-21`（及 `sendPhoto`/`sendVideo`/`sendAnimation`/`sendVoice`/`sendAudio`/`sendDocument`/`sendSticker`/`sendLocation`/`sendVenue`/`sendContact`/`sendCode`/`sendQuote`/`sendMarkdown`/`sendNudge`/`sendMessageSilent`/`sendDice`/`sendDiceCustom`/`sendChecklist`/`forwardMessage`/`copyMessage`）
- **影响与建议**：两步 `serviceMessageRepo.insert(...)` + `fanoutBotMessage(...)` 在中间失败时会产生“有持久化无设备邮箱”或“有邮箱无服务消息”的不一致；`BotPollSendRoutes.kt:59-61` 甚至未检查 `insert` 返回值即继续 fanout。全部收敛到原子 `publishBotServiceMessage(...)`。

#### C-26 [P2] 旧版投票管理路由无限流，且 `PollGuards.isMuted` 未豁免群主

- **位置**：`server/src/main/kotlin/com/maodouchat/server/plugins/PollLegacyManageRoutes.kt:23-89`；`repository/PollGuards.kt:37-46`
- **影响与建议**：`PollLegacyManageRoutes` 缺少操作频控；`PollGuards.isMuted` 若群主曾被误写 `mutedUntil` 未像消息准入一样豁免 `ROLE_OWNER`。补齐限流与群主豁免。

#### C-27 [P2] Exposed 表列 `.default(System.currentTimeMillis())` 在进程启动期冻结时间戳

- **位置**：`server/src/main/kotlin/com/maodouchat/server/db/CoreTables.kt`（及多张表定义的 `.default(System.currentTimeMillis())`）；实际命中：`service/CredentialRegistration.kt:26-37`（注册未显式写 `Users.lastSeen`）
- **影响与建议**：Kotlin `object` 初始化时 `.default(System.currentTimeMillis())` 只求值一次，长期运行服务中新注册用户的初始 `lastSeen` 会被写成进程启动时刻（可能是数周前）。将 `.default(...)` 改为 `clientDefault { System.currentTimeMillis() }` 并在插入处显式赋值。

#### C-28 [P2] `BOOTSTRAP_FIRST_USER_AS_ADMIN` 仅存进程内存且在事务提交前写入，`totalAdmins()` 双重计数

- **位置**：`server/src/main/kotlin/com/maodouchat/server/config/AdminAccess.kt:15-30`；`service/CredentialRegistration.kt:40-44`
- **影响与建议**：首用户注册事务未提交前即调用 `AdminAccess.grantAdmin(userId)`（若事务回滚则残留幽灵管理员）；服务重启后内存集合清空导致首用户掉权；且若同一 ID 同时在 `MASTER_ADMINS` 与 `dynamicAdmins` 中，`totalAdmins()` 相加会重复计数。应改为事务提交后写入、用集合并集计算总数，并在启动日志强提示重启需配 `MASTER_ADMINS`。

#### C-29 [P2] `ServerConfig.validate()` 漏检密钥强度与独立性，与 `docs/docker-deployment.md` 承诺不一致

- **位置**：`server/src/main/kotlin/com/maodouchat/server/config/ServerConfig.kt:138-142,218-254,278-290`
- **影响与建议**：标准生产模式（非 `RELAXED_VERIFICATION`）未校验 `pushHmacSecret`；未校验 `SEALED_SENDER_SECRET` 与 `DEVELOPER_SESSION_SECRET` 的最小长度及是否与 `JWT_SECRET` 复用（复用同一密钥会扩大单密钥泄露爆炸半径）。按 `docs/docker-deployment.md` 承诺在 `validate()` 补齐强校验。

#### C-30 [P2] `AppUpdateStorage` 并发上传覆盖固定 `.tmp` 且 APK 与 manifest 非原子切换；B14 文档 HMAC 描述过期

- **位置**：`server/src/main/kotlin/com/maodouchat/server/update/AppUpdateStorage.kt:43-87,104-130`
- **影响与建议**：两次并发发布写入同一固定 `.tmp` 路径会相互破坏文件；且先覆盖 APK 再写 manifest 期间下载者会遇到 SHA-256 校验失败。改为唯一临时文件名 + 文件锁串行发布 + 版本化不可变 APK 文件名（manifest 原子指向新版本路径），并同步修正 B14 文档。

#### C-31 [P2] 通话信令 `(epoch=0, sequence=0)` 可绕过单调水位线，幂等去重窗口仅覆盖待消费队列

- **位置**：`server/src/main/kotlin/com/maodouchat/server/service/CallSignalingOrderPolicy.kt:12-16`；`repository/SignalingStore.kt:174-180`
- **影响与建议**：遗留 `(epoch=0, sequence=0)` 无条件跳过单调检查（哪怕通话已收到终态 `hang-up` 仍可注入旧信令）；幂等键查重只查未消费的 `SignalingMessages` 队列，消费删除后同键重放可再次通过 `admitInTx`（`<=` 水位放行同序号重发）。明确退场 0/0 兼容并在消费后保留短期幂等键集合。

#### C-32 [P2] 杂项业务与运维一致性缺陷汇总（7 项）

1. **头像 Base64 上限硬编码覆盖配置**（`service/FileStorageService.kt:11`）：`MAX_BASE64_CHARS = 2_800_000` 忽略 `ServerConfig.maxBase64ImageChars`。
2. **运营趋势 `newUsers` 指标语义错误且重复查询**（`service/OperationsTrendQueries.kt:25-32,76,92`）：按 `Users.lastSeen`（活跃时间而非注册时间）分桶且未排除 `deletedAt`，`richTrends` 内重复查询两次。
3. **TOTP 生命周期边界缺陷**（`service/MfaTotpLifecycle.kt:30-65`）：`disableTotp` 仅校验 TOTP 动态码而不接受恢复码（丢失验证器后无法关闭 2FA）；`confirmTotpSetup` 未二次防守已启用状态并发覆写。
4. **单账号会话上限淘汰遗漏清推送与断 WS**（`repository/AuthTokenIssuing.kt:49-60`）：超过 `MAX_ACTIVE_SESSIONS = 10` 淘汰最旧会话时未清理其关联 `PushTokens` 也未断开对应 WS 连接。
5. **管理导出与审计缺口**（`plugins/AdminExportsIdentityRoutes.kt:41-63`、`AdminExportsChatRoutes.kt:24-56`）：5 个批量 CSV 导出端点漏调 `recordAdminAudit`；`repository/AdminExportDevices.kt:20-33` 的 `deviceSequences` 查询无上限；`repository/AdminExportIdentityActivity.kt:53` 静默吞 DB 异常；`repository/AdminManagementAudit.kt:21-48` 插入前未截断超长 `detail`；`plugins/AdminBulkSuspendRoutes.kt:26` 硬编码 365 天上限与 `MAX_BAN_DAYS = 3650` 不一致；`plugins/DeveloperSessionAuth.kt:51` 的 `cachedDevSessionVerifier` 缺少 `@Volatile`。
6. **数据库迁移与索引细节**（`db/LegacyMessagingRetirement.kt:51-58`）：`legacyTableExists` 查 `information_schema.tables` 未限定 `table_schema = CURRENT_SCHEMA`（多 schema PG 实例易误判）；`db/SchemaMigrationIndexes.kt:69-70` 与 `db/AdminTables.kt:135-136` 在 `rate_limit_stats_snapshots(bucket_start_ms)` 上重复建索引。
7. **Bot 命令正则未归一化大小写**（`bot/BotCommandPolicy.kt:9-10,30`）：校验正则仅允许小写字母却未对输入 `.lowercase()`，与部分客户端/Telegram 大小写宽容行为不一致。

---

## 4. 疑似清单（需运行或集成环境验证）

以下项目在纯静态通读中发现明显风险结构，但确切表现依赖真实 PostgreSQL 方言、并发时序、负载规模或客户端实际行为，需在集成/压测环境中验证，不列为确证缺陷：

1. **S-01 `JobLease.tryAcquire` 在嵌套事务内捕获唯一冲突的 PostgreSQL 中止事务风险**（`service/JobLease.kt:30-39`）：当前 `JobLease` 在自身 `transaction {}` 内 `catch (e: Exception)` 判断 `isUniqueViolation(e)` 并继续执行。单层独立事务下 PG 报错后会回滚整个外层 `transaction`，但在 Exposed 嵌套事务语义或后续有语句复用同一连接且未开 `SAVEPOINT` 时，PG 会报 `current transaction is aborted, commands ignored until end of transaction block`。需在真 PG 并发测试中核实所有调用方是否存在外层事务嵌套。
2. **S-02 真实多实例部署下的全链路内存状态裂脑**：`ConnectionRegistry`、`LocalRealtimeBus`、`BoundedRateLimiter`、`LoginAttemptGate`、`EmailService.codeCache`、`TurnCredentialService.revokedCallKeys` 与 `AdminAccess.dynamicAdmins` 均为单 JVM 进程内存态。虽然 `docs/docker-deployment.md` 与 B08 已知晓单实例现状，但在两副本灰度/滚动升级重叠窗口内，可能出现跨副本验证码 404、WS 唤醒丢失、拉黑/踢人后另一副本长连接未及时断开、限流配额翻倍等现象，需滚动升级压测验证影响边界。
3. **S-03 盲水印提取在并发请求下的堆内存峰值与 GC 停顿**（`watermark/AdminWatermarkExtractor.kt`）：允许解码最高 16MP（8192×8192 内）图像并在 JVM 堆中构造多层浮点二维数组执行 DWT/SVD。单请求理论峰值达数百 MB，2–3 个并发管理请求在默认 Docker 堆配置下疑似触发 OOM 或长达数秒的 STW，需实测内存上限与并发 `Semaphore(1)` 必要性。
4. **S-04 PostgreSQL 与 H2 在锁升级、外键索引与 `LIKE` 大小写上的行为差异**：服务端 1,634 个 `@Test` 中仅 19 个跑在真 PostgreSQL（其余 1,615 个跑 H2）。诸如 `Users.name like "%...%"`（PG 区分大小写而 H2 视配置而定）、外键缺索引导致父表删除时全表扫描加锁（如 `PostComments`/`CommentLikes` 在 `AccountLifecycleService` 中）、`forUpdate()` 锁超时配置均需在真实 PG 压力下验证。
5. **S-05 客户端是否依赖部分未受检接口的宽容行为**：例如 `GET /api/e2ee/sealed-sender/certificate` 未绑定会话设备（C-05）或 `CallSignalingOrderPolicy` 放行 `(0, 0)`（C-31）是否存在旧版 Android 客户端依赖，收紧前需核对 `:app` 对应调用方与线上传输版本分布。

---

## 5. 取舍清单（有意为之，不列为缺陷）

以下现象在通读过程中经过专项核查，确认属于项目当前架构阶段的显式设计取舍或已正确防护的实现，**不列为缺陷**：

1. **Messaging V2 不调用 `FcmPushService`（有意取舍）**：`service/FcmPushEnqueue.kt:3-4` 明确标注“FCM HTTP v1 已移除，这里不做任何真实远端推送”，离线唤醒完全走 Android 客户端 Ideaura 式 WebSocket 保活 + `INBOX_AVAILABLE_V2` 唤醒拉取。
2. **`LocalRealtimeBus` 仅进程内扇出（阶段取舍）**：`RealtimeBus` 已抽象接口，当前单实例自托管形态使用 `LocalRealtimeBus` 零外部 Redis 依赖；清单 B08 已显式标 `[~]` 留待多实例部署阶段接入 pub/sub。
3. **Bot 服务消息通道采用服务端明文存储（协议取舍）**：人类 E2EE 会话由客户端 Signal 端到端加密，服务端仅存密文信封；Bot 互动消息（`ServiceMessages`）由服务端代表 Bot 明文生成并通过 `ServiceMessagePublisher` 投递到所有设备邮箱，客户端与 `MessagingV2ContentPolicy` 已对此做了显式身份隔离。
4. **管理后台 `admin-jwt` 5 分钟极短 TTL 与独立签发（安全取舍）**：`plugins/Authentication.kt:27,45` 严格隔离 `auth-jwt` 与 `admin-jwt`，降低后台凭据被盗窗口，牺牲少量管理端续签便利换取更高隔离性。
5. **已核实非缺陷的清白排查项**：
   - `BotCoreEditRoutes` / `BotChatDeleteMessageRoutes`：底层 `ServiceMessageMutations.kt:36-38,57-59` 已在事务内强制校验 `ChatParticipants`，不存在退群后越权删改；
   - `GroupChainEntries` 并发：`GroupChainLifecycle.kt:53-55` 已按 `Chats -> GroupChains` 加 `.forUpdate()`；
   - `MfaService.beginTotpSetup`：`MfaTotpLifecycle.kt:17-19` 已校验 `totpEnabled && !totpSecret.isNullOrBlank()` 拒绝重复初始化；
   - `BotRepository.adminList`：`BotLifecycleAdminQueries.kt:42` 已做 `limit.coerceIn(1, 200)` 与 `offset.coerceAtLeast(0)` 钳位；
   - `AnnouncementCrudWriteRoutes.kt:90-100` 更新路由已先解析 `effectiveTagId = req.tagId ?: current.targetTagId`，未出现 `null` 误清标签。

---

## 6. 与 `docs/full-project-refactor-checklist.md` §9（B01–B14）与 §11（Q01–Q06）对照

### 6.1 Server 重构（B01–B14）逐项核对

| 编号 | 清单当前状态 | `0f59d95e4` 代码核实 | 发现的新增缺口 / 漂移 |
|---|---|---|---|
| **B01** 配置、迁移、任务与部署 | `[~]` | 版本化 `MigrationRunner`（v1–v7）、`JobLease`、`MaintenanceRunner` 均落地 | `ServerConfig.validate()` 漏检密钥（C-29）；`RuntimeConfigService` 缓存竞态与空表打库（C-12）；`.default(System.currentTimeMillis())` 冻结（C-27）；`legacyTableExists` 漏 schema 过滤与重复索引（C-32） |
| **B02** 认证、账户、Session、设备与隐私 | `[~]` | `CredentialService`/`MfaService`/`SessionService`/`ProfileService`/`AccountLifecycleService` 已拆分 | **账号注销两处 FK 500 + 遗留 `@username`/`totpSecret`（C-02）**；`RouteParsing` 日志泄密（C-03）；验证码重发清零锁定与改密/删号无频控（C-08）；会话淘汰漏清推送（C-32）；`disableTotp` 不支持恢复码（C-32） |
| **B03** Signal Key 与设备注册 | `[~]` | 4 Store 拆分、OTPK 行锁原子消费、W26 3 次错配吊销与 v7 迁移已落地 | Sealed-sender 证书未校验 `deviceId` 范围与归属（C-05）；`SignalKeyDeviceResetRoutes` 密码校验无频控/锁定（C-08） |
| **B04** 会话创建、查询、设置与生命周期 | `[~]` | `ConversationCommandService` 与 `DirectChatPairs` 唯一键已落地 | `GroupAdminProfileTextRoutes` 回查漏传 `viewerId`（C-24）；`BotRepository.delete` 漏清配对表与空单聊（C-02） |
| **B05** 群成员、角色、邀请、审计与群玩法 | `[x]` | 成员/邀请/审计/群玩法已拆独立子域 | 2 处 AB-BA 死锁（C-09）；群主可转给 Bot（C-16）；取消终态邀请发假广播（C-23）；`PollPlayShared` 500 并发协程打满连接池（C-11）；`PollLegacyManageRoutes` 无限流（C-26） |
| **B06** Messaging V2 准入、元数据与设备邮箱 | `[x]` | 5 子域与 `MailboxRetentionService` 已拆分 | `deleteMessagingV2*` 无界 `IN (...)` 超 32,767 行崩 PG（C-10）；`MessageAdmissionPolicy` 与上传会话 AB-BA 死锁（C-09）；`MailboxRetentionService` 野协程未接入 `MaintenanceRunner`/无 lease（C-18） |
| **B07** 附件、Blob、上传会话与 GC | `[x]` | `BlobStore`/`UploadSession`/`OrphanGcJob` 落地 | **忽略 `removeUncommitted` 返回值竞态删已提交 Blob**、全客户端无视 `isMediaUploadEnabled()`、漏检频道/拉黑、绕过 IP 黑名单（C-06）；`UploadSessionCreation` 与 V2 发送 AB-BA 死锁（C-09） |
| **B08** WS、Presence、Typing、Wake 与多实例 | `[~]` | `ConnectionRegistry`/`RealtimePublisher`/`PresenceService`/`TypingService` 已拆 | `broadcastUserStatus` 高达 5,000 次 N+1 DB 事务（C-11）；`PING`/`PRESENCE` 无 WS 限流（C-11）；动态事件全服广播泄露私有/拉黑信息（C-15）；`TypingService` 无视开关与密聊/禁言（C-16） |
| **B09** 通话信令、TURN 与 Push 唤醒 | `[~]` | `CallSignalingService`、游标策略、`TurnCredentialService` 已落地 | `revokedCallKeys` 永不淘汰且 Mesh 单人挂断误伤整场（C-11）；`/api/calls/ice-config` 漏检封禁（C-16）；`(0,0)` 绕过单调水位与幂等窗口漏洞（C-31） |
| **B10** 好友、社交图、动态、附近与可见性 | `[x]` | `SocialGraphService`/`VisibilityPolicy`/三动态服务已拆 | `PUT /api/posts/{id}` 漏检禁发动态与频控（C-16）；`StarMessageRepository` 全服密聊全表扫描与无界 `NOT IN`（C-10）；动态 WS 广播越过可见性（C-15） |
| **B11** 举报、审核与内容治理 | `[x]` | `ReportWorkflow`/`ModerationEngine`/`DispositionService` 落地 | `updateReportStatus` 缺 `.forUpdate()` 竞态覆写已处置状态（C-16）；AI 审核审计 `userId="moderation"` 恒触 FK 失败（C-14）；删动态审核漏发 `broadcastPostDeleted`（C-16） |
| **B12** Bot、Developer API、Webhook 与服务消息 | `[x]` | 31 个子路由模块与 `BotWebhookOutbox` 落地 | **~70+ Bot 端点绕过 `CHANNEL` 只读（C-04）**；`unpinChatMessage` 竞态反置顶、`setChatPermissions` 无禁言上限、`bot-callback` 无限流、4 处漏开关（C-17）；`/api/developer/health` 发 `Cache-Control: public`（C-07）；开发者登录 2FA 预言机（C-08）；Webhook 重放无上限/无死信回退/不检 Bot 启用态（C-18）；重复注册 3 路由（C-20）；22 路由仍非原子发消息（C-25） |
| **B13** Admin、运行配置、运营统计与审计 | `[~]` | `plugins/` 内 `transaction {` 与 Exposed import 已归零；`AdminExports` 已抽服务 | **`/api/admin/ranking` 确定性 500（C-01）**；`security-snapshot` 键名错位致在线数恒坏（C-13）；`OperationsQueryService.storage` 全表读入内存（C-11）；批量封禁漏清推送、关 TOTP 漏清恢复码（C-16）；5 导出缺审计、更新公告缺校验、`UserTagAssignment` 无界 `IN`（C-10、C-22、C-32） |
| **B14** 应用更新、静态文件、水印与运维工具 | `[ ]` | liveness/readiness、水印异步、WebRTC 解包已做 | **水印超时无法中止 CPU 线程且 413 死代码（C-11）**；`AppUpdateStorage` 固定 `.tmp` 竞态与非原子切换（C-30）；文档仍误写 HMAC 签名（C-30）；`CORS` 丢失 `BASE_URL` 端口（C-19） |

### 6.2 测试与发布硬门槛（Q01–Q06）服务端视角核对

| 编号 | 清单当前状态 | 与本次审计发现的直接关联 |
|---|---|---|
| **Q01** 单元与架构测试 | `[x]`（模型 fuzz 仍 `[ ]`） | 虽有大量纯函数 fuzz 测试，但缺少对 `OperationsRankingQueries.ranking`（C-01）、`AccountLifecycleService` 含评论点赞/群邀请场景（C-02）、`AdminSystemQueryRoutes` JSON 契约（C-13）、Bot `CHANNEL` 权限矩阵（C-04）的路由/仓储集成测试。 |
| **Q02** 数据库与迁移 | `[~]` | 1,634 个服务端 `@Test` 中仅 19 个跑在真 PostgreSQL，导致无界 `IN (...)`（C-10）、AB-BA 行锁死锁（C-09）、`legacyTableExists` 多 schema 风险（C-32）在 H2 测试中完全暴露不出。 |
| **Q03** Compose 与系统集成 | `[~]` | 属客户端范畴，本切片不覆盖。 |
| **Q04** 双账号、双设备和离线 E2E | `[ ]` | 未覆盖大消息量退群/删号（>32,767）、附件过期与下载竞态（C-06）、多设备 sealed-sender 越权（C-05）。 |
| **Q05** 性能、可靠性与安全 | `[ ]` | 本次发现的 `RouteParsing` 敏感日志（C-03）、`broadcastUserStatus` 5000 次 N+1（C-11）、`rateLimitLogTimes` OOM（C-11）、`RuntimeConfigService` 缓存竞态（C-12）与 AI 审核审计失效（C-14）均印证 Q05 的安全/压测门禁尚未建立。 |
| **Q06** CI 与发版 | `[~]` | W26 已确立“加列必加版本迁移 + 旧库升级测试”铁律；建议同时将 `CORS` 端口、`/api/admin/ranking`、带关联数据的账号注销回归测试纳入 `postgresIntegrationTest`。 |

---

## 7. 这个模块最该先修的 3 件事

### 1. 立即止血 3 个 P0：凭据日志泄露、账号注销 FK 崩毁与管理排名 500
- **立刻移除 `RouteParsing.kt:29` 的 `text.take(200)` 日志输出**（C-03），防止登录/改密/删号/刷新令牌请求因 JSON 畸形把明文凭据打进生产日志。
- **修复 `AccountLifecycleService` / `AccountChatsCleanup` 的两处确定性 FK 违例与隐私残留**（C-02）：先删 `CommentLikes` 再删 `PostComments`、空群拆除先删 `GroupInvitations`、注销时清空 `username`/`totpSecret`/`totpBackupCodes` 并在 `findByUsername` 过滤 `deletedAt.isNull()`。
- **修复 `OperationsRankingQueries.kt:25` 的显式 `join`**（C-01）以及 `AdminSystemQueryRoutes.kt:103` 的 `"onlineUsers"` 键名拼写（C-13），恢复管理后台核心接口可用性。

### 2. 收口高频越权与策略绕过面：Bot 频道门禁、附件全链路与认证防爆破
- **将 `ChatType.CHANNEL` 只读检查下沉至 `ServiceMessageRepository.publish()` / `insert()`**（C-04），一处修复 ~70+ 个 Bot 路由的广播绕过，并把 22 个旧两步发送路由统一收敛至原子发布（C-25）。
- **修补附件四重漏洞**（C-06）：`BlobStore.delete` 必须以 `removeUncommitted() == true` 为前提且先验权限；把 `isIpBlocked` 移到 `RateLimitInstall` 所有路径豁免之前；在 `UploadSessionCreation` 补齐 `isMediaUploadEnabled()`、频道与拉黑检查。
- **堵住认证与验证码防爆破漏洞**（C-05、C-07、C-08）：重发旧验证码不重置 `attemptCounter`/TTL；开发者登录接入 `LoginAttemptGate` 且先查白名单再曝 2FA；Sealed-Sender 证书强制校验已确认归属 `deviceId`；`/api/developer/*` 取消 `Cache-Control: public`。

### 3. 消除高负载与真 PostgreSQL 下的并发/可用性定时炸弹
- **统一全局行锁顺序消除 4 处 AB-BA 死锁**（C-09），并给 `MessagingV2Tables`、`StarMessageRepository`、`UserTagAssignment` 的无界 `IN (...)` 改分批或 SQL `JOIN`（C-10）。
- **把 `RuntimeConfigService` 改为 `@Volatile` 不可变 Map 原子切换**（C-12），消除 5 秒刷新的开关闪烁与空表打库。
- **封堵 4 个主要内存/连接池/CPU 放大点**（C-11、C-18）：批量化 `broadcastUserStatus` 消除 5,000 次 N+1 事务、限并发 `broadcastGroupPlayUpdate`、给 WS `PING`/`PRESENCE` 加限流并给 `rateLimitLogTimes`/`revokedCallKeys` 加淘汰上限、将 `MailboxRetentionService` 与 `BotWebhookOutbox` 清理纳入 `MaintenanceRunner` 统一生命周期管控。

---

## 8. 覆盖范围与未覆盖部分

### 8.1 本次已覆盖
- **100% 静态通读 `server/src/main/kotlin/**`**：全部 **1,073 个 `.kt` 文件 / 66,333 行**均已逐文件人工审阅（覆盖 `Application.kt`、`auth/`、`bot/`、`common/`、`config/`、`db/`、`messaging/`、`model/`、`plugins/`、`repository/`、`service/`、`update/`、`watermark/`）。
- **去重文档全量通读**：已通读全部 8 份基线文档及 `docs/read-through-s1-messaging.md` 模板。
- **前端契约局部抽核**：针对 `AdminSystemQueryRoutes.kt:103` 的异常键名，已只读核对 `server/src/main/resources/admin/admin.js:394-395,475` 确证前后端字段断裂。

### 8.2 未覆盖部分（明确不声称无盲区）
1. **静态前端与运维资源未全量通读**：`server/src/main/resources/**` 共 25 个文件（官网 HTML/CSS/JS、开发者控制台前端、管理后台完整 JS 逻辑、`logback.xml` 脱敏/滚动策略）除抽查 `admin.js` 外未逐行审计，XSS/CSRF/前端鉴权细节未覆盖。
2. **零动态执行与真库验证**：严格遵守只读约束，未启动 Ktor、未运行 `./gradlew :server:test` 或 `:server:postgresIntegrationTest`、未在真实 PostgreSQL 16 上执行压力、死锁注入、慢查询 `EXPLAIN ANALYZE` 或 OOM 复现（对应项已如实归入 §4 疑似清单）。
3. **测试代码与部署脚本未全量通读**：`server/src/test/**`、`deploy/`（`docker-compose.yml`、`Caddyfile`、`server/Dockerfile`）、`scripts/`（备份恢复脚本）与 `.github/workflows/` 未逐行审计。
4. **客户端全量双向契约未逐路由比对**：未对 `app/` 与 `domain/` 的全部 HTTP/WS DTO 做全量字段级对照，仅核对已知契约文档与 S1 报告；客户端对服务端返回码、可选字段或宽容行为的隐式依赖仍需跨端联调核实。
5. **第三方依赖 CVE 与密码学实现深度审计未执行**：未运行 Gradle 依赖漏洞扫描（SBOM/OSS-Index），也未对 `watermark/` 信号处理算法的抗攻击鲁棒性做数学级验证。
