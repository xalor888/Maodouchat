# Maodouchat_Matrix 第二期

分支：`Maodouchat_Matrix`（独立分支，未开 PR、未合并到 `main`）。
提交：`ede99fd0bed656d843b7c1f7f531056c82ac90f8`（本文件与证据文件随该提交一起推送）。

第二期把 Matrix 主链路从手写 HTTP 切到 `chat.schildi.rustcomponents:sdk-android:0.4.59` 的 Rust SDK，并补齐真实端到端加密、图片/文件、后台本地通知和同账号多设备解密。

## 1. 做了什么

### 1.1 SDK 主路径

- `feature/matrix/.../data/MatrixRustSdk.kt` 现在是唯一的 SDK 适配层，进程内只保留一个 `Client`，由 ViewModel 和前台同步 Service 共用，避免每个页面重复打开 SQLite/Olm store。
- 登录：`ClientBuilder` + `SqliteStoreBuilder` + `client.login`；失败才回退 `POST /login`。
- 同步：
  - 先按 `SlidingSyncVersionBuilder.DISCOVER_STABLE` 建客户端；服务器支持 stable simplified sliding sync 时走 `SyncService` + `RoomListService`，房间列表来自 `RoomList.entriesWithDynamicAdapters`。
  - Dendrite 0.15.2 不提供 `org.matrix.simplified_msc3575.stable`，`SyncService.finish()` 会报 `Sliding sync version is missing`。此时降级为 **SDK 经典同步 `client.syncV2(...)` + `client.rooms()` 刷新**；仍然是 Rust SDK 同步、SDK 房间对象、SDK 时间线，不回到手写 HTTP。
- 时间线：`Room.timeline()` + `Timeline.addListener`，`TimelineDiff` 映射到 `MatrixTimelineUpdate`，由 `MatrixTimelineReducer` 做纯函数增删改；发送也走 `Timeline.send` / `Timeline.sendAttachment`。
- HTTP 层保留为 native 库完全无法启动时的降级路径，UI 标记“HTTP 降级”；该路径不支持 E2EE，只用于不丢功能入口。

### 1.2 端到端加密

- 新建房间：`client.createRoom(CreateRoomParameters(isEncrypted = false, ...))` 后立即调用 `room.enableEncryption()`，确保 `m.room.encryption` 状态事件写入。
- 发消息：`timeline.createMessageContent(MessageType.Text(...))` + `timeline.send(...)`；加密房间由 SDK 自动加密成 `m.room.encrypted`。
- 收消息：SDK 时间线直接给出解密后的 `MessageType.Text/Image/File`；无法解密时映射为 `MatrixMessageKind.ENCRYPTED`，UI 显示“无法解密的消息”，不会静默丢掉。
- `MatrixE2eeLiveTest`（androidTest）真实跑通：
  - 注册两个一次性账号 A/B；
  - A 创建房间 → `enableEncryption()` → 邀请 B；
  - B `join()`，两边都用 SDK `syncV2` 同步；
  - A 发送 `hello`；
  - B 的 SDK 时间线解出 `hello`，`undecryptable=0`；
  - 用 A 的 access token 请求 `GET /_matrix/client/v3/rooms/{id}/messages`，原始事件为：

```json
{
  "type": "m.room.encrypted",
  "sender": "@alice_48f9d9d0:mdmatrix.local",
  "content": {
    "algorithm": "m.megolm.v1.aes-sha2",
    "ciphertext": "AwgAEoABEsJ9Jd7mPL168OduST0KDy4J5fktBQdSKBr0qwWE8ui+Bg23nFbb2OvbuC/LN7FBqi+1Wd490yXTagDTt4rLXkR23Ji/g8UsXnkQAxMrFde3XRpH/L0Z6IY5l+SyNBFp6A7qM3bD5Pz+xeUaRrEks1jC8XPPnKAYhhi5Wsr5nZn8A2LesOngKJc8zyC5/D3gIvZTU2jXlewbGrC0y1Rz2lpz89+FTYGXrS5m7YjcgIPy71mVnLA+9y3AqxJkEYfTXsaEVlUdrgQ",
    "device_id": "sDcet58N",
    "sender_key": "pHMiEF3TJsxaRbJcFG3H0ETpGXpTY+e+td/ApY1wGik",
    "session_id": "O/QjD3OhEMifzORS/Yli/KtOj758SIWhV0nI2dCE1lg"
  }
}
```

  - 同一次运行里 B 还下载到了加密图片，`downloadedImageBytes=209`，PNG 头校验通过。
  - 原始证据行：`MATRIX_E2EE_EVIDENCE={...}`，完整 JSON 见 `adb logcat -s MatrixE2eeLive`。

### 1.3 同账号多设备

- `MatrixSameAccountVerificationTest` 用同一账号登录两个独立 store/device，A 建加密房并发送 `verified-hello-*`，B 的时间线解出明文；本次运行通过：

```text
MATRIX_SAME_ACCOUNT_VERIFIED=user=@same_e4d9c32f:mdmatrix.local
  firstDevice=zkiGDEER
  decrypted=[verified-hello-1797232040705]
```

- SAS 设备验证 UI 已实现（`MatrixVerificationDialog` + `SessionVerificationController`：请求、接受、SAS 表情/数字、确认、取消）。但 **Dendrite 0.15.2 上验证控制器拿不到 user identity**：`enableRecovery` 只到 `Incomplete`，随后 `getSessionVerificationController()` 抛 `Failed retrieving user identity`，所以同账号测试里 `same-account SAS verification completed=false`。
- 结论：同账号多设备**解密**已验证；同账号 SAS 验证的代码路径已在 App 中，但需要在支持完整 cross-signing 初始化的 homeserver（例如 matrix.org）上做最终手工验收。跨用户验证仍为 TODO。

### 1.4 图片 / 文件

- 发送：系统文件选择器 → 复制到 app cache → `UploadSource.File` + `UploadParameters` + `AttachmentKind.Image` / `AttachmentKind.File` → `Timeline.sendAttachment(...).join()`。
- 接收：
  - 图片：`TimelineItemContent.MsgLike → MessageType.Image` 取 `source` + `ImageInfo`，`client.getMediaThumbnail(...)` 渲染缩略图；点击后 `client.getMediaContent(...)` 全屏显示。
  - 文件：显示文件名、大小和文件图标。
  - Dendrite 的缩略图器对合法 PNG 返回 `404 image: unknown format`；`loadThumbnail` 在缩略图失败时回退到完整 `getMediaContent` 再交给 Compose 缩放，真机截图因此能正常显示。
- 限制与失败态：
  - 单文件上限 50 MiB；
  - 图片仅接受 jpeg/png/gif/webp/heic/heif；
  - 空文件、超大文件、不支持图片格式在调用 SDK 前拒绝；
  - SDK 上传失败保留原始错误文本，UI 显示错误。
  - 对应测试：`MatrixAttachmentTransferTest`（6 个）。

### 1.5 通知

- `MatrixSyncService`（app 内 `ui/matrix/MatrixSyncService.kt`）是 `dataSync` 前台服务，持有 SDK 会话并订阅 `MatrixRustSdk.incomingMessages`。
- SDK 适配层为最近 30 个房间各保留一条通知时间线；首轮历史只记录 event id，不通知；之后只对 `isRemote && !isOwn` 的新事件发通知。
- `MatrixNotificationPolicy`（纯函数）决定：
  - 前台且正打开该房间：不通知；
  - 已被免密的房间：正文固定为 `新消息`；
  - 自己的消息 / 已见过的 event id：忽略；
  - 图片/文件/加密消息分别显示 `[图片]` / `[文件]` / `[加密消息]`。
- 点击：`MatrixNotificationCenter` 同时写入 `EXTRA_ROOM_ID` 和 `maodouchat://matrix/room?roomId=...` data URI；`MatrixActivity` 解析后调用 `openRoomById`，已真机验证可直接进入对应房间。
- 房间页提供“免打扰”开关，调用 SDK `NotificationSettings.setRoomNotificationMode(MUTE / ALL_MESSAGES)`，不手写推规则。
- 对应测试：`MatrixNotificationPolicyTest`（6 个，含 deep link 往返）。

## 2. 验证命令与结果

### 2.1 JVM 单测

```bash
./gradlew :feature:matrix:testDebugUnitTest --max-workers=2 --offline
```

结果：25 个测试，24 通过 + 1 跳过（`MatrixLiveHomeserverTest` 需要显式环境变量，正常跳过），0 失败。

明细：

```text
HttpMatrixApiTest              7 / 0 failed
MatrixTimelineReducerTest      5 / 0 failed
MatrixAttachmentTransferTest   6 / 0 failed
MatrixNotificationPolicyTest   6 / 0 failed
MatrixLiveHomeserverTest       1 skipped (opt-in)
```

### 2.2 Dendrite 真机 E2EE

本机 Dendrite 0.15.2 从源码构建，`mdmatrix.local`，`http://127.0.0.1:18008`，开放注册：

```bash
ANDROID_SERIAL=emulator-5560 \
./gradlew :feature:matrix:connectedDebugAndroidTest --max-workers=2 \
  -Pandroid.testInstrumentationRunnerArguments.class=com.maodouchat.feature.matrix.MatrixE2eeLiveTest
```

结果：BUILD SUCCESSFUL，1 test / 0 failed。覆盖两账号加密房文本 + 图片，原始事件 `m.room.encrypted`，接收侧明文。

同账号多设备：

```bash
ANDROID_SERIAL=emulator-5560 \
./gradlew :feature:matrix:connectedDebugAndroidTest --max-workers=2 \
  -Pandroid.testInstrumentationRunnerArguments.class=com.maodouchat.feature.matrix.MatrixSameAccountVerificationTest
```

结果：BUILD SUCCESSFUL，1 test / 0 failed；解密成功，SAS 验证 `false`（原因见 1.3）。

### 2.3 App 构建

```bash
./gradlew :app:assembleDebug --max-workers=2 --offline \
  -PMAODOU_APPLICATION_ID=com.maodouchat.matrix \
  -PMAODOU_MATRIX_HOMESERVER=http://127.0.0.1:18008 \
  -Pkotlin.daemon.jvmargs=-Xmx4096m
```

`app-debug.apk` ≈ 189 MB（同时包含 arm64-v8a / x86_64 的 `libmatrix_sdk_ffi.so`）。

## 3. 截图

设备：Android 16 `matrixshots` AVD（1080×2400），单独隔离包 `com.maodouchat.matrix`，Dendrite 通过 `adb reverse tcp:18008` 访问。

- `screenshots/01-room-list.png` — 房间列表，加密房带锁。
- `screenshots/02-encrypted-chat.png` — 加密会话，标题锁 + “端到端加密”，消息带锁。
- `screenshots/03-image-message.png` — 加密房里的图片消息缩略图。
- `screenshots/04-image-fullscreen.png` — 点击图片后的全屏查看。
- `screenshots/05-notification.png` — 后台新消息本地通知（房间名 + 发送者 + 明文预览）。
- `screenshots/06-notification-route.png` — 点击通知直接进入对应房间。
- `screenshots/07-muted-notification.png` — 房间开启“免打扰”后，通知正文只显示“新消息”。

原始证据文件：

- `evidence-e2ee.xml` — 两账号加密房 androidTest 的 JUnit XML（1 test / 0 failed）。
- `e2ee-evidence.json` — `MatrixE2eeLiveTest` 打印的线上原始事件 + 接收侧解密结果。
- `evidence-same-account.xml` — 同账号多设备 androidTest 的 JUnit XML（1 test / 0 failed）。
- `same-account-evidence.txt` — 同账号解密结果，以及 SAS 验证在 Dendrite 上的 `completed=false`。

## 4. 已知限制 / 下一步

- **Sliding sync**：Dendrite 0.15.2 没有 MSC3575，因此 `SyncService` / `RoomListService` 只能在支持 stable sliding sync 的服务器上生效；Dendrite 验证使用 SDK `syncV2` + `client.rooms()`。如果后续统一验证环境，建议升级到支持 sliding sync 的 homeserver，或在 Dendrite 前置 sliding-sync proxy。
- **设备验证**：同账号多设备解密已通过；同账号 SAS 验证 UI 已接好，但 Dendrite 的 cross-signing/recovery 初始化不完整，控制器不可用。下一步在 matrix.org 或自建 Synapse 上完成一次真实 SAS 验证，并把结果补进本文档。跨用户验证仍是 TODO。
- **媒体缩略图**：Dendrite 缩略图器拒绝部分 PNG，当前回退到完整媒体下载；生产环境应确认服务器 thumbnailer 或统一由客户端生成缩略图。
- **通知**：只订阅最近 30 个房间；进程被杀后依赖前台服务重启恢复。未做通知分组/摘要、免打扰时间段、按 mention 的通知级别。
- **会话安全**：Matrix token 仍在私有 SharedPreferences，SDK SQLite store 未设置 passphrase；生产前接 Keystore。
- **未做**：房间加入/邀请列表的独立 UI（邀请房打开时会自动 `join`）、历史分页、已读回执、头像下载、跨进程同步、发布包 ABI 拆分、16 KB 页对齐。

