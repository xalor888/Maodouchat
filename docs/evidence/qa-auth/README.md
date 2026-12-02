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

基线 `origin/main` @ `cf1b87104`；分支 `qa/auth-register-reset-loop`。
独立服务端：`localhost:8081`（`DEV_LOG_CODES=true`、H2 内存库、`SEED_DEMO_USERS=false`），
原有 `localhost:8080` 未动。App 使用 QA applicationId `com.maodouchat.qaauth`
指向 `10.0.2.2:8081`；原 `com.maodouchat` 安装与登录态未清除。

## 结论

| 闭环 | 结果 |
|---|---|
| A. 注册 | **跑通**（API 与 UI 均完成；UI 注册后直接进入首页） |
| B. 找回密码 | **跑通**：新密码登录 200，旧密码登录 401 |
| C. 登录边界 | 枚举防护通过；限流/锁定为 5 次失败 / 15 分钟（按 `email|IP`） |

发现但未改代码：

1. 注册 API 弱密码（7 位）只回 `400 {"error":"参数无效"}`，未指出 8 位下限。UI 侧已本地拦截并显示 `Password must be at least 8 characters`。
2. `register-with-code` 先校验验证码再校验邮箱格式；畸形邮箱 + 错码返回 `验证码无效或已过期`，而不是邮箱格式错误。
3. 重复邮箱返回可读 `邮箱已注册`，但 HTTP 仍为 `409`。
4. 密码强度条把 7 位 `Abcdef1` 标成 `Strong`，与提交时的 8 位下限矛盾（`ui-04-short-password-error.png`）。

## 复现命令与原始输出

所有请求均直达 `http://localhost:8081`；`logs/` 保存原始响应（JWT / refresh token 已脱敏）。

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

- 本次没有改生产代码。上述 4 条都是实测现象，修复需要产品决策（文案、HTTP 状态、强度阈值）。
- UI 走的是独立 `qaauth` 安装包；原 `com.maodouchat` 未被清除，以免影响同一设备上其它自动化。
- 注册成功返回 token（自动登录）已在 UI 侧验证：注册后直接进入 Chats 首页。
