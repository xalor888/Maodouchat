# 通知中心 + 推送投递实测与修复（2026-12-02）

基线：`origin/main` @ `ba747a3f6` · 分支：`qa/notif-push-audit` · 设备：`emulator-5554`（user 10）

## 结论

- 本仓库**没有可用的 FCM / 厂商推送**：`FcmPushService.isConfigured` 恒为 false，App 通知设置页明确显示
  `No FCM or vendor push; background delivery uses a foreground keep-alive WebSocket`。因此本轮**没有验证真实
  FCM 推送，也没有伪造送达**；只验证了 WS 在线投递、断网后的 durable-inbox 补投、本地通知构造与点击路由。
- 修复 6 个通知缺陷 + 1 个测试补齐：群通知标题/正文、通知中心 messageId、通知中心快照串行化/账号守卫、
  头像策略、Android 13 通知权限入口、通知中心跨账号隔离测试、通知中心行数 cap 清理。
- 设备实测通过：单聊/群聊标题正文、通知预览脱敏、静音会话不再投递、后台/前台/进程被杀后的点击路由、
  WS 断网恢复后补投且不重复、通知设置离线保存的中英错误文案、Android 13 权限拒绝后的 banner 与系统设置入口。
- 未覆盖/环境阻塞：真实 FCM、群/单聊头像最终 bitmap（服务端头像 URL 为 `127.0.0.1:8080`，模拟器无法直接拉取）、
  同一安装内的账号切换（用跨账号单测 + 系统用户 10/11 数据隔离代替）、DND 的真机托盘行为（只做代码记录）。

## 推送链路事实

| 项 | 事实 | 证据 |
| --- | --- | --- |
| 服务端推送 | 无 FCM 凭据/实现，`isConfigured=false` | `docs/notif-search-media-audit.md`；设置页文案 |
| 在线投递 | WS keepalive + MessagingV2 durable inbox | `app/src/main/java/com/maodouchat/push/PushKeepAlive.kt`、`messaging/v2/MessagingV2Runtime.kt` |
| 断网期间 | 消息留在服务端 durable inbox；恢复网络后由 WS/BacklogSyncWorker 收敛 | `04-ws-reconnect-backlog.txt` |
| 进程被杀 | 托盘通知仍在；点击可冷启动并定位消息；`am force-stop` 会按 Android 行为移除托盘，不作为缺陷 | `15-click-route-killed-process.png` |

## 实测矩阵

状态：✅ 通过 · ⚠️ 部分/环境阻塞 · 🚫 无法验证 · ❌ 缺陷（已修）

### 1. 系统通知构造

| 检查项 | 结果 | 证据 |
| --- | --- | --- |
| 单聊标题=对方名、正文=消息 | ✅ 后台消息 `Notif QA Bot` / `bot-background-tray-1`，channel `messages_v4` | `01-single-background.txt` |
| 群聊标题=群名、正文含发送者 | ✅ 修复后 `Notif QA Group` / `Notif QA Bot: bot-group-avatar-2`，channel `group_messages_v4` | `02-group-background.txt` |
| 通知预览关闭时不显示正文 | ✅ 标题退回 `Maodouchat`，正文 `You received an encrypted message`，Reply 动作被移除 | `03-preview-off.txt`、`06-preview-off-ui.txt` |
| 静音会话不出声/不投递 | ✅ 服务端 `notificationsMuted=true` 且本地同步后，发送 `muted-group-msg-2-*` 不再出现该群 tray tag | `05-muted-after-restart.txt` |
| 头像策略 | ⚠️ 策略单测通过（群=群头像、单聊=发送者、脱敏=null）；设备 `largeIcon=null`，群头像 URL 是 `127.0.0.1:8080`，模拟器环境拉取失败 | `33-redgreen-avatar.txt` |

说明：初次静音测试曾看到一条旧 tray，时间戳早于静音设置生效且正文是预览脱敏文案，属于测试前遗留通知；
force-stop 清空托盘、重启同步静音状态后再发消息即无新托盘，**不记为产品缺陷**。

### 2. 点击路由

| 应用状态 | 结果 | 证据 |
| --- | --- | --- |
| 后台 | ✅ 点托盘通知进入群会话并定位 `route-background-group-1` | `13-click-route-background.png` |
| 前台 | ✅ 点既有托盘通知进入单聊并定位 `route-foreground-bot-1` | `14-click-route-foreground.png` |
| 进程被杀（SIGKILL） | ✅ 登录态保留、托盘仍在，点击进入 `route-killed-bot-2` | `15-click-route-killed-process.png` |

前台收到消息本身不投递系统 tray（`MessagingV2ArrivalPolicy` 的既有策略），因此“前台路由”验证的是点击先前
产生的托盘通知，而不是前台收消息即弹通知。

### 3. 通知中心

| 检查项 | 结果 | 证据 |
| --- | --- | --- |
| 未读徽标随已读变化 | ✅ 红点/未读数与 `markAllRead()` 后清除（早前同设备轮次） | `22-mark-all-read-badge-cleared.png`、`23-notification-center-unread-badge.png` |
| 左滑删除 | ✅ 左滑后条目消失、空态出现（早前同设备轮次；本轮最终包未重新触发手势） | `20-swipe-delete-before.png`、`21-swipe-delete-after.png` |
| 筛选 All / Unread / Messages / Friends | ✅ 最终包逐项验证；Unread 全读后正确空态，Friends 显示好友申请 | `09`–`12` 四张截图 |
| 跨账号隔离 | ⚠️ 新增 repository 账号守卫单测绿；设备用 user 10/11 应用数据隔离，未做同一安装内登出/登录切换 | `34-cross-account-green.txt` |

**规格差异（不是本轮改动）**：任务书写的是 `All/Mentions/Friends/Groups`，实际产品是
`All/Unread/Messages/Missed calls/AI tasks/Posts/Friends`，没有 Mentions/Groups；群邀请被归入
`FRIEND_REQUEST`。本轮只记录差异，未凭空新增筛选类型。

### 4. 断网 / 重连

- 应用退到后台（确认 `topResumedActivity=NexusLauncherActivity`），开飞行模式，BOT 发单聊消息
  `offline2-bot-1796192408`（服务端返回 `{"ok":true,...}`）；离线期间无 tray。
- 关飞行模式约 4 秒后出现 **1 条** 单聊托盘：标题 `Notif QA Bot`、正文 `offline2-bot-1796192408`。
- 再等 30 秒仍只有 1 条；打开通知中心，该文案只出现 1 次。
- 结论：WS 断线期间的消息在恢复后补通知，**不重复**。证据：`04-ws-reconnect-backlog.txt`、`09-notification-center-all.png`。

### 5. 失败文案

| 语言 | 操作 | 结果 | 证据 |
| --- | --- | --- | --- |
| English | 飞行模式下切换 `Message sounds` | `Could not save notification settings`，无 `ApiException.serverMessage`/错误码 | `07-save-offline-en.txt` |
| 中文 | 飞行模式下切换 `消息声音` | `通知设置保存失败`，无原始异常/内部 code | `08-save-offline-zh.txt` |

通知设置页的刷新失败同样走 `SettingsServerErrorText.localize`，离线时显示本地化通用文案。

### 6. Android 13+ 通知权限

- 拒绝 `POST_NOTIFICATIONS` 后，通知中心顶部显示 `Allow message notifications` banner（`16-permission-denied-banner.png`）。
- 点 `Notifications` 进入 `com.android.settings/.Settings$AppNotificationSettingsActivity`（`17-permission-settings-entry.txt`）。
- 重新授权后 banner 消失，应用不崩溃。

### 7. DND（仅代码记录）

`MessagingV2ArrivalNotifier` 在 `LocalNotificationSuppressPolicy.shouldSuppress(...)` 为 true 时直接 `return`，
即 DND 窗口内**完全不投递通知**（不是无声投递）。本轮设备窗口用于断网/权限/通知中心，DND 只做静态记录，
是否符合产品预期未定，**存疑，不当缺陷**。

## 已修缺陷

### N1 · 群聊通知标题是发送者而不是群名，正文也没有发送者

- 现象：群消息通知看起来像单聊，无法一眼区分群与发送者。
- 修法：新增 `MessageNotificationContentPolicy`；群聊标题=群名（空群名回落“未命名群”），副标题=发送者，
  正文=`发送者: 内容`；单聊保持对方名。
- commit：`5da98a4f4`。测试：`MessageNotificationContentPolicyTest`。
- 红→绿：`30-redgreen-group-title.txt`（红为策略类尚不存在导致测试编译失败；绿为 `BUILD SUCCESSFUL`）。

### N2 · 从通知中心点消息只打开会话、不定位原消息

- 现象：通知中心消息行携带 `extra.messageId`，但 `NotificationCenterOpenController` 只把 `chatId` 带进路由。
- 修法：打开 MESSAGE 行和 chat deeplink 时都透传 `messageId`，复用既有高亮链路。
- commit：`7c34c8c40`。测试：`NotificationCenterOpenControllerTest`。
- 红→绿：`31-redgreen-center-messageid.txt`（红：2 tests failed，缺 `messageId=m-9`）。

### N3 · 通知中心快照并发写可能旧覆盖新，账号切换后可能串写

- 现象：后台 `persistScope` 并发跑多个 `replaceAllBlocking`，旧快照晚到会覆盖新快照；账号切换时旧账号写也可能落盘。
- 修法：`NotificationCenterRepository` 增加 `persistMutex`、单调 `persistVersion`，写入前校验版本和当前
  owner/loaded account；绑定/清理账号时递增版本。保留同步 API，测试用内部构造注入 fake。
- commit：`0c5df119b`。测试：`NotificationCenterRepositoryPersistOrderTest`。
- 红→绿：`32-redgreen-persist-order.txt`（红：`expected:<[n2]> but was:<[n1]>`）。

### N4 · 消息通知不显示会话头像

- 现象：`MessagingV2ArrivalNotifier` 没取 sender/group avatar，`showMessage` 也没有 largeIcon。
- 修法：新增 `MessageNotificationAvatarPolicy`（群=群头像、单聊=发送者、脱敏=null），异步加载 bitmap 后
  `setLargeIcon`；加载失败不影响通知。
- commit：`3dcfcfc0f`。测试：`MessageNotificationAvatarPolicyTest`。
- 红→绿：`33-redgreen-avatar.txt`（红为策略类尚不存在导致编译失败；绿为通过）。
- 设备限制：群/单聊 URL 都是 `127.0.0.1:8080`，模拟器内不可达，最终 `largeIcon=null`，**未声称设备头像通过**。

### N5 · Android 13 权限拒绝后通知中心没有可点入口

- 修法：新增 `NotificationPostPermission`（是否授权 + 系统通知设置 Intent），通知中心在未授权时显示
  banner；ON_RESUME 重新检查，用户从系统设置返回后 banner 会消失。
- commit：`8ff207686`。
- 证据：`16-permission-denied-banner.png`、`17-permission-settings-entry.txt`。

### N6 · 通知中心跨账号隔离只有实现、没有回归测试

- 补 `NotificationCenterRepositoryPersistOrderTest` 的 owner 切换/旧账号晚写用例。
- commit：`b70435c3f`。绿：`34-cross-account-green.txt`。

### N7 · 通知中心文件超出 line cap

- 仅整理 `NotificationCenterScreen.kt` 的格式并恢复既有离开页面 `markAllRead` 行为，文件回到 169 行；
  `check_caps.py` 为 `entries=54 mismatches=0`，未改 `ClientArchitectureTest`。
- commit：`d123e1caa`。

## 验证

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
./gradlew --offline :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
python3 /tmp/md/check_caps.py .
python3 scripts/check-string-parity.py
```

本轮最终结果：

- `:app:testDebugUnitTest` / `:app:lintDebug` / `:app:assembleDebug`：`BUILD SUCCESSFUL`
  （`35-ci-final.txt`；同代码全量单测另见 `/tmp/md/notif-final-unit.log`，7m21s）。
- `check_caps.py`：`entries=54 mismatches=0`。
- `check-string-parity.py`：`zh=2687 en=2687 only_zh=0 only_en=0`。
- lint 21 warnings（走 baseline，无新增错误），assemble 成功。

## 证据索引（`docs/evidence/notif-push/`）

| 编号 | 内容 |
| --- | --- |
| 01–03 | 单聊/群聊/预览关闭的通知 dump |
| 04 | 断网恢复后补投、单条不重复 |
| 05 | 静音后无新 tray |
| 06–08 | 预览关闭 UI 状态、中英离线保存失败文案 |
| 09–12 | 通知中心 All / Messages / Unread / Friends |
| 13–15 | 后台 / 前台 / 进程被杀点击路由 |
| 16–17 | 权限拒绝 banner 与系统设置入口 |
| 18 | B→A 真实 WS 在线消息 dump |
| 19–23 | 未读徽标、左滑删除前后、标记全部已读后清角标 |
| 30–34 | 红→绿原始输出摘要 |
| 35 | 四项最终 CI 与 cap/string parity |

## 未覆盖 / 环境限制

1. **真实 FCM 推送**：无凭据、无实现；只验证 WS + durable inbox。不能据此声称“杀进程后能收到远程推送”。
2. **头像 bitmap**：头像 URL 为回环地址；策略单测绿，但设备 `largeIcon` 未取到图。
3. **同一安装内账号切换**：为避免破坏现有 A 登录态，设备上用 OS user 10/11 隔离 + repository 单测覆盖；
   未做登出→登录 B→再登录 A 的完整 UI 串测。
4. **通知中心 Mentions / Groups 筛选**：产品本来没有；如需按任务书补齐，属于产品/模型扩展，不在本轮伪造。
5. **DND 真机托盘行为**：仅静态确认当前实现完全抑制投递；未在设备上调 DND 窗口复测。
6. **群头像设备验证**：`adb reverse` 尝试后通知未在观察窗口内到达，未把该次当作通过。
