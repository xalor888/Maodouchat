# 领域层只读通读审计报告（切片 S2：`domain/conversation` · `domain/groups` · `domain/contacts` · `domain/calls`）

- 基线：`origin/main` @ `0f59d95e4`（分支 `xalor888/md-read-s2`）
- 审计性质：**只读通读**（未修改任何生产代码、测试或构建文件；未运行模拟器或全量 Gradle 测试）
- 覆盖范围：`domain/conversation`、`domain/groups`、`domain/contacts`、`domain/calls` 四个模块 `src/main` 全部 408 个 Kotlin 文件（23,821 行），并按需只读核对了 `app/`、`core/`、`server/` 中的跨模块接线点。
- 去重声明：已先行通读 `docs/full-project-refactor-checklist.md`（A02–A05、M01–M11、U05–U07、P01、P03）、`docs/contacts-audit.md`、`docs/group-members-audit.md`、`docs/call-secretchat-audit.md`、`docs/chatdetail-audit.md`、`docs/defects-audit.md`、`docs/feature-inventory.md`、`docs/telegram-parity.md` 及切片 S1 报告（`origin/xalor888/md-read-s1:docs/read-through-s1-messaging.md`）；下文仅记录尚未闭环或新增的缺陷与契约差异，不重复已有结论。

---

## 1. 已有线索核实与全模块度量

### 1.1 实测命令与全模块体量

```sh
for m in conversation groups contacts calls; do
  files=$(find domain/$m/src/main -name "*.kt" | wc -l | tr -d ' ')
  lines=$(find domain/$m/src/main -name "*.kt" -print0 | xargs -0 wc -l | tail -n 1 | awk '{print $1}')
  echo "$m: $files files / $lines lines"
done
# 静态线索核查（空 catch、!!、runBlocking、GlobalScope、runCatching）
grep -rn "!!" domain/conversation/src/main domain/groups/src/main domain/contacts/src/main domain/calls/src/main
grep -rn "runBlocking\|GlobalScope" domain/conversation/src/main domain/groups/src/main domain/contacts/src/main domain/calls/src/main
```

| 模块 | Kotlin 文件数 | 非 `.kt` 文件 | 总行数 | `catch (` 次数 | `runCatching` 次数 | `!!` 次数 | `runBlocking` / `GlobalScope` |
|---|---:|---:|---:|---:|---:|---:|---:|
| `domain/conversation` | 190 | 0 | 9,035 | 77 | 14 | 2 | 0 / 0 |
| `domain/groups` | 84 | 0 | 8,693 | 27 | 8 | 0 | 0 / 0 |
| `domain/contacts` | 47 | 0 | 2,448 | 33 | 1 | 0 | 0 / 0 |
| `domain/calls` | 87 | 0 | 3,645 | 21 | 4 | 1 | 0 / 0 |
| **合计** | **408** | **0** | **23,821** | **158** | **27** | **3** | **0 / 0** |

> 四个模块的 `src/main/kotlin` 均为**单层平铺包结构**（无子包），其中 `domain/conversation` 单包 190 文件、`domain/groups` 的 14 个 `GroupPlay*` 文件合计超过 4,700 行（占该模块 ~54%）。

### 1.2 已有线索逐条核实

1. **空 `catch` 线索（S1 报告称 `domain/conversation` 占 4 处）** — **核实成立，且另发现 3 处纯注释空 `catch`（合计 7 处）**：
   - **4 处纯空 `catch`（与线索完全吻合）**：
     - `domain/conversation/.../ChatListLocalCleanupCoordinator.kt:78`：`catch (_: Exception) {}`（清理草稿失败静默吞掉，无日志）
     - `domain/conversation/.../ChatListMutationCoordinator.kt:107`：`catch (_: Exception) {}`（会话设置回滚写 Room 缓存失败静默吞掉，无日志）
     - `domain/conversation/.../ChatListMissedCallCoordinator.kt:117`：`catch (_: Exception) {}`（删除单条未接来电失败静默吞掉）
     - `domain/conversation/.../ChatListMissedCallCoordinator.kt:130`：`catch (_: Exception) {}`（取消未接来电通知失败静默吞掉）
   - **新增发现 3 处仅含注释的空 `catch`**：
     - `domain/conversation/.../ChatListUnreadBatchCoordinator.kt:87`：`catch (_: Exception) { // 本地已读缓存失败不阻塞后续清理 }`
     - `domain/conversation/.../SecretChatActivityHeartbeatPolicy.kt:34`：`catch (_: Exception) { // 普通读取失败（数据库锁住等）按原行为吞掉，不影响心跳。 }`
     - `domain/contacts/.../DefaultContactsRealtimeSyncCoordinator.kt:102`：`catch (_: Throwable) { // 异常防御，不崩溃 }`（**吞掉任意 `Throwable`，含 `Error` 且无日志**）
2. **`!!` 分布线索（`domain/conversation` 2 处、`domain/calls` 1 处）** — **核实成立（合计 3 处，均已有非空前置判定，非 NPE 崩溃点，但 `CallErrorReason.kt:22` 存在另一类设计缺陷见 C-25）**：
   - `domain/conversation/.../ChatListLocalProjectionCoordinator.kt:215`：`.filterValues { it != null }.mapValues { it.value!! }`（前置已判空，安全；可用 `mapNotNull` 简化）
   - `domain/conversation/.../ChatGroupSecurityStateController.kt:37`：`.filter { !it.groupNickname.isNullOrBlank() }.associate { it.userId to it.groupNickname!! }`（前置已判空，安全）
   - `domain/calls/.../CallErrorReason.kt:22`：`else if (error.message != null) CallErrorText.Literal(error.message!!)`（非空判断成立，但把原始异常消息原样暴露给 `CallScreen`，见 C-25）
3. **`runBlocking` / `GlobalScope`** — 四个模块 `src/main` 均为 **0 处**。但核查 `app/` 接线发现：`ChatListLocalProjectionCoordinator.kt:114` 同步调用 `listScheduled()`，在 `app/` 侧经 `AndroidConversationScheduleBackend.kt:31-36` 落入 `runBlocking { withContext(Dispatchers.IO) { ... } }` 阻塞主线程（见 C-09）。

---

## 2. 模块结构与依赖关系

### 2.1 Gradle 模块边界

四个模块均为纯 JVM Kotlin 库（`org.jetbrains.kotlin.jvm`，JDK 21），不依赖 Android SDK、Room 或 Retrofit，且生产依赖中**不存在 domain→domain 横向依赖**（仅 `:domain:conversation` 的 `testImplementation` 依赖 `:domain:contacts` 与 `:domain:messaging`）：

| 模块 | 生产模块依赖（`build.gradle.kts`） | 关键第三方依赖 | 被谁依赖（生产 / 测试） |
|---|---|---|---|
| `:domain:conversation` | `:core:model`、`:core:session`、`:core:realtime` | `kotlinx-coroutines-core` | `:app` (`implementation`) |
| `:domain:groups` | `:core:model`、`:core:realtime` | `kotlinx-coroutines-core`、`kotlinx-serialization-json` | `:app` (`implementation`) |
| `:domain:contacts` | `:core:model`、`:core:realtime` | `kotlinx-coroutines-core` | `:app` (`implementation`)、`:domain:conversation` (`testImplementation`) |
| `:domain:calls` | `:core:model`、`:core:session`、`:core:realtime` | `kotlinx-coroutines-core`、`kotlinx-serialization-json`、`org.json` | `:app` (`implementation`) |

### 2.2 子域职责表

| 模块 | 子域划分 | 代表文件 | 主要职责 | 结构性异味 |
|---|---|---|---|---|
| `domain/conversation` (190) | 会话列表协调器 | `ChatListLoadCoordinator` / `Mutation` / `Realtime` / `LocalProjection` / `LocalCleanup` / `UnreadBatch` / `MissedCall` / `Announcement` / `ArchiveSuggestion` | 列表拉取合并、设置乐观更新、实时事件、投影与批量已读 | 单包 190 文件平铺 |
| `domain/conversation` | 列表视图与文件夹策略 | `ChatListVisibleChats` / `ChatFolderController` / `ChatListRemoteMergePolicy` / `ChatListUnreadPolicy` / `SecretChatDisplayPolicy` | 文件夹筛选/角标、密聊隐藏、置顶排序、本地/远端合并 | 密聊搜索漏屏蔽（C-02）；自定义文件夹角标口径冲突（C-20） |
| `domain/conversation` | 聊天详情控制器 | `ChatModerationController` / `ChatPinStarController` / `ChatSettingToggleController` / `ChatReadReceiptCoordinator` / `ChatSearchModel` / `ChatGroupSecurityStateController` | 置顶/星标、拉黑/举报、免打扰、已读回执、会话内搜索 | 多处切号早退卡死 loading（C-10） |
| `domain/conversation` | 跨界寄居子域（~45+ 文件） | `Explore*`(14) / `PublishPost*`(2) / `Push*`(8) / `Notification*`(16) / `GlobalSearch*`(8) / `Widget*`(3) / `DndPreferenceResolve` | 动态/广场、推送、通知中心、全局搜索、桌面组件 | 不属于会话域，造成包膨胀与维护边界模糊 |
| `domain/groups` (84) | 群生命周期与成员治理 | `DefaultGroupLifecycleService` / `GroupLifecycleCoordinator` / `GroupMutationController` / `GroupDetailLoader` / `GroupAuditLoadController` / `GroupDetailRealtimeObserver` / `GroupMembershipStore` | 群详情加载、成员增删/角色/禁言/转让/解散、审计分页、实时成员变更 | `clear()` 不清活跃流（C-14）；`muteAll` 丢时长（C-23） |
| `domain/groups` | 群加密维护与邀请/机器人 | `SenderKeyMaintenanceController` / `GroupSenderKeyMaintenanceCoordinator` / `GroupInviteLoadController` / `JoinGroupInviteUseCase` / `GroupInviteBotController` / `ChatBotGroupActionController` | SenderKey 轮换与重分发、邀请链接生成/加入、机器人进群 | 内部码覆盖本地化文案（C-23）；`runCatching` 吞取消 |
| `domain/groups` | 群玩法（GroupPlay，14 文件 >4,700 行） | `GroupPlay*` / `GroupPoll*` / `GroupCheckin*` / `GroupChain*` / `GroupPk*` | 投票、打卡、接龙、PK、小游戏编解码 | 占模块 ~54% 代码量，4 层转发包装且存在 `MutableList` 状态（见 §4/§6 U06） |
| `domain/contacts` (47) | 联系人加载与资料合并 | `ContactsController` / `ContactsLoadController` / `UserMergePolicy` / `ContactsSearchFilterPolicy` / `UsernamePolicy` | 好友流加载、搜索排序、本地与服务端用户资料合并 | `isOnline` 单向棘轮（C-12）；`sessionMissing` 反向守卫（C-11） |
| `domain/contacts` | 好友申请、关系变更与群邀请 | `DefaultFriendRequestUseCase` / `DefaultContactMutationUseCase` / `ContactsFriendActionController` / `ContactsGroupInviteController` / `ContactsChatCreationController` | 好友申请收发/处理、备注/删友/拉黑、群邀请处理、建聊 | 门禁传参错误（C-01）；内存缓存无账号隔离（C-24） |
| `domain/contacts` | 联系人实时同步与二维码 | `DefaultContactsRealtimeSyncCoordinator` / `ContactsRealtimeController` / `QrPayloadParser` / `MyQrCodeLoadPolicy` | 在线态/关系变更实时同步、名片与安全码解析生成 | 空 `catch (_: Throwable)`（C-22）；`&&` 逻辑错（C-24） |
| `domain/calls` (87) | 通话主流程与状态机 | `CallOutgoingCallController` / `CallIncomingCallController` / `CallTeardownController` / `CallSessionMachine` / `CallSessionGate` / `CallSessionResetController` / `CallLifecycleController` | 1:1 与群 Mesh 呼出/呼入/接听/拆卸、会话世代与状态机 | 群呼绕过开关且漏 `callLogOwnerUserId`（C-17） |
| `domain/calls` | 信令收发、排序与去重 | `CallSignalingIngressController` / `CallSignalingSender` / `CallHangUpSender` / `CallSignalingAdmissionPolicy` / `CallSignalingOrderPolicy` / `CallSignalingOutboundCursor` / `CallSignalingIdempotencyStore` / `PolledIncomingBatchPolicy` | WS/REST 双路信令、单调游标准入、幂等记忆、轮询批决策 | 并发无序发包触发 `CALL_SIGNAL_STALE`（C-15）；第三方来电静默 DROP（C-16） |
| `domain/calls` | ICE 恢复、群 Mesh 与计时/记录 | `CallIceRecovery` / `CallGroupMesh` / `CallSessionTimersController` / `CallRingingTimeout` / `CallLogWriter` / `CallLogPolicy` / `MissedCall*` / `IncomingCallCoordinator` | ICE 断线宽限与 restart、群网状建边、计时与 TURN 刷新、通话与未接记录 | `CallIceRecovery` 会话门禁永真（C-18） |
| `domain/calls` | 原生库下载策略与杂项 | `WebRtcNativeDownloadPolicy` / `CallErrorReason` / `DirectChatRequestHandler`（错放） | `.so` 源站与 SHA-256 校验、错误文案、扫一扫建单聊 | `isOriginTrusted` 权威主机解析可绕过（C-04）；`DirectChatRequestHandler` 错放（C-25） |

---

## 3. 确证缺陷清单

> 以下全部缺陷均经源码静态推理与必要的 `app/`/`server/` 只读接线核实确认，不含猜测。

### C-01（P0）`domain/contacts` 跨账号会话门禁参数恒真且缺挂起后门禁，切号/清库期间仍写本地状态

- **位置**：
  - `domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/DefaultContactsRealtimeSyncCoordinator.kt:37-46`
  - `domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/DefaultContactMutationUseCase.kt:58,101,140`
  - `domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/DefaultFriendRequestUseCase.kt:41,132,198,265,315`
  - 接线核验：`app/src/main/java/com/maodouchat/contacts/sync/ContactsRealtimeSyncGateways.kt:26-28`、`app/src/main/java/com/maodouchat/contacts/AndroidContactUseCasesWiring.kt:28-34,56-66`、`app/src/main/java/com/maodouchat/security/BackgroundSessionGate.kt:23-32`
- **关键代码**：
```kotlin
// DefaultContactsRealtimeSyncCoordinator.kt:37-45
override suspend fun handleEvent(event: RealtimeDomainEvent, expectedOwnerUserId: String, currentToken: String) {
    if (expectedOwnerUserId.isBlank() || currentToken.isBlank()) return
    if (!sessionMayContinue(expectedOwnerUserId, currentToken, expectedOwnerUserId)) {
        return
    }
    syncMutex.withLock { // 获取锁与 Room/缓存写操作前未再检查实时会话
```
```kotlin
// AndroidContactUseCasesWiring.kt:28-34（ContactsRealtimeSyncGateways.kt:26-28 同构）
isOwnerSessionCurrent = { expectedUserId, liveToken, liveUserId ->
    BackgroundSessionGate.mayContinue(
        expectedUserId = expectedUserId, liveToken = liveToken, liveUserId = liveUserId,
    )
}
```
- **问题**：
  1. 三处调用全部把 `expectedOwnerUserId`（或事前快照 `ownerUserId`）同时作为第 1 参数 `expectedUserId` 和第 3 参数 `liveUserId` 传给 `BackgroundSessionGate.mayContinue(expectedUserId, liveToken, liveUserId)`。核实 `BackgroundSessionGate.kt:23-32` 可知，该 3 参重载**不会读取 `CurrentSession.snapshot()`**，而是直接比较 `expectedUserId == liveUserId`，因此账号一致性校验恒为 `true`。
  2. `DefaultContactsRealtimeSyncCoordinator.handleEvent` 既未传入实时 `liveUserId`，又在 `syncMutex.withLock` 挂起点之后不再复检门禁，直接写 `applyRealtimeVisibility` / `addFriendToCache` / `onNotificationCenterItem`。
  3. `DefaultContactMutationUseCase` 与 `DefaultFriendRequestUseCase` 虽在 API 返回后补了 `sessionProvider()` 比较 `currentUserId != ownerUserId`，但未调用 `isOwnerSessionCurrent(ownerUserId, currentToken, currentUserId)`，导致登出清库期间（`SecureSessionManager.isPurgeInProgress() == true`）仍执行 `onFriendAccepted`（写 Room 与 `FriendCacheStore`）与 `onFriendRemoved`。
- **影响**：切号后排队中的实时好友/在线事件会以旧账号身份通过门禁并写入新账号 Room / 好友缓存；登出清库并发期间已发出的好友请求接受回调可向正在清理的本地库写回脏数据。
- **建议修法**：将端口签名收窄为单参 `sessionMayContinue: (expectedOwnerUserId: String) -> Boolean`，在 `app/` 侧绑定无参实时读取重载 `BackgroundSessionGate.mayContinue(expectedUserId = owner)`；并在 `syncMutex.withLock` 内、以及 `DefaultContactMutationUseCase`/`DefaultFriendRequestUseCase` 的 API 返回之后均调用该门禁。

---

### C-02（P0）会话列表搜索泄露密聊消息内容、草稿与真实对象身份

- **位置**：`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListVisibleChats.kt:46-64`
- **关键代码**：
```kotlin
val nameHit = name.contains(searchQuery, ignoreCase = true) ||
    chat.participants.any { user ->
        user.displayName.contains(searchQuery, ignoreCase = true) ||
            user.name.contains(searchQuery, ignoreCase = true) ||
            (user.nickname?.contains(searchQuery, ignoreCase = true) == true) ||
            user.email.contains(searchQuery, ignoreCase = true)
    }
// PIN-locked chats: match by title/participants only; hide body/draft hits.
if (chat.id in lockedChatIds) return@filter nameHit
nameHit || chat.lastMessage.contains(searchQuery, ignoreCase = true) ||
    drafts[chat.id]?.text?.contains(searchQuery, ignoreCase = true) == true ||
    chat.id in messageMatchedChatIds
```
- **问题**：用户在「密聊」系统文件夹（`SYSTEM_SECRET_ID`）下输入搜索词时，`:59` 仅针对 `lockedChatIds` 屏蔽了正文/草稿命中，完全未检查 `chat.isSecret || chat.id in secretChatIds`。密聊的 `lastMessage`、本地 `drafts`、FTS `messageMatchedChatIds` 以及未脱敏的 `participants`（真实姓名、备注、邮箱）全部参与匹配；此外 `participants.any` 未排除当前用户自身，搜自己姓名/邮箱会命中全部单聊。
- **影响**：违反密聊隐私隔离契约（密聊列表对外已隐藏预览与对象信息，却可通过搜索关键字逐字探测密聊对象邮箱/姓名、草稿及最后一条消息）。
- **建议修法**：对 `chat.isSecret || chat.id in secretChatIds` 单独处理——禁止匹配 `lastMessage`、`drafts`、`messageMatchedChatIds` 与未脱敏 `email`；并在 `participants.any` 中排除 `currentUserId`。

---

### C-03（P0）`ChatListLoadCoordinator` 过期请求异常反向抛出导致未捕获协程崩溃

- **位置**：`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListLoadCoordinator.kt:237-249`
- **关键代码**：
```kotlin
} catch (error: CancellationException) {
    if (requestId == loadChatsRequestId) finishIfCurrent()
    throw error
} catch (error: Exception) {
    logWarning("loadChats failed", error)
    if (requestId != loadChatsRequestId) throw error
    val chats = runCatching { getAllChats().firstOrNull() ?: emptyList() }
        .getOrDefault(emptyList())
    finishIfCurrent(errorMessage = error.message?.takeIf { ... } ?: ..., chats = chats)
}
```
- **问题**：当连续触发两次 `loadChats()` 时，若前一个已过期请求（`requestId != loadChatsRequestId`）抛出任意非取消 `Exception`（如 `IOException`、`SocketTimeoutException`、HTTP 500 转换异常），`:242` 执行 `throw error`，将普通异常直接抛到 `scope.launch` 顶层（`viewModelScope` 无默认 `CoroutineExceptionHandler`）。同时 `:243` 用 `runCatching` 包裹 `suspend` 的 `getAllChats().firstOrNull()`，会吞掉 `CancellationException`。
- **影响**：用户下拉刷新/切回前台并发拉取会话列表且旧请求网络超时或断网时，App 直接崩溃闪退。
- **建议修法**：`:242` 改为 `if (requestId != loadChatsRequestId) return@launch`（直接丢弃过期请求错误而非重抛）；`:243` 的 `runCatching` 改为显式 `try/catch`，先重抛 `CancellationException`。

---

### C-04（P0）WebRTC 原生库 `.so` 下载源站校验 `isOriginTrusted` 可被 URL 权威段构造绕过

- **位置**：`domain/calls/src/main/kotlin/com/maodouchat/domain/calls/WebRtcNativeDownloadPolicy.kt:18-32`
- **关键代码**：
```kotlin
fun isOriginTrusted(url: String, runtimeHost: String? = null): Boolean {
    val trimmed = url.trim().lowercase()
    if (trimmed.startsWith("http://10.0.2.2:") || trimmed.startsWith("http://localhost:") || trimmed.startsWith("http://127.0.0.1:")) {
        return true
    }
    if (!trimmed.startsWith("https://")) return false
    val host = url.substringAfter("://", "").substringBefore('/').substringBefore(':').trim()
    val isOfficial = host.equals("chat.mdou.me", ignoreCase = true) ||
        host.equals("mdou.me", ignoreCase = true) || host.endsWith(".mdou.me", ignoreCase = true)
    if (isOfficial) return true
    val runtime = runtimeHost?.trim().orEmpty()
    return runtime.isNotBlank() && host.equals(runtime, ignoreCase = true)
}
```
- **问题**：该函数作为动态下载可执行 `.so` 代码（`System.load`）的源站安全边界，却用 `substringAfter("://").substringBefore('/').substringBefore(':')` 手工截断主机名，未处理 `userinfo@`、query (`?`) 与 fragment (`#`)：
  - `https://chat.mdou.me:443@evil.com/lib.so` → `host == "chat.mdou.me"` → 返回 `true`，而 OkHttp 实际连接 `evil.com`；
  - `https://evil.com?.mdou.me` / `https://evil.com#.mdou.me` → `host.endsWith(".mdou.me")` → 返回 `true`；
  - `http://127.0.0.1:80@evil.com/lib.so` → 命中 `:21` 前缀 → 返回 `true`。
- **影响**：一旦 `BASE_URL` 配置或未来动态下发下载 URL 存在可注入输入，安全边界完全失效，攻击者可将可执行 `.so`（连同 `ETag` 校验和一起）托管于第三方域。
- **建议修法**：使用 `java.net.URI(url)` 严格校验：`uri.userInfo == null`、`uri.host` 非空且不含空白/反斜杠；仅在 `scheme == "https"` 时校对 `uri.host` 精确等于白名单或 `.mdou.me` 后缀，本地回环仅放行 `uri.host in setOf("10.0.2.2", "localhost", "127.0.0.1")` 且 `uri.userInfo == null`。

---

### C-05（P1）会话列表创建密聊缺少挂起后切号门禁、吞 `CancellationException` 且透传原始错误码

- **位置**：`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListMutationCoordinator.kt:291-354`
- **关键代码**：
```kotlin
result.fold(
    onSuccess = { chat ->
        runCatching { touchSecretChat(chat.id) }
        runCatching { cacheChats(listOf(Chat(...))) }
        setCreatedSecretChatId(chat.id)
    },
    onFailure = { error ->
        showError(error.message ?: secretChatStartFailedMessage())
    },
)
```
- **问题**：
  1. `createChatRemote` 返回后，`onSuccess` 完全未调用 `sessionMayContinue(owner)`，切号后仍把旧账号密聊写入本地 `touchSecretChat`、Room `cacheChats`，并调用 `setCreatedSecretChatId(chat.id)` 触发新账号界面跳转旧账号密聊。
  2. `:315-316` 用 `runCatching` 包裹两个 `suspend` 调用，静默吞掉 `CancellationException`；`:349` `onFailure` 也未检查 `if (error is CancellationException) throw error` 与 `sessionMayContinue(owner)`。
  3. `:350` 将 `error.message`（例如服务端 `secret_chat_disabled` 等原始错误码）直接送入 `showError`——`docs/call-secretchat-audit.md` D-S1 仅修复了 `ChatDetailSecretChat.kt`，遗漏了此处会话列表发起密聊路径。
- **影响**：账号切换期间密聊数据跨号落盘并误导航；功能关闭或失败时向用户暴露内部错误码或被 UI 兜底抹成通用错误。
- **建议修法**：在 `onSuccess`/`onFailure` 入口重抛 `CancellationException` 并复检 `sessionMayContinue(owner)`；替换 `runCatching` 为显式 `try/catch`；对已知密聊错误码做本地化枚举映射。

---

### C-06（P1）多端「取消标记未读」被永久死锁；批量标已读不写服务端设置且存在未捕获异常

- **位置**：
  - `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListUnreadPolicy.kt:42-52`
  - `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListRemoteMergePolicy.kt:47-56`
  - `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListUnreadBatchCoordinator.kt:71-103`
- **关键代码**：
```kotlin
// ChatListUnreadPolicy.kt:42-52
fun mergeMarkedUnread(serverMarked: Boolean, localMarked: Boolean?, isActiveChat: Boolean): Boolean {
    if (isActiveChat) return false
    if (localMarked == null) return serverMarked
    // Optimistic toggle may not have reached server yet — keep local when true.
    if (localMarked && !serverMarked) return true
    return serverMarked
}
```
```kotlin
// ChatListUnreadBatchCoordinator.kt:93-102
if (ordinary.isNotEmpty() && isOwnerSessionCurrent(session)) {
    ordinary.forEach { chat ->
        val boundary = getLatestIncomingMessage(chat.id, owner) ?: return@forEach
        enqueueReadReceipt(chat.id, boundary.id, chat.memberRevision.takeIf { chat.isGroup })
    }
}
```
- **问题**：
  1. `ChatListRemoteMergePolicy.kt:47-56` 先用 `ChatListSettingsMergePolicy` 结合 `settingsUpdatedAt` 选出 `settings.markedUnread`，随后又把结果喂给 `ChatListUnreadPolicy.mergeMarkedUnread`。当设备 A 已将某会话取消标未读（`serverMarked = false` 且 `settingsUpdatedAt` 更新）时，设备 B 只要本地仍是 `localMarked = true`，`if (localMarked && !serverMarked) return true` 会**无视时间戳永久覆盖为 `true`**，直到用户在设备 B 手动点开该会话。
  2. `ChatListUnreadBatchCoordinator` 批量标已读时，仅把本地 Room `markedUnread = false`，既不调用服务端 `updateChatSettings(markedUnread = false)`，也不刷新 `settingsUpdatedAt`（核查 `server/` 可知读回执并不清 `ChatUserSettings.markedUnread`），导致下次 `getChats` 刷新时被服务端 `markedUnread = true` 复活。
  3. `ChatListUnreadBatchCoordinator.kt:93-102` 的回执循环无 `try/catch`（Room/出队异常直接崩溃），且跨挂起点遍历 `ordinary` 时未逐条复检 `isOwnerSessionCurrent(session)`。
- **影响**：多端未读角标无法同步消退；一键全部已读后手动标未读的会话在刷新后复活；批量已读遇数据库异常会直接崩溃。
- **建议修法**：删除 `mergeMarkedUnread` 中无条件保真的分支，改为以 `ChatListSettingsMergePolicy` 的时间戳及在途乐观状态决定；批量已读对 `chat.markedUnread == true` 的会话同步下发 `updateChatSettings(markedUnread = false)` 并包 `try/catch` 与逐条会话守卫。

---

### C-07（P1）会话列表与群详情实时事件收集器未捕获异常，单次故障即永久断流

- **位置**：
  - `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListRealtimeCoordinator.kt:203-213`
  - `domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupDetailRealtimeObserver.kt:46-56,100-111`
- **关键代码**：
```kotlin
// ChatListRealtimeCoordinator.kt:203-213
if (event.onlineRevoked || event.statusRevoked) {
    withOwnerRoomWrite(realtimeSession) {
        applyRealtimeVisibility(
            event.userId, event.isOnline, event.onlineRevoked, event.statusRevoked, nowMillis(),
        )
    }
}
```
```kotlin
// GroupDetailRealtimeObserver.kt:46-56（:100-111 invalidateSenderKey 同理无 try/catch）
if (event is RealtimeDomainEvent.Presence) {
    if (event.onlineRevoked || event.statusRevoked) {
        applyRealtimeVisibility(event.userId, event.isOnline, event.onlineRevoked, event.statusRevoked, nowMillis())
    }
```
- **问题**：两处都在顶层 `allEvents.collect { ... }` 内直接执行 Room 写库 / SenderKey 失效，没有任何 `try/catch`（除 `CancellationException` 外的异常）；此外 `GroupDetailRealtimeObserver.kt:48` 甚至未将 `applyRealtimeVisibility` 切到 `ioDispatcher`（对比同文件 `:101` 的 `withContext(ioDispatcher)`）。
- **影响**：一次瞬时 SQLite 锁超时、磁盘满或异常事件会导致整个实时事件收集协程终止——会话列表的连接态横幅、群修订刷新、在线态、管理员通知从此彻底静默，直到重建 ViewModel。
- **建议修法**：在 `collect` 体内部围绕每条事件处理包裹 `try { ... } catch (e: CancellationException) { throw e } catch (e: Exception) { logWarning(...) }`；将 `GroupDetailRealtimeObserver.kt:48` 放入 `withContext(ioDispatcher)`。

---

### C-08（P1）通知中心点击推送来源的「群邀请」条目无任何响应

- **位置**：`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/NotificationCenterOpenController.kt:47-74`
- **接线核验**：`app/src/main/java/com/maodouchat/notification/SocialNotificationService.kt:185`（写入 `deeplink = "maodouchat:group_invites"`）、`core/model/src/main/kotlin/com/maodouchat/core/model/AppLinkSanitizers.kt:54`（解析为 `AppLinkDestination.GroupInvitesTab`）
- **关键代码**：
```kotlin
val dest = parseLegacyDeeplink(item.deeplink.orEmpty()) ?: return NotificationCenterOpenOutcome.None
return when (dest) {
    is AppLinkDestination.MissedCallsTab -> { ... }
    is AppLinkDestination.ContactsTab -> { ... }
    is AppLinkDestination.ChatDetail -> { ... }
    is AppLinkDestination.AiTasksChat -> { ... }
    is AppLinkDestination.PostDetail -> { ... }
    else -> NotificationCenterOpenOutcome.None
}
```
- **问题**：`SocialNotificationService.showGroupInvite` 向通知中心写入的条目携带 `type = GROUP_INVITE` 与 `deeplink = "maodouchat:group_invites"`，`AppLinkSanitizers` 将其正确解析为 `AppLinkDestination.GroupInvitesTab`。但 `NotificationCenterOpenController` 的 `when (dest)` 漏掉了 `AppLinkDestination.GroupInvitesTab`（且无 `GROUP_INVITE` 空 deeplink 兜底），统一落入 `else -> NotificationCenterOpenOutcome.None`。
- **影响**：所有通过系统推送落入通知中心的群邀请条目点击完全无反应，用户无法跳转处理群邀请。
- **建议修法**：在 `NotificationCenterOpenController` 中为 `AppLinkDestination.GroupInvitesTab`（及 `item.type == GROUP_INVITE` 空 deeplink）增加处理分支，导航至群邀请页或触发 `emitOpenContacts()`。

---

### C-09（P1）定时消息计数查询在主线程同步阻塞 SQLite，且已读回执投影存在 N+1 查询与取消吞噬

- **位置**：`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListLocalProjectionCoordinator.kt:64-85,111-118,195-218`
- **接线核验**：`app/src/main/java/com/maodouchat/scheduling/AndroidConversationScheduleBackend.kt:31-36`
- **关键代码**：
```kotlin
// ChatListLocalProjectionCoordinator.kt:111-118
fun refreshScheduledCounts() {
    val owner = ownerUserId()
    val counts = listScheduled()
        .groupBy { it.chatId }
        .mapValues { it.value.size }
    if (ownerUserId() != owner) return
    updateScheduledCountByChat(counts)
}
// AndroidConversationScheduleBackend.kt:31-36
private fun <T> onDb(block: () -> T): T = kotlinx.coroutines.runBlocking {
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { block() }
}
```
- **问题**：
  1. `refreshScheduledCounts()` 是同步非挂起方法，直接被 `ChatListViewModel` 在主线程调用，而底层 `listScheduled()` 通过 `AndroidConversationScheduleBackend.onDb` 执行 `runBlocking { withContext(Dispatchers.IO) { ... } }`，直接阻塞 UI 主线程等待磁盘 I/O。
  2. 同文件 `observeReceipts`（`:203-205`）在每次 `chatsFlow` 发射时对每个会话循环调用 `runCatching { getRecentMessages(chatId, 1).firstOrNull() }`，既产生 O(N) 次 Room 查询风暴，又用 `runCatching` 吞掉 `CancellationException`。
  3. 同文件 `refreshIdentityWarnings`（`:71`）在 `remoteIds.isEmpty()` 时直接 `return@launch`，未清空陈旧的 `identityChangedUserIds`。
- **影响**：列表启动与刷新在慢存储/大表下出现主线程卡顿/掉帧甚至 ANR 风险；会话列表每条消息更新触发 N+1 数据库查询；清空会话后旧的身份变更告警残留。
- **建议修法**：将 `listScheduled` 改为 `suspend` 并在 `scope.launch(ioDispatcher)` 内调用；用单条聚合 SQL 替代 `observeReceipts` 中的逐会话查询，并将 `runCatching` 改为重抛 `CancellationException`；`remoteIds.isEmpty()` 时主动清空 `identityChangedUserIds`。

---

### C-10（P1）聊天详情举报/拉黑/置顶在切号早退时永久卡死加载态，星标持久化缺异常保护

- **位置**：
  - `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatModerationController.kt:56,99,165-190`
  - `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatPinStarController.kt:95,181,243,272-293`
- **关键代码**：
```kotlin
// ChatModerationController.kt:165-169
if (currentState().isReporting) return
updateState { it.copy(isReporting = true) }
scope.launch {
    if (!sessionActive(owner)) return@launch // 未复位 isReporting = false！
```
```kotlin
// ChatPinStarController.kt:94-96 & :279-283
onSuccess = { response ->
    if (!sessionActive(owner)) return@fold // 未复位 isTogglingPin = false！
...
onSuccess = { response ->
    val updated = message.copy(starred = response.starred)
    replaceMessage(updated)
    withContext(Dispatchers.IO) { persistMessage(updated) } // 无 try/catch；取消或异常直接崩或丢状态
```
- **问题**：
  1. `ChatModerationController` 的 `reportMessage`（`:168`）、`blockContact`（`:56`）、`unblockContact`（`:99`）与 `ChatPinStarController.togglePinMessage`（`:95`）在置位 `isReporting` / `isBlockingContact` / `isTogglingPin = true` 后，一旦 `!sessionActive(owner)` 提前返回，均**不复位 loading 标志**，且 4 处 `onFailure` 既未重抛 `CancellationException` 又透传原始 `error.message`（`contacts-audit.md` #4 仅修了 `ContactsViewModel`，遗漏 ChatDetail）。
  2. `ChatPinStarController` 中批量置顶 `:181` 写死 `onFailure = {}` 静默吞错与取消；`:243` 与 `:282` 的 `persistMessage(updated)` 无 `try/catch` 且 `:280` 未复检 `sessionActive(owner)`；单条 `toggleStarMessage` 在 `persistMessage` 期间被取消时会回滚 UI 状态，而服务端星标已提交成功。
- **影响**：切号/临时门禁失效后操作按钮永久不可点；Room 写库异常直接导致星标操作崩溃；服务端与本地星标状态分叉。
- **建议修法**：用 `try { ... } finally { ... }` 保证 loading 标志在非跨号替换或同实例状态上必复位；对 `persistMessage` 独立捕获非取消异常；将 `ChatModerationController` 原始错误改为枚举映射。

---

### C-11（P1）`ContactsLoadController` 反向守卫在账号切换后向新账号界面写入 `SESSION_EXPIRED`

- **位置**：`domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/ContactsLoadController.kt:46-59`
- **关键代码**：
```kotlin
scope.launch {
    try {
        val result = contactsController.loadFriends(session)
        if (!contactsController.isCurrent(session) && !result.sessionMissing) return@launch
        val failure = result.failure
        updateState {
            it.copy(
                isLoading = false,
                errorMessage = when {
                    result.users.isNotEmpty() -> null
                    result.sessionMissing -> text(ContactsMessage.SESSION_EXPIRED, emptyArray())
```
- **问题**：核查 `ContactsRepository.kt:23-24` 可知，当 `!repository.isCurrent(session)` 时，`ContactsController.loadFriends(session)` 返回 `ContactsLoadResult(emptyList(), sessionMissing = true)`。于是 `:49` 的条件 `!contactsController.isCurrent(session) && !result.sessionMissing` 恰因 `result.sessionMissing == true` 而**被绕过**，协程继续执行 `:52-58`，把 `isLoading = false` 与 `SESSION_EXPIRED` 写到了新账号的 `ContactsUiState` 上！此外 `:45` 每次 `reloadContacts()` 都会销毁并重建 `observeFriendsStream()`。
- **影响**：切换账号期间若有旧账号的联系人加载在途，新账号刚打开联系人页即闪烁或报错「会话已过期」。
- **建议修法**：改为 `if (!contactsController.isCurrent(session)) return@launch`（仅当仍属于本会话且真正无 token 时才展示 `SESSION_EXPIRED`）；且 `observeFriendsStream()` 仅在会话变化或未启动时重建。

---

### C-12（P1）`UserMergePolicy` 在线态单向棘轮使离线用户永不回落，叠加上游刷新丢弃 `lastSeen`

- **位置**：
  - `domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/UserMergePolicy.kt:10-18`
  - `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListRemoteMergePolicy.kt:19-28`
  - 接线核验：`app/src/main/java/com/maodouchat/data/repository/ChatRepository.kt:68`、`app/src/main/java/com/maodouchat/data/repository/UserRepository.kt:47`
- **关键代码**：
```kotlin
// UserMergePolicy.kt:10-18
fun merge(incoming: User, existing: User?): User =
    incoming.copy(
        ...
        isOnline = if (incoming.isOnline) true else existing?.isOnline ?: false,
        status = incoming.status.takeIf { it.isNotBlank() } ?: existing?.status ?: "",
        lastSeen = if (incoming.lastSeen > 0) incoming.lastSeen else existing?.lastSeen ?: 0
    )
```
```kotlin
// ChatListRemoteMergePolicy.kt:20-26（漏传 lastSeen = it.lastSeen）
participants = dto.participants.map {
    User(it.id, it.name, it.avatar, it.email, it.isOnline, it.status)
},
```
- **问题**：
  1. `ChatRepository.cacheChats` 与 `UserRepository.insertUsers` 均经过 `UserMergePolicy.merge`。该策略将 `isOnline` 实现为单向锁存器（`true` 一旦写入，后续任何 REST 全量同步下发的 `incoming.isOnline == false` 均被忽略，保留 `existing.isOnline == true`）。虽然 WebSocket 实时事件 `applyRealtimeVisibility` 走单独 DAO 更新，但任何发生在离线/切后台/断连期间的下线事件永远无法靠 `getChats` / `getFriends` REST 同步纠正。
  2. `ChatListRemoteMergePolicy.kt:21` 构造 `User` 时漏传 `lastSeen = it.lastSeen`（对比 `ChatListMutationCoordinator.kt:329` 与 `DefaultConversationCreationPort.kt:145` 均正确传入），导致每次会话列表刷新都丢失服务端下发的最新 `lastSeen`。
- **影响**：联系人切后台或断网下线后，在本端长期显示「在线」绿点；且会话列表刷新无法更新联系人最后上线时间。
- **建议修法**：区分「缺失在线字段的轻量参与者 DTO」与「权威用户/好友同步」（或在 `User` / 合并参数中显式标记 `authoritativePresence: Boolean`），权威同步允许把 `isOnline` 翻回 `false`；同时在 `ChatListRemoteMergePolicy.kt:21` 补传 `lastSeen = it.lastSeen`。

---

### C-13（P1）群审计分页失败静默截断、群详情加载无并发取消、切号后仍执行 SenderKey 失效

- **位置**：
  - `domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupAuditLoadController.kt:29-51`
  - `domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupDetailLoader.kt:116-160`
  - `domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupLifecycleCoordinator.kt:59-66`
- **关键代码**：
```kotlin
// GroupAuditLoadController.kt:29-34
val offset = auditOffsetGet()
val page = groupAuditController.fetchAuditLogs(chatId(), limit = 100, offset = offset).getOrNull().orEmpty()
auditOffsetSet(offset + page.size)
if (!sessionActive(auditOwnerUserId)) {
    return@launch // 未复位 isLoadingMoreAudit = false！
}
```
```kotlin
// GroupLifecycleCoordinator.kt:59-66（前置 fetchChat 检查了 sessionActive(owner)，但此处无检查）
if (rotateSenderKey) {
    try {
        invalidateEpoch(chatId, owner, refreshedChat?.memberRevision?.takeIf { it > 0L })
```
- **问题**：
  1. `GroupAuditLoadController.kt:30` 用 `.getOrNull().orEmpty()` 将网络超时、403 或 500 全部伪装成「空页」，紧接着 `:37` 置 `hasMoreAudit = false`，管理员无法察觉加载失败也无法重试；且 `:32-34` 切号提前返回未复位 `isLoadingMoreAudit`，`:50` 透传原始 `error.message?.take(120)`。
  2. `GroupDetailLoader.load()` 无 `loadJob` 取消或请求序号守卫（快速连续调用会产生乱序覆写）；`:116-121` 用 `runCatching` 包裹 `suspend` 的 `hasLocalSenderKey` 吞掉 `CancellationException`；`:132-134` 切号提前返回未复位 `isLoading`；`:142-154` 在 `updateState` 之外读取 `prevInvite`，可能覆写并发 `loadGroupInvite` 刚写入的邀请数据；`:157` `onFailure` 缺 `sessionActive` 与 `CancellationException` 检查。
  3. `GroupLifecycleCoordinator.kt:60-66` 在 `mutation` 提交后若 `!sessionActive(owner)` 会跳过 `fetchChat`，却依然执行 `invalidateEpoch(chatId, owner, null)`。
- **影响**：群审计翻页遇一次网络抖动就永久「没有更多」；群详情并发刷新丢邀请码或卡在加载圈；切号后误触发 SenderKey epoch 失效。
- **建议修法**：`GroupAuditLoadController` 改用 `fold` 区分失败与空页并保留重试；`GroupDetailLoader` 维护 `loadJob`/请求号，并在 `updateState { current -> ... }` 内读取 `current` 保留邀请字段；`GroupLifecycleCoordinator` 在 `invalidateEpoch` 前补 `sessionActive(owner)` 守卫。

---

### C-14（P1）`InMemoryGroupMembershipStore.clear()` 未重置已派发流，登出/切号后订阅者保留旧账号成员快照

- **位置**：`domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupMembershipStore.kt:65-72`
- **关键代码**：
```kotlin
override fun invalidate(chatId: String) {
    flows[chatId]?.value = null
}

override fun clear() {
    flows.clear()
}
```
- **问题**：`observe(chatId)` 返回并缓存 `MutableStateFlow<GroupMembershipSnapshot?>` 实例。登出或切换账号调用 `clear()` 时，仅清空了内部 `flows` Map，而**未遍历把已有 `MutableStateFlow` 的 `.value` 置为 `null`**。任何已持有并收集旧流引用的协程/ViewModel 会继续保留上一个账号的群成员快照。
- **影响**：账号切换或登出后，群成员视图或安全状态控制器在重新订阅前可能读取或展示旧账号的群成员列表。
- **建议修法**：`clear()` 改为先 `flows.values.forEach { it.value = null }` 再 `flows.clear()`。

---

### C-15（P1）通话出站信令共享单调游标但并发无序发送，乱序到达触发 `CALL_SIGNAL_STALE` / `DROP` 致建联失败

- **位置**：
  - `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallSignalingSender.kt:51-73`
  - `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallSignalingOrderPolicy.kt:11-15`
  - `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallSignalingIngressController.kt:200,246-248`
  - 服务端接线核验：`server/src/main/kotlin/com/maodouchat/server/service/CallSignalValidation.kt:50-68`
- **关键代码**：
```kotlin
// CallSignalingSender.kt:52-69
val ticket = outboundSignalingCursor.next(callId, type) // 调用线程递增全局 seq
scope.launch { // 每条信令启独立协程，无串行队列！
    ...
    val sentByWebSocket = gateway.sendViaWebSocket(..., ticket.epoch, ticket.sequence, ...)
    val needRest = CallReliabilityPolicy.isCriticalSignalingType(normalizedType) || !sentByWebSocket
    if (needRest) { gateway.sendViaRest(..., ticket.epoch, ticket.sequence, ...) }
}
```
```kotlin
// CallSignalingOrderPolicy.kt:11-15（服务端 CallSignalValidation.kt:54 按 (callId, fromUserId) 维系同一水位）
fun admit(incoming: Cursor, lastAccepted: Cursor?): Admit {
    if (incoming.epoch == 0L && incoming.sequence == 0L) return Admit.Accept
    if (lastAccepted == null) return Admit.Accept
    return if (compare(incoming, lastAccepted) < 0) Admit.RejectStale else Admit.Accept
}
```
- **问题**：
  1. `CallSignalingSender` 在调用线程先分配单调递增的 `(epoch, sequence)`，随后每条信令各自 `scope.launch` 并发发送（关键信令 `offer`/`answer` 走 WS + REST，小体量 `ice-candidate` 走 WS-first）。当 `offer`/`answer`（`seq=1`）遇 WS 瞬断回退 REST 时，紧随其后的 `ice-candidate`（`seq=2`）可先经 WS 到达服务端或对端，把水位推高到 `seq=2`；随后晚到几十毫秒的 `offer`/`answer`（`seq=1`）即被服务端以 `409 CALL_SIGNAL_STALE` 拒收、被对端以 `Decision.DROP` 永久丢弃。
  2. 在**群呼（Mesh）**中问题成倍放大：`CallOutgoingCallController.kt:216-234` 同时向最多 5 名成员发 `offer` 与 ICE，所有成员共享同一个 `CallSignalingOutboundCursor`，而服务端 `latestCursor(request.callId, fromUserId)` **未包含 `toUserId` 维度**——成员 B 的 `seq=2` 先到达服务端就会导致成员 A 的 `seq=1` `offer` 直接 `409 CALL_SIGNAL_STALE`！
  3. 另：`CallSignalingSender` 缺少 `ownerUserId` 切号门禁与 `onFailure` 中的 `CancellationException` 重抛。
- **影响**：弱网/WS 重连场景下 1:1 通话接通卡死（`answer` 或关键 ICE 被当旧包丢弃）；3 人及以上群呼并发建边时大概率出现部分成员根本收不到 `offer`。
- **建议修法**：(a) 出站游标按 `(callId, toUserId)` 分配并与服务端水位键 `(callId, fromUserId, toUserId)` 对齐；(b) 对同一目标的出站信令通过单消费者 `Channel` / `Mutex` 串行发包，或将无序 ICE 候选与关键状态信令（`offer`/`answer`/`hang-up`）的顺序水位解耦。

---

### C-16（P1）单聊通话中收到第三方来电 `offer` 被静默丢弃而不回 `busy`

- **位置**：`domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallSignalingAdmissionPolicy.kt:24-40`
- **关键代码**：
```kotlin
if (!CallReliabilityPolicy.shouldAcceptSignal(isGroupCall, expectedContactId, fromUserId)) {
    return Decision.DROP
}
...
if (!CallReliabilityPolicy.shouldAcceptCallId(activeCallId, incomingCallId)) {
    return if (normalized == "offer") Decision.BUSY_REJECT else Decision.DROP
}
```
- **问题**：当用户 A 正在与用户 B 进行 1:1 通话（`isGroupCall = false`, `expectedContactId = "B"`）时，第三方用户 C 发起呼叫（`type = "offer"`, `fromUserId = "C"`）。`shouldAcceptSignal(false, "B", "C")` 返回 `false`，导致 `:26` 直接返回 `Decision.DROP`，根本走不到 `:38-39` 的 `BUSY_REJECT`。
- **影响**：通话中第三方来电时，主叫方（C）收不到「对方忙线」提示，只能持续空响铃 30 秒直到无应答超时。
- **建议修法**：在 `:25-27` 中先规范化 `normalized`，当 `!shouldAcceptSignal(...)` 且 `normalized == "offer"` 且 `fromUserId.isNotBlank()` 时返回 `Decision.BUSY_REJECT`，其余信令类型返回 `Decision.DROP`。

---

### C-17（P1）群呼入口绕过通话功能总开关，且未快照 `callLogOwnerUserId` 导致换号后群呼记录丢失或跨号失守

- **位置**：
  - `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallOutgoingCallController.kt:151-183`
  - `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallSessionResetController.kt:28-35`
  - 接线核验：`app/src/main/java/com/maodouchat/call/CallLogStore.kt:36-41`
- **关键代码**：
```kotlin
// CallOutgoingCallController.kt:151-156（对比 startCall:41-76，缺少 callsEnabled() 与 callTypeEnabled(type) 校验）
fun startGroupCall(chatId: String, memberIds: List<String>, type: CallType) {
    if (currentState().callState != CallState.IDLE) return
    val selfUserId = currentOwnerUserId()
    val remoteMembers = memberIds.filter { it.isNotBlank() && it != selfUserId }.distinct()
    if (remoteMembers.isEmpty()) return
```
```kotlin
// CallSessionResetController.kt:28-35（对比 resetForNewOutgoingCall:24，漏设 callLogOwnerUserId）
fun resetForNewGroupCall(chatId: String, remoteMembers: List<String>, selfUserId: String): Long {
    setEndingCall(false)
    val session = beginCallSession(chatId, false)
    setActiveCallId(newCallId())
    setActiveGroupId(chatId)
    setMeshGroupMemberIds((remoteMembers + selfUserId).sorted())
    return session
}
```
- **问题**：
  1. `startGroupCall` 完全没有检查 `callsEnabled()` 与 `callTypeEnabled(type)`（`voice_call_enabled` / `video_call_enabled`），当运维关闭通话总开关或视频通话开关时，群呼仍可正常发起。
  2. `resetForNewGroupCall` 忘记调用 `setCallLogOwnerUserId(selfUserId)`，且 `CallTeardownController.endCall` 从不清空 `callLogOwnerUserId`：若该 VM 首通电话是群呼，则 `callLogOwnerUserId` 为空、`expectedUserId = null` 绕过切号守卫；若此前账号 A 打过电话、切换到账号 B 后发起群呼，则 `expectedUserId` 仍残留账号 A，被 `CallLogStore.upsert`（`:41`）静默拒绝写入。
- **影响**：紧急 kill-switch 无法阻断群呼；换号后的群呼通话记录被静默丢弃。
- **建议修法**：在 `startGroupCall` 入口补齐与 `startCall` 一致的 `callsEnabled()` / `callTypeEnabled(type)` 守卫；在 `resetForNewGroupCall` 补 `setCallLogOwnerUserId(selfUserId)`，并在 `CallTeardownController.endCall` 末尾复位 `callLogOwnerUserId`。

---

### C-18（P1）`CallIceRecovery` 重试协程使用实时 `activeCallSession()` 而非捕获快照，且 `iceReconnectJob` 存在原生线程竞态

- **位置**：`domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallIceRecovery.kt:23-26,80-96`
- **关键代码**：
```kotlin
private var iceReconnectJob: Job? = null
@Volatile
private var iceRestartAttempts = 0
...
iceReconnectJob = scope.launch {
    delay(ICE_RESTART_INTERVAL_MS)
    if (
        callSessionGate.isCurrent(activeCallSession()) && // 应为 launch 前捕获的 val session！
        currentState().networkReconnecting &&
        currentState().callState != CallState.IDLE &&
        currentState().callState != CallState.DISCONNECTED
    ) {
        onIceConnectionFailed()
    }
}
```
- **问题**：对比同文件 `onIceConnectionChange`（`:61-63` 正确在 `launch` 前捕获 `val session = activeCallSession()`），`onIceConnectionFailed` 在 `delay(5000)` 之后实时求值 `activeCallSession()`，使 `callSessionGate.isCurrent(activeCallSession())` 退化为恒真判断。由于注释 `:24` 已明确 `onIceConnectionFailed` 可由 WebRTC 原生回调线程触发，而非 `@Volatile` 的 `iceReconnectJob` 与主线程 `endCall() -> cancel()` 存在竞态：若 `cancel()` 落在 `if (endingCall()) return` 之后、`iceReconnectJob = scope.launch` 之前，会产生无法取消的孤儿协程，并在 5 秒内新发起的下一通通话上误触发 `onIceConnectionFailed()`。
- **影响**：通话结束与 ICE 失败并发时可能泄漏重试协程，干扰下一通新通话甚至直接挂断。
- **建议修法**：在 `scope.launch` 前捕获 `val session = activeCallSession()` 并在 `delay` 后校验 `callSessionGate.isCurrent(session)`；统一把 `onIceConnectionChange` / `onIceConnectionFailed` 调度到主线程或串行作用域内操作 `iceReconnectJob` 与 `iceRestartAttempts`。

---

### C-19（P2）三处遗漏的 `participants.firstOrNull()` 在当前用户排首位时展示本人姓名

- **位置**：
  - `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatCopyableName.kt:10`
  - `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatSuggestion.kt:8-10`
  - `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/GlobalSearchNamePolicy.kt:16`
  - 接线核验：`ChatListScreenDialogs.kt:124`、`ChatListArchiveSuggestionsCard.kt:74`、`GlobalSearchLocalCluster.kt:202`（三处均传入 Room 原始 `Chat`，参与者含当前用户自身）
- **关键代码**：
```kotlin
// ChatCopyableName.kt:8-11（ChatSuggestion.kt:9、GlobalSearchNamePolicy.kt:16 完全同型）
fun Chat.copyableName(): String =
    groupName?.takeIf { it.isNotBlank() }
        ?: participants.firstOrNull()?.displayName?.takeIf { it.isNotBlank() }
        ?: ""
```
- **问题**：`docs/contacts-audit.md` #6 仅修复了 `ChatListDisplayNamePolicy` 与 `ChatListAvatarPolicy`，遗漏了上述三处同样直接取 `participants.firstOrNull()` 的策略函数。
- **影响**：当当前用户位于单聊 `participants` 列表首位时，「复制会话名称」、归档建议卡片与全局搜索命中行都会显示用户自己的名字而非对方名字。
- **建议修法**：三处均新增 `currentUserId: String` 参数并优先取 `participants.firstOrNull { it.id != currentUserId } ?: participants.firstOrNull()`。

---

### C-20（P2）云端文件夹同步泄露密聊 ID 且无视 `updatedAt`、拖拽索引越界、自定义文件夹角标口径失配

- **位置**：
  - `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatFolderController.kt:42-74`
  - `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatFolderDragPreviewPolicy.kt:9-13`
  - `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListVisibleChats.kt:140-142`
- **关键代码**：
```kotlin
// ChatFolderController.kt:55-64（对比 persistFolders:111-115，未过滤 secretIds，也未比较 updatedAt）
val mapped = remote.folders.map { dto ->
    ChatFolder(id = dto.id, name = dto.name, icon = ..., chatIds = dto.chatIds)
}
```
```kotlin
// ChatFolderDragPreviewPolicy.kt:11
return (fromIndex + delta).coerceIn(0, size - 1) // size <= 0 时抛出 IllegalArgumentException
```
```kotlin
// ChatListVisibleChats.kt:140-142（对比系统文件夹 :111-139）
else -> chats.filter { it.id in folder.chatIds && !it.isSecret && it.id !in secretChatIds }
    .sumOf { it.unreadCount } // 未排除 archived、按消息条数求和、忽略 markedUnread
```
- **问题**：(1) `syncFoldersFromCloud` 直接把远端 `dto.chatIds` 写入本地文件夹，未像 `persistFolders` 那样剥离 `secretIds`，且完全忽略 `updatedAt` 时间戳，本地尚未同步的修改会被旧云端数据无条件覆盖；(2) `ChatFolderDragPreviewPolicy` 在 `size <= 0` 时调用 `coerceIn(0, -1)` 直接抛 `IllegalArgumentException`；(3) 自定义文件夹角标同时包含已归档会话、累加 `unreadCount` 条数且忽略 `markedUnread`，与全部 5 个系统文件夹（排除归档、按未读会话数统计、计入 `markedUnread`）口径不一致。
- **影响**：跨端同步后密聊可能出现在普通自定义文件夹；空列表触发拖拽计算会崩溃；自定义文件夹角标数字与系统文件夹含义分裂。
- **建议修法**：`syncFoldersFromCloud` 过滤 `secretIds` 并按 `updatedAt` 合并；`ChatFolderDragPreviewPolicy` 增加 `if (size <= 0) return 0`；统一自定义文件夹未读角标口径为 `!it.archived && (it.unreadCount > 0 || it.markedUnread)` 的计数。

---

### C-21（P2）会话内搜索构建器遗漏 `MessageType.MARKDOWN`，Markdown 消息无法被搜索

- **位置**：`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatSearchModel.kt:11-18`
- **关键代码**：
```kotlin
fun toChatSearchDocuments(messages: List<Message>): List<ChatSearchDocument> =
    messages.mapNotNull { message ->
        val text = message.parsedContent()
            .takeIf { message.type == MessageType.TEXT }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return@mapNotNull null
```
- **问题**：只保留 `MessageType.TEXT`，将 `MessageType.MARKDOWN`（如 AI 回复、Bot 消息、富文本消息）全部过滤为 `null`。
- **影响**：用户在会话内使用关键词或语义搜索时，所有 Markdown 消息完全不可检索。
- **建议修法**：改为 `message.type == MessageType.TEXT || message.type == MessageType.MARKDOWN`。

---

### C-22（P2）7 处空/纯注释 `catch`、`ChatListMutationCoordinator` 缓存异常未保护与删除未回滚

- **位置**：
  - 空/纯注释 `catch` 7 处（见 §1.2）：`ChatListLocalCleanupCoordinator.kt:78`、`ChatListMutationCoordinator.kt:107`、`ChatListMissedCallCoordinator.kt:117,130`、`ChatListUnreadBatchCoordinator.kt:87`、`SecretChatActivityHeartbeatPolicy.kt:34`、`DefaultContactsRealtimeSyncCoordinator.kt:102`（捕获 `Throwable`）
  - `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListMutationCoordinator.kt:93,165,256`
  - `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatListMissedCallCoordinator.kt:108-121`
- **关键代码**：
```kotlin
// ChatListMutationCoordinator.kt:92-95（:165 updateChatDisappearing 同理无 try/catch）
onSuccess = { confirmed ->
    cacheChats(listOf(confirmed))
```
```kotlin
// ChatListMutationCoordinator.kt:255-258（deleteChat 意外异常未恢复乐观移除的 previous）
} catch (error: Exception) {
    logWarning("deleteChat failed unexpectedly", error)
    showError(deleteFailedMessage())
}
```
- **问题**：(1) 7 处空/纯注释 `catch` 丢失排障信号，其中 `DefaultContactsRealtimeSyncCoordinator.kt:102` 甚至吞掉 `Throwable`（含 OOM 等 `Error`）；(2) `ChatListMutationCoordinator` 中 `:93` 与 `:165` 的 `cacheChats` 缺少 `try/catch`，Room 写失败直接崩溃；(3) `deleteChat` 走 `:255` 意外异常分支时未把已乐观移除的 `previous` 恢复回列表；(4) `ChatListMissedCallCoordinator.removeMissedCallLocally` 删完未接来电后未同步清理通知中心 `missed_$callId` 条目。
- **影响**：本地存储或通知清理故障无任何日志线索；会话设置/阅后即焚保存时本地库报错闪退；删除会话异常后条目从列表消失直到刷新。
- **建议修法**：为 7 处 `catch` 补结构化 warning 日志并将 `DefaultContactsRealtimeSyncCoordinator.kt:102` 缩窄为 `Exception`；保护 `:93,165` 的 `cacheChats`；`:256` 恢复 `previous`；删除未接来电时同步移除通知中心对应项。

---

### C-23（P2）`domain/groups` 多处契约与守卫缺陷：全体禁言硬编码 24h、SenderKey 内部码覆盖文案、加入邀请吞取消、Bot 邀请卡死

- **位置**：
  - `domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupMutationController.kt:217-226` + `DefaultGroupLifecycleService.kt:71-78`
  - `domain/groups/src/main/kotlin/com/maodouchat/domain/groups/SenderKeyMaintenanceController.kt:148-151` + `GroupSenderKeyMaintenanceCoordinator.kt:43,71`
  - `domain/groups/src/main/kotlin/com/maodouchat/domain/groups/JoinGroupInviteUseCase.kt:28-30`
  - `domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupInviteBotController.kt:33-35`
  - `domain/groups/src/main/kotlin/com/maodouchat/domain/groups/ChatBotGroupActionController.kt:72,158-189,248`
- **关键代码**：
```kotlin
// GroupMutationController.kt:217-223 & DefaultGroupLifecycleService.kt:75
fun muteAllMembers(mutedUntil: Long) {
    val muted = mutedUntil > System.currentTimeMillis() // 丢弃传入时长！
    ...
val muteUntil = if (muted) System.currentTimeMillis() + 86400000L else 0L // 写死 24h
```
```kotlin
// SenderKeyMaintenanceController.kt:148-151
message = feedback.detail ?: text(SenderKeyMessage.KEY_REDISTRIBUTE_FAILED),
// feedback.detail 为 "sender_key_coverage_incomplete" / "group_epoch_unknown"，被弹窗脱敏为通用失败，丢失专用文案
```
```kotlin
// JoinGroupInviteUseCase.kt:28-30
val result = runCatching { join(liveAuth, code) } // 吞掉 CancellationException 转为 JoinGroupInviteResult.Failed(UNKNOWN)
```
- **问题**：(1) `muteAllMembers(mutedUntil: Long)` 接收时间戳参数却先转成 `Boolean` 再在 `DefaultGroupLifecycleService` 硬编码 `+ 86400000L`（当前 UI `GroupDetailDialogHost.kt:79-83` 恰好只提供 24h/解除两个按钮故未立刻爆发，但领域 API 契约已失真）；(2) `SenderKeyMaintenanceController.kt:149` 优先使用 `feedback.detail`（来自 `GroupSenderKeyMaintenanceCoordinator.kt:43,71` 的原始内部码 `"sender_key_coverage_incomplete"` / `"group_epoch_unknown"`），被 `GroupDetailDialogs.kt:65` 脱敏成泛化「操作失败」而非专用提示；且 `redistributeSenderKey` 缺 `isUpdating` 重入锁与挂起后 `sessionActive` 守卫；(3) `JoinGroupInviteUseCase.kt:28` 用 `runCatching` 吞掉 `CancellationException`；(4) `GroupInviteBotController.kt:33-35` 切号提前返回未复位 `isInvitingBot = false`；(5) `ChatBotGroupActionController.kt:158-189` 缺少 `sessionActive` 守卫且 `:72,248` 透传原始 `error.message`（`group-members-audit.md` D3 漏网）；(6) `GroupMutationController.uploadGroupAvatar` 缺 `isUploadingAvatar` 重入锁且切号早退卡死 loading。
- **影响**：未来支持自定义全体禁言时长将静默失效；群密钥维护失败用户看不到具体指引；Bot/头像操作切号后按钮卡死。
- **建议修法**：透传 `mutedUntil: Long` 至 `GroupLifecycleService`；`SenderKeyMaintenanceController` 将已知内部码映射到 `SenderKeyMessage` 枚举；上述 `runCatching` 与 loading 标志均补齐取消重抛与 `finally` 复位。

---

### C-24（P2）`domain/contacts` 好友申请内存缓存跨号泄露、`MyQrCodeLoadPolicy` 布尔写反、群邀请按钮卡死与实时流缺取消管理

- **位置**：
  - `domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/DefaultFriendRequestUseCase.kt:32-33`
  - `domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/MyQrCodeLoadPolicy.kt:17-19`
  - `domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/ContactsGroupInviteController.kt:61-71`
  - `domain/contacts/src/main/kotlin/com/maodouchat/domain/contacts/ContactsRealtimeController.kt:30-49`
- **关键代码**：
```kotlin
// DefaultFriendRequestUseCase.kt:32-33
private val settledRequests = ConcurrentHashMap<String, String>()
private val cachedRequests = ConcurrentHashMap<String, FriendRequestItem>() // 无 ownerUserId 维度、无 clear()、无上限
```
```kotlin
// MyQrCodeLoadPolicy.kt:17-19
if (token.isBlank() && userId.isBlank()) { // 应为 ||；token 非空但 userId 为空时会生成非法 "maodouchat:user:"
    return MyQrCodeDecision.Reject(RejectReason.NO_SESSION)
}
```
```kotlin
// ContactsGroupInviteController.kt:63-70
updateState { it.copy(isGroupInviteBusy = true, errorMessage = null, infoMessage = null) }
...
if (!sessionMayContinue(ownerUserId)) return@launch // 未复位 isGroupInviteBusy = false
```
- **问题**：(1) `DefaultFriendRequestUseCase` 的 `settledRequests` / `cachedRequests` 无账号隔离也无清理与上限；(2) `MyQrCodeLoadPolicy.kt:17` 误用 `&&`，当 `token` 非空但 `userId` 为空时放行生成 `targetUserId = ""` 的无效二维码；(3) `ContactsGroupInviteController.kt:70` 切号提前返回卡死 `isGroupInviteBusy = true`；(4) `ContactsRealtimeController.start()` 不保存 `Job`（重复调用叠加收集器）且 `syncEvents.collect` 内调用 `loadFriends` 无 `try/catch`。
- **影响**：切号后内存残留旧账号好友申请记录；会话不完整时展示无效二维码；群邀请操作切号卡死；联系人实时同步异常后静默失效。
- **建议修法**：缓存按 `ownerUserId` 分区或提供 `clear()` 绑定登出事件；`MyQrCodeLoadPolicy` 改为 `token.isBlank() || (userId.isBlank() && live?.id.isNullOrBlank())`；`ContactsGroupInviteController` 用 `finally` 复位 busy；`ContactsRealtimeController` 记录并取消前次 `Job`、内部加异常捕获。

---

### C-25（P2）`domain/calls` 原生异常直出 UI、轮询并发来电覆写 pending、群呼初始化态不落幕、`DirectChatRequestHandler` 错放

- **位置**：
  - `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallErrorReason.kt:20-23` + `WebRTCSignalingMapping.kt:79`（接线核验：`CallScreen.kt:195` 未使用 `sanitizeDisplayedCopy`）
  - `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/PolledIncomingBatchPolicy.kt:61-71`（接线核验：`IncomingCallWatcher.kt:298-319`）
  - `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/CallOutgoingCallController.kt:215-232`
  - `domain/calls/src/main/kotlin/com/maodouchat/domain/calls/DirectChatRequestHandler.kt:12-33`
- **关键代码**：
```kotlin
// CallErrorReason.kt:20-23
} else if (error is SignalingException) {
    CallErrorText.Res(CallErrorMessage.NETWORK_ERROR)
} else if (error.message != null) {
    CallErrorText.Literal(error.message!!) // OkHttp/DNS/TLS 英文栈信息直接显示到 CallScreen
```
```kotlin
// PolledIncomingBatchPolicy.kt:61-71
val alreadyHandled = existingPending != null && (
    (primary.callId.isNotBlank() && existingPending.callId == primary.callId) || ...
)
return PolledIncomingBatchDecision(..., primary = primary, shouldNavigate = !alreadyHandled, ...)
// 当 existingPending 是另一通正在响铃的来电 A 时，alreadyHandled=false，直接覆写为来电 B 而不是对 B 回 busy！
```
- **问题**：
  1. `WebRTCSignalingMapping.kt:79` 仅在 `err.kind == ApiFailureKind.HTTP` 时包装为 `SignalingException`，网络/超时类 `ApiException` 及底层 `IOException` 落入 `CallErrorReason.kt:21` 返回 `Literal(error.message!!)`，且 `CallScreen` 未经 `UserFacingErrorPolicy.sanitizeDisplayedCopy` 直接显示给用户（`CallOutgoingCallController.kt:145,241`、`CallIncomingCallController.kt:184`、`CallSignalingIngressController.kt:400` 同理直接插值 `e.message`）。
  2. `PolledIncomingBatchPolicy.decide` 当 `existingPending` 存在且属于**另一通不同 `callId` 的响铃来电**时，`alreadyHandled` 为 `false`，仍返回 `shouldNavigate = true`，`IncomingCallWatcher.kt:310-319` 会直接用新来电覆写旧来电而不是回 `busy`。
  3. `CallOutgoingCallController.startGroupCall`（`:215-232`）的 `firstOfferSent` 在 WebRTC 多对端回调线程被无同步读写，且首条 offer 发出后未置 `isInitializing = false`（对比 `startCall:135`），呼叫方一直停在「初始化中」直到有成员应答或接通。
  4. `DirectChatRequestHandler`（扫一扫建单聊）与通话无关却寄居于 `domain/calls`，且 `onFailure`（`:28-31`）缺 `CancellationException` 重抛与 `session.mayContinue(ownerUserId)` 复检，还透传原始 `error.message`。
- **影响**：弱网/DNS 故障时通话界面出现英文技术异常栈；同时收到两通来电时轮询会顶掉当前响铃来电；群呼拨出界面加载态不消退；扫一扫建聊在切号失败时误报错误。
- **建议修法**：`CallErrorReason` 对非白名单异常一律回落 `NETWORK_ERROR`（并在 `CallScreen` 补 `sanitizeDisplayedCopy`）；`PolledIncomingBatchPolicy` 当 `existingPending != null` 且非同一通来电时将全部新 `offers` 归入 `busyReplies` 且 `shouldNavigate = false`；群呼 `firstOfferSent` 改用 `AtomicBoolean` 并清 `isInitializing = false`；迁移 `DirectChatRequestHandler` 至 `domain/conversation` 并补取消与切号守卫。

---

## 4. 疑似清单（需运行/真机验证）

| 编号 | 位置 | 疑似现象 | 验证手段 |
|---|---|---|---|
| S-01 | `domain/calls/.../CallSignalingIngressController.kt:287-334` | 对端在来电振铃期挂断时，`handleSignalingMessage` 立即 `scope.launch { recordMissedCall(...) }` 紧接着同步调用 `endCall(false, null)`；若 `CallScreen` 监听到 `DISCONNECTED` 后立即退栈销毁 `CallViewModel`，`viewModelScope` 被取消可能中断 `recordMissedCall` 落库。 | 真机/仪器测试：开启来电响铃页，主叫立即取消，在 `MissedCallRecorder.recordRingTimeout` 注入 300ms 延迟，检查 Room `missed_calls` 是否丢行。 |
| S-02 | `domain/calls/.../CallSessionMachine.kt:5,35` & `CallGroupMesh.kt:47-48` | `CallSessionMachine.current` 非 `@Volatile`/无锁，同时被 WebRTC 原生线程（`CallIceRecovery.onIceConnectionChange`）和主线程读写；`CallGroupMesh` 的两个 `mutableMapOf<String, Job>()` 若被非主线程调用 `scheduleGroupPeerTimeout`/`cancelAllGroupJobs` 会触发并发修改异常。 | 压测：在弱网高频 ICE 震荡 + 快速反复挂断/重呼下开启 StrictMode 与多线程单测，观察是否出现 `ConcurrentModificationException` 或状态机非法跃迁。 |
| S-03 | `domain/calls/.../CallIncomingCallController.kt:121` + `CallSignalingIngressController.kt:312-316` | 用户已点「接听」但仍在慢网下载 WebRTC `.so` 时，UI `callState` 保持 `RINGING`（`isInitializing = true`），若此时主叫取消，会按 `RINGING` 记为「未接来电」而非已接通中断。 | 限速模拟首次接听下载 `.so`（>5s），期间主叫挂断，核对通话记录与未接角标是否符合产品预期。 |
| S-04 | `domain/calls/.../CallLogWriter.kt:40-48` | 呼出群呼写入 `CallLogEntry.peerId = chatId`（群 ID），而呼入群呼写入 `peerId = initiatorUserId`（发起人用户 ID），在 `CallHistoryScreen` 点击回拨可能行为不一致。 | 真机：发起并接听一次群呼后，分别在主叫端与被叫端进入通话记录页点击该条记录回拨，验证跳转目标。 |
| S-05 | `domain/groups/.../GroupPlayUiStateModels.kt:56` | `data class GroupPollUiState` 内嵌可变集合 `val options: MutableList<String>`，若 UI 层原地 `add/remove` 而非 `toMutableList()` 拷贝，会导致 `StateFlow` 相等性判定失效（Compose 不重组）。 | 审查 `GroupPollScreen` 全部选项增删操作并在真机连续新增/编辑/删除投票选项验证重组。 |
| S-06 | `domain/conversation/.../ChatReadReceiptCoordinator.kt:53-96,125-143` | `loadCount` 无 `try/catch`（异常上抛风险），`loadDetails` 无前次 `Job` 取消（连续点击两条消息的已读详情可能乱序覆写），且均缺挂起后 `currentUserId() == ownerUserId` 检查。 | 弱网下快速切换两条消息的已读详情弹窗，抓包延迟先发请求，观察弹窗成员列表是否错乱。 |
| S-07 | `domain/conversation/.../ChatListTimeFormat.kt:9-16` & `domain/calls/.../CallHistoryTime.kt:36-41` | `ThreadLocal<SimpleDateFormat>` 缓存首次构造时的默认 `TimeZone`（`ChatListTimeFormat` 还缓存了 `Locale`），运行中系统切换时区或语言后时间显示滞后直到重启进程。 | 真机切系统时区（如 UTC+8 → UTC+0）不杀进程返回会话列表/通话记录页，核对时间戳是否更新。 |
| S-08 | `domain/groups/.../GroupPlayErrorPolicy.kt:10` | `substringAfter(':')` 在原始错误不含 `"HTTP xxx: "` 前缀、而是裸 JSON `{"error":"..."}` 时会把文本截断成 `"..."}"`。 | 核对 `GroupPollScreen` 实际接收到的 `ApiException.message` 格式并模拟非 HTTP 包装错误。 |
| S-09 | `domain/conversation/.../SecretChatDisplayPolicy.kt:13-14` | 领域层直接硬编码中文 `"密聊"`，在英文系统语言环境下密聊会话标题可能不随 Locale 切换。 | 切系统语言为 English，进入密聊会话列表核对标题显示。 |

---

## 5. 取舍清单（有意为之，不列为缺陷）

1. **`domain/contacts/QrPayloadParser.kt:81,84,106,109` 限制 `deviceId in 1..255`**：已核查服务端全仓（`DeviceRegistryQueries.kt:45`、`SignalKeyDeviceRoutes.kt:35`、`MessagingV2SendRoutes.kt:195` 等），服务端本身严格约定设备 ID 范围为 `1..255`，客户端完全一致，属有意约束。
2. **`domain/contacts/UsernamePolicy.kt:19,25` 使用 `ch.isLetterOrDigit()`**：已核查 `server/src/main/kotlin/com/maodouchat/server/service/ProfileService.kt:66`，服务端同样采用 `it.isLetterOrDigit() || it == '_' || it == '-'`，两端一致，非契约偏差。
3. **3 处 `!!`（`ChatListLocalProjectionCoordinator.kt:215`、`ChatGroupSecurityStateController.kt:37`、`CallErrorReason.kt:22`）**：均有紧邻非空守卫，不会触发 NPE；仅作为风格清理建议（`CallErrorReason` 的原始文案泄漏已独立归入 C-25）。
4. **`CallTeardownController.endCall` 末尾不复位 `endingCall` 标志**：`endingCall = true` 刻意保持至下一次 `resetForNew*Call` 时清零，以保证 `DISCONNECTED` 期间的重复 `endCall()` / `onCleared()` 调用严格幂等。
5. **`GroupCallCapabilities`（`MAX_MESH_MEMBERS = 6`，`SFU/SCREEN_SHARE/CALL_RECORDING = false`）**：显式声明能力上限与未实现开关，避免 UI 伪装能力，符合 P03 要求。
6. **四模块零 Android/Room 依赖的端口回调模式**：虽带来较长的构造参数列表（如 `CallTeardownController` 35 个构造参数），但换来了纯 JVM 单元测试与无跨 domain 循环依赖的清晰边界，属当前重构阶段的理性取舍。

---

## 6. 与 `docs/full-project-refactor-checklist.md` 相关条目的对照

| 清单条目 | 清单当前状态 | S2 审计实测结论 | 缺口 / 未闭环点 |
|---|---|---|---|
| **A02** `domain/conversation` 分包落位 | `[x]` | **未彻底闭环** | 190 个文件仍单层平铺，且混入 ~45+ 个跨界文件（`Explore*`、`PublishPost*`、`Push*`、`Notification*`、`GlobalSearch*`、`Widget*`）；同时 `DirectChatRequestHandler` 错落在 `domain/calls`。 |
| **A03** `domain/groups` 分包落位 | `[x]` | **基本达标，但内聚失衡** | 边界清晰（零 Android/跨 domain 依赖），但 14 个 `GroupPlay*` 文件占全模块 54% 行数（>4,700 行），与群治理/加密混居单包。 |
| **A04** `domain/contacts` 分包落位 | `[x]` | **依赖达标，切号门禁未闭环** | 依赖干净，但 3 个核心用例/协调器的 `BackgroundSessionGate.mayContinue` 传参退化为恒真（C-01），`ContactsLoadController` 守卫反向（C-11），`DefaultFriendRequestUseCase` 内存缓存未按账号隔离（C-24）。 |
| **A05** `domain/calls` 分包落位 | `[x]` | **依赖达标，安全/信令边界有漏洞** | `DirectChatRequestHandler` 错放（C-25）；`WebRtcNativeDownloadPolicy.isOriginTrusted` 存在 URL 权威段绕过（C-04）。 |
| **M01–M05** 会话/未读/密聊/文件夹一致性 | `[x]` | **多处未闭环** | 密聊搜索泄露正文/草稿/身份（C-02）；创建密聊漏切号守卫（C-05）；多端取消标未读死锁与批量已读不同步服务端（C-06）；自定义文件夹角标与云端同步未过滤密聊（C-20）；搜索漏 Markdown（C-21）。 |
| **M06–M08** 联系人/好友/在线状态一致性 | `[x]` | **未闭环** | `UserMergePolicy` 在线态单向棘轮（C-12）；`ChatListRemoteMergePolicy` 丢弃 `lastSeen`（C-12）；3 处残余 `participants.firstOrNull()`（C-19）；切号守卫失效（C-01、C-11）。 |
| **M09–M11** 群成员/审计/SenderKey 一致性 | `[x]` | **未闭环** | 群审计失败静默吞为空页（C-13）；`GroupDetailLoader` 无并发取消（C-13）；`InMemoryGroupMembershipStore.clear()` 不清旧流（C-14）；`GroupLifecycleCoordinator` 切号后仍失效 epoch（C-13）；`GroupDetailRealtimeObserver` 缺异常隔离（C-07）。 |
| **P01** 性能与主线程 IO 治理 | `[x]` | **未闭环** | `ChatListLocalProjectionCoordinator.refreshScheduledCounts` 在主线程同步触发 `AndroidConversationScheduleBackend` 的 `runBlocking` SQLite 查询，且 `observeReceipts` 存在每次 `chatsFlow` 变更的 N+1 Room 查询（C-09）。 |
| **P03** 通话可靠性（有序游标/幂等/群 Mesh/开关） | `[x]` | **未闭环** | 有序游标 + 无序并发发包反而导致弱网及群呼下合法 `offer`/`answer` 被 `409 CALL_SIGNAL_STALE` 丢弃（C-15）；单聊中第三方来电不回 `busy`（C-16）；群呼绕过 `callsEnabled`/`callTypeEnabled` 且丢 `callLogOwnerUserId`（C-17）；`CallIceRecovery` 重试门禁永真（C-18）；轮询并发来电覆写 pending（C-25）。 |
| **U05–U07** 状态机/群玩法收敛/错误文案统一 | `[x]` | **未闭环** | `GroupPlay*` 仍存 4,700+ 行多层转发与 `MutableList` 状态（S-05）；`CallScreen` 未脱敏展示原生异常（C-25）；`SenderKeyMaintenanceController` 把内部码塞入 `message`（C-23）；`ChatModerationController` 透传原始错误（C-10）。 |

---

## 7. 这个模块最该先修的 3 件事

1. **封堵账号切换与安全隐私红线（C-01 + C-02 + C-04 + C-05）**：
   - 把 `domain/contacts` 三处 `mayContinue(owner, token, owner)` 收窄为实时读取 `CurrentSession` 的单参门禁并补齐挂起后复检；
   - 修复 `ChatListVisibleChats` 密聊搜索泄露与 `ChatListMutationCoordinator` 建密聊切号守卫；
   - 将 `WebRtcNativeDownloadPolicy.isOriginTrusted` 改为基于 `java.net.URI` 的严格主机/userinfo 校验。
2. **止住直接崩溃与主线程/实时断流（C-03 + C-07 + C-09 + C-10）**：
   - 修复 `ChatListLoadCoordinator.kt:242` 过期请求 `throw error` 闪退；
   - 给 `ChatListRealtimeCoordinator` 与 `GroupDetailRealtimeObserver` 的 `collect` 体补 `try/catch` 隔离单条事件异常；
   - 把 `ChatListLocalProjectionCoordinator.refreshScheduledCounts` 改为挂起 IO 查询并消除 `observeReceipts` 的 N+1 查询；统一用 `finally` 复位 ChatDetail/Contacts/Groups 的 loading 状态。
3. **理顺通话信令顺序与来电准入契约（C-15 + C-16 + C-17 + C-18）**：
   - 将通话信令水位与出站游标按 `(callId, fromUserId, toUserId)` 隔离并串行化关键信令发送（避免 `CALL_SIGNAL_STALE` 杀掉群呼与弱网建联）；
   - 修复单聊中第三方 `offer` 回 `BUSY_REJECT`、轮询并发来电回 `busy`；
   - 给 `startGroupCall` 补齐 `callsEnabled`/`callTypeEnabled` 开关与 `callLogOwnerUserId` 快照，修复 `CallIceRecovery` 捕获 `session` 快照。

---

## 8. 没读到的部分

本次通读完整覆盖了范围要求的 4 个模块 `src/main` 全部 408 个 Kotlin 文件，但以下关联范围**未逐文件通读**（仅做局部定向核验或完全未读），不能推断其无缺陷：

1. **四模块的单元测试代码（`src/test`）**：`domain/conversation/src/test`、`domain/groups/src/test`、`domain/contacts/src/test`、`domain/calls/src/test` 全部未读，未评估现有单测覆盖率与断言强度。
2. **`app/` 层的完整 UI / ViewModel / Repository / Service 实现**：仅定向只读核验了与候选缺陷直接相关的 ~20 个接线点（如 `ChatRepository`、`UserRepository`、`BackgroundSessionGate`、`AndroidContactUseCasesWiring`、`ContactsRealtimeSyncGateways`、`AndroidConversationScheduleBackend`、`GroupDetailViewModel`、`GroupDetailDialogHost`、`GroupDetailDialogs`、`CallViewModel`、`CallLogStore`、`IncomingCallWatcher`、`WebRtcNativeLibraryLoader`、`SocialNotificationService`、`NotificationCenterEffects` 等），其余 `app/` 文件未通读。
3. **`server/` 层的完整路由与服务实现**：仅定向核验了 `CallSignalValidation.kt`、`ProfileService.kt`、设备 ID 范围校验与 `markedUnread` 落库位置；群成员/好友申请/会话设置/WebRTC 信令的其余服务端逻辑未通读。
4. **`core/` 模块（`:core:model`、`:core:session`、`:core:realtime`）及其他 `domain/` 模块**：除定向查阅 `AppLinkSanitizers.kt:54` 外均未通读（`:domain:messaging` 归属切片 S1）。
5. **动态行为与真机表现**：按只读审计要求未运行模拟器、仪器测试或真机压测，涉及多线程时序、Compose 重组及系统时区/语言切换的问题均列于 §4 疑似清单。
