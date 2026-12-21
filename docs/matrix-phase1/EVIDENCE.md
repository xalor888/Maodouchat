# 第一期验证证据

## 1. SDK 依赖解析

`./gradlew :feature:matrix:dependencies --configuration debugRuntimeClasspath`：

```text
\--- chat.schildi.rustcomponents:sdk-android:0.4.59
     +--- net.java.dev.jna:jna:5.18.1
BUILD SUCCESSFUL
```

## 2. 真机 logcat（SDK 实际登录）

```text
I org.matrix.rust.sdk: matrix_sdk::client::builder: Starting to build the Client
I org.matrix.rust.sdk: matrix_sdk::client::builder: selected sliding sync version version=None
I org.matrix.rust.sdk: matrix_sdk::authentication::matrix::login_builder: Logging in homeserver="http://127.0.0.1:18008/" identifier=Some(Matrix(MatrixUserIdentifier { user: "matrixuser2" }))
I org.matrix.rust.sdk: matrix_sdk::http_client: Got response ... method=POST uri="http://127.0.0.1:18008/_matrix/client/v3/login" status=200
I org.matrix.rust.sdk: matrix_sdk_crypto::machine: Created a new Olm account
```

## 3. 真实 homeserver 协议链路

Dendrite 0.15.2 日志（同一测试账号）：

```text
POST /_matrix/client/v3/login                                  -> device_id=r7USJDwi
GET  /_matrix/client/v3/sync?since=s0_...&timeout=0            -> 初始房间列表
GET  /_matrix/client/v3/sync?since=s16_...&timeout=30s         -> 增量长轮询
PUT  /_matrix/client/v3/rooms/!gQHwvnL5bM7AS2ks:mdmatrix.local/send/m.room.message/live-1797207424732
GET  /_matrix/client/v3/rooms/!gQHwvnL5bM7AS2ks:mdmatrix.local/messages
```

对应 live test 结果：

```text
MatrixLiveHomeserverTest tests="1" skipped="0" failures="0" errors="0"
```

该测试先用初始 sync 的 `next_batch` 做一次增量 sync，再发送
`maodouchat-live-send-<timestamp>`，最后从 `/messages` 断言同一个
`event_id` 和 body 能读回。

## 4. 单元测试与架构门禁

```text
HttpMatrixApiTest tests="7" skipped="0" failures="0" errors="0"
ClientArchitectureTest 27 tests completed, 0 failed
checkArchitecture: 架构检查通过
```

## 5. 构建

```text
./gradlew :app:assembleDebug -Pkotlin.daemon.jvmargs=-Xmx4096m
BUILD SUCCESSFUL
app/build/outputs/apk/debug/app-debug.apk  ~189 MB
```

`./gradlew :app:lintDebug` 在 clean 后通过（3m16s）。
