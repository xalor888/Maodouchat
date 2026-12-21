# 第三方授权登录（OIDC / OAuth2）设计草案

> 状态：设计草案（2026-12-21，Round 42）；**P0 + P1 服务端 + Android 登录入口 + 安全中心解绑 UI 已落地（`1f2eb9980`/`80c699c02`/`858470c11`/`6ecc7db5d`/`6c7c9bfcb`/`ebe545506`/`ad5ace9da`/`8e4ba8df2`/`8b6329af8`/`e1a43e819`/`186530c9a`：配置校验、PKCE/state/nonce、claims/JWKS 验签、HTTP 客户端、迁移 v15/v16、OidcAuthRepository、status/start/callback/exchange/unlink、登录页按钮 + 浏览器 + `maodouchat://oidc` 深链回调、安全中心解绑、SSRF 字面量私网拦截、本地 TOTP fail-closed、可选自动注册）**；不按邮箱自动合并；真机端到端待实测。目标：为 Maodouchat 增加可配置的通用 OpenID Connect 登录，
> 不自造密码/OAuth 协议，不引入「前端隐式流」。

## 1. 范围与目标

- 支持任一标准 OIDC Provider（Authentik / Keycloak / GitHub OIDC 代理 / Google 等）通过环境变量配置；
  未配置时路由不注册或返回 404（capabilities 接口告知客户端是否显示入口）。
- 只做 **Authorization Code + PKCE (S256)**，token 交换在服务端完成，客户端从不接触 `client_secret` 或 provider token。
- 只信任 `email_verified == true` 的邮箱；不自动按未验证邮箱合并账号（防账号接管）。
- 登录成功后复用现有 `AuthTokenRepository` 的 access/refresh 签发逻辑，返回与 `/api/auth/login` 同形的会话载荷。

## 2. 配置（环境变量优先，后续可迁 RuntimeConfig）

| 变量 | 说明 |
| --- | --- |
| `OIDC_ENABLED` | 默认 `false`；显式开启才注册路由 |
| `OIDC_ISSUER` | 例如 `https://auth.example.com/application/o/maodouchat/`（discovery: `${issuer}/.well-known/openid-configuration`） |
| `OIDC_CLIENT_ID` / `OIDC_CLIENT_SECRET` | confidential client 凭证；secret 只放服务端 |
| `OIDC_REDIRECT_URI` | 必须精确等于 `BASE_URL + /api/auth/oidc/callback`，启动时校验 |
| `OIDC_SCOPES` | 默认 `openid email profile` |
| `OIDC_ALLOW_REGISTRATION` | 默认 `false`（仅绑定已有账号）；`true` 才允许新用户 |
| `OIDC_AUTO_LINK_VERIFIED_EMAIL` | 默认 `false`；开启时也只匹配**已验证**邮箱且账号无其他绑定冲突 |

## 3. 数据模型（迁移 v15）

- `oidc_login_states(state_hash PK, code_verifier_enc, nonce_hash, mode, link_user_id NULL, created_at, expires_at)`
  - `state` 随机 256-bit，DB 只存 SHA-256；10 分钟 TTL；回调时原子删除（单次使用）。
  - `code_verifier` 随机 64 字节（base64url），与 state 同生命周期；用现有密钥材料做 AES-GCM 加密后落库（或仅内存单机？多节点需 DB 加密）。
- `oauth_identities(provider VARCHAR(64), subject VARCHAR(255), user_id VARCHAR(50), email VARCHAR(255), created_at, PRIMARY KEY(provider, subject), UNIQUE(provider, user_id))`
  - 一个用户同一 provider 最多绑定一个身份；不存 provider access/refresh token。

## 4. 端点

1. `GET /api/auth/oidc/status`（公开）→ `{enabled, providerName?, registrationAllowed}`，供 Android 登录页动态显示按钮。
2. `POST /api/auth/oidc/start`（公开）body `{redirectTo?: "/..."}` → `{authorizationUrl, state?}` 或 302。
   - 校验 `redirectTo` 只能是站内相对路径（`/` 开头且不以 `//` 开头），否则回退 `/`。
   - `mode=login`；若带有效 access token 且 `mode=link` 则记录 `link_user_id`。
   - 生成 state/verifier/nonce → 存 DB → 302 到 `authorization_endpoint?response_type=code&client_id&redirect_uri&scope&state&code_challenge&code_challenge_method=S256&nonce`。
3. `GET /api/auth/oidc/callback?code&state&error`（公开，浏览器重定向落点）
   - `error` 直接回前端错误页，不换 token。
   - 原子消费 state（`DELETE ... RETURNING` 或事务内 `SELECT FOR UPDATE` + DELETE）；过期/不存在 → 400 `OIDC_STATE_INVALID`。
   - 服务端 `POST token_endpoint`（form: grant_type=authorization_code, code, redirect_uri, client_id, client_secret, code_verifier）；要求 TLS、超时 10s、响应 ≤ 256KB。
   - 校验 ID Token：`iss` 等于 issuer、`aud` 包含 client_id、`exp` 未过期、`iat` 合理、`nonce` 匹配；用 discovery `jwks_uri` 验签（RS256/ES256，缓存 JWKS 1h，kid 未命中时刷新一次）。**不得**仅凭 code 成功就信任身份。
   - 取 `sub`、`email`、`email_verified`、`name`。
4. `POST /api/auth/oidc/unlink`（auth-jwt，body `{provider}`）→ 解绑；若该用户无密码/无其他登录方式，拒绝（防锁死）。
5. 登录结果：
   - `mode=link`：校验当前用户，写入/更新 `oauth_identities`；不签发新会话。
   - `mode=login`：按 `(provider, subject)` 查绑定用户；未绑定且 `OIDC_ALLOW_REGISTRATION=true` 且 `email_verified=true` 且邮箱不存在时创建用户；否则重定向前端 `/login?oidc=unlinked`（不泄露邮箱是否存在）。
   - 用户已注销/封禁 → 拒绝（与密码登录同口径）；成功则签发 access/refresh 并重定向到 `redirectTo`（一次性短码换取，避免 token 出现在 URL/历史记录）。

## 5. 安全清单

- CSRF：state 随机且单次使用；PKCE 防 code 注入；nonce 防 ID Token 重放。
- 开放重定向：只允许站内相对路径。
- 账号接管：`email_verified` 必须为 true；默认不自动按邮箱合并；如开启自动合并，须检查目标账号已启用 MFA/已有不同 subject。
- Token 泄露：client_secret 仅服务端；不记录 code/token 到日志；回调不把 access/refresh 放 URL 查询串（用一次性 exchange code）。
- 枚举：错误统一 `oidc_failed`；不区分「用户不存在」与「邮箱未验证」。
- 限流：start/callback 按 IP 与 state 频控（如 20/min）；JWKS/token 请求有超时与响应大小上限。
- 多节点：state/verifier/nonce 落 DB；JWKS 可缓存；不依赖进程内存。

## 6. 测试计划

- 纯函数：PKCE S256、state/nonce 生成、redirectTo 清洗、ID Token claims 校验（iss/aud/exp/nonce）。
- 路由：未启用 404/status false；start 302 参数完整；callback state 无效/过期/重放 400；token endpoint 错误映射；email_verified=false 拒绝；已绑定登录成功；未绑定且关闭注册 → 统一错误；解绑防锁死。
- 使用本地 WireMock/嵌入式 HTTP server 模拟 discovery/JWKS/token/userinfo，不访问真实 provider。
- 门禁：ApiRouteSurfaceSnapshot + ApiRouteSetInvariance + ServerAuthzSurfaceRouteTest（`/status` 进 publicRoutes 并写明原因）。

## 7. 分阶段落地

1. **P0（基础设施）**：ServerConfig OIDC 配置校验 + discovery/JWKS 客户端 + ID Token 校验纯函数与测试（不接路由）。
2. **P1**：state 表迁移 + start/callback + 绑定已有账号登录（默认不开注册）。
3. **P2**：Android 登录页按 `/status` 动态显示按钮；`/api/auth/oidc/unlink` 设置 UI；可选注册。
