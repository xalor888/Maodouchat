# 注册 / 找回密码闭环实测证据（2026-12-02）

## 文件索引

| 文件 | 内容 |
|---|---|
| `ui-03-register-tab.png` | 注册页空表单 |
| `ui-04-short-password-error.png` | 7 位密码 `Strength: Strong` + 提交后 8 位下限错误 |
| `ui-05-code-sent.png` | `Send code` 后倒计时与 `Strength: Very strong` |
| `ui-07-register-success.png` | 注册后直接进入 Chats 首页（自动登录） |
| `logs/A1…A5` | 注册验证码发送、弱密码、畸形邮箱、成功、重复邮箱 |
| `logs/B1…B4` | 重置码发送、密码重置、新密码登录、旧密码失败 |
| `logs/C1…C2` | 不存在账号与错误密码的等价响应 |
| `logs/C4` | 干净 5 次失败锁定 + 正确密码被拒 |
| `logs/server-observed-lines.txt` | 服务端验证码与锁定日志（邮箱已脱敏） |
| `logs/D-red-green.txt` | 4 条缺陷修复前红 / 修复后绿原始测试输出 |
| `logs/D-live-http.txt` | 修复后 8081 弱密码 / 邮箱格式 / 重复邮箱实测 |
| `logs/D-rerun-loop.txt` | 修复后 8081 注册 / 重置 / 旧密码失败 / 5 次锁定复跑 |

首轮基线 `origin/main` @ `cf1b87104`；本轮修复复核基线 `origin/main` @ `c8e7e01d6`
（PR #2402 合并后），同一分支 `qa/auth-register-reset-loop` rebase 后继续。
独立服务端：`localhost:8081`（`DEV_LOG_CODES=true`、H2 内存库、`SEED_DEMO_USERS=false`），
原有 `localhost:8080` 未动。App 使用 QA applicationId `com.maodouchat.qaauth`
指向 `10.0.2.2:8081`；原 `com.maodouchat` 安装与登录态未清除。

## 结论

| 闭环 | 结果 |
|---|---|
| A. 注册 | **跑通**（API 与 UI 均完成；UI 注册后直接进入首页） |
| B. 找回密码 | **跑通**：新密码登录 200，旧密码登录 401 |
| C. 登录边界 | 枚举防护通过；限流/锁定为 5 次失败 / 15 分钟（按 `email|IP`） |

## 本轮修复复核（base `c8e7e01d6`）

4 条遗留逐条先证伪再处理；D3 复核后判定无需改代码。

| # | 处置 | commit | 红 → 绿 |
|---|---|---|---|
| 1 弱密码 | 服务端 400 `PASSWORD_TOO_SHORT` + `密码至少需要 8 位`；客户端按 code 取既有中英资源 `error_password_min_length_8` | `6ad9b38a8` | 服务端 2 failed → 11/0；客户端编译红 → 绿 |
| 2 邮箱顺序 | `normalizedEmailStrict()` 前置到验证码校验前；400 `EMAIL_INVALID` + `邮件格式无效`；客户端取 `error_invalid_email` | `5e02f5487` | 服务端 1 failed → 11/0；客户端编译红 → 绿 |
| 3 重复邮箱 409 | **不改**：409 是正确 REST 语义；客户端 `AuthErrorPolicy` 已按 409/消息映射 `EMAIL_REGISTERED`，没有当网络错误 | 无（复核） | 既有 `AuthErrorPolicyTest` 11/0 + 实测 409 |
| 4 强度条 | 低于 8 位最高 `FAIR`、score ≤ 2；强度条改用 `authPasswordStrength()` | `9b5a1805d` | 2 failed → 3/0 |

### D1. 弱密码返回可本地化错误码

修复前（服务端红，测试先于实现）：

```sh
cd server && ../gradlew test --offline --tests 'com.maodouchat.server.AuthHardeningTest'
# AuthHardeningTest > registration rejects a seven character password() FAILED
# AuthHardeningTest > code registration returns a localizable short-password error() FAILED
# 10 tests completed, 2 failed
# AssertionFailedError: {"error":"参数无效"} ==> expected: <PASSWORD_TOO_SHORT> but was: <null>
```

客户端红（枚举/映射不存在，编译失败）：

```text
e: .../AuthErrorPolicyTest.kt:65:29 Unresolved reference 'PASSWORD_TOO_SHORT'.
BUILD FAILED in 2s
```

修复后（8081 实测，两条注册路由一致）：

```sh
curl -i -H 'Content-Type: application/json' \
  -d '{"name":"QA Short","email":"qa-short@example.test","password":"Abcdef1","code":"000000"}' \
  http://127.0.0.1:8081/api/auth/register-with-code
# HTTP/1.1 400 Bad Request
# {"error":"密码至少需要 8 位","code":"PASSWORD_TOO_SHORT"}

curl -i -H 'Content-Type: application/json' \
  -d '{"name":"QA Short","email":"qa-short-direct@example.test","password":"Abcdef1"}' \
  http://127.0.0.1:8081/api/auth/register
# HTTP/1.1 400 Bad Request
# {"error":"密码至少需要 8 位","code":"PASSWORD_TOO_SHORT"}
```

客户端把 `PASSWORD_TOO_SHORT` 映射到 `R.string.error_password_min_length_8`；该资源在
`values/strings.xml` 与 `values-en/strings.xml` 均已存在且语义一致。完整红绿输出见
`logs/D-red-green.txt`。

### D2. 邮箱格式先于验证码校验

修复前（`bad@` + 错码先落到服务端异常/验证码路径）：

```sh
cd server && ../gradlew test --offline \
  --tests 'com.maodouchat.server.AuthHardeningTest.code registration validates email before the verification code'
# AuthHardeningTest > code registration validates email before the verification code() FAILED
# 1 test completed, 1 failed
# AssertionError: {"error":"参数无效"} ==> expected: <EMAIL_INVALID> but was: <null>
```

修复后：

```sh
curl -i -H 'Content-Type: application/json' \
  -d '{"name":"QA Bad","email":"bad@","password":"Abcdef12!","code":"000000"}' \
  http://127.0.0.1:8081/api/auth/register-with-code
# HTTP/1.1 400 Bad Request
# {"error":"邮件格式无效","code":"EMAIL_INVALID"}
```

现在先做 `normalizedEmailStrict()`，再把规范化后的邮箱复用于限流、验证码、重复查询、
域名黑名单与注册；客户端把 `EMAIL_INVALID` 映射到 `R.string.error_invalid_email`。

### D3. 重复邮箱 409（复核，不改）

服务端保持标准 REST 语义：

```text
HTTP/1.1 409 Conflict
{"error":"邮箱已注册"}
```

客户端 `AuthErrorPolicy` 同时按 409 和消息映射：

```kotlin
AuthErrorPolicy.classify(api(409, message = "邮箱已注册")) == AuthFailureKind.EMAIL_REGISTERED
AuthErrorPolicy.classify(api(409)) == AuthFailureKind.EMAIL_REGISTERED
```

`AuthErrorPolicyTest` 11 tests / 0 failures（见 `logs/D-red-green.txt`），因此客户端没有把
409 当网络错误；不改代码。

### D4. 7 位密码强度与 8 位下限一致

修复前（强度 helper 直接返回通用评分）：

```sh
./gradlew :app:testDebugUnitTest --offline \
  --tests 'com.maodouchat.ui.screen.login.AuthPasswordStrengthTest'
# AuthPasswordStrengthTest > seven character mixed password cannot exceed fair FAILED
# AssertionError: expected:<FAIR> but was:<STRONG>
# AuthPasswordStrengthTest > seven character complex password cannot be strong FAILED
# AssertionError: level=VERY_STRONG
# 3 tests completed, 2 failed
```

修复后：`Abcdef1` 与 `Abcde1!` 均为 `FAIR`/score 2，`Abcdef12` 仍为 `VERY_STRONG`；
`AuthPasswordStrengthTest` 3 tests / 0 failures。完整红绿输出见 `logs/D-red-green.txt`。

本轮没有再跑模拟器 UI（`emulator-5554` 独占，且未跑 `connectedDebugAndroidTest`）；
D1/D2 用 8081 API + 客户端策略单测取证，D4 用纯 JVM 强度单测取证。UI 文案复用既有 zh/en
资源，未新增字符串。修复后 8081 复跑注册 / 重置 / 旧密码失败 / 5 次锁定见
`logs/D-rerun-loop.txt`。

## 复现命令与原始输出

所有请求均直达 `http://localhost:8081`；`logs/` 保存原始响应（JWT / refresh token 已脱敏）。
以下 A/B/C 是首轮修复前原始记录；修复后的复跑见 `logs/D-rerun-loop.txt`。

### A. 注册

```sh
curl -i -H 'Content-Type: application/json' \
  -d '{"email":"qa-reg-ok-1796176005@example.test","purpose":"register"}' \
  http://localhost:8081/api/auth/send-code
# => HTTP/1.1 200  {"status":"ok","message":"验证码已发送"}  [A1]
```

服务端日志（改码位置）：

```
09:46:45.972 WARN EmailService - Development verification code (register) for qa-reg-ok-1796176005@example.test: 711886
```

```sh
curl -i -H 'Content-Type: application/json' \
  -d '{"name":"QA Register","email":"qa-reg-ok-1796176005@example.test","password":"Abcdef12!","code":"796331"}' \
  http://localhost:8081/api/auth/register-with-code
# => HTTP/1.1 200，返回 token / userId=u_01945fc2-… / refreshToken  [A4]
```

弱密码（7 位）：

```
HTTP/1.1 400 Bad Request
{"error":"参数无效"}   [A2]
```

畸形邮箱 + 验证码：

```
HTTP/1.1 400 Bad Request
{"error":"验证码无效或已过期"}   [A3]
```

重复邮箱：

```
HTTP/1.1 409 Conflict
{"error":"邮箱已注册"}   [A5]
```

UI（`com.maodouchat.qaauth`，英文界面）：

- `ui-03-register-tab.png`：注册页
- `ui-04-short-password-error.png`：7 位密码显示 `Strength: Strong`，提交后显示 `Password must be at least 8 characters`
- `ui-05-code-sent.png`：`Send code` 后 59s 倒计时，密码强度 `Very strong`
- `ui-07-register-success.png`：注册完成后的首页 + 首次使用弹窗

UI 用的验证码来自同一服务端日志：

```
09:55:55.845 WARN EmailService - Development verification code (register) for qaui-1796176500@example.test: 304228
```

### B. 找回密码

```sh
curl -i -H 'Content-Type: application/json' \
  -d '{"email":"qa-reg-ok-1796176005@example.test","purpose":"reset"}' \
  http://localhost:8081/api/auth/send-code
# => HTTP/1.1 200  {"status":"ok","message":"验证码已发送"}  [B1]
```

服务端日志：

```
09:47:26.679 WARN EmailService - Development verification code (reset) for qa-reg-ok-1796176005@example.test: 507996
```

```sh
curl -i -H 'Content-Type: application/json' \
  -d '{"email":"qa-reg-ok-1796176005@example.test","code":"507996","newPassword":"NewAbcd12!"}' \
  http://localhost:8081/api/auth/reset-password
# => HTTP/1.1 200  {"status":"ok","message":"密码已重置，请使用新密码登录"}  [B2]
```

新密码登录：

```
HTTP/1.1 200 OK
{"token":"<redacted-jwt>","userId":"u_01945fc2-…","token_version":1, …}   [B3]
```

旧密码登录（安全断言）：

```
HTTP/1.1 401 Unauthorized
{"error":"invalid credentials","code":"AUTH_INVALID"}   [B4]
```

### C. 登录边界

账号枚举 —— 不存在账号与存在账号 + 错误密码的响应完全一致：

```
HTTP/1.1 401 Unauthorized
{"error":"invalid credentials","code":"AUTH_INVALID"}   [C1 unknown] [C2 wrong password]
```

干净锁定测试（UI 新注册账号 `qaui-1796176500@example.test`，5 次错误 + 1 次正确）：

```
attempt 1: {"error":"invalid credentials","code":"AUTH_INVALID"} [HTTP 401]
attempt 2: {"error":"invalid credentials","code":"AUTH_INVALID"} [HTTP 401]
attempt 3: {"error":"invalid credentials","code":"AUTH_INVALID"} [HTTP 401]
attempt 4: {"error":"invalid credentials","code":"AUTH_INVALID"} [HTTP 401]
attempt 5: {"error":"invalid credentials","code":"AUTH_INVALID"} [HTTP 401]
correct-after-lock: {"error":"该账号已被临时锁定，请稍后再试","code":"ACCOUNT_LOCKED"} [HTTP 429]
```

服务端日志：

```
09:57:38.758 WARN LoginSecurity - Login account locked [emailKey=qaui-1796176500@example.test ip=localhost] after 5 failures for 900000ms
```

源码：`LoginAttemptGate.MAX_FAILS = 5`，`LOCK_MS = 15 * 60 * 1000`，key 为
`"$emailKey|$ip"`；`AUTH_RATE_LIMIT_PER_MINUTE` 默认 10 次/分钟（IP 与邮箱各一道）。
[C3] 是更早一次受共享 IP 限流污染的测试，仅保留作对照，不作为锁定结论。

## 未完成 / 限制

- 本轮 D1/D2/D4 改了认证相关生产代码；D3 复核后确认 409 语义正确，未改代码。
- 修复后未重跑模拟器 UI（`emulator-5554` 独占；未跑 `connectedDebugAndroidTest`）。
  D1/D2 用 8081 API + 客户端策略单测取证，D4 用纯 JVM 强度单测取证；首轮 UI 截图保留
  作为修复前证据。
- UI 走的是独立 `qaauth` 安装包；原 `com.maodouchat` 未被清除，以免影响同一设备上其它自动化。
- 注册成功返回 token（自动登录）已在 UI 侧验证：注册后直接进入 Chats 首页。
