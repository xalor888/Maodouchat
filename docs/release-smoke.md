# 发版前真机冒烟（emulator-5554，2026-12-02）

## 结论

- 最终候选 `8451ea61f`（`origin/main`，含 #2414 / #2415 / #2416）9 项冒烟全部通过。
- 全程 `FATAL EXCEPTION` = 0，`ANR in com.maodouchat` = 0。
- 基线 `a3ba17b08`（#2416 合入前）复现了图片发送失败：上传完成但消息停在
  `Upload complete; message not sent`。该缺陷由 #2416 修复，本轮在合入后重新构建、
  `adb install -r` 保留数据并复测通过；本 PR 不再重复改代码。
- 本 PR 为 docs-only：只新增本报告与 `docs/evidence/release-smoke/`。

## 环境

| 项 | 值 |
| --- | --- |
| 仓库 / 分支 | `xalor888/Maodouchat` / `qa/release-smoke`（base `origin/main`） |
| 最终构建 commit | `8451ea61f`（`fix(attachment): finalize stale direct chats and surface failure branches (#2416)`） |
| 设备 | `emulator-5554`，sdk_gphone64_arm64，Android 14 / API 34，arm64-v8a，1080x2340 @ 440 |
| Android 用户 | user 10（`qaexplore`） |
| 登录账号 | Qamedia C（`u_579bc9fc-c18a-4ba0-9cd6-a42c72f98174`），登录态与本地数据保留 |
| 服务端 | `localhost:8080` 只读；仅 GET 探测 200，未重启 / 未改数据 |
| JDK / 构建 | JDK 21；`:app:assembleDebug --offline` |
| 安装 | `adb install -r app-debug.apk`，未 uninstall、未清数据 |
| 禁止项 | 未跑 `connectedDebugAndroidTest`；未改 `lint-baseline.xml` / `ClientArchitectureTest` / `MainActivity.kt` / Gradle / `server/**` |

使用 debug 变体是因为 release 构建强制 `https://` / `wss://` 端点，无法连接本地
`http://10.0.2.2:8080` 完成本机冒烟；这与已安装的 debuggable 构建和既有 QA 环境一致。

## 冒烟矩阵

状态定义：**通过**＝本端行为符合检查项且有截图 + logcat；**缺陷已修**＝先复现、修复后
在同一路径复测通过。

下表证据列中的 `.png` / `.logcat` 均相对 `docs/evidence/release-smoke/`，分别位于
`screenshots/` 与 `logcat/` 下。

| # | 检查项 | 结果 | 证据（截图 / logcat） | 结论 |
| --- | --- | --- | --- | --- |
| 1 | 冷启动：force-stop 后启动，10 秒内出首屏，无 FATAL | 通过 | `screenshots/final-01-cold-start.png`；`logcat/final-01-cold-start.logcat` | `am start -W` 冷启动 `TotalTime: 2279ms`，`Displayed ... +2s279ms`；首屏为已登录会话列表 |
| 2 | 四大主屏：消息、通讯录、发现、我的渲染、切换、返回栈 | 通过 | `final-02a-contacts.png`、`final-02b-explore.png`、`final-02c-settings.png`、`final-02d-chats-return.png`；`logcat/final-02-main-screens.logcat` | 四屏均可渲染；Contacts 空态、Explore 有帖子、Settings 有账号信息；切回 Chats 正常 |
| 3 | 单聊：打开会话 → 发文本 → 已发送；长按菜单打开/关闭 | 通过 | `final-03a-chat-open.png`、`final-03c-chat-sent.png`、`final-03d-longpress.png`、`final-03e-message-actions.png`、`final-03f-message-actions-closed.png`；`logcat/final-03-direct-chat.logcat` | 发出 `QA-final-text-2026-12-02-2137`，气泡出现且状态 `Sent`；长按文本气泡弹出 Message actions，点空白关闭；长按图片进入全屏查看 |
| 4 | 附件：相册选 1 张图发送 → 图片气泡渲染、无无限转圈（#2416 P0） | 缺陷已修 → 通过 | `final-04a-photo-picker.png`、`final-04b-image-compose.png`、`final-04c-image-1s.png`、`final-04d-image-7s.png`；`logcat/final-04-attachment.logcat`；RED：`screenshots/red-01-image-send-failed.png`、`logcat/red-01-image-send-failed.logcat` | 最终构建选择相册图片后 1.5 秒内图片气泡出现并 `Sent`；logcat 有 `AttachmentFinalize: finalize_sent ... type=IMAGE`；无 spinner、无 `Upload complete; message not sent` |
| 5 | 群聊：打开群 → 发文本 → 成员列表打开/关闭 | 通过 | `final-05b-group-sent.png`、`final-05c-group-members.png`、`final-05d-group-members-closed.png`；`logcat/final-05-group.logcat` | `Attach QA Group C` 发出 `QA-final-group-2026-12-02-2138` 且 `Sent`；Group details 展示 2 名成员（Qamedia C / 陈亚历克斯），返回后成员列表关闭 |
| 6 | 聊天详情：置顶/星标入口、会话设置、返回 | 通过 | `final-06a-chatdetail-menu.png`、`final-06b-starred.png`、`final-06c-conversation-settings.png`；`final-08b-media-center.png`；`logcat/final-06-chatdetail.logcat` | More 菜单含 Pin、Starred messages、Disappearing messages、Media；Starred 空态；Disappearing 设置弹窗可打开/取消；返回栈正常 |
| 7 | 设置二级页：账号与安全、通知、隐私各进一次并返回 | 通过 | `final-07a-security.png`、`final-07b-notifications.png`、`final-07c-privacy.png`；`logcat/final-07-settings.logcat` | Security Center（E2EE / SQLCipher / app lock）、Notifications（WebSocket 已连接）、Privacy 均渲染；逐个返回 Settings |
| 8 | 通知中心 / 媒体中心：打开、空态或列表、返回 | 通过 | `final-08-notification-center.png`、`final-08b-media-center.png`；`logcat/final-08-notification-media.logcat` | Notification Center 空态；单聊媒体中心 `Media (2)`，两张图片可显示；返回会话 |
| 9 | 稳定性：全程过滤 FATAL / ANR | 通过 | `logcat/final-full.logcat`、`logcat/final-stability.txt` | 7919 行完整 logcat，`FATAL EXCEPTION` = 0，`ANR in com.maodouchat` = 0；8 个分段日志同样为 0 |

## 附件 P0：RED → GREEN

### RED（base `a3ba17b08`，#2416 合入前）

- 路径：单聊 `陈亚历克斯` → `+` → Image → 相册选图 → Send。
- 现象：上传完成，图片气泡出现，但显示 `Upload complete; message not sent` 和
  `Send failed` / `Retry transfer`；等待 7 秒仍不消失，重试仍失败。
- 证据：`screenshots/red-01-image-send-failed.png`、`logcat/red-01-image-send-failed.logcat`
  （`AttachmentTransferWorker: doWork start` 后 `Worker result FAILURE`）、
  `logcat/04-attachment.log`。

### GREEN（final `8451ea61f`，#2416 合入后）

- `git reset --hard origin/main` 后重新 `assembleDebug --offline`，`adb install -r` 保留数据。
- 同一路径重新选图发送：1.5 秒内出现图片气泡并 `Sent`，无 spinner、无失败横幅。
- 关键日志：

  ```text
  12-02 21:37:57.772  AttachmentTransferWorker: doWork start: m_c0d0fd87... attempt=0
  12-02 21:37:57.856  AttachmentFinalize: finalize_sent: message=m_c0d0fd87... type=IMAGE
  ```

- 升级后，基线阶段失败的那张图片（21:32）也显示为 `Sent`（`final-03a-chat-open.png`），
  说明 finalize 修复同时能收口遗留失败传输。
- #2416 已合入 `origin/main`；本轮未重复实现其修复，避免与已合并代码冲突。

## 未覆盖 / 限制

- 未做双设备真实投递、双端已读回执、后台推送到达验证；本轮只有 emulator-5554 单端。
- 未验证 release 签名 APK + `https/wss` 生产端点；本地服务端只提供 HTTP，release 变体按策略
  拒绝该端点，冒烟使用 debug 变体。
- 通知中心只验证了空态，未构造新通知后的列表态。
- 未覆盖通话、密聊、群管理、AI、群玩等非本轮清单模块。
- 视觉只做可用性/渲染判断，未做像素级设计走查。

## 复现命令

```sh
git fetch origin
git checkout -B qa/release-smoke origin/main
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
./gradlew :app:assembleDebug --offline
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 shell am force-stop com.maodouchat
adb -s emulator-5554 shell am start -W -n com.maodouchat/.MainActivity
adb -s emulator-5554 logcat -d -v threadtime | grep -E 'FATAL EXCEPTION|ANR in com.maodouchat'
```

## 证据索引

- 设备 / 构建信息：`docs/evidence/release-smoke/device-info.txt`
- 截图：`docs/evidence/release-smoke/screenshots/`
- 分段 logcat：`docs/evidence/release-smoke/logcat/` 下 `final-01-cold-start.logcat` 至
  `final-08-notification-media.logcat`
- 完整稳定性日志：`docs/evidence/release-smoke/logcat/final-full.logcat`
- 稳定性统计：`docs/evidence/release-smoke/logcat/final-stability.txt`
- 附件 RED：`docs/evidence/release-smoke/screenshots/red-01-image-send-failed.png`、
  `docs/evidence/release-smoke/logcat/red-01-image-send-failed.logcat`
