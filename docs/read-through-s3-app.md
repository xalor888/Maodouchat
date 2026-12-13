# Maodouchat App 非 UI 层只读通读审计报告（切片 S3）

> **审计性质**：只读通读，未修改任何生产代码、测试或构建文件；仅新增本审计报告。  
> **审计基线**：分支 `xalor888/md-read-s3`，基于 `origin/main` commit `0f59d95e4`。  
> **审计范围**：`app/src/main/**` 中排除 `com/maodouchat/ui/**` 的全部 Kotlin 生产代码（实测 **472 个 `.kt` 文件 / 49,409 行**，其中 `com/maodouchat/**` 业务非 UI **468 个文件 / 45,769 行**，`androidx/compose/material/icons/**` 自动生成矢量图标 **4 个文件 / 3,640 行**；若排除 `navigation/` 9 文件 / 711 行则为 **463 个文件 / 48,701 行**，与任务书基数口径吻合），并核查 `app/src/main/AndroidManifest.xml`（257 行）及按需核对 `domain/`、`core/`、`server/`、`ui/navigation/` 的跨模块接线点。  
> **去重声明**：已先核读 `docs/full-project-refactor-checklist.md`（A01–A05、P03、P05–P09、Q01–Q06）、`docs/notif-push-audit.md`、`docs/notif-search-media-audit.md`、`docs/groupplay-ai-audit.md`、`docs/app-update-release.md`、`docs/chatdetail-audit.md`、`docs/defects-audit.md`、`docs/error-copy-sweep.md` 及 `origin/xalor888/md-read-s1:docs/read-through-s1-messaging.md`（S1 已确认的 25 条缺陷不重复列报，仅在下文核查 app 侧接线是否放大或缓解）。

---

## 1. 已有线索核实与全模块度量

### 1.1 实测命令与基础体量

```bash
# 1) 文件与行数统计（含/不含 androidx 图标包）
find app/src/main -name '*.kt' ! -path '*/com/maodouchat/ui/*' | wc -l
# => 472
find app/src/main -name '*.kt' ! -path '*/com/maodouchat/ui/*' -print0 | xargs -0 wc -l | tail -n 1
# => 49409 total
find app/src/main -name '*.kt' ! -path '*/com/maodouchat/*' -exec wc -l {} +
# => 4 files, 3640 total (androidx/compose/material/icons/**)

# 2) 非空断言 (!!)、空 catch、runBlocking、Thread.sleep、GlobalScope、allowMainThreadQueries 统计
# 经 Python AST/词法剥离注释与字符串字面量扫描 app/src/main/**/*.kt（全量 1008 文件 / 135,942 行）
```

| 线索 / 指标 | 实测结果 | 详细核实结论 |
| --- | --- | --- |
| `app/src/main` 非 UI 生产代码规模 | **472 文件 / 49,409 行**（`com/maodouchat/**` 业务非 UI **468 文件 / 45,769 行**） | 另有 4 文件（3,640 行）为 `androidx/compose/material/icons/**` 图标定义；`navigation/` 占 9 文件 / 711 行（不含 `navigation/` 与任务书 463 文件估算一致）。本报告覆盖全部 `com/maodouchat/**` 非 UI（含 `navigation/`）。 |
| `!!` 非空断言（线索：app 178 / 全仓 209） | `app/src/main` 实测 **178 处**（176 行）：非 UI **171 处**、UI **7 处** | **关键澄清**：非 UI 的 171 处中 **164 处（92.1%）**位于 4 个自动生成的 `androidx/compose/material/icons/**` 图标文件（标准 `if (_icon != null) return _icon!!` 样板）。真实 `com/maodouchat/**` 非 UI 业务代码仅 **7 处**：`AiTaskReminderSchedule.kt:39`、`AttachmentDownloadCoordinator.kt:39`、`SignalSessionManager.kt:41`、`MediaUploadApiClient.kt:190`、`PushKeepAliveService.kt:110`、`OnDemandStickerStore.kt:200`、`LinkPreviewRepository.kt:69`，经逐行核对均有紧邻前置守卫或非空 `ConcurrentHashMap.compute` 保障（归入 §5 取舍清单）。 |
| 空 `catch` 块与线索逐行核实 | `com/maodouchat/**` 非 UI 共 **378 处 `catch`**、**393 处 `runCatching`**，其中纯空/仅注释 `catch` **22 处** | 1) **`VoicePlayer.kt:242/257/261/396`**：确为 4 处真为空块 `catch (_: Exception) {}`，均在非 `suspend` 同步音频路由/释放方法中，**不吞 `CancellationException`**（`:238-243` 内层已有 `runCatching`，外层 `try/catch` 为冗余死代码）。<br>2) **`RealtimePublisher.kt:169/192/228`、`LocalRealtimeBus.kt:30`**：经 `find` 定位均位于 **`server/src/main/kotlin/com/maodouchat/server/plugins/`**（不在 S3 `app` 范围）；核对源码确为空 `catch (_: Exception) {}`，但四处前面均已显式 `catch (e: CancellationException) { throw e }`，**未吞取消异常**。<br>3) 新检出 **8 个文件**存在 `suspend fun` 内 `catch (Exception/Throwable)` 且全文件零 `CancellationException` 重抛（见 C-07、C-10、C-11、C-19、C-22）。 |
| `runBlocking` / `Thread.sleep` / `GlobalScope` / `allowMainThreadQueries` | `runBlocking` **19 处**（8 文件）；`Thread.sleep` **1 处**；`GlobalScope` **0 处**；`allowMainThreadQueries` **0 处** | `Thread.sleep` 在 `TokenManager.kt:112`（主线程冷启动读取失败时最坏阻塞 600ms，见 C-24）；`runBlocking` 热点包括 `MaodouchatApp.kt:503`（`@Synchronized` 锁内 `runBlocking`，见 S-01）、`LocalAiRoomAccess.kt:21`（主线程落盘 AI 会话，见 C-23）、`NotificationCenterRepository.kt:113,337`、`AndroidConversationScheduleBackend.kt:31`（S1 C-12 已报）、`SecretChatSession.kt:26`、`SecretSessionTtl.kt:49`、`MediaCache.kt:280`。 |
| S1 已确认 25 条缺陷的 app 侧接线复核 | **C-07 被 app 侧放大；C-12/C-13/C-08 均在 app 侧得到确认，无额外缓解** | - **S1 C-07**：`OutboxFailureClassification.kt:29-34` 将 `OutboxFailurePolicy.isPermanentFailure` 置于 `isTransientFailure` 之前，且 `MessagingV2OutboxCoordinator.kt:160` 用 `(error as? ApiException)?.serverCode` 未解包嵌套 `cause`，进一步削弱了 `OutboxGiveUpPolicy` 的豁免保护（见 C-06）。<br>- **S1 C-08**：`MaodouchatApp.kt:187-205` 计算属性 `get()` 每次新建 `DefaultConversationCommandFacade`/`QuickReplyUseCase` 且 `AgentMessagingSendTools.kt:38` 同样绕过门面（见 C-23）。<br>- **S1 C-13**：`SignalDeviceIdCoordinator.kt:136-154` 在第 2 次尝试前已通过 `switchLocalDeviceIdForRecovery` 覆写持久化 `localDeviceId` 与迁移标记，app 侧无额外缓解。 |

---

## 2. 模块结构与依赖关系

### 2.1 子包体量分布（`app/src/main` 非 UI，按行数降序）

| 子包 | 文件数 | 行数 | 核心职责 |
| --- | ---: | ---: | --- |
| `data/` | 110 | 7,649 | `AppDatabase`（SQLCipher v42，27 张表）、`DatabaseLifecycle`、5 份分段迁移、23 个 DAO、27 个 Entity、38 个本地/网络仓库（含独立库 `ai_enhance.db`） |
| `crypto/` | 25 | 4,580 | `SignalProtocol` 薄门面、`PersistentSignalProtocolStore`、`SignalAccountBootstrapper`、`SignalDeviceIdCoordinator`、`SignalSessionManager`、`SignalGroupCipher`、`SenderKeyRetryManager` / `Worker` |
| `util/` | 51 | 4,411 | `MediaCache`、`VoicePlayer`、`VoiceRecorder`、`LinkPreviewRepository`、`ClientPrefsSync`、`ScheduledMessageWorker`、`MessageReminderWorker`、`RuntimeFlags` 及 20+ 偏好存储 |
| `network/` | 30 | 4,234 | `ApiService`（401 刷新/流式传输）、`TokenManager`（EncryptedSharedPreferences）、`HttpClients`、`WebSocketClient`/`WebSocketTransport`、`ApiConfig`、`ServerIdentity`、20 个分域 API Client |
| `ai/` | 82 | 3,907 | `MaodouAgentService`、`LocalAiGateway`/`LocalAiTextTasks`/`LocalAiFileTasks`、`LocalAiProviderStore`、`AgentToolHost`（20+ 工具）、`ImageOcrAutoIndexer`、`AiTaskReminderWorker`/`TimeChangeReceiver` |
| `androidx/compose/material/icons/**` | 4 | 3,640 | 离线抽离的 Material Icons 矢量定义（非业务代码，占 app `!!` 164/178） |
| `security/` | 31 | 3,203 | `SecureSessionManager`、`DefaultSecretConversationController`、`AppLockManager`、`FakeChatManager`、`WindowPrivacyController`、`DisappearingMessageDestructionWorker`、`SecretSurfaceWatchdogWorker`、以及未接入生产的 P05 协调器簇 |
| `messaging/v2/` | 17 | 2,183 | `MessagingV2Runtime`、`MessagingV2Outbox`/`Coordinator`/`TerminalStore`、`MessagingV2InboxSynchronizer`、`SignalMessagingV2Adapter`、`MessagingV2TimelineProjector`、`MessageEventProjector`、`MessageReceiptProjector`、`MessagingV2ArrivalNotifier` |
| `attachment/` | 18 | 2,067 | `AttachmentTransferCoordinator`/`Worker`/`UseCase`/`Finalizer`、`AttachmentDownloadCoordinator`、`AttachmentPreparationService`、`RoomTransferRepository` |
| `notification/` | 11 | 1,876 | `NotificationInfrastructure`、`MessageNotificationService`、`CallNotificationService`、`SocialNotificationService`、`ReminderNotificationService`、`NotificationIntentConsumer`、`NotificationPreferences` |
| `webrtc/` | 6 | 1,841 | `WebRTCManager`（1,190 行，直连 + 群 Mesh）、`CallAudioController`、`WebRTCSignaling`、`WebRTCRendererController`、`WebRTCConnectionStats`、`WebRTCIcePolicy` |
| 根包 (`MaodouchatApp` / `MainActivity`) | 2 | 1,181 | 全局依赖装配/后台协程/DB 重建宿主（684 行）与唯一 Activity 宿主（497 行） |
| `call/` + `service/` + `telecom/` | 12 | 1,571 | `IncomingCallWatcher`、`CallSystemIntegration`、`CallMediaBridge`、`WebRtcNativeLibraryLoader`、`CallForegroundService`、`MaodouchatConnectionService`、`TelecomHelper` |
| `explore/` + `widget/` + `navigation/` + `push/` + `settings/` + `quickreply/` + `update/` + 其余小包 | 73 | 5,204 | 发现仓库/用例、桌面小组件、路由定义与深链打开器、前台保活服务与 `:pushdaemon`、版本化设置仓库、快捷回复 Receiver/用例、官服 APK 更新安装器、定时后端、各屏幕端口袋 |

### 2.2 结构性债务观察

1. **进程单例与 DB 重建生命周期撕裂**：`MaodouchatApp` 同时混用 `@Volatile + synchronized` 可重置字段（`_database`/`_messagingV2Runtime`/`_senderKeyRetryManager`）与不可重置 `by lazy` 字段（`notificationCenter`/`userRepository`/`chatRepository`/`groupMembershipStore`），且外部静态 `object` 单例（`MaodouAgentService`、`NotificationCenterRepository`）独立持有旧 DB 引用或旧账号内存状态，在账号切换/删库重建时整体脱节（见 C-02、C-03、C-04）。
2. **多进程边界未设防**：`AndroidManifest.xml:243` 将 `PushDaemonService` 声明在 `android:process=":pushdaemon"`，但 `MaodouchatApp.onCreate()` 未做进程名判断，导致辅助进程启动全套主进程存储/加密/实时栈（见 C-01）。
3. **新旧两套抽象并存（重构半收口）**：`core/session` 的 `TokenRefreshSingleFlight`、`security/pin/DefaultPinLockRepository`、`security/device/DeviceRevocationCoordinator`、`security/totp/TotpCoordinator` 等清单已勾 `[x]` 的新组件在生产代码 **0 调用**，线上仍跑旧路径或 `MaodouchatApp` 手写实现。

---

## 3. 确证缺陷清单

> 以下 24 条均为**静态代码即可直接证明**的确证缺陷（**P0 8 条、P1 13 条、P2 3 条**），已排除 S1 已报缺陷及历史文档已修复项。

### 3.1 进程生命周期、多进程隔离与账号切换/登出清理

#### C-01 [P0] `:pushdaemon` 独立进程触发全量 `MaodouchatApp.onCreate()`：双进程并发操作 SQLCipher 与 Signal Double Ratchet，且 `suppressResurrection` 跨进程恒失效
- **位置**：
  - `app/src/main/AndroidManifest.xml:240-243`
  - `app/src/main/java/com/maodouchat/MaodouchatApp.kt:245-359`
  - `app/src/main/java/com/maodouchat/push/PushDaemonService.kt:17-27`
- **代码证据**：
  ```xml
  <!-- AndroidManifest.xml:240-243 -->
  <service
      android:name=".push.PushDaemonService"
      android:exported="false"
      android:process=":pushdaemon" />
  ```
  ```kotlin
  // MaodouchatApp.kt:245-300（无进程名守卫）
  override fun onCreate() {
      super.onCreate()
      ...
      WebSocketClient.install(realtimeConnectionManager)
      webSocketEventBridge.start(WebSocketClient.events, applicationScope)
      ...
      applicationScope.launch {
          database
          signalProtocol
          messagingV2Runtime.start()
  ```
  ```kotlin
  // PushDaemonService.kt:19-25（运行在 :pushdaemon 进程）
  val hasToken = !com.maodouchat.network.TokenManager.getInstance(this).getToken().isNullOrBlank()
  if (PushKeepAlive.suppressResurrection || ...) { ... }
  ```
- **问题**：
  1. Android 在拉起 `android:process=":pushdaemon"` 的 `PushDaemonService` 时会先在 `:pushdaemon` 进程实例化 `MaodouchatApp` 并执行完整 `onCreate()`。`MaodouchatApp.onCreate()` **未检查当前进程是否为主进程**，会在 `:pushdaemon` 进程同时打开同一 `maodouchat.db` SQLCipher 文件、加载第二份内存态 `PersistentSignalProtocolStore`、启动第二套 `MessagingV2Runtime`（拉取并解密 V2 inbox、刷写 outbox）、连接第二条 WebSocket、执行 `SenderKeyRetryManager`/`ImageOcrAutoIndexer`/`ClientPrefsSync`/`MediaCache.cleanup`。
  2. `PushKeepAlive.suppressResurrection`（`PushKeepAlive.kt:22`）是进程内 `@Volatile Boolean`，在 `:pushdaemon` 进程恒为 `false`；同时 `PushKeepAliveModeStore` 使用非多进程安全的 `SharedPreferences`。
- **影响**：主进程与 `:pushdaemon` 并发推进 Signal Double Ratchet 与 SQLCipher 写事务，造成**棘轮状态分叉（永久 `Duplicate`/`BadMac` 解密失败）**、`SQLITE_BUSY` 锁冲突、双 WS 连接互踢，且登出时 `suppressResurrection` 跨进程无效。
- **建议修法**：直接移除 `:pushdaemon` 独立进程配置（Android 12+ 后台拉 FGS 本就受限，WorkManager + `START_STICKY` 已兜底）；若保留多进程，必须在 `MaodouchatApp.onCreate()` 最顶部判断 `Application.getProcessName() != packageName` 立即早退，禁止子进程初始化任何 DB/Crypto/WS/Runtime。

#### C-02 [P0] `MaodouchatApp.rebuildLocalStorage()` 换号/删库后不重启 `MessagingV2Runtime` 与 `SenderKeyRetryManager`，且 3 个 `by lazy` 仓库永久持有已关闭 `AppDatabase`
- **位置**：
  - `app/src/main/java/com/maodouchat/MaodouchatApp.kt:162-171,223,230-236,300,327,501-520`
  - `app/src/main/java/com/maodouchat/messaging/v2/MessagingV2Runtime.kt:124-126,153-176,233-247`
  - `app/src/main/java/com/maodouchat/data/repository/NotificationCenterRepository.kt:54,113-118,336-343,362-366`
- **代码证据**：
  ```kotlin
  // MaodouchatApp.kt:223,230-236（by lazy 永久缓存首次创建的 DAO/DB）
  val notificationCenter: NotificationCenterRepository by lazy { NotificationCenterRepository(this) }
  val userRepository: UserRepository by lazy { UserRepository(database.userDao()) }
  val chatRepository: ChatRepository by lazy { ChatRepository(database.chatDao(), database.userDao()) }

  // MaodouchatApp.kt:501-520（rebuildLocalStorage 停止并置空 runtime，但从未重新 start）
  @Synchronized
  fun rebuildLocalStorage() {
      runCatching { kotlinx.coroutines.runBlocking { _messagingV2Runtime?.stop() } }
      _messagingV2Runtime = null
      runCatching { _senderKeyRetryManager?.stop() }
      ...
      runCatching { AppDatabase.closeInstance() }
      _database = null
      ... // notificationCenter / userRepository / chatRepository 未重置！
  }
  ```
  ```kotlin
  // MessagingV2Runtime.kt:173-176,233-236
  internal suspend fun syncNow() {
      val generation = synchronized(this) { lifecycleGeneration.takeIf { started } } ?: return
      syncOnce(generation)
  }
  private fun wakeTransport() {
      synchronized(this) {
          val generation = lifecycleGeneration.takeIf { started } ?: return
  ```
- **问题**：
  1. 全仓 grep 实测：`messagingV2Runtime.start()` 与 `senderKeyRetryManager.start(applicationScope)` **仅在 `MaodouchatApp.onCreate()`（`:300, :327`）调用一次**。一旦因账号切换（A→B）、切服务器或删库重建执行 `rebuildLocalStorage()`，`_messagingV2Runtime` 被置 `null`；此后新账号登录并首次访问 `app.messagingV2Runtime` 时会新建一个 **`started = false`** 的实例，**没有任何代码调用其 `.start()`**。`started == false` 导致 `syncNow()`、`wakeTransport()` 直接 `return`，`eventJob`（WS wake 收集器）和 `pollJob` 均为 `null`。
  2. `notificationCenter`（内部 `private val database by lazy(databaseProvider)`，`:54`）、`userRepository`、`chatRepository` 均为 Kotlin `by lazy`，在 `AppDatabase.closeInstance()` 后继续持有已关闭的数据库/DAO 引用（`conversationReadReceiptCoordinator` `:214` 亦注入该失效 `chatRepository`）。
- **影响**：**同进程内完成账号切换、删库登出或切服务器后，V2 收发管线 100% 永久瘫痪直至杀进程重启**——发出消息永远卡在 `SENDING`、收件箱与 `BacklogSyncWorker` 静默空转；同时 `NotificationCenterRepository` 写盘静默失败（仅内存存活）、`app.chatRepository` / `app.userRepository` 抛 `SQLiteDatabase is closed`。
- **建议修法**：在 `messagingV2Runtime` / `senderKeyRetryManager` 懒创建处（或登录成功后统一生命周期钩子）自动调用 `.start()`；将 `notificationCenter` 的 `database` 改为每次调用 `databaseProvider()`，并将 `userRepository` / `chatRepository` 改为随 `_database` 重置或动态获取 `database.*Dao()`。

#### C-03 [P0] `MaodouAgentService` 进程级单例无账号隔离且登出不清理，换号后暴露上一账号 AI 对话与审批并覆写新账号数据库
- **位置**：
  - `app/src/main/java/com/maodouchat/ai/agent/MaodouAgentService.kt:32-54,130-190`
  - `app/src/main/java/com/maodouchat/security/SecureSessionManager.kt:81-420`
- **代码证据**：
  ```kotlin
  // MaodouAgentService.kt:34-54
  object MaodouAgentService {
      val sessions: SnapshotStateList<AgentSession> = mutableStateListOf()
      val messages: SnapshotStateList<AgentChatMessage> = mutableStateListOf()
      ...
      fun init(context: Context) {
          overlayMode.value = LocalAiProviderStore.overlayMode(context)
          if (sessions.isEmpty()) {
              sessions.clear()
              sessions.addAll(LocalAiProviderStore.loadSessions(context))
  ```
- **问题**：`MaodouAgentService` 在全局单例中缓存 `sessions`、`messages`、`pendingApproval`、`turnJob`、`lastUserText`，且 **`SecureSessionManager` 登出/换号清理完全未调用其重置或取消 `turnJob`**。账号 A 使用过 AI 助手后 `sessions` 非空；切换登录账号 B 进入 AI 助手时，`init(context)` 因 `sessions.isEmpty() == false` 直接跳过加载，**原样展示账号 A 的全部聊天记录与待审批工具调用**；账号 B 发送首条消息时，`persist(context)`（`:189`）会把内存中含账号 A 历史的 `sessions` 写入账号 B 的 `agent_sessions` 表；若账号 A 登出时 `turnJob` 在途，还会用账号 B 的 live token 继续执行 `AgentToolHost.execute`。
- **影响**：严重跨账号隐私泄漏（P0）与工具越权执行风险。
- **建议修法**：为 `MaodouAgentService` 增加 `loadedOwnerUserId` 跟踪与 `resetForAccountChange()`（取消 `turnJob`、清空全部状态并在 `SecureSessionManager.purgeLocalSessionLocked` 中调用）；`runEngine` 内捕获 `expectedOwnerUserId` 并在每次工具调用/落盘前校验 `BackgroundSessionGate.mayContinue`。

#### C-04 [P1] `SecureSessionManager` 清理顺序与状态恢复多处漏洞：先删库后停 Runtime、取消周期 Worker 后不重排、错置 `appInForeground = false`、漏清小组件与群成员缓存
- **位置**：
  - `app/src/main/java/com/maodouchat/security/SecureSessionManager.kt:93,210-218,392-396`
  - `app/src/main/java/com/maodouchat/MainActivity.kt:156,158`
  - `app/src/main/java/com/maodouchat/MaodouchatApp.kt:226-228`
- **代码证据**：
  ```kotlin
  // SecureSessionManager.kt:392-396
  if (destroyEncryptedDatabase) {
      refreshNotificationAccount()
      signalProtocol.invalidateInMemoryAccountState()
      AppDatabase.destroyDatabase(context.applicationContext)
      onEncryptedDatabaseDestroyed?.invoke() // 这里才调用 rebuildLocalStorage() 停 MessagingV2Runtime / SenderKeyRetryManager！
  }
  ```
- **问题**：
  1. **销毁顺序倒置（`:395-396`）**：先 `AppDatabase.destroyDatabase` 关库删文件，后调用 `onEncryptedDatabaseDestroyed`（`rebuildLocalStorage`）停 `_messagingV2Runtime` 与 `_senderKeyRetryManager`，期间后台同步协程仍在访问被关闭/删除的 SQLCipher 文件。
  2. **周期 Worker 取消后永不恢复（`:212-213` vs `MainActivity.kt:156,158`）**：登出取消了 `maodouchat_backlog_sync` 与 `secret_surface_watchdog`，但二者仅在 `MainActivity.onCreate()` 注册；同 Activity 内登出再登录（不销毁 Activity）后，这两个周期守护任务在整个 Activity 生命周期内不再运行。
  3. **错误置空 `appInForeground`（`:93`）**：登出时 `MainActivity` 仍在前台，将 `MaodouchatApp.appInForeground = false` 后同进程重新登录，因 `onStart` 不再触发，前台消息会误按后台策略弹系统托盘并响铃，直到切一次后台再回前台。
  4. **漏清桌面小组件与内存群成员缓存**：全流程未调用 `ConversationWidgetData.refreshAll(context)`（小组件在下次 15 分钟闹钟前继续展示上一账号会话摘要）且未清空 `MaodouchatApp.groupMembershipStore`。
- **影响**：删库竞态异常、换号后断线收敛/密聊看门狗失活、前台消息误弹托盘、小组件与内存群缓存跨账号残留。
- **建议修法**：先停止 `MessagingV2Runtime`/`SenderKeyRetryManager` 再销毁 DB；登录成功回调统一重排周期 Worker；移除 `:93` 无条件写 `appInForeground = false`；登出收尾补调用 `ConversationWidgetData.refreshAll` 与清空 `groupMembershipStore`。

---

### 3.2 Messaging V2 接线、Outbox/Inbox 与离线收敛

#### C-05 [P0] 新会话首条入站消息触发 `messages.chatId -> chats.id` 外键违约，造成全收件箱队头阻塞并永久丢消息
- **位置**：
  - `app/src/main/java/com/maodouchat/data/local/entity/MessageEntity.kt:14-23`
  - `app/src/main/java/com/maodouchat/messaging/v2/MessagingV2TimelineProjector.kt:72-95`
  - `app/src/main/java/com/maodouchat/messaging/v2/MessagingV2InboxSynchronizer.kt:54-91`
  - `app/src/main/java/com/maodouchat/messaging/v2/MessagingV2ArrivalNotifier.kt:26`
- **代码证据**：
  ```kotlin
  // MessageEntity.kt:16-23
  foreignKeys = [
      ForeignKey(entity = ChatEntity::class, parentColumns = ["id"], childColumns = ["chatId"], onDelete = ForeignKey.CASCADE)
  ]
  // MessagingV2TimelineProjector.kt:72-89
  val inserted = app.database.withTransaction {
      if (... ) { false } else {
          messageStore.insertMessage(projected) // 若 chats 表尚无此 chatId，直接 SQLiteConstraintException (787)！
          app.database.chatDao().projectMessageArrival(...)
          true
      }
  }
  ```
- **问题**：`messages.chatId` 对 `chats.id` 有严格外键约束。当对端发起**全新单聊或新建群聊**并发送首条消息时，若本端处于后台（或会话列表尚未重新拉取 `/api/chats`），`MessagingV2Runtime` / `BacklogSyncWorker` **从未先同步/补建缺失的 `ChatEntity` 行**（全目录 grep `getChats`/`insertChats`/`cacheChats` 在 `messaging/` 与 `sync/` 为 0 命中）。于是 `messageStore.insertMessage(projected)` 必然抛 `SQLiteConstraintException: FOREIGN KEY constraint failed`。更严重的是：
  1. `MessagingV2InboxSynchronizer.processAvailable`（`:86`）遇重试异常立即 `return false` **中止后续全部信封处理**（队头阻塞所有其他正常会话的消息投递）；
  2. 后台保活/周期同步重试 8 次后（期间若用户未打开聊天列表），该信封被打入 `dead_letter` 并 **ACK 给服务端**（`:70-75,97-100`），消息**永久丢失**且零通知（即使绕过外键，`MessagingV2ArrivalNotifier.kt:26` 的 `getChatById(message.chatId) ?: return` 也会静默丢通知）。
- **影响**：好友首次私聊或刚被拉进新群的后台首条消息在打开列表前既阻塞全收件箱，又可能在 8 次重试后永久丢失。
- **建议修法**：在 `MessagingV2TimelineProjector.project` 插入消息前检查 `chatDao().getChatById(projected.chatId)`；缺失时先向服务端拉取会话元数据（或用 `conversationId`/`senderId` 插入最小占位 `ChatEntity` 并在联网时异步补齐完整参与者/群名），确保外键与通知永不因本地缓存落后而断裂。

#### C-06 [P1] `MessagingV2Runtime` 冷启动固化空 `ownerUserId` 致观测流永久归零；app 侧 `OutboxFailureClassification` 放大 S1 C-07 并漏解嵌套 `ApiException`
- **位置**：
  - `app/src/main/java/com/maodouchat/messaging/v2/MessagingV2Runtime.kt:40-43,190`
  - `app/src/main/java/com/maodouchat/messaging/v2/OutboxFailureClassification.kt:29-34`
  - `app/src/main/java/com/maodouchat/messaging/v2/MessagingV2OutboxCoordinator.kt:154-174`
- **代码证据**：
  ```kotlin
  // MessagingV2Runtime.kt:40-43,190（构造期一次性求值）
  override val outbox = combine(
      dao.observePendingOutboxCount(tokenManager.getUserId().orEmpty()),
      dao.observeRetryingOutboxCount(tokenManager.getUserId().orEmpty()),
  ) { pending, retrying -> OutboxState(pendingCount = pending, retryingCount = retrying) }
  val deadLetterCount = dao.observeDeadLetterCount(tokenManager.getUserId().orEmpty())

  // MessagingV2OutboxCoordinator.kt:160
  errorCode = (error as? ApiException)?.serverCode, // 未遍历 cause 链
  ```
- **问题**：
  1. `MaodouchatApp.onCreate()` 在未登录态即创建并启动 `messagingV2Runtime`，此时 `tokenManager.getUserId().orEmpty()` 为 `""`。`outbox` 与 `deadLetterCount` 两个 `Flow` 永久查询 `ownerUserId = ""`，登录后（未重建 DB）永远只发 `0`。
  2. S1 C-07 已指出 `OutboxFailurePolicy.isPermanentFailure` 误杀 `401` 与部分 `409`；在 app 侧接线层，`OutboxFailureClassification.classify`（`:29-34`）直接以 `isPermanentFailure` 为优先分支，`MessagingV2OutboxCoordinator`（`:156-172`）在 attempt=1 即删 outbox 行；且 `:160` 仅做顶层 `error as? ApiException` 而未像 `OutboxFailureClassification.kt:37` 那样遍历 `cause` 链，当 `ApiException` 被包装进外层异常（如 `SignalExchangeException`）时，`errorCode` 退化为 `null`，绕过了 `OutboxGiveUpPolicy` 对 `DEVICE_COVERAGE_MISMATCH` 的豁免判定。
- **影响**：冷启动登录后的发件箱/死信计数监控永远为 0；包装后的覆盖缺口异常失去长退避豁免，在 8 次后被误杀。
- **建议修法**：`outbox`/`deadLetterCount` 改为基于 `tokenManager.sessionContexts.flatMapLatest` 动态绑定当前 `ownerUserId`；`MessagingV2OutboxCoordinator.kt:160` 改为沿 `cause` 链提取 `ApiException.serverCode`（并配合修复 S1 C-07）。

#### C-07 [P1] `MessageEventProjector` 吞咽 `CancellationException` 且撤回事件在事务未提交时发出列表预览刷新
- **位置**：`app/src/main/java/com/maodouchat/messaging/v2/MessageEventProjector.kt:103-106,158-172,191-217`
- **代码证据**：
  ```kotlin
  // MessageEventProjector.kt:103-106,163-171（外层 withTransaction 未提交即 emit）
  MessagingV2EventAction.REVOKE -> app.database.withTransaction {
      persistTerminalTombstone(...)
      applyRevoke(existing, event, envelope.serverTimestamp) // 内部 :170 立即 emitChatListPreviewRefresh！
  }?.let { ... }

  // MessageEventProjector.kt:197-203（吞咽 CancellationException）
  suspend fun step(operation: suspend () -> Unit) {
      try {
          operation()
      } catch (error: Exception) {
          if (firstFailure == null) firstFailure = error else firstFailure.addSuppressed(error)
      }
  }
  ```
- **问题**：
  1. `cleanupTerminalArtifacts` 的 `step` 捕获所有 `Exception` 却未优先重抛 `CancellationException`：协程取消时不仅继续执行剩余删索引/删定时/清通知中心步骤，若前面已有普通错误，取消异常会被降级为 `addSuppressed` 埋没。
  2. `applyRevoke`（`:170`）在外层 `app.database.withTransaction`（`:103`）尚未 commit 时就发射 `MaodouchatApp.emitChatListPreviewRefresh(existing.chatId)`，列表订阅器在另一线程立刻查询 Room 可能读到撤回前的旧正文，导致会话列表预览残留原消息。
- **影响**：破坏协程取消契约；撤回最后一条消息时列表预览偶发不更新。
- **建议修法**：`step` 中显式 `catch (error: CancellationException) { throw error }`；将 `emitChatListPreviewRefresh` 移至外层 `withTransaction` 返回后的 `.let { ... }` 块内。

#### C-08 [P1] `AttachmentTransferFinalizer` 取消释放锁未切 `NonCancellable` 必失效；`AttachmentTransferUseCase` 重试耗尽未将消息标为 `FAILED`
- **位置**：
  - `app/src/main/java/com/maodouchat/attachment/AttachmentTransferFinalizer.kt:186-193,298-310`
  - `app/src/main/java/com/maodouchat/attachment/AttachmentTransferUseCase.kt:183-198`
- **代码证据**：
  ```kotlin
  // AttachmentTransferFinalizer.kt:186-193
  } catch (cancelled: CancellationException) {
      if (sessionActive(tokenManager, expectedOwnerUserId)) {
          releaseSendingBestEffort(dao, messageId, expectedOwnerUserId) // 缺 withContext(NonCancellable)！
      }
      throw cancelled
  }
  // AttachmentTransferUseCase.kt:184-196（只改 transfer 行，未改 messages.status）
  if (disposition.markRetryExhausted) {
      dao.markFailed(messageId, FINALIZE_RETRY_EXHAUSTED_CODE, ownerUserId = ownerUserId)
  }
  ```
- **问题**：
  1. 协程进入 `catch (cancelled: CancellationException)` 时已处于取消态，直接调用 `suspend` 函数 `releaseSendingBestEffort` → `dao.releaseSending(...)` 会在第一个挂起点立即再次抛出 `CancellationException`，`:305-306` 捕获重抛导致 `dao.releaseSending` **100% 未执行**，附件任务卡在 `SENDING` 直到 `STALE_SENDING_MS` 过期。
  2. `AttachmentTransferUseCase.finalizeReady` 在 `markRetryExhausted == true` 时只更新 `attachment_transfers` 表为 `FAILED`，**漏更新 `messages` 表状态**（对照 `AttachmentFinalizeUseCase.fail`:288-294 有同步改 `MessageStatus.FAILED`），导致聊天时间线气泡持续显示发送中转圈。
- **影响**：Worker 被系统/用户取消时附件假死；finalize 重试耗尽后气泡永久转圈。
- **建议修法**：`releaseSendingBestEffort` 内部包裹 `withContext(NonCancellable)`；`AttachmentTransferUseCase` 在 `markRetryExhausted` 分支同步把本地消息状态置 `FAILED`。

---

### 3.3 网络、401/WS 刷新自愈、切服与媒体下载安全

#### C-09 [P0] `WebSocketTransport.refreshTokenThenReconnect()` 未传失败 JWT，导致 `ApiService.refreshAccessToken` 原样返回失效 token 陷入 401/1008 死循环
- **位置**：
  - `app/src/main/java/com/maodouchat/network/WebSocketTransport.kt:221-224,235-238,259-263,298-318`
  - `app/src/main/java/com/maodouchat/network/ApiService.kt:214-241,311-319`
- **代码证据**：
  ```kotlin
  // WebSocketTransport.kt:298-310
  private fun refreshTokenThenReconnect() {
      if (!shouldReconnect || reconnectJob?.isActive == true) return
      scope.launch { // 未赋值 reconnectJob
          val refreshed = try {
              com.maodouchat.network.ApiService.refreshAccessTokenForCurrentSession() // 未传 authToken.get()！
          } ...
  // ApiService.kt:214-241,315
  suspend fun refreshAccessTokenForCurrentSession(): String? { ...
      return when (val outcome = refreshAccessToken(expectedUserId = userId)) { // failedAccessToken 默认 null！
  ...
  if (!diskToken.isNullOrBlank() &&
      accessTokenSubject(diskToken) == expectedUserId &&
      diskToken != failedAccessToken && // failedAccessToken==null 时恒为 true！
      diskExp > System.currentTimeMillis() + 5_000L
  ) {
      return@withLock RefreshOutcome.Success(diskToken) // 未调 /api/auth/refresh，原样退回被拒旧 token！
  }
  ```
- **问题**：当 WS 握手收到 HTTP `401`/`403` 或连接收到 `1008`（过期/空 reason）时，`refreshTokenThenReconnect()` 调用 `ApiService.refreshAccessTokenForCurrentSession()`，但该方法调用 `refreshAccessToken(expectedUserId = userId)` 时 **`failedAccessToken = null`**。只要本地记录的 `diskExp > now + 5_000L`（常见于设备时钟慢于服务端、服务端重启/密钥轮换、或 access token 被提前作废），`refreshAccessToken` 的短路复用分支 `mem != null` / `diskToken != null` 必然命中并**直接返回刚被 WS 拒绝的同一个旧 JWT**，完全不请求 `/api/auth/refresh`。WS 拿着同一个失效 token 重连再收 401，形成高频死循环；且该协程未存入 `reconnectJob`，不受 `:299` 防重入守卫约束。
- **影响**：时钟偏差或服务端提前失效 JWT 时，WS 在整个 access token 标称剩余期内（最长 15 分钟）完全失联且持续空打 401 重连耗电，实时消息与来电信令中断。
- **建议修法**：`refreshAccessTokenForCurrentSession(failedAccessToken: String?)` 接收 `WebSocketTransport.authToken.get()` 并透传给 `refreshAccessToken`；将 `refreshTokenThenReconnect()` 的协程句柄赋给 `reconnectJob`（或独立防重入 `refreshJob`）。

#### C-10 [P1] `MediaDownloadApiClient.downloadPostImage` 向任意 URL 附带 Bearer JWT 且无体积上限；`WebRtcNativeLibraryLoader` 未复核重定向落点且吞咽取消异常
- **位置**：
  - `app/src/main/java/com/maodouchat/network/api/MediaDownloadApiClient.kt:87-109`
  - `app/src/main/java/com/maodouchat/call/WebRtcNativeLibraryLoader.kt:85-89,129-155`
- **代码证据**：
  ```kotlin
  // MediaDownloadApiClient.kt:91-104
  val request = Request.Builder()
      .url(imageUrl) // 未校验 host 是否等于 ApiConfig.BASE_URL！
      .addHeader("Authorization", "Bearer $token")
      .get().build()
  executeStreamingWithRefresh(request).use { response ->
      ...
      body.byteStream().use { input -> FileOutputStream(target).use { output -> input.copyTo(output) } } // 无字节上限
  }
  ```
  ```kotlin
  // WebRtcNativeLibraryLoader.kt:85-89,147
  } catch (error: Exception) { // 吞咽 CancellationException
      Log.w(TAG, "WebRTC native library ensure failed", error)
      _progress.value = 0
      Result.failure(error)
  }
  // httpClient 为 HttpClients.largeDownload()（followRedirects=true），:147 响应后未复核 response.request.url
  ```
- **问题**：
  1. `downloadPostImage` 对传入的任意 `imageUrl` 无条件附带 `Authorization: Bearer $token`（对照 `MaodouchatApp.kt:470-476` 的 Coil 拦截器严格限定 `request.url.host == apiHost && path.startsWith("/api/files/")`），若动态图片 URL 指向第三方域将直接泄漏用户 JWT；同时 `input.copyTo(output)` 无大小上限，恶意超大响应可写爆 `cacheDir`。
  2. `WebRtcNativeLibraryLoader.ensureLoaded` 在 `suspend` 块内 `catch (error: Exception)` 吞咽 `CancellationException` 且阻塞 `execute()` 未挂接 `Call.cancel()`；此外其 `httpClient` 开启了自动重定向，但下载返回后未像 `OfficialApkInstaller.kt:66-69` 那样对最终落地 `response.request.url` 再次执行 `isOriginTrusted` 校验。
- **影响**：外部图片 URL 存在 JWT 凭据泄漏与存储耗尽风险；WebRTC 原生库下载取消不生效且重定向可绕过域名白名单。
- **建议修法**：`downloadPostImage` 仅在目标 host/port 与 `ApiConfig.BASE_URL` 同源且路径匹配白名单时附加 `Authorization`，并加流式字节上限（如 25MB）；`WebRtcNativeLibraryLoader` 显式重抛 `CancellationException`、挂接 `Call.cancel()` 并在响应后校验 `response.request.url`。

#### C-11 [P1] `ServerSwitchTransaction` 先清 Token 破坏服务端注销/退推、回滚丢失 refreshToken 且吞咽取消；`ApiService.executeForText` 直抛原始 HTTP body
- **位置**：
  - `app/src/main/java/com/maodouchat/settings/server/ServerSwitchTransaction.kt:38-74`
  - `app/src/main/java/com/maodouchat/network/ApiService.kt:441-458`
- **代码证据**：
  ```kotlin
  // ServerSwitchTransaction.kt:38-62
  val previousToken = tokenManager.getToken()
  val previousUserId = tokenManager.getUserId()
  try {
      tokenManager.clear() // 先清了磁盘所有凭据（含 refreshToken）！
      val changeResult = ApiConfig.switchServer(normalized, context) // 内部再调 purgeLocalSession 销毁 DB
      ...
      is ServerChangeResult.Failed -> {
          if (previousToken != null) tokenManager.saveToken(previousToken)
          if (previousUserId != null) tokenManager.saveUserId(previousUserId)
          // refreshToken / expiresAt 已永久丢失，且 DB 可能已被 switchServer 销毁！
  ```
  ```kotlin
  // ApiService.kt:451
  if (!result.isSuccessful) error("${errorPrefix}_${result.code}:${result.body}")
  ```
- **问题**：
  1. `ServerSwitchTransaction.executeSwitch` 在调用 `ApiConfig.switchServer` 之前先执行 `tokenManager.clear()`，导致 `ApiConfig.switchServer` 内部的 `SecureSessionManager.purgeLocalSession` 读不到 `accessToken`/`refreshToken`，**跳过服务端 `logout`、`unregisterCurrentDevice`、`stopNearbyLocationSharing`**；更糟的是，若 `switchServer` 在销毁加密库后因 `prefs.commit()` 失败返回 `Failed`，回滚仅恢复了裸 `previousToken` + `previousUserId`（丢了 `refreshToken` 与过期时间戳），将客户端置入“有残缺 token 但加密库已毁”的损坏态；`:65` 还吞咽了 `CancellationException`。
  2. `ApiService.executeForText`（服务于 TOTP、群投票、Bot 管理、公告、密封发件人证书、PushVerifyKey 等 20+ 端点）失败时直接抛 `IllegalStateException("${errorPrefix}_${result.code}:${result.body}")` 而非 `ApiException`，将原始 JSON/错误码混入 `Throwable.message` 并绕过 `ApiException` 分类。
- **影响**：经 `VersionedSettingsRepository.switchServer` 切服时旧服务器会话与附近定位不撤销，异常回滚造成半残登录态；`executeForText` 端点失去结构化 HTTP 错误分类。
- **建议修法**：删除 `ServerSwitchTransaction` 提前 `tokenManager.clear()` 与虚假回滚，直接复用 `ApiConfig.switchServer` 的原子清理（并先验证写入权限或先只读校验），同时重抛 `CancellationException`；将 `executeForText` 失败改为返回 `ApiHttpErrors.apiExceptionFromHttp(...)`。

---

### 3.4 通知、快捷回复、小组件与前台保活服务

#### C-12 [P0] `NotificationQuickReplyReceiver` 遗漏 G338 修复：`getSentFromUid()` 在 Android 14+ 返回 `INVALID_UID(-1)` 致通知栏「回复 / 标为已读」100% 死链，且后台线程弹 Toast、无 `goAsync()`
- **位置**：
  - `app/src/main/java/com/maodouchat/quickreply/NotificationQuickReplyReceiver.kt:34-45,62-98`
  - `app/src/main/java/com/maodouchat/notification/MessageNotificationService.kt:127-179`
  - 对照已修复同类：`app/src/main/java/com/maodouchat/widget/ConversationWidgetProvider.kt:65-92`、`app/src/main/AndroidManifest.xml:188-196,224-231`
- **代码证据**：
  ```kotlin
  // NotificationQuickReplyReceiver.kt:34-45（未同步 G338 修复！）
  val senderUid = runCatching {
      val method = runCatching {
          javaClass.getMethod("getSentFromUid")
      }.getOrElse {
          javaClass.getMethod("getSendingUid")
      }
      method.invoke(this) as? Int
  }.getOrNull()

  if (senderUid != null && senderUid != android.os.Process.myUid() && senderUid != android.os.Process.SYSTEM_UID) {
      return
  }
  ```
  ```kotlin
  // NotificationQuickReplyReceiver.kt:80-91（Dispatchers.IO 上调用 Toast.makeText，无 goAsync()）
  app.applicationScope.launchSafe {
      val result = app.quickReplyUseCase.reply(...)
      result.onFailure { toast(app, R.string.quick_reply_rejected) }
  }
  ```
- **问题**：
  1. `AndroidManifest.xml:193-196` 与 `ConversationWidgetProvider.kt:67-73` 已亲自记录 API 34+（Android 14/15/16）实测事故：`getSentFromUid()` 仅在发送方显式 `BroadcastOptions.setShareIdentityEnabled(true)` 时返回真实 UID，否则对本应用自己的 `PendingIntent.getBroadcast` **恒返回 `INVALID_UID (-1)`**。`MessageNotificationService.kt:134,162` 构造的 `markReadPendingIntent` 与 `replyPendingIntent` 均未设置 `shareIdentityEnabled`。因此 `senderUid = -1` 命中 `!= null && != myUid && != SYSTEM_UID`，**直接 `return` 丢弃所有通知栏「回复」与「标为已读」动作**（尽管该 Receiver 在 Manifest `:225` 早已设为 `exported="false"`）。
  2. 即使放行，`:63,80` 在 `onReceive` 中启动 `applicationScope` 协程未调用 `goAsync()`，后台进程随时可被系统冻结导致写库中断；`:89` 在 `Dispatchers.IO` 线程调用 `Toast.makeText` 必抛无 Looper 异常并被 `:95` `runCatching` 静默吞掉，失败反馈永不可见。
- **影响**：**在 Android 14 / 15 / 16（本项目 `targetSdk = 36`）设备上，系统通知栏的「快捷回复」与「标为已读」按钮 100% 不可用**（M11 主路径瘫痪）。
- **建议修法**：按 `ConversationWidgetProvider.kt:87-92` 放行 `INVALID_UID (-1)`（已由 `exported="false"` 兜底）；在 `onReceive` 使用 `goAsync()` 并在 `finally { pendingResult.finish() }` 释放；失败 `Toast` 切到 `Dispatchers.Main`。

#### C-13 [P1] `QuickReplyPolicy.shouldSuppressDuplicate` 将 `elapsedRealtime()` 持久化至磁盘且未防负差，设备重启后快捷回复被静默丢弃数天
- **位置**：
  - `app/src/main/java/com/maodouchat/quickreply/QuickReplyPolicy.kt:109-119`
  - `app/src/main/java/com/maodouchat/quickreply/DefaultQuickReplyUseCase.kt:78-81`
- **代码证据**：
  ```kotlin
  // QuickReplyPolicy.kt:109-115
  fun shouldSuppressDuplicate(context: Context, ownerUserId: String, chatId: String, text: String): Boolean {
      val key = dedupeKey(ownerUserId, chatId, text)
      val prefs = prefs(context)
      val now = SystemClock.elapsedRealtime()
      val last = prefs.getLong(KEY_DEDUPE_PREFIX + key, 0L)
      return now - last < DEDUPE_WINDOW_MS
  }
  ```
- **问题**：`SystemClock.elapsedRealtime()` 在每次设备重启后归零，却被持久化存进 `SharedPreferences("quick_reply")`！假设重启前设备开机运行了 7 天，用户曾快捷回复过 `"好的"`（`last = 604_800_000L`）；设备重启后 `now = 60_000L`，用户再次快捷回复 `"好的"` 时，`now - last = -604_740_000L < 5000L` 为 **`true`**，`DefaultQuickReplyUseCase.kt:78-80` 直接返回 **`Result.success(Unit)` 静默丢弃消息**！另外在开机 5 秒内首次发送（`last == 0L`, `now < 5000L`）也会被误判重复。
- **影响**：设备重启后，用户此前快捷回复过的常见短语（如“好的”“收到”“OK”）在长达数天内会被静默吞掉且不提示任何错误。
- **建议修法**：改用 `last > 0L && now >= last && (now - last) < DEDUPE_WINDOW_MS`（或将 5 秒去重表改为纯内存/按开机时间或墙钟差值校验）。

#### C-14 [P1] `PushKeepAliveService` 缺少 Android 15+/targetSdk 36 `dataSync` FGS `onTimeout()`（6 小时强杀崩溃）、断网未解绑 `bindProcessToNetwork`、销毁不取消协程
- **位置**：
  - `app/src/main/AndroidManifest.xml:73,235-238`
  - `app/src/main/java/com/maodouchat/push/PushKeepAliveService.kt:46,84-104,163-178,200-219`
- **代码证据**：
  ```kotlin
  // PushKeepAliveService.kt:87-103
  override fun onAvailable(network: Network) {
      runCatching { connectivityManager?.bindProcessToNetwork(network) }
      ...
  }
  override fun onLost(network: Network) {
      Log.i(TAG, "network lost") // 从未 bindProcessToNetwork(null)！
  }
  // 全文件未重写 onTimeout(startId: Int, fgsType: Int)；onDestroy() 未调用 scope.cancel()
  ```
- **问题**：
  1. 应用 `targetSdk = 36`，`PushKeepAliveService` 使用 `foregroundServiceType="dataSync"`。自 Android 15（API 35）起，`dataSync` 类型前台服务在每 24 小时滚动窗口内**硬限运行 6 小时**，超时时系统回调 `Service.onTimeout(int, int)`，若服务未在数秒内 `stopSelf()`，系统直接以 `ForegroundServiceDidNotStopInTimeException` 崩溃杀进程。本服务**未重写 `onTimeout()`**。
  2. `onAvailable` 调用 `bindProcessToNetwork(network)` 将整个 App 进程绑定到特定网络句柄，但在 `onLost` 中从未解绑；当该网络掉线（如 Wi-Fi 失联但蜂窝可用、或该 `Network` 成为幽灵连接）时，整个 App 所有 HTTP/WS/WebRTC 请求都会持续失败直至新 `onAvailable` 覆盖。
  3. `onDestroy()`（`:200-219`）从未取消 `private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)`（`:46`）。
- **影响**：Android 15/16 开启后台保活连续运行 6 小时后必然崩溃；弱网切换 Wi-Fi/蜂窝时全应用假断网。
- **建议修法**：重写 `onTimeout(startId, fgsType)` 立即 `allowDaemonResurrection = false; stopSelf()`；停止在保活回调中粗暴 `bindProcessToNetwork`（或追踪当前绑定 `Network` 并在 `onLost` 中精确解绑 `bindProcessToNetwork(null)`）；在 `onDestroy()` 调用 `scope.cancel()`。

#### C-15 [P2] `ConversationWidgetData.startSync` 闹钟首触发参数错用；`ScheduledMessageWorker` 跨账号发送失败通知且漏权限校验；`ConversationWidgetProvider` 后台弹 Toast
- **位置**：
  - `app/src/main/java/com/maodouchat/widget/ConversationWidgetData.kt:197-202`
  - `app/src/main/java/com/maodouchat/util/ScheduledMessageWorker.kt:152-193`
  - `app/src/main/java/com/maodouchat/notification/MessageNotificationService.kt:278-290`
  - `app/src/main/java/com/maodouchat/widget/ConversationWidgetProvider.kt:192-215`
- **代码证据**：
  ```kotlin
  // ConversationWidgetData.kt:200-201
  val interval = ConversationWidgetContract.KEY_SYNC_PERIOD_MIN * 60_000L
  am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME, interval, interval, pi) // 漏加 SystemClock.elapsedRealtime()！

  // ScheduledMessageWorker.kt:158-191
  val ownerStillCurrent = BackgroundSessionGate.mayContinue(...)
  ...
  MessageNotificationService.showScheduledMessageFailed(applicationContext) // ownerStillCurrent == false 仍弹通知！
  ```
- **问题**：
  1. `AlarmManager.ELAPSED_REALTIME` 的 `triggerAtMillis` 必须是 `SystemClock.elapsedRealtime() + interval`；传入裸 `interval`（15 分钟）在开机超 15 分钟的设备上恒处于过去时间，每次 `onUpdate` 均立刻额外触发一次同步广播。
  2. `ScheduledMessageWorker.abandonScheduledMessage` 在登出/换号导致重试放弃时（`ownerStillCurrent == false`）仍无条件调用 `MessageNotificationService.showScheduledMessageFailed`，且 `showScheduledMessageFailed` 未检查 `canPostNotifications` 与 `notificationOwnerMatches`，跨账号弹出旧账号的定时失败通知；此外正常发送分支 `:128` 默认 `playSendSound = true`，后台静默到点也会播放发送音效。
  3. `ConversationWidgetProvider.kt:206` 与 C-12 同样在 `applicationScope`（`Dispatchers.IO`）直接调用 `Toast.makeText`，被 `runCatching` 吞掉导致拒绝提示永不展示。
- **影响**：小组件重复刷新；登出/换号后弹出上一账号的定时发送失败通知；小组件快捷回复拒绝无用户反馈。
- **建议修法**：改为 `SystemClock.elapsedRealtime() + interval`；`abandonScheduledMessage` 仅在 `ownerStillCurrent == true` 时弹通知并走 `safeNotify`；小组件失败 `Toast` 切至 `Dispatchers.Main`。

---

### 3.5 通话信令、Telecom 与画中画（PiP）

#### C-16 [P0] `MaodouchatConnection` 35 秒振铃自毁定时器在应用内接听及 `finishConnection()` 时从未取消，正常接听的来电在第 35 秒被强行挂断
- **位置**：
  - `app/src/main/java/com/maodouchat/telecom/MaodouchatConnectionService.kt:50-61,130-150,184,218-219`
  - 关联调用：`app/src/main/java/com/maodouchat/call/IncomingCallWatcher.kt:383-387`、`app/src/main/java/com/maodouchat/ui/screen/call/CallViewModel.kt:304`
- **代码证据**：
  ```kotlin
  // MaodouchatConnectionService.kt:130-139,184
  private val ringTimeoutRunnable = Runnable {
      if (finished || ringTimeoutFired) return@Runnable
      ringTimeoutFired = true
      runCatching { IncomingCallCoordinator.clear() }
      if (callId.isNotBlank()) {
          runCatching { CallActionBus.requestHangUp(callId, notifyPeer = true, sessionGeneration = AppRuntime.currentSessionGeneration) }
      }
      finish(DisconnectCause(DisconnectCause.CANCELED))
  }
  init {
      ...
      mainHandler.postDelayed(ringTimeoutRunnable, RING_TIMEOUT_MS) // 35s
  }

  // MaodouchatConnectionService.kt:50-61（finishConnection 未调用 conn.finish()，未移除 ringTimeoutRunnable！）
  fun finishConnection(callId: String) {
      val conn = activeConnection
      if (conn != null && conn.callId == callId) {
          activeConnection = null
          try {
              conn.setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
              conn.destroy()
          } ...
      }
  }
  ```
- **问题**：
  1. 来电响铃时 `IncomingCallWatcher` 调用 `CallSystemIntegration.placeIncomingCall` 创建 `MaodouchatConnection`，其 `init` 立即挂起 35 秒的 `ringTimeoutRunnable`。
  2. 当用户通过**应用内来电页（`IncomingCallRoute`）点击接听**（而非点击系统原生 Telecom UI）时，**没有任何路径通知 `MaodouchatConnection` 切为 `setActive()` 或取消 `ringTimeoutRunnable`**。结果通话接通后到第 35 秒，`ringTimeoutRunnable` 准时触发并向 `CallActionBus` 广播 **`requestHangUp(callId, notifyPeer = true)`**，**把正在进行中的合法通话强行挂断！**
  3. 即便调用了 `MaodouchatConnectionService.finishConnection(callId)`（`:50-61`），该方法也直接调 `setDisconnected`/`destroy` 而**未设置 `conn.finished = true`、未 `mainHandler.removeCallbacks(ringTimeoutRunnable)`**，定时器仍会在 35 秒后照常触发。
- **影响**：**在支持 Telecom 的设备上，几乎所有在应用内接听的音视频来电都会在响铃起第 35 秒被自动挂断并向对端发送 hang-up**。
- **建议修法**：为 `MaodouchatConnectionService` 增加 `markAnswered(callId)`（切 `setActive()` 并移除 `ringTimeoutRunnable`）由 `CallViewModel` 接听成功时调用；`finishConnection(callId)` 改为调用 `conn.finish(DisconnectCause(DisconnectCause.LOCAL))` 确保标志与回调一并清理。

#### C-17 [P0] `MainActivity.onUserLeaveHint` 用已填充路由与模式串 `Routes.CALL` 做等值比较导致通话 PiP 100% 不可达；来电页进 PiP 后 `autoEnterEnabled` 永不复位
- **位置**：
  - `app/src/main/java/com/maodouchat/MainActivity.kt:238-245,353-374`
  - `app/src/main/java/com/maodouchat/navigation/NavRoutes.kt:23`
- **代码证据**：
  ```kotlin
  // NavRoutes.kt:23
  const val CALL = "call/{contactId}/{contactName}/{callType}"

  // MainActivity.kt:238-245,356-371
  val filledRoute = backStackEntry?.let { entry ->
      ...
      ScreenSecurePolicy.fillRoutePattern(entry.destination.route, map)
  } ?: routePattern
  currentNavRoute = filledRoute ?: routePattern
  ...
  val route = currentNavRoute
  val inCall = route == Routes.CALL || route == Routes.INCOMING_CALL // filledRoute="call/u1/Bob/VIDEO" 永不等于模式串！
  ...
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      builder.setAutoEnterEnabled(true).setSourceRectHint(rect)
  }
  enterPictureInPictureMode(builder.build())
  ```
- **问题**：
  1. `currentNavRoute` 保存的是参数替换后的 `filledRoute`（如 `"call/u_123/Bob/VIDEO"`），而 `Routes.CALL` 是未替换的模板串 `"call/{contactId}/{contactName}/{callType}"`。因此通话中 `route == Routes.CALL` **恒为 `false`**，用户按 HOME 键**永远无法进入通话画中画（PiP）**。
  2. 仅无参数的 `Routes.INCOMING_CALL` 能命中 `inCall`；而在 Android 12+（API 31+）一旦由 `INCOMING_CALL` 调用 `builder.setAutoEnterEnabled(true)`，Activity 后续离开通话页时**从未调用 `setPictureInPictureParams(Builder().setAutoEnterEnabled(false).build())` 复位**，导致用户回到普通聊天页/设置页按 HOME 时整机仍会被系统自动缩进 PiP 小窗。
- **影响**：通话中画中画功能完全失效；触发过来电 PiP 后离开通话会污染整机 HOME 退后台行为。
- **建议修法**：保存 `currentRoutePattern = routePattern`（或改用 `route == Routes.INCOMING_CALL || route?.startsWith("call/") == true`）；在 `LaunchedEffect(routePattern)` 中随是否在通话页实时调用 `setPictureInPictureParams` 动态开关 `setAutoEnterEnabled(inCall)`。

#### C-18 [P1] `IncomingCallWatcher` 一次性固化 `signalOwnerUserId` 存在登录态竞态，且响铃前同步网络拉取全量用户目录阻塞来电 UI
- **位置**：
  - `app/src/main/java/com/maodouchat/call/IncomingCallWatcher.kt:57-70,345-357`
  - `app/src/main/java/com/maodouchat/ui/navigation/CallNavigation.kt:36-45`
- **代码证据**：
  ```kotlin
  // IncomingCallWatcher.kt:57-70
  scope.launch {
      val signalOwnerUserId = CurrentSession.ownerUserId() // 仅在启动瞬间读一次！
      ...
      dispatcher.callSignalingEvents.collect { event ->
          if (signalOwnerUserId.isBlank() || !BackgroundSessionGate.mayContinue(expectedUserId = signalOwnerUserId)) {
              return@collect
          }
  // IncomingCallWatcher.kt:354（落 pending 与响铃前先网络拉取全量 /api/users！）
  UserNetworkRepository().users(liveToken).getOrNull()?.find { it.id == fromUserId }?.name
  ```
- **问题**：
  1. `IncomingCallObserver` 用 `remember(context, navController)` + `LaunchedEffect(watcher)` 挂载；虽然 `NavGraph.kt:184` 在 `LOGIN`/`INCOMING_CALL` 时卸载，但只要冷启动路由尚未切离或账号快速切换时未经过 `LOGIN` 卸载，`:58` 捕获的 `signalOwnerUserId` 为空或为旧账号 ID，**永久静默丢弃所有后续 WS 来电信令**（对照同文件 `:38` 自己都在轮询等待 `CurrentSession.hasSession()` 就绪，说明启动时 `ownerUserId` 确实可能为空）。
  2. `resolveCallerAndNavigate`（`:345-357`）在 `IncomingCallCoordinator.setPending(...)` 与 `navigateToIncomingCall()` **之前**，直接走网络 `UserNetworkRepository().users(liveToken)` 拉取全量用户列表而非先查本地 Room `userDao().getUserById(fromUserId)`；弱网下会被 30 秒 HTTP 超时直接拖死，导致来电不响或等响铃时对端早已超时挂断。
- **影响**：冷启动边缘态 WS 来电全丢；弱网下接不到来电或响铃严重滞后。
- **建议修法**：在 `callSignalingEvents.collect` 内按每条事件动态读取 `CurrentSession.ownerUserId()` 并配合 `BackgroundSessionGate`；`resolveCallerAndNavigate` 先读本地 Room `userDao().getUserById(fromUserId)` 立即拉起响铃，缺失时仅异步回填昵称。

---

### 3.6 安全、密聊隐私、PIN 锁与加密并发

#### C-19 [P1] `DefaultSecretConversationController` 冷启动主线程查库 fail-open 丢失 `FLAG_SECURE`、DB 重建泄漏两路收集器、7 处 `catch` 吞咽取消
- **位置**：
  - `app/src/main/java/com/maodouchat/security/DefaultSecretConversationController.kt:46-98,163-187,210-224`
  - `app/src/main/java/com/maodouchat/MainActivity.kt:273-283`
  - `app/src/main/java/com/maodouchat/MaodouchatApp.kt:519`
- **代码证据**：
  ```kotlin
  // DefaultSecretConversationController.kt:86-97（同步方法，MainActivity:275 在 Main 线程调用！）
  val isSecret = if (isInitialized) {
      secretChatIds.contains(conversationId)
  } else {
      runCatching { database.chatDao().isSecretChatBlocking(conversationId) }.getOrDefault(false) // 主线程抛 IllegalStateException → 被吞成 false！
  }
  val isPinConfigured = if (isInitialized) {
      lockedChatIds.contains(conversationId)
  } else {
      runCatching { database.chatLockDao().isChatLockedBlocking(conversationId) }.getOrDefault(false) // 同上 fail-open！
  }
  ```
- **问题**：
  1. **冷启动 fail-open 泄漏 `FLAG_SECURE`**：`MainActivity.kt:275` 在 Compose `LaunchedEffect`（`Dispatchers.Main`）上调用同步方法 `capabilities(chatId)`。冷启动经通知/深链直达密聊时 `isInitialized` 尚未置 `true`，代码回退执行 `isSecretChatBlocking` / `isChatLockedBlocking`。因 `AppDatabase` 未开启 `allowMainThreadQueries`，Room 在主线程必抛 `IllegalStateException`，随后被 `runCatching { ... }.getOrDefault(false)` 吞成 **`isSecretChat = false, isLocked = false`**，导致 `MainActivity.kt:300` **立即撤掉原本乐观开启的 `FLAG_SECURE`**！
  2. **协程泄漏**：`init` 在全局 `applicationScope` 启动两个无限 `collectLatest`（`:56-78`），但该类未提供 `close()/stop()`，`MaodouchatApp.rebuildLocalStorage()`（`:519`）仅置空引用，旧收集器持续泄漏在 `applicationScope` 上观察已关闭 DB。
  3. **吞咽 `CancellationException`**：`:52,63,75,165,172,185,214,222` 共 8 处 `catch (e: Exception)` 均未重抛 `CancellationException`。
- **影响**：冷启动点通知进密聊瞬间失去防截屏保护（可截屏/进最近任务快照）；换号重建 DB 持续泄漏后台 Flow 收集器。
- **建议修法**：`MainActivity.kt:275` 改调 `suspend fun getCapabilities(chatId)`（已在 IO 线程执行，`:100`）；同步 `capabilities()` 在未初始化且查库抛错时 fail-closed（或交由 IO 桥接）；为控制器持有一个可取消子 `Job` 并在 `rebuildLocalStorage()` 中取消；8 处 `catch` 补齐 `CancellationException` 重抛。

#### C-20 [P1] `SecretSurfaceWatchdogWorker` 换卡（SIM 变更）仅清活跃内存面不擦磁盘密聊媒体；`DisappearingMessageDestructionWorker` 登出未取消且 `REPLACE` 推迟旧消息销毁
- **位置**：
  - `app/src/main/java/com/maodouchat/security/SecretSurfaceWatchdogWorker.kt:34-38`
  - `app/src/main/java/com/maodouchat/security/SecretChatSession.kt:20-33`
  - `app/src/main/java/com/maodouchat/security/DisappearingMessageDestructionWorker.kt:31-35,76-80`
  - `app/src/main/java/com/maodouchat/security/DefaultSecretConversationController.kt:143-148`
- **代码证据**：
  ```kotlin
  // SecretSurfaceWatchdogWorker.kt:34-38
  SimChangeWatcher(app) { simChanged = true }.checkNow()
  if (simChanged) {
      SecretChatSession.clearAllSurfaces(app) // 只遍历内存 activeSecretSurfaceChatIds()！
  }
  // DisappearingMessageDestructionWorker.kt:32,76-79
  if (!expectedOwnerId.isNullOrBlank() && liveUserId != null && expectedOwnerId != liveUserId) ... // liveUserId == null（已登出）竟然放行！
  WorkManager.getInstance(...).enqueueUniqueWork(uniqueName, ExistingWorkPolicy.REPLACE, request) // 同一 chatId 新消息覆盖推迟旧到期时间！
  ```
- **问题**：
  1. SIM 换卡防盗用场景通常发生在关机换卡重启后的后台 Worker 周期，此时内存态 `SecretChatSurfacePolicy.activeSecretSurfaceChatIds()` 为空集，`SecretChatSession.clearAllSurfaces(app)` **不会删除任何磁盘密聊明文媒体或搜索索引**（对照 `SecureSessionManager.kt:305` 已专门补调 `MediaCache.deleteAllSecretChatMedia(context)`）。
  2. `SecureSessionManager` 登出时未取消 tag `"disappearing_messages"` 的销毁 Worker；且 `DisappearingMessageDestructionWorker.kt:32` 在 `liveUserId == null`（已登出）时未拦截，反而继续打开 SQLCipher 扫描并重排任务。
  3. `armOnRead` 按 `chatId` 调度 `ExistingWorkPolicy.REPLACE`：若消息 M1 在 `t=0` 设 30s 销毁（`t=30s` 到期），`t=20s` 新消息 M2 已读后以 `delay=30s` `REPLACE` 同一任务，会把该会话的销毁触发推迟到 `t=50s`，持续收消息可无限推迟旧阅后即焚消息的后台销毁。
- **影响**：换卡防护在真实重启换卡场景下形同虚设；密聊/阅后即焚消息在持续聊天期间超过 TTL 仍滞留本地库。
- **建议修法**：`SecretSurfaceWatchdogWorker` 检测到 SIM 变更时调用 `MediaCache.deleteAllSecretChatMedia(app)` 并遍历 `chatDao().listSecretChatIds()` 彻底销毁；`SecureSessionManager` 增加 `cancelAllWorkByTag("disappearing_messages")`；`DisappearingMessageDestructionWorker` 在 `liveUserId.isNullOrBlank()` 时早退，且 `armOnRead` 改用 `getEarliestExpiryAfter(now)` 计算最早到期时间调度（只提前不推迟）。

#### C-21 [P1] `ChatLockRepository` 限流器按实例新建导致 PIN 防暴破可轻易绕过；`SenderKeyRetryManager.redistributeNow` 漏加 `processMutex`
- **位置**：
  - `app/src/main/java/com/maodouchat/data/repository/ChatLockRepository.kt:13-16,30-35`
  - `app/src/main/java/com/maodouchat/chatdetail/ChatDetailDataAccess.kt:74-75`
  - `app/src/main/java/com/maodouchat/crypto/SenderKeyRetryManager.kt:147-175,241-244`
- **代码证据**：
  ```kotlin
  // ChatLockRepository.kt:13-16 & ChatDetailDataAccess.kt:74-75
  class ChatLockRepository(
      private val dao: ChatLockDao,
      private val limiter: RateLimiter = ChatLockPinPolicy.newLimiter(), // 每个实例独立新建内存 RateLimiter！
  )
  fun chatLockRepo() = ChatLockRepository(MaodouchatApp.instance.database.chatLockDao()) // 每次进会话新建！

  // SenderKeyRetryManager.kt:147-168（对比 :244 ensureCoverageNow 加了 processMutex.withLock）
  suspend fun redistributeNow(chatId: String): Boolean {
      ... // 无 processMutex.withLock！
      val epoch = distributor.redistribute(task, liveToken, userId)
  ```
- **问题**：
  1. `ChatLockRepository` 将 `RateLimiter` 保存在实例字段中，而 `ChatDetailDataAccess.chatLockRepo()` 每次打开聊天页均 `new ChatLockRepository(...)`——用户输错 5 次触发 30 秒锁定后，只需**按返回键退出再重新点进该锁定会话**，限流计数器即刻归零，可无限次高速暴破 4-6 位聊天 PIN。
  2. `SenderKeyRetryManager` 的 8.51 修复专门把 `ensureCoverageNow` 纳入 `processMutex` 防止与 60s 循环/Worker 并发 `redistribute` 产生双 SKDM 与双密钥重置，但**遗漏了用户手动触发的 `redistributeNow(chatId)`**（`:147-175`）。
- **影响**：会话 PIN 锁防暴力破解机制完全失效；群加密异常页点击「立即重发」时可与后台重试循环竞态导致群密钥错乱。
- **建议修法**：将 `ChatLockRepository` 默认 `limiter` 改为进程级共享单例（或在 `ChatLockEntity`/加密偏好持久化 `failedAttempts`/`lockedUntil`，并在登出清会话时重置）；将 `SenderKeyRetryManager.redistributeNow` 的 `get → redistribute → verify → delete` 整段纳入 `processMutex.withLock`。

---

### 3.7 应用更新、AI 工具链与主线程阻塞

#### C-22 [P1] `OfficialApkInstaller` 的 `signerDigests` 复用 `ThreadLocal<MessageDigest>` 漏调 `reset()`、吞咽取消且无下载上限；`AppUpdateDownloadWorker` 后台拉起安装器易被 Android 10+ BAL 拦截
- **位置**：
  - `app/src/main/java/com/maodouchat/update/OfficialApkInstaller.kt:30-32,61-94,186-190,206-224`
  - `app/src/main/java/com/maodouchat/update/AppUpdateDownloadWorker.kt:32-36`
- **代码证据**：
  ```kotlin
  // OfficialApkInstaller.kt:30-32,186-190（同 S1 C-15 类缺陷，独立存在于 app/update）
  // 注释自称 "取用前先 reset"，但 signerDigests 漏调 reset()！
  return signatures.map { signature ->
      sha256Digest.get()
          .digest(signature.toByteArray())
          .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
  }.toSet()

  // OfficialApkInstaller.kt:91-94
  } catch (error: Exception) { // 吞咽 CancellationException，且 :62 execute() 未挂接 Call.cancel()
      target.delete()
      return@withContext Result.failure(error)
  }

  // AppUpdateDownloadWorker.kt:33-35
  onSuccess = { file ->
      OfficialApkInstaller.promptInstall(applicationContext, file) // 后台 Worker 调 startActivity！
      Result.success()
  }
  ```
- **问题**：
  1. `signerDigests` 直接使用 `sha256Digest.get().digest(...)` 而未先调用 `.reset()`；若该 IO 线程此前在 `sha256(file)` 读取途中发生 `IOException` 中断，残留字节将污染首个证书摘要，导致合法官方 APK 签名校验失败。
  2. `downloadAndVerify` 在 `suspend` 路径中 `catch (error: Exception)` 吞咽 `CancellationException`，且流式写入未设最大字节上限。
  3. `AppUpdateDownloadWorker` 在下载完成后直接从后台 `Worker` 调用 `context.startActivity(intent)`；在 Android 10+（及 `targetSdk = 36`）当用户切出应用等待下载完成时，系统 Background Activity Launch（BAL）限制会静默拦截安装器弹窗，且 `Worker` 返回 `Result.success()` 无任何通知提示用户点击安装。
- **影响**：异常重试后偶发误拒合法更新包；切后台下载完更新后静默消失、无安装入口。
- **建议修法**：`:187` 改为 `sha256Digest.get().also { it.reset() }.digest(...)`；重抛 `CancellationException` 并加下载上限与 `Call.cancel()`；`AppUpdateDownloadWorker` 后台完成时发一条带安装 `PendingIntent` 的本地通知（前台时可直接拉起）。

#### C-23 [P2] `MaodouAgentService` 主线程 `runBlocking` 落盘、切换会话不取消 `turnJob` 串写消息、异常卡死 `RUNNING`；每次 AI 调用新建 `OkHttpClient`；`AgentMessagingSendTools` 绕过发送门面
- **位置**：
  - `app/src/main/java/com/maodouchat/ai/agent/MaodouAgentService.kt:50,68-75,91,118,130-190`
  - `app/src/main/java/com/maodouchat/ai/agent/LocalAiRoomAccess.kt:21-23`
  - `app/src/main/java/com/maodouchat/ai/agent/LocalAiTextTasks.kt:24,34,53,69,86`
  - `app/src/main/java/com/maodouchat/ai/agent/AgentMessagingSendTools.kt:20-49`
- **代码证据**：
  ```kotlin
  // MaodouAgentService.kt:68-75（切会话不 cancel turnJob！）
  fun switchSession(id: String) {
      currentSessionId.value = id
      messages.clear()
      messages.addAll(sessions.firstOrNull { it.id == id }?.messages.orEmpty())
      ...
  }
  // MaodouAgentService.kt:137-158（无 try/catch 复位 ballState；每次 new OkHttpClient；Main 线程调 persist -> runBlocking）
  turnJob = app.applicationScope.launch {
      AgentSessionEngine(
          complete = { p, messages, tools, onDelta ->
              OpenAiCompatClient.complete(..., HttpClients.chatModel(p.clampedTimeoutSeconds().toLong()))
          }, ...
      ).runTurn(...).collect { event ->
          withContext(Dispatchers.Main) {
              ...
              is AgentTurnEvent.AssistantFinal -> { ... persist(context) } // persist -> LocalAiRoomAccess.onDb(runBlocking)！
  ```
- **问题**：
  1. `init`/`send`/`rejectPending`/`AssistantFinal` 均在主线程调用 `persist(context)` → `LocalAiRoomAccess.onDb`（`runBlocking { withContext(Dispatchers.IO) }`），主线程同步等待 SQLCipher 加密写盘。
  2. `switchSession` 不取消正在运行的 `turnJob`，上一会话的流式回复与最终消息会直接写进用户刚切入的新会话并持久化。
  3. `runEngine` 启动的 `turnJob` 无 `try/catch/finally`，任何未捕获异常会令 `ballState` 永久卡在 `BallState.RUNNING`（输入框锁死）。
  4. `MaodouAgentService.kt:140` 与 `LocalAiTextTasks.kt:24,34,53,69,86` 每次模型请求都调用 `HttpClients.chatModel(...)` 新建一个含独立 `Dispatcher` 线程池的 `OkHttpClient`（未按 `timeoutSeconds` 缓存复用）。
  5. `AgentMessagingSendTools.sendText` 直接拼 `<meta>` 并调 `MessagingV2MessageGateway.stageAndEnqueue`，绕过了 `ConversationCommandFacade`、幂等键与 `MaodouchatApp.emitMessageSent`（列表预览不刷新）。
- **影响**：AI 助手切换会话串内容、偶发输入锁死、主线程卡顿、线程池膨胀、Agent 发消息不更新会话列表预览。
- **建议修法**：`switchSession` 先 `cancelTurn()`；`runEngine` 包裹 `try/finally` 确保退出必复位 `ballState`；`persist` 改为异步 IO 协程写盘；`HttpClients.chatModel(timeoutSeconds)` 按超时桶缓存复用 `OkHttpClient`；`AgentMessagingSendTools.sendText` 接入 `ConversationCommandFacade` 并触发预览刷新。

#### C-24 [P2] 零散健壮性与安全卫生缺陷：`TokenManager` 主线程 `Thread.sleep`、`NotificationIntentConsumer` 忽略认证门闩结果、`AiProfileRepository` 未清零口令、`ImageOcrScan` 锁表异常 fail-open
- **位置**：
  - `app/src/main/java/com/maodouchat/network/TokenManager.kt:72-86,103-121,229-235`、`app/src/main/java/com/maodouchat/MaodouchatApp.kt:267`
  - `app/src/main/java/com/maodouchat/notification/NotificationIntentConsumer.kt:64-67`
  - `app/src/main/java/com/maodouchat/data/repository/AiProfileRepository.kt:67-70`
  - `app/src/main/java/com/maodouchat/ai/ImageOcrScan.kt:24-32`
- **问题**：
  1. `TokenManager` 注释宣称延迟初始化避开启动主线程，但 `MaodouchatApp.onCreate()` `:267` 与 `MainActivity.AppNav` `:338` 均在主线程调用 `getUserId()`/`isLoggedIn()`；一旦 Keystore 瞬时异常，`readPrefsWithRetry`（`:112`）在主线程同步 `Thread.sleep(40ms + 80ms)`，`isLoggedIn()` 连读 5 键最坏阻塞主线程 **600ms**。
  2. `NotificationIntentConsumer.kt:64-67` 调用 `AppLinkAuthGate.evaluate(destination = dest, isLoggedIn = tokenManager.isLoggedIn())` 却**完全丢弃了返回值**（实际等待登录由 `MainActivity.kt:312` `NotificationTargetReplayPolicy` 兜底，此处为无效调用）。
  3. `AiProfileRepository.kt:67-70` 获取 SQLCipher `passphrase: ByteArray` 后未在 `finally` 中 `passphrase.fill(0)` 清零内存副本（对照 `DatabaseLifecycle.kt:65` 已清零）。
  4. `ImageOcrScan.kt:24-32` 查询 `chatLockDao().listLockedChatIds()` 异常时返回 `emptySet()`（fail-open），与同文件 `:53-61` `secretChatIds` 异常返回 `null` 中止扫描（fail-closed）不一致，DB 抖动时可能将 PIN 锁定会话的图片送入 OCR 与本地搜索索引。
- **建议修法**：将 `MaodouchatApp.onCreate` 的 `TokenManager` 读取后移至 IO 协程并消除主线程 `Thread.sleep`；消费或移除 `NotificationIntentConsumer` 处的死 `AppLinkAuthGate.evaluate` 调用；`AiProfileRepository.openAndInitDatabase` 补 `finally { passphrase.fill(0) }`；`ImageOcrScan` 的 `lockedChatIds` 改为异常返回 `null` 中止扫描。

---

## 4. 疑似清单（需运行或真机验证）

| 编号 | 位置 | 疑似问题 | 需要的验证手段 |
| --- | --- | --- | --- |
| **S-01** | `MaodouchatApp.kt:121-124,144-152,501-520`、`MessagingV2Runtime.kt:153-171,218-231` | `@Synchronized fun rebuildLocalStorage()` 持有 `MaodouchatApp.this` 监视器锁的同时执行 `runBlocking { _messagingV2Runtime?.stop() }`；若当时 IO 线程正运行 `syncOnce` 持有 `syncMutex` 并首次触发 `app.senderKeyRetryManager` / `app.database` / `app.signalProtocol` 的 `synchronized(this)` 懒初始化，将产生经典的 **Monitor ↔ Mutex AB-BA 死锁**。 | 在单测/真机中构造 `_senderKeyRetryManager == null` 且 `syncOnce` 持有 `syncMutex` 时并发调用 `rebuildLocalStorage()`，观察线程 dump 是否死锁。 |
| **S-02** | `MaodouchatApp.kt:384-417` | 进程内 5 分钟定时清理过期阅后即焚消息时，删除了 `messages` 行、媒体缓存和通知中心条目，但**未更新 `ChatEntity.lastMessage` 预览也未发出 `emitChatListPreviewRefresh`**；若会话最后一条消息正是已过期的阅后即焚消息，会话列表可能继续残留其明文摘要。 | 开启阅后即焚后返回会话列表等待过期，观察 5 分钟后台清理后列表摘要是否仍显示已销毁正文。 |
| **S-03** | `DatabaseLifecycle.kt:16-20`、`AppDatabase.kt:124` | 生产构建（`BuildConfig.DEBUG == false`）`allowRecreate = false`：当发生 Android Keystore 密钥失效（如部分厂商系统升级/恢复备份/锁屏重置导致 `EncryptedSharedPreferences` 读口令失败）时，`AppDatabase.getInstance()` 每次启动直接抛出异常无限闪退，用户无 UI 自助恢复/重建入口，只能手动清应用数据。 | 在 Release 签名包上模拟破坏 `secure_database_key_prefs` 或替换损坏 `maodouchat.db`，观察是否进入不可恢复闪退环。 |
| **S-04** | `CallForegroundService.kt:148-163`、`AndroidManifest.xml:168-171` | Android 14+（`targetSdk = 36`）从后台启动 `microphone|camera` 类型 FGS 需要满足后台豁免（如由 Telecom/用户点击/高优先级通知触发）且已授予对应运行时权限；当后台来电自动尝试拉起 `CallForegroundService` 且权限被拒或不在前台豁免窗口时，`startForegroundService` 失败被 `:160` 静默吞掉，用户无提示且通话可能在退后台后被系统掐断。 | 在 Android 14/15/16 真机后台收来电并分别在授权/拒权状态下接听，检查 logcat `ForegroundServiceStartNotAllowedException` / `SecurityException` 及后台通话存活情况。 |
| **S-05** | `PushKeepAliveService.kt:80-81` | `wakeLock?.acquire(10 * 60 * 1000L)` 仅申请 10 分钟后自动释放且不再续期，而 `wifiLock?.acquire()`（`WIFI_MODE_FULL_HIGH_PERF`）在整个服务存活期持续持有直至 `onDestroy()`。长期开启保活在 Doze 模式下既可能 10 分钟后 CPU 休眠导致 20s 应用层心跳延迟触发误断连，又可能因持续 `HIGH_PERF` WifiLock 显著增加待机耗电。 | 真机开启保活息屏进入 Doze（`adb shell dumpsys deviceidle force-idle`）观察 30 分钟内 WS 心跳断连频率与 `batterystats` 耗电。 |
| **S-06** | `Network` / `ApiService.kt:369-390` | `executeStreamingCall` 未自带 `withContext(Dispatchers.IO)`（依赖调用方切换，当前 `MediaDownloadApiClient` 两处已包 `Dispatchers.IO`），但该方法为 `internal` 暴露，未来新增流式端点若直接从 Main 调用会触发 `NetworkOnMainThreadException`。 | 审查所有未来调用点或直接下沉 `withContext(Dispatchers.IO)` 至 `executeStreamingCall` 内部并通过单测验证。 |
| **S-07** | `ChatRepository.kt:46-51,125-133` | `getChatById` 与 `findCachedDirectChat` 每次调用都 `userDao.getAllUsers().firstOrNull()` 加载**全库所有用户**拼 `userMap`，在联系人数量上千且高频调用（如批量投影/离线发送解析/Widget 刷新）时存在明显的 O(N) 内存与查询放大。 | 在 2,000+ 用户的 SQLCipher 测试库下用 Benchmark/StrictMode 测 `getChatById` 与 Widget 刷新耗时。 |

---

## 5. 取舍清单（有意为之，不列为缺陷）

| 位置 | 代码行为 | 为何属于有意取舍 |
| --- | --- | --- |
| `androidx/compose/material/icons/**`（4 文件，164 处 `!!`）及业务非 UI 7 处 `!!` | 图标文件标准懒加载模板 `if (_icon != null) return _icon!!`；7 处业务 `!!`（`AiTaskReminderSchedule.kt:39`、`AttachmentDownloadCoordinator.kt:39`、`SignalSessionManager.kt:41`、`MediaUploadApiClient.kt:190`、`PushKeepAliveService.kt:110`、`OnDemandStickerStore.kt:200`、`LinkPreviewRepository.kt:69`） | 均为标准生成代码或紧邻前置非空守卫 / `ConcurrentHashMap.compute` 非空 lambda 返回值，不会引发实际 NPE；仅建议顺手改为 `?:` / 局部变量以清零业务代码 `!!`。 |
| `FakeChatManager.kt:64-68,252-257` & `MaodouchatApp.kt:266-278` | 硬性拒绝开启假聊天与隐藏桌面图标，并在每次 `onCreate()` 恢复 `MainActivity` 组件启用状态 | 注释明确说明为防止 OEM 桌面无法通过拨号盘暗码恢复导致用户永久锁死（只能卸载），属有意安全熔断取舍。 |
| `VoicePlayer.kt:242,257,261,396`、`NotificationInfrastructure.kt:173,195`、`CallForegroundService.kt:160,168`、`MaodouchatConnectionService.kt:180`、`WebRTCManager.kt:728,733,895`、`GifLibrary.kt:134` | 非 `suspend` 的硬件/系统 API 清理与兼容反射中使用空 `catch` | 均不在协程挂起路径上（不吞 `CancellationException`），处理的是 `MediaPlayer.release`/`AudioManager`/`SecurityException`/反射不可见/`restartIce` 等尽力而为系统调用；仅 `VoicePlayer.kt:238-243` 外层 `try/catch` 冗余可清理。 |
| `TokenManager.kt:376-393` | `clear()` 在 `prefs.commit()` 返回 `false` 时不复位 `sessionTerminating = false` | 注释明确说明为 fail-closed 防旧 JWT 借尸还魂，防止存储写失败被误判成登出成功。 |
| `PushKeepAliveService.kt:31-37` | 移除 MediaSession 与假来电伪装，全模式统一降级为 `dataSync` FGS | P07 明确合规决策：遵守 Android 后台限制，禁止假媒体/假通话绕过系统管控（但需补齐 C-14 的 `onTimeout` 适配）。 |
| `DatabaseLifecycle.kt:22-27,79-90` | 仅 Debug 构建在打不开加密库时备份 `.bak` 并自动重建，Release 不自动删库 | 明确防止生产环境因瞬时 SQLCipher 错误静默擦除用户唯一加密消息与 Signal 身份（配套恢复入口见 S-03）。 |

---

## 6. 与 `docs/full-project-refactor-checklist.md` 对照（A01–A05、P03、P05–P09、Q01–Q06）

| 条目 | 清单状态 | 本轮 S3 代码实测现状 | 差异判定 |
| --- | --- | --- | --- |
| **A01 构建、依赖与装配** | `[~]` | 17 模块单向依赖与 `ClientArchitectureTest` 已建立；但 `MaodouchatApp.kt` 仍 684 行且混用可重置字段与不可重置 `by lazy` 仓库（C-02），`MaodouchatApp.instance` 仍被 `ChatDetailDataAccess`/`LoginAccess`/`AppRuntime`/`AgentToolHost`/`LinkPreviewRepository` 等 10+ 非 UI 入口直读。 | **标注 `[~]` 准确**（装配与生命周期重置未闭环） |
| **A02 账号、登录、认证与会话** | `[~]` | `TokenRefreshSingleFlight`（清单勾 `[x]`）在生产代码 **0 调用**，`ApiService` 仍自维护 `refreshMutex` 且 `WebSocketTransport` 刷新漏传失败 token 引发 401 死循环（C-09）；`SessionCoordinator` 仍 0 实现；换号清理漏 `MaodouAgentService`（C-03）、漏重启 `MessagingV2Runtime`（C-02）、删库与停服务顺序倒置（C-04）。 | **子项 `[x]` 存在虚勾；A-B-A 换号 Gate 存在多个 P0 缺口** |
| **A03 Room、SQLCipher 与本地数据生命周期** | `[~]` | `AppDatabase`（144 行）与 `DatabaseLifecycle`/`DatabaseMigrations` 分离清晰；但 `messages -> chats` 外键在 V2 新会话后台首消息路径会直接崩并阻塞收件箱（C-05）；`NotificationCenterRepository`/`LocalAiRoomAccess` 仍以 `runBlocking(IO)` 承接同步 API；`CallLogStore` 仍存 `SharedPreferences` JSON；独立库 `AiProfileRepository` 口令未清零（C-24）。 | **标注 `[~]` 准确**（需补记 C-02/C-05） |
| **A04 网络 API 与错误模型** | `[x]` | 领域 API 拆分与 `HttpClients` 共享连接池已落地；但：① `ApiService.executeForText`（20+ 端点）仍直抛原始 HTTP body 文本而非 `ApiException`（C-11）；② `ServerSwitchTransaction` 切服顺序与回滚损坏（C-11）；③ `MediaDownloadApiClient.downloadPostImage` 未校验 host 即发 JWT（C-10）；④ AI 客户端每次请求新建 `OkHttpClient` 绕过连接/调度收敛（C-23）。 | **勾 `[x]` 过早**（需回退 `[~]` 并修 C-10/C-11） |
| **A05 WebSocket 与实时事件** | `[x]` | `AccountScopedRealtimeConnectionManager` 与 `RealtimeEventDispatcher` 分层清晰；但 `WebSocketTransport.refreshTokenThenReconnect()` 漏传失败 JWT 导致 401/1008 无限重连死循环（C-09），且 `:pushdaemon` 多进程会拉起第二条并发 WS 连接（C-01）。 | **勾 `[x]` 存在 P0 回归**（C-01、C-09） |
| **P03 音视频通话与 WebRTC** | `[~]` | `CallSessionMachine`/出站游标/入站幂等/6 人上限策略已落地；但存在两处 P0 级系统集成缺陷：`MaodouchatConnection` 35s 振铃定时器在应用内接听时不取消导致第 35 秒强挂通话（C-16），以及 `MainActivity` 通话 PiP 路由比对恒为 `false`（C-17）；另有 `IncomingCallWatcher` 固化 `ownerUserId` 与响铃前全量拉用户表（C-18）、`WebRtcNativeLibraryLoader` 吞取消且未复核重定向（C-10）。 | **标注 `[~]` 准确，但新增两处 P0 阻断（C-16/C-17）** |
| **P05 安全中心、应用锁、PIN 锁、TOTP 与设备管理** | `[x]` | **重大名实不符**：清单作为完成依据的 `DefaultPinLockRepository`、`DeviceRevocationCoordinator`、`TotpCoordinator` 在 `app/src/main/**` **全为 0 生产调用**（仅测试调用）！线上真实聊锁仍用 `ChatLockRepository`，其限流器按实例新建可返回重进绕过防暴破（C-21）；密聊冷启动 `capabilities()` 主线程 fail-open 丢 `FLAG_SECURE`（C-19）；换卡看门狗不擦磁盘密聊缓存（C-20）。 | **明显虚勾（应回退为 `[~]`）** |
| **P06 AI、本地 Agent、改写、摘要与工具调用** | `[~]` | `AgentToolPorts` 仍直接暴露 `AppDatabase`、`MessagingV2Outbox` 给工具且 `AgentMessagingSendTools` 绕过 `ConversationCommandFacade`（C-23）；`MaodouAgentService` 无账号隔离、登出不清理、切会话不取消 `turnJob`、主线程 `runBlocking` 落盘（C-03、C-23）；`ImageOcrScan` 锁表异常 fail-open（C-24）。 | **标注 `[~]` 准确，存在跨账号隐私 P0（C-03）** |
| **P07 Push、后台保活与本地通知** | `[~]` | 4 个垂直通知服务拆分与 `AppNotifier` 删除确已完成；但：① `:pushdaemon` 独立进程拉起全套 `MaodouchatApp.onCreate()` 破坏 SQLCipher/Signal 单进程不变量（C-01）；② `PushKeepAliveService` 缺 Android 15+ `dataSync` FGS `onTimeout()` 且断网未解绑 `bindProcessToNetwork`（C-14）；③ 通知栏快捷回复/标已读在 API 34+ 100% 死链（C-12）。 | **标注 `[~]` 准确，但存在两处 P0 级系统缺陷（C-01/C-12）** |
| **P08 Navigation、Activity、深链与系统入口** | `[~]` | `NavRoutes`/`AppLinkRouter`/7 控制器收口已大部分落地；但 `NotificationIntentConsumer.kt:64` 调用 `AppLinkAuthGate.evaluate` 却丢弃返回值（C-24），`MainActivity.kt:357` 通话 PiP 路由比对恒失败且未复位 `autoEnterEnabled`（C-17），`MainActivity.kt:257` `LaunchedEffect` 读非 Compose `State` 的 `@Volatile sessionGeneration`。 | **标注 `[~]` 准确**（需补记 C-17、C-24） |
| **P09 Widget、应用更新、安装与发布渠道** | `[x]` | 签名/SHA/versionCode 校验框架和 `ConversationWidgetProvider` G338 修复均已到位；但：① `OfficialApkInstaller.signerDigests` 漏调 `MessageDigest.reset()` 且吞 `CancellationException`（C-22）；② `AppUpdateDownloadWorker` 后台直接 `startActivity` 易被 BAL 拦截（C-22）；③ `ConversationWidgetData.startSync` 错传 `ELAPSED_REALTIME` 首触发时刻，且登出未刷新清空小组件（C-04、C-15）。 | **勾 `[x]` 存在残余缺陷**（C-15、C-22） |
| **Q01–Q06 测试、迁移与质量保障** | `Q01 [x]` / `Q02–Q06 [~]` | Q01 单测覆盖面广（含大量纯策略 fuzz），但因为关键集成路径多在 `app/` 接线层（如多进程 `:pushdaemon`、换号重建 `MessagingV2Runtime`、新会话首消息外键、API 34 `NotificationQuickReplyReceiver`、Telecom 35s 定时器），单测 mock 绕过了这些真实装配边界，导致本轮检出 8 条 P0 均落在**跨组件装配与 Android 平台契约**上；Q02 仍缺 SQLCipher 故障注入与真实旧库数据 fixture；Q04 仍缺同进程 A-B-A 换号 E2E（若存在，C-02 与 C-03 会第一时间暴露）。 | **单测强、集成/平台契约覆盖弱**（建议把 A-B-A 同进程换号、API 34 通知回复、新会话首消息纳入仪器/集成回归） |

---

## 7. 这个模块最该先修的 3 件事

1. **立即止血 4 条进程/会话/数据损坏类 P0（直接决定基础收发与隐私底线）**：
   - **拆除 `:pushdaemon` 多进程或给 `MaodouchatApp.onCreate()` 加主进程守卫**，根除双进程并发读写 SQLCipher 与 Signal Double Ratchet 的毁库风险（C-01）；
   - **收口同进程换号/删库生命周期**：`SecureSessionManager` 改为先停 `MessagingV2Runtime`/`SenderKeyRetryManager` 再删库，重置 `MaodouAgentService`/`groupMembershipStore`/Widget，并在 `rebuildLocalStorage()` 或登录成功后重启 `MessagingV2Runtime` 与 `SenderKeyRetryManager`，修复 `notificationCenter`/`userRepository`/`chatRepository` 持有已关闭 DB 的问题（C-02、C-03、C-04）；
   - **修复 V2 新会话首消息外键崩溃**：在 `MessagingV2TimelineProjector` 写入消息前确保 `ChatEntity` 存在（拉取或占位补建），消除全收件箱队头阻塞与丢消息（C-05）。

2. **修复 3 条“线上 100% 必现失效”的平台与协议接线 P0**：
   - **`WebSocketTransport.refreshTokenThenReconnect()` 传入失败 JWT** 给 `ApiService.refreshAccessToken`，切断 401/1008 无限重连死循环（C-09）；
   - **`NotificationQuickReplyReceiver` 补齐 G338 修复**（放行 `INVALID_UID = -1`、加 `goAsync()`、主线程弹 Toast），同步修复 `QuickReplyPolicy` 重启后 `elapsedRealtime()` 负差丢消息（C-12、C-13）；
   - **修复通话 35s 自杀挂断与 PiP 死链**：在应用内接听与 `finishConnection()` 中取消 `MaodouchatConnection.ringTimeoutRunnable`（C-16）；修正 `MainActivity` PiP 路由判断与 `setAutoEnterEnabled` 复位（C-17）。

3. **堵住安全/后台合规缺口并补齐 S1 联动修复**：
   - 修复 `DefaultSecretConversationController` 冷启动主线程 `capabilities()` fail-open 丢 `FLAG_SECURE` 与收集器泄漏（C-19）、`SecretSurfaceWatchdogWorker` 换卡彻底擦盘与 `DisappearingMessageDestructionWorker` 登出取消/最早到期调度（C-20）、`ChatLockRepository` 进程/持久级 PIN 防暴破限流（C-21）；
   - 为 `PushKeepAliveService` 补齐 Android 15+ `dataSync` FGS `onTimeout()` 与 `onLost` 网络解绑（C-14），补齐 `OfficialApkInstaller` 的 `MessageDigest.reset()` 与后台安装通知回退（C-22），并联动修复 `MessagingV2OutboxCoordinator` 的嵌套 `ApiException` 解包与 S1 C-07 401/409 误杀（C-06）。

---

## 8. 未覆盖与局限性说明

为坚持“只报告真实读到的代码、不声称 100% 逐行通读完所有样板”的审计原则，本轮覆盖边界明确如下：

1. **逐行细读覆盖的高风险核心（约 120+ 文件 / 24,000+ 行）**：`AndroidManifest.xml`、`MaodouchatApp.kt`、`MainActivity.kt`、`messaging/v2/` 全量、`network/` 核心（`ApiService`、`TokenManager`、`WebSocketClient`/`Transport`、`HttpClients`、`ApiConfig`、`ServerIdentity`、`MediaUpload/Download/Image`、`Auth`、`KeyDevice`、`CallSignaling`）、`crypto/` 核心（`SignalAccountBootstrapper`、`SignalDeviceIdCoordinator`、`SignalSessionManager`、`PersistentSignalProtocolStore`、`SenderKeyRetryManager`、`SignalGroupCipher`、`SignalIdentityResetCoordinator`）、`security/` 核心（`SecureSessionManager`、`DefaultSecretConversationController`、`AppLockManager`、`FakeChatManager`、`SecretChatSession`、`SecretSessionTtl`、`SecretSurfaceWatchdogWorker`、`DisappearingMessageDestructionWorker`、`PinLockRepository`、`DeviceRevocationCoordinator`）、`data/` 核心（`AppDatabase`、`DatabaseLifecycle`、`DatabasePassphraseProvider`、`ChatDao`、`MessageEntity`、`LocalMessageStore`、`ChatRepository`、`NotificationCenterRepository`、`AiProfileRepository`、`ChatLockRepository`、`AiTaskRepository`、`AiMessageResultStore`）、`attachment/` 核心、`quickreply/` 全量、`scheduling/` 全量、`notification/` 核心、`push/` 核心、`widget/` 核心、`update/` 核心、`settings/` 核心、`call/` + `service/` + `telecom/` + `webrtc/` 核心、`ai/` 核心（`MaodouAgentService`、`LocalAi*`、`AgentToolHost`、`AgentMessagingReadGates`/`SendTools`、`ImageOcr*`、`AiTaskReminder*`）、`util/` 核心（`VoicePlayer`、`MediaCache`、`LinkPreviewRepository`、`ScheduledMessageWorker`、`MessageReminderWorker`、`ClientPrefsSync`、`GifLibrary`、`OnDemandStickerStore`）。
2. **仅作脚本静态扫描 + 抽样检查、未逐行通读的薄样板文件**：
   - `androidx/compose/material/icons/**`（4 文件 / 3,640 行，纯矢量图标生成代码，仅核实 `!!` 占比）；
   - `data/local/DatabaseMigrations{Early,Middle,Late,Recent}.kt`（历史版本 SQL 迁移脚本，未逐条比对 1→42 每版 DDL 与 Entity 注解一致性，仅做存在性与生命周期核查）；
   - `data/local/entity/*` 与 `data/local/dao/*` 中除核心表（`messages`/`chats`/`messaging_v2_*`/`attachment_transfers`/`chat_locks`）外的其余普通 Entity/DAO 定义，以及 `data/repository/*NetworkRepository.kt` 薄转发壳；
   - `network/api/Api{Admin,Bot,Group,Messaging,Settings,Social,SocialContent}Endpoints.kt` 等纯 URL/DTO 拼接文件（仅全局扫描了 `Authorization`/`executeForText`/`!!`/`catch`）；
   - `ai/agent/Agent{Friend,Group,Post,Task,Social}*Tools.kt` 与 `ai/Ai{Archive,Profile,Emotion,WeeklyReport,WritingStyle}*.kt` 拆分小文件、`explore/` 仓库与用例、`util/*Preferences.kt` 偏好包装、`watermark/`、`perf/`、`theme/`、`floating/`。
3. **运行态限制**：按任务要求本次严格为只读静态审计，**未启动模拟器、未运行全量 Gradle 测试/Lint、未执行真机抓包或 StrictMode/Doze 实测**；所有依赖运行时竞争或系统行为的疑点均已诚实归入 §4 疑似清单（S-01–S-07），未写入确证缺陷。
