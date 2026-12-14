# Maodouchat_Matrix 第一期

独立分支：`Maodouchat_Matrix`（基线 `origin/main` `24f1bc8da`）。

目标是把 Matrix 作为一条**与现有 `domain/messaging`、`server` 完全隔离**的最小链路接进来：能登录、能拿房间列表、能进房间看消息、能发文本、能持续增量同步。第一期的传输层刻意保持很小，便于逐协议测试。

## 模块

- `:feature:matrix` — 全部 Matrix 逻辑、View/ViewModel、HTTP 协议层、Rust SDK 登录桥接。
- `:app` — 只新增 `MatrixActivity` 一个入口，未改 `MainActivity`、现有登录流、导航图或服务端代码。

## Matrix SDK

- 依赖：`chat.schildi.rustcomponents:sdk-android:0.4.59`（SchildiChat 的 matrix-rust-components-kotlin fork）
- 仓库：`https://maven.spiritcroc.de`，只对 `chat.schildi.rustcomponents:sdk-android` 生效。
- 解析验证：

```text
./gradlew :feature:matrix:dependencies --configuration debugRuntimeClasspath
BUILD SUCCESSFUL
...
\--- chat.schildi.rustcomponents:sdk-android:0.4.59
     +--- net.java.dev.jna:jna:5.18.1
```

- 真机运行验证：logcat 中 `org.matrix.rust.sdk` 出现
  `Starting to build the Client`、`selected sliding sync version version=None`、
  `POST http://127.0.0.1:18008/_matrix/client/v3/login status=200`，
  随后创建 Olm account。登录实际走的是 SDK，HTTP 只是失败时的回退。
- AAR 没有发布参考仓库里的 `org.matrix.rustsdk.Android` Kotlin 桩，所以本模块按 ABI 补了同包同名桥接（`feature/matrix/src/main/kotlin/org/matrix/rustsdk/Android.kt`），对应 `.so` 中的 `Java_org_matrix_rustsdk_Android_init`。

## 五项链路

1. **登录**：`MatrixRepository.login` 优先 `MatrixRustSdk.login`（`ClientBuilder` + `SqliteStoreBuilder` + `client.login`），读 `client.session()` 拿 `access_token/user_id/device_id`；失败回退到 `POST /_matrix/client/v3/login`。会话写入 `maodouchat_matrix_session`（应用私有 SharedPreferences）。
2. **初始同步**：`GET /_matrix/client/v3/sync?timeout=0`，解析 `rooms.join[*].state.events` 与 `timeline.events`（Dendrite 的首个 sync 会把房间名/主题放在 timeline 里），生成房间摘要。
3. **房间列表**：`MatrixRoomListScreen`，沿用 Maodouchat 会话行的 56dp 头像、11/15dp 内边距、16dp 头像-文本间距、右侧时间和未读数结构。
4. **发文本**：`PUT /_matrix/client/v3/rooms/{roomId}/send/m.room.message/{txnId}`，请求体 `{"msgtype":"m.text","body":"..."}`；txnId 每次随机生成。
5. **增量同步**：初始 sync 的 `next_batch` 作为 since，循环
   `GET /_matrix/client/v3/sync?since=<next_batch>&timeout=30000`；
   每轮回写房间摘要，失败 3 秒后重试。

## 验证

### 单元测试

```bash
./gradlew :feature:matrix:testDebugUnitTest
```

7 个 `HttpMatrixApiTest` 全部通过：URL 归一化、登录请求/响应、错误、初始 sync 解析（含 timeline 里的 state）、since/timeout/Authorization、发送路径与请求体。

### 真实 homeserver 测试

matrix.org 当前关闭了公开注册，无法在不使用主人账号的前提下创建测试账号。因此使用本机真实 Dendrite 0.15.2（`mdmatrix.local`，`127.0.0.1:18008`）和一个一次性测试账号，设备通过 `adb reverse tcp:18008 tcp:18008` 访问。

```bash
MATRIX_LIVE_HOMESERVER=http://127.0.0.1:18008 \
MATRIX_LIVE_USERNAME=matrixuser2 \
MATRIX_LIVE_PASSWORD=<local-test-account-password> \
./gradlew :feature:matrix:testDebugUnitTest --tests '*MatrixLiveHomeserverTest*'
```

结果：1 test, 0 failed。实际覆盖登录 → 初始 sync → 用 `next_batch` 做第二次 sync → 向房间发送带时间戳的文本 → 从 `/messages` 读回同一个 `event_id` 和 body。

### 真机（68d27120）

- APK：`app/build/outputs/apk/debug/app-debug.apk`
- 包名/入口：`com.maodouchat/.MatrixActivity`
- 已截图：Matrix 登录页、房间列表、房间消息页（见 `screenshots/`）。
- 说明：`03-chat-message.png` 里的消息是通过同一测试账号的 Client-Server API 预置的，用于验证消息渲染；真正的发送路径由上面的 live test 独立验证（发送后从 `/messages` 读回同一 `event_id`）。
- 设备限制：这是一台共享测试机且被其它应用持续抢占前台；多次出现 `Force stopping com.maodouchat`，导致“在输入框点击发送后截到最终消息”这一步不稳定。UI 发送按钮已接通但未拿到最终点击截图。

## 已知问题 / 下一期

- `libmatrix_sdk_ffi.so`（以及现有 `libsignal_jni.so`、`libsqlcipher.so`、`libjnidispatch.so`）不是 16 KB 页对齐；Android 17/MIUI 会弹兼容性警告，debug 可继续安装。上生产前必须换成 16 KB 对齐的 SDK/原生库。
- debug APK 约 191 MB，因为 SDK 同时带 arm64-v8a 与 x86_64 的 70 MB 级 `.so`；release 需要按 ABI 拆分或只保留 arm64。
- Matrix 会话 token 目前存在私有 SharedPreferences，SDK SQLite store 也没有 passphrase；下一期要用 `SqliteStoreBuilder.key/passphrase` + Keystore。
- HTTP 同步路径不支持 E2EE。加密房间只能显示“收到加密事件”，发送也应改走 SDK timeline（`room.timeline().send(content)`）。
- 未做 room join/invite 接受、分页历史、已读回执、通知、头像下载、跨进程同步。
- Matrix UI 文案目前只有中文；模块资源本地化留到下一期。

## 构建

```bash
# 正式默认（applicationId=com.maodouchat，默认 homeserver=https://matrix.org）
./gradlew :app:assembleDebug -Pkotlin.daemon.jvmargs=-Xmx4096m

# 共享测试机隔离包（com.maodouchat.matrix，避免与 owner 已安装的 com.maodouchat 冲突）
./gradlew :app:assembleDebug \
  -PMAODOU_APPLICATION_ID=com.maodouchat.matrix \
  -PMAODOU_MATRIX_HOMESERVER=http://127.0.0.1:18008 \
  -Pkotlin.daemon.jvmargs=-Xmx4096m
```

本机 2 GB Kotlin daemon 在 `:app:compileDebugKotlin` 出现过 OOM；`-Xmx4096m` 后稳定。KSP 增量快照也偶发 “Number of loaded files in snapshots differs”，执行一次 `:app:clean` 后正常。
