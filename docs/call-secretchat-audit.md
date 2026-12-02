# 通话 + 密聊 / 锁屏 单端可验证审计（2026-12-02）

基线 `origin/main` @ `a7b3ed5fb`，分支 `qa/call-secretchat-audit`。
对应 `docs/defects-audit.md`「未覆盖」第 8 条（通话）与第 11 条（锁屏 / 应用锁 / 密聊）。

本任务**没有**伪造双端通话或 Signal `CONFIRMED` 密聊：下文按「单端可验证」与「环境阻塞」两栏分开写，
阻塞项附可复现步骤。所有通过项都来自本分支实际跑过的命令 / 真实 REST 响应，未通过项不写成通过。

## 一、结论总表

| 检查项 | 单端可验证 | 结果 | 证据 |
|---|---|---|---|
| 聊天头部 Voice / Video 入口 | 是（静态 + 自动化） | 普通单聊显示两键；密聊隐藏两键；群聊只显示群通话键 | `ChatDetailTopBar.kt:196-200`；`CallScreenContractTest` |
| 入口的「功能关闭 / 会话过期」提示 | 是（单测） | `calls_enabled` 关闭 → `calls_disabled`；对应类型关闭 → 视频/语音各自文案；token 空 → `call_session_expired` | `CallOutgoingCallControllerTest.startCallWhenCallsDisabledWritesDisabledState`、`...VideoWhenVideoDisabled...`、`...BlankTokenWritesSessionExpired` |
| 服务端「对方不存在 / 被拉黑 / 无共同会话 / 自呼」 | 是（真实 REST） | 400 / 404 / 403 / 403，均为可读中文 | `docs/evidence/call-secretchat/api/06`–`09`、`13` |
| 服务端「邀请限流」 | 是（真实 REST） | 第 6 次/分钟 → 429 + `Retry-After: 60` + `CALL_INVITE_RATE_LIMITED` | `api/14-rate-limited.txt` |
| 服务端「信令顺序过期」 | 是（真实 REST） | 409 + `CALL_SIGNAL_STALE`（同一分钟窗口内先触发限流时返回 429，属预期顺序） | `api/15-stale-signal.txt` |
| 服务端「挂断」与待取队列 | 是（真实 REST） | `POST /api/signaling/hangup` 200；对端 `GET /api/signaling/pending` 收到 `type=hang-up` | `api/10`、`api/11` |
| 服务端 ICE 配置 | 是（真实 REST） | 200，返回两枚 STUN、`turnEnabled=false`（无 TURN 凭据） | `api/12-ice-config.txt` |
| 来电三条终态（拒接 / 挂断 / 超时） | 是（fake 状态机单测） | 拒接发 `reject` + 取消托盘 + 不记未接；超时记未接再挂断；对端挂断只记未接 | `CallIncomingCallControllerTest`、`CallRingingTimeoutTest`、`CallTeardownControllerTest` |
| 通话记录（呼出/已接/未接） | 是（单测） | 本地 `CallLogWriter` 落 `MISSED→ANSWERED` 重置起始时间、多次已接累加时长、呼出群语音条目 | `CallLogWriterTest` 9/9 |
| 未接计时策略 | 是（单测） | 30s 未接 → 记录；pending 已清 / 已接听 → 不记 | `MissedCallTimeoutPolicyTest` 24/24 |
| 静音 / 扬声器 / 切摄像头 / 音频路由 | 是（接线单测） | UI 状态与 `WebRTCManager` 调用一致；音频路由表与图标/文案一致 | `CallMediaBridgeTest` 18/18、`CallScreenContractTest` |
| 弱网 / 断线提示 | 是（静态 + 单测） | `networkReconnecting` 只在 CONNECTED 显示；质量药丸 GOOD/FAIR/POOR/UNKNOWN；STUN-only 黄色提示 | `CallScreen.kt:245-320`、`WebRTCConnectionStats` |
| 错误文案不直出内部码 | 是（新增回归） | 原始 socket / WebRTC token / 英文异常串不再出现在横幅或模板参数里 | 见「三、本轮修复」D-C1 / D-C2 |
| 权限拒绝降级 | 是（静态 + 单测） | 拒绝麦克风/摄像头 → Toast + 停在当前页/返回，不崩溃，可再次点击；WebRTC 侧二次校验 | `CallPermissionGate`、`ChatDetailPickers.kt:126-139`、`CallNavigation.kt:81-100` |
| 应用锁开启/关闭 | 是（单测） | `AppLockGate` 锁定不组合内容；`AppLockRecovery` 清除失败保持锁、成功才关锁 | `AppLockGateTest`、`AppLockRecoveryTest`、`AppLockManagerProcessRestoreTest` |
| 错误 PIN 限流 / 锁定 | 是（单测） | 5 次失败 → 30s 锁定；成功清零；按 key 隔离 | `PinSecurityPolicyTest.rateLimiter_locksOutAfterMaxFailures_andResetsOnSuccess` |
| 进程重启仍要求解锁（X2） | 是（单测） | 主任务与小组件配置页恢复均保持锁定（#2401 已修，未重复修） | `AppLockGateRestoreTest` 2/2 |
| 密聊入口与服务端开关 | 是（真实 REST + 单测） | `POST /api/chats chatType=SECRET` 201；客户端关闭开关 → `secret_chat_feature_disabled` | `api/16-create-secret-chat.txt`、`ChatDetailSecretChat.kt:64-66` |
| 密聊发起失败提示 | 是（新增回归） | `secret_chat_disabled` → 「密聊已由管理员关闭」；其它内部码过滤为兜底 | 见「三、本轮修复」D-S1 |
| 密聊 UI：水印 / 禁止转发复制 / 锁屏遮罩 / 通知打码 | 是（单测 + 静态） | 盲水印嵌取回路；密聊拒绝转发/复制/导出/搜索；`FLAG_SECURE` + 任务快照隐藏；通知正文打码 | `SecretPageWatermarkTest` 7/7、`SecretChatPrivacyPolicyTest` 21/21、`WindowPrivacyController.kt`、`MessageNotificationService.kt:64-78` |
| 密聊消息失败本地化（D2 类） | 是（单测 + 静态） | `SendFailurePresenter` 三种 kind → 三条本地化文案，从不读 message | `SendFailurePresenterTest` 7/7、`SendFailureMessageMapperTest` 7/7 |
| **双端 WebRTC 音频/视频媒体面** | **否** | 环境阻塞（见下） | — |
| **来电通知 → 来电页的真实跳转与响铃** | **否** | 环境阻塞（需第二端发真实 offer；且本机被并行 worker 占用） | — |
| **Signal `CONFIRMED` 下的密聊真实收发** | **否** | 环境阻塞（本机设备 PENDING，无第二台已确认设备） | — |

## 二、环境阻塞（附复现步骤）

### B1. 双端通话的媒体面（WebRTC / 麦克风 / 摄像头）

本机只有 `emulator-5554` 一台可运行 AVD；宿主 24 GB 内存，第二台 AVD 启动后被系统回收（此前已试
headless 与带窗口两种）。没有第二端，就没有真实 `answer` + `ICE candidate` 交换，麦克风/摄像头轨、
编解码、弱网恢复都无法端到端验证。

已用 REST 把**信令面**单独验证了（见 `api/01`–`13`）：A 发 offer → B 待取队列收到；B 回 reject/hang-up →
A 收到；非法目标按 400/403/404/429 拒绝。**但不能把「信令 200」写成「通话成功」**——媒体面未验证。

复现（需要第二台设备/模拟器，或一台真机 + 模拟器）：

1. 设备 1 登录账号 A，设备 2 登录账号 B（两端先互建一条单聊）。
2. A 在聊天头部点 Voice call；B 应弹出全屏来电页并点 Accept。
3. 观察两端 `CallScreen` 进入 CONNECTED、计时器走秒；A 关麦克风后 B 端应听不到。
4. 视频通话重复步骤 2–3，并在通话中切换前后摄像头，确认对端画面变化。
5. 弱网：A 端开飞行模式 10s 再关，确认 `networkReconnecting` → 恢复或按 ICE 预算挂断。

命令（只读观察，不改服务端）：

```sh
adb -s emulator-5554 shell dumpsys activity activities | grep mResumedActivity
curl -sS http://localhost:8080/api/signaling/pending -H "Authorization: Bearer <token>"
```

### B2. 来电通知 → 来电页的真实点击链路

`CallNotificationService` 的 PendingIntent 带 `EXTRA_OPEN_INCOMING_CALL`，`NotificationIntentConsumer`
会置锁屏标志并唤醒 `IncomingCallWatcher` 轮询。这条链路需要**真实 FCM/WS offer**才能真正走到
`CallScreen`；本轮只有 REST 造数，且模拟器在被其它 worker 的 QA 包占用（见 B4），未做点击实测。

复现：用第二端发 `offer`（见 `api/01`），在 B 端下拉通知点「加密语音来电」，确认进入来电页、
30s 未接后变未接记录且通知消失。

### B3. Signal `CONFIRMED` 下的密聊真实收发

本机账号在 `GET /api/keys/{userId}/devices` 下为 PENDING（首设备已丢失），没有第二台 CONFIRMED
设备可批准；因此密聊只能验证「创建会话 / UI 防护 / 失败提示」，不能验证真实加密消息的发送与已读销毁。

复现（需要一台已 CONFIRMED 的旧设备）：

1. 旧设备登录同一账号，在 设置 → 安全中心 批准本机设备。
2. `curl -sS http://localhost:8080/api/keys/<uid>/devices -H "Authorization: Bearer <token>"` 确认本机状态为 `CONFIRMED`。
3. 两端进入同一密聊，互发文本；确认对端可解密、已读后 30s 销毁、转发/复制被拦。

### B4. 模拟器独占

`emulator-5554` 在本轮大部分时间被 `com.maodouchat`（其它 worker 的 QA 包）占用；短暂空出时
另一 worker 仍在操作 UI（两次 `uiautomator dump` 之间界面自行切换）。为不破坏他人登录态，
本轮未做 UI 点击截图，只保留静态/单测/REST 证据。

复现约束：`adb shell dumpsys activity activities | grep mResumedActivity` 显示 launcher 才可安全操作；
不得执行 `connectedDebugAndroidTest`、不得清 `com.maodouchat` 数据。

## 三、本轮修复（一条缺陷一个 commit，均先红后绿）

### D-C1 · 通话错误横幅直出原始 `Throwable.message` / WebRTC 内部串

- **位置**：`ui/screen/call/CallErrorMessages.kt:failureReason`、`ui/screen/call/CallWebRtcSetupController.kt:onOperationError`。
- **复现**：在模拟器断网状态发起语音通话，或让 WebRTC 初始化抛出 `WebRTCException("peer connection unavailable")`。
  横幅会显示 `failed to connect to /10.0.2.2 ...` / `peer connection unavailable`（英文系统串），与「错误文案不得直出内部 code」的验收线冲突。
- **根因**：`domain/calls/CallErrorReason.resolve` 对非信令异常返回 `CallErrorText.Literal(error.message)`（域层原样透传）；
  `CallErrorMessages.failureReason` 对该分支直接返回原文；`CallWebRtcSetupController` 又把 `detail.take(200)` 当 end-call 文案。
- **修复**：`literalFailureReason` 只映射已知 WebRTC 权限/建联 token，其余落到 `call_network_error`；
  `onOperationError` 只把 detail 写日志，用户看到 `call_setup_failed`。新增中英资源
  `call_setup_failed`、`call_microphone_permission_required`、`call_camera_permission_required`。
- **红 → 绿**：`docs/evidence/call-secretchat/red/01-call-raw-message-red.log`（3 failed）→
  `.../01-call-raw-message-green.log`（5/5 pass）。
- **commit**：`df390d327`。

### D-C2 · 控制器 catch 分支把 `e.message` 经 `%1$s` 模板直出

- **位置**：`CallErrorMessages.text()`；受影响模板 `call_initialization_failed`、`call_answer_failed`、
  `call_group_start_failed`、`call_handle_signaling_failed`、`call_webrtc_download_failed`。
- **复现**：`CallOutgoingCallController` 的 generic catch 走 `text(INITIALIZATION_FAILED, arrayOf(e.message))`；
  一个 `SocketTimeoutException` 就得到「通话初始化失败：failed to connect to /10.0.2.2 (port 8080) after 10000ms」。
- **根因**：`failureReason` 的过滤只覆盖一部分调用点；catch 分支绕开了它。
- **修复**：`text()` 对上述 5 个模板统一过滤参数——中文本地化文案与已知资源文案放行，其余映射到
  权限/初始化/网络文案。
- **红 → 绿**：`red/03-call-format-template-red.log`（1 failed）→ `.../03-call-format-template-green.log`。
- **commit**：`6a21db821`。

### D-S1 · 密聊发起失败不区分子类，`secret_chat_disabled` 只显示笼统兜底

- **位置**：`ui/screen/chatdetail/ChatDetailSecretChat.kt:onFailure`。
- **复现**：服务端关掉密聊（`POST /api/chats` 返回 403 `{"error":"secret_chat_disabled"}`），
  客户端点「发起密聊」→ 只显示「无法发起密聊」，用户无法判断是管理员关闭还是网络问题。
- **根因**：`userFacingErrorCopy` 只做「像不像人话」的通用过滤，没有按服务端原因映射专门文案。
- **修复**：新增 `secretChatStartFailureResId`，按 `serverMessage` / `serverCode` 识别
  `secret_chat_disabled` → `secret_chat_feature_disabled`（中英已有）；未知内部码仍走过滤后的兜底。
- **红 → 绿**：`red/02-secret-start-failure-red.log`（2 failed）→ `.../02-secret-start-failure-green.log`（5/5 pass）。
- **commit**：`bd140dad0`。

## 四、逐项审计记录

### A. 通话

1. **入口**：`ChatDetailTopBar.kt:196-200` 对非密聊单聊渲染 Voice/Video；`state.chatIsGroup` 只渲染群通话键；
   密聊 `isSecretChat == true` 时两键不渲染（密聊不支持通话，符合设计）。通话是否真正可用由
   `CallOutgoingCallController` 在点击后判定 `calls_enabled` / `voice_call_enabled` / `video_call_enabled`，
   分别给 `calls_disabled` / `voice_call_disabled` / `video_call_disabled`，均为中英资源。
   **未验证**：点击后若服务端拒绝（403/404/429）的**真机**横幅；REST 侧已证 403/404/429 响应体，
   客户端映射由 `signalingFailureReason` 单测覆盖（`CallErrorMessagesTest.signalingErrorsKeepExistingMapping`）。
2. **来电**：
   - 拒接：`rejectIncomingCall` 发 `reject`、取消托盘、`endCall(logMissed=false)`——`CallIncomingCallControllerTest.rejectSendsRejectCancelsTrayAndEndsWithoutMissed`。
   - 挂断（对端发起）：`IncomingCallWatcher` 对 `hang-up` 记未接并清 pending；`CallViewModel` teardown 不再重复记。
   - 超时：`CallRingingTimeout` 在 RINGING 30s 记未接后 `endCall(notifyPeer=true)`；`MissedCallTimeoutPolicy` 保证
     pending 被清/已接听时不记。三条终态均有 fake 单测，未依赖双端。
   - **环境阻塞**：通知点击 → 来电页的真实跳转（B2）。
3. **通话中开关**：`CallScreen.kt:93-94` 用 `rememberSaveable` 保存静音/视频关闭；按钮点击同步改本地状态并调
   `CallViewModel.toggleMute/toggleVideo/switchCamera` → `CallMediaBridge` → `WebRTCManager`；`CallMediaBridgeTest`
   验证 1:1 透传与 release 后 no-op。图标/文案由 `isMuted`/`isVideoOff` 决定，`CallScreenContractTest`
   校验可点节点都有名字。**未验证**：真实麦克风静音后对端是否无声（B1）。
   弱网：`CallStatusBanner` 仅在 CONNECTED 显示 `networkReconnecting`；质量药丸来自
   `WebRTCConnectionStats`（RTT/丢包/可用码率），STUN-only 有独立黄色提示。
4. **错误文案**：本轮 D-C1 / D-C2 修复后，`CallErrorMessagesTest` 覆盖 7 条（原始 socket、WebRTC token、
   模板参数、信令 403/500）。服务端返回的 `CALL_INVITE_RATE_LIMITED` 带 `retryAfterSeconds`，客户端显示
   `call_rate_limited` 并带秒数；`CALL_SIGNAL_STALE` → `call_error_stale`。
5. **权限**：聊天入口 `requestVoiceCallPermission` / `requestVideoCallPermissions` 在拒绝时只 Toast 并**不导航**，
   用户可再次点击；来电页 `CallPermissionGate.ensurePermissions` 拒绝时 Toast 后 `popBackStack`，不崩溃。
   WebRTC 层 `startCall` 前还会检查 `RECORD_AUDIO`/`CAMERA`，缺权限抛 `microphone_permission_required`/
   `camera_permission_required`（D-C1 后映射成可操作文案）。**未验证**：系统「拒绝且不再询问」后的设置跳转
   ——当前实现只提示，不提供 `ACTION_APPLICATION_DETAILS_SETTINGS` 深链（记为 UX 存疑，不是崩溃）。
6. **服务端通话记录**：`server/` 只有 `/api/signaling/send|hangup|pending` 与 `/api/calls/ice-config`，
   **没有**通话历史/未接计数的 REST 存储。通话记录全在客户端本地：`CallLogStore` + Room 未接表 +
   `CallLogWriter`。REST 造数只能验证信令，不能验证「服务端计数」。结论：服务端计数不存在，客户端计数由
   `CallLogWriterTest` / `MissedCallTimeoutPolicyTest` 覆盖。

### B. 密聊 / 锁屏

1. **应用锁**：开启/关闭走 `AppLockManager`；错误 PIN 5 次 → 30s 锁定（`PinSecurityPolicyTest`）；进程重启
   由 `AppLockGateRestoreTest` 覆盖（#2401 修复，未重复修）。`AppLockGate` 在锁定时不组合内容，小组件配置页
   同样走这条门。**未验证**：真机冷启动/最近任务恢复的实测（模拟器被占用，B4）。
2. **密聊入口**：不满足条件（群聊/已是密聊/功能关闭/会话过期）分别给 `secret_chat_direct_only` /
   `secret_chat_already` / `secret_chat_feature_disabled` / `error_session_expired`；服务端关闭时本轮
   D-S1 把它映射到「密聊已由管理员关闭」。设备 PENDING 的自助恢复是 `DeviceIdentityResetBanner`
   （`device_reset_required_*` 文案 + 密码二次确认 + `SignalIdentityResetCoordinator.reset`），
   静态确认存在且挂在所有会话页顶部。
   **存疑（未修，超出边界）**：该重置对话框失败时 `errorText = result.exceptionOrNull()?.message`
   会直出异常文本（`DeviceIdentityResetCard.kt` 在 `chatdetail/` 下，不在本任务允许编辑范围）。
3. **密聊 UI**：
   - 水印：`SecretPageWatermarkTest` 7/7（全页截图嵌入/提取回路、纯文本页、不可见瓦片、无 `MC` 明文）。
   - 禁止转发/复制/媒体导出/搜索：`SecretChatPrivacyPolicyTest` 21/21（密聊拒绝全部敏感动作，锁会话仅拒搜索）。
   - 锁屏遮罩：`WindowPrivacyController` 对密聊/聊天锁设 `FLAG_SECURE` 并隐藏最近任务快照；
     `ChatLockSession` 在进程内维持解锁，进程死亡后重锁。
   - 通知打码：`MessageNotificationService.kt:64-78` 在密聊（或聊天锁）时标题用应用名、正文用
     `secret_chat_notification_preview`，并设 `VISIBILITY_PRIVATE` + 通用 `publicVersion`。
4. **密聊发送失败**：`SendFailurePresenter` 只看异常类型（`CRYPTO_NOT_READY/NETWORK/UNKNOWN`），映射到
   `chat_send_crypto_not_ready` / `chat_send_network_failed` / `chat_send_failed`；`SendFailureMessageMapperTest`
   断言任何异常（含 `LocalCryptoNotReadyException` 的内部 message）都不会把内部码带到 UI。密聊发送与普通
   加密发送共用这条链路。**未验证**：真实密聊失败在密聊 UI 的呈现（需 CONFIRMED，B3）。

## 五、全量门禁（本分支实测）

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
python3 /tmp/md/check_caps.py .                 # entries=54 mismatches=0
./gradlew --offline :app:testDebugUnitTest       # 0 failed
./gradlew --offline :app:lintDebug               # BUILD SUCCESSFUL
./gradlew --offline :app:assembleDebug           # BUILD SUCCESSFUL
```

原始输出见 `docs/evidence/call-secretchat/ci/`；红→绿输出见 `docs/evidence/call-secretchat/red/`。

## 六、未做 / 明确不声称

- 不声称任何一次「双端通话成功」；只声称信令 REST 与单端状态机通过。
- 不声称密聊消息在 `CONFIRMED` 设备间真实收发成功；只声称入口、失败提示、UI 防护与水印算法通过。
- 不声称服务端有通话历史/未接计数；该能力在服务端不存在，计数在客户端本地。
- 未改 `docs/defects-audit.md` 正文条目，只更新「未覆盖」第 8/11 行状态。
- 未碰 `chatlist` / `contacts` / `settings` / `login` / `explore` / `ai` / `groupplay` / `notifications` /
  `ui/theme` / `lint-baseline` / `ClientArchitectureTest`。
