# Maodouchat MCP Server

Maodouchat 服务端在 `POST /v1/mcp` 暴露一个**只读**的
[Model Context Protocol](https://modelcontextprotocol.io/specification/2025-06-18) Server。
外部 MCP 客户端（Claude Desktop、Cursor、Claude Code、自研 Agent）可以用同一个
Maodouchat access token 读取当前账号的会话元数据、好友、用户目录和 Explore 动态。

## 1. 能力边界

这个 Server 是**只读**的：

- 不提供发消息、发动态、加好友、改群设置等写工具。
- 不返回聊天消息正文。消息正文是端到端加密的，服务端没有明文；
  `list_chats` / `get_chat` 只返回服务端持有的会话元数据。
- 不暴露只在手机本地存在的工具：`get_chat_history`、`search_messages`、
  `list_starred_messages`、`list_drafts`、`list_local_tasks`、`list_notifications`、
  `list_missed_calls` 等。服务端没有这些数据，因此不会用空结果或伪造结果冒充。
- 不提供 resources / prompts / sampling / logging / elicitation。
- 不提供长期 GET SSE 通道，也不维护 `Mcp-Session-Id`；每次 POST 独立鉴权、独立处理。
  带有效 token 的 GET 返回 `405 Method Not Allowed`（不是 500）；无/坏 token 仍是 401。

协议版本：`2025-06-18`。传输：Streamable HTTP 的单请求/单响应模式，
也支持客户端只接受 `text/event-stream` 时返回一条 SSE 响应。

服务端是独立 Gradle build，不能引用 Android App 的 `AgentReadableScopes` /
`AiReadScopeGate`；等价的读取约束由三层组成：token 的 MCP scope（见 3.3）、
会话成员校验（`getForParticipant`）、动态可见性（Explore 的 `PostVisibility`）。

## 2. 启动

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)

cd server
DATABASE_URL='jdbc:postgresql://127.0.0.1:5432/maodouchat?user=maodouchat&password=change-me' \
DATABASE_DRIVER=org.postgresql.Driver \
JWT_SECRET='change-me-to-at-least-32-characters' \
APP_ENV=production \
BASE_URL='https://chat.example.com' \
../gradlew run --max-workers=2
```

本地 H2 快速试跑（在仓库根目录执行；`-p server` 会切到独立 Gradle build）：

```bash
JWT_SECRET='dev-secret-123456789012345678901234' \
SEED_DEMO_USERS=true \
PORT=18080 \
./gradlew -p server run --max-workers=2
```

等价写法是 `cd server && ../gradlew run --max-workers=2`。不设置 `APP_ENV` 时默认
`development`，才允许内存 H2 与 `SEED_DEMO_USERS`；演示账号为
`alex@example.com` / `password123`（仅 seed 数据，生产必须关闭）。

MCP endpoint：

```text
http://127.0.0.1:18080/v1/mcp
```

生产环境请放在 HTTPS 反向代理后面；MCP 客户端配置里使用 `https://` 地址。

## 3. 鉴权

### 3.1 获取 access token

```bash
curl -sS https://chat.example.com/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email":"alex@example.com","password":"password123"}'
```

响应里的 `token` 就是 MCP 请求使用的 Bearer token：

```json
{
  "token": "eyJ...",
  "userId": "u1",
  "name": "陈亚历克斯",
  "refreshToken": "...",
  "expiresAt": 1760000000000
}
```

access token 默认 15 分钟有效；过期后用 `/api/auth/refresh` 换新，或重新登录。

### 3.2 请求头

```http
Authorization: Bearer <access-token>
Content-Type: application/json
Accept: application/json, text/event-stream
```

- 无 token、token 无效、签名错误、会话已撤销、token 版本过期：`401 Unauthorized`。
  这是 HTTP 层错误，不是 JSON-RPC error。
- `initialize` 也要求有效 token；未认证的 `initialize` 同样返回 401。
- 写工具没有 HTTP 入口，也不在 `tools/list` 里；不存在绕过 App 内审批的路径。

### 3.3 工具级 scope

access token 可选携带空格分隔的 `scope` claim。**没有 `scope` claim 的既有 token**
默认拥有全部只读 scope，保证现有客户端不被破坏；有 claim 时按下面表格过滤：

| Scope | 工具 |
| --- | --- |
| `mcp:read:profile` | `get_me` |
| `mcp:read:chats` | `list_chats`、`get_chat` |
| `mcp:read:contacts` | `list_friends`、`search_users`、`list_friend_requests`、`list_blocked_users` |
| `mcp:read:posts` | `list_posts`、`get_post`、`list_post_comments` |
| `mcp:read:*` | 全部只读工具 |
| `mcp:*` | 全局通配；当前会放行全部只读工具，但服务端没有任何写工具 |

校验是两层的：

1. `tools/list` 只返回当前 token 有 scope 的工具；
2. `tools/call` 再校验一次；即使客户端拿旧列表调用，也会得到
   `isError: true` + `Error: insufficient scope; ...`，不会执行。

当前登录接口签发的 token 不带 `scope` claim，因此默认拥有全部只读 scope。
部署方若需要给某个客户端缩小范围，可以在 token 签发环节加入 `scope` claim
（例如 `"mcp:read:chats mcp:read:posts"`），服务端无需改配置即可生效。

## 4. 协议

### 4.1 支持的方法

| 方法 | 说明 |
| --- | --- |
| `initialize` | 返回 `protocolVersion`、`capabilities.tools`、`serverInfo`、`instructions` |
| `notifications/initialized` | 通知，无响应；HTTP 返回 202 空体 |
| `ping` | 返回空 result `{}` |
| `tools/list` | 返回当前 scope 可见工具的 `name` / `title` / `description` / `inputSchema`；不分页，`nextCursor` 固定为空字符串 |
| `tools/call` | 校验参数 schema 后执行只读工具，返回 `content` + `isError` |

补充行为：

- `initialize` 的 `params.protocolVersion` 必填且不能为空；服务端**不比对具体版本值**，
  响应始终是 `2025-06-18`。想拒绝旧客户端，请用请求头 `MCP-Protocol-Version`（见 4.4）。
- 没有 `id` 的报文按通知处理：合法通知返回 202；未知通知也被接受（不报错）。
- `tools/list` 接受 `params.cursor`（字符串），但不做分页，游标值被忽略。
- 未实现的方法一律 `-32601`：`resources/*`、`prompts/*`、`logging/*`、`sampling/*`、
  `elicitation/*`、`completion/*` 都不支持。

`inputSchema` 使用 JSON Schema draft 2020-12（`$schema` 字段显式声明），
并设置 `additionalProperties: false`；参数类型、必填、`enum`、`minimum` / `maximum`
都会在 `tools/call` 前校验，失败返回 `-32602`。

### 4.2 JSON-RPC 错误码

| Code | 含义 | 触发示例 |
| --- | --- | --- |
| `-32700` | Parse error | 请求体不是合法 JSON |
| `-32600` | Invalid Request | 批量数组、`id: null`、`jsonrpc` 不是 `"2.0"`、`method` 不是字符串 |
| `-32601` | Method not found | 未知方法（如 `resources/list`）或未知工具（`tools/call` 的 `name` 不在工具表） |
| `-32602` | Invalid params | 缺少必填参数、参数类型错、`enum` 不匹配、`arguments` 不是对象 |
| `-32603` | Internal error | 协议处理层未预期异常 |

工具执行失败（数据库异常、无权限读取某会话/动态等）不是 JSON-RPC error，
而是 `tools/call` 的正常 result + `isError: true`：

```json
{
  "jsonrpc": "2.0",
  "id": 3,
  "result": {
    "content": [{ "type": "text", "text": "Error: no result" }],
    "isError": true
  }
}
```

### 4.3 HTTP 状态码

| Status | 场景 |
| --- | --- |
| `200` | JSON-RPC 请求已处理（包括 JSON-RPC error 响应） |
| `202` | JSON-RPC 通知已接受，无响应体 |
| `400` | `MCP-Protocol-Version` 不受支持 |
| `401` | 缺少/无效 Bearer token |
| `405` | **带有效 token** 时对 `/v1/mcp` 使用 GET / DELETE；响应带 `Allow: POST`；无/坏 token 先返回 401 |
| `406` | `Accept` 既不包含 `application/json` 也不包含 `text/event-stream` |
| `413` | 请求体超过 65536 个字符（Kotlin `String.length`，不是 UTF-8 字节数；约 64 KiB ASCII） |
| `415` | `Content-Type` 不是 `application/json`（或 `+json`） |

### 4.4 传输细节

- 每个 POST 体必须是**单条** JSON-RPC request / notification，不接受批量数组。
- 客户端应发送 `Accept: application/json, text/event-stream`；服务端优先返回单条 JSON。
- 如果客户端只接受 `text/event-stream`，服务端返回一条：
  ```
  event: message
  data: {"jsonrpc":"2.0",...}

  ```
- 不返回 `Mcp-Session-Id`；服务端无状态，不需要后续请求携带会话 id。
- 服务端不跟踪 `initialized` 状态；客户端仍应按 MCP 生命周期先发 `initialize`，
  再发 `notifications/initialized`。
- 客户端可发送 `MCP-Protocol-Version: 2025-06-18`；其它值返回 400。
- `Origin` 由服务端现有 CORS 配置校验；生产环境请配置 `CORS_ORIGINS`，
  不要把 MCP endpoint 暴露给任意浏览器源。

### 4.5 超时、限流与并发

- **超时**：Netty 引擎配置 `requestReadTimeoutSeconds = 60`、
  `responseWriteTimeoutSeconds = 60`、`requestQueueLimit = 256`（`Application.kt`），
  对所有路由生效，包括 `/v1/mcp`。应用层没有额外的 per-call timeout；
  Hikari 连接池获取连接的超时是 5 秒。工具查询超时/异常不会变成 HTTP 5xx，
  而是 `tools/call` 的 `isError: true` + `Error: tool execution failed (<Exception>)`。
- **限流**：`configureRateLimit()` 只拦截 `/api/` 和 `/ws`；`/v1/mcp` 目前**不经过**
  全局 `GlobalRateLimiter`，服务端没有 MCP 级 429 或按账号配额。生产部署应在
  Caddy/反向代理层按 IP 或 token 做限流；access token 15 分钟过期与会话撤销
  只能缩小窗口，不能替代限流。
- **并发**：每个 POST 只处理一条 JSON-RPC 报文（不支持 batch），但不同 HTTP 请求
  可以并发执行；服务端没有 MCP 级单并发锁或任务队列。`requestQueueLimit = 256`
  是 Netty 的请求排队上限，不是业务并发数。

## 5. 工具表

| 工具 | Scope | 参数 | 返回 | 上限 / 空结果 |
| --- | --- | --- | --- | --- |
| `get_me` | `mcp:read:profile` | 无 | `id` / `name` / `username` / `status` | 账号不存在 → `isError: true` + `Error: no result` |
| `list_chats` | `mcp:read:chats` | `query?`（groupName 或 chatId 子串） | `id`、`isGroup`、`chatType`、`groupName`、`memberRevision`、`lastMessageTime`、`unreadCount`、`pinned`、`muted`、`archived` | 最多 40 条（无 `limit` 参数，服务端截断）；无会话 → `[]` |
| `get_chat` | `mcp:read:chats` | `chatId` | `id`、`isGroup`、`chatType`、`groupName`、`memberRevision`、`disappearingMessageSeconds`、`participants`（用户 id 数组） | 非参与者/不存在 → `Error: no result`（不泄露是否存在） |
| `list_friends` | `mcp:read:contacts` | `query?`（id 或 display name 子串） | 好友 `id` / `name` / `status` | 最多 100 条；无好友 → `[]` |
| `search_users` | `mcp:read:contacts` | `query`（minLength 1）、`limit?`（1-50，默认 20） | 用户目录 `id` / `name` / `status`；排除自己 | 无命中 → `[]` |
| `list_friend_requests` | `mcp:read:contacts` | `direction?`（`incoming` 默认 / `outgoing`） | `id` / `fromUserId` / `toUserId` / `status` | 最多 100 条；无请求 → `[]` |
| `list_blocked_users` | `mcp:read:contacts` | 无 | 被拉黑用户 id 字符串数组 | 最多 100 条；无 → `[]` |
| `list_posts` | `mcp:read:posts` | `limit?`（1-40，默认 20） | `id`、`authorId`、`authorName`、`content`、`visibility`、`createdAt`、`likeCount`、`commentCount`、`isMine` | `content` 截断到 200 字符；无动态 → `[]` |
| `get_post` | `mcp:read:posts` | `postId` | 同上，单条 | 不可见/不存在 → `Error: no result`；`content` 最多 200 字符 |
| `list_post_comments` | `mcp:read:posts` | `postId`、`limit?`（1-40，默认 30） | `id`、`postId`、`authorId`、`authorName`、`content`、`createdAt`、`parentId` | `content` 最多 200 字符；动态不可见 → `Error: no result`；无评论 → `[]` |

所有按会话读取的工具都走服务端成员校验：非参与者调用 `get_chat` 只会得到
`Error: no result`，不会泄露会话是否存在。动态读取复用 Explore 的可见性策略
（公开 / 联系人 / 仅自己 + 双向拉黑过滤）。

统一的失败映射：

- 工具不存在 → JSON-RPC `-32601`；
- 参数不符合 `inputSchema` → JSON-RPC `-32602`；
- token 没有对应 scope → `isError: true` + `Error: insufficient scope; <tool> requires <scope>`；
- 执行期异常 → `isError: true` + `Error: tool execution failed (<Exception>)`；
- 单条工具查不到/不可见 → `isError: true` + `Error: no result`；
- 列表工具没有数据是成功空列表 `[]`，`isError: false`，不会伪造成错误。

## 6. 客户端配置

### 6.1 Cursor

`~/.cursor/mcp.json`（或项目内 `.cursor/mcp.json`）：

```json
{
  "mcpServers": {
    "maodouchat": {
      "url": "https://chat.example.com/v1/mcp",
      "headers": {
        "Authorization": "Bearer <access-token>"
      }
    }
  }
}
```

`<access-token>` 需要替换成实际 token；过期后更新配置或重新登录。

### 6.2 Claude Desktop（通过 `mcp-remote` 桥接）

Claude Desktop 的 stdio 配置可以调用 `mcp-remote`，由它把 stdio 转成 HTTP：

```json
{
  "mcpServers": {
    "maodouchat": {
      "command": "npx",
      "args": [
        "-y",
        "mcp-remote",
        "https://chat.example.com/v1/mcp",
        "--header",
        "Authorization: Bearer <access-token>"
      ]
    }
  }
}
```

配置路径：

- macOS：`~/Library/Application Support/Claude/claude_desktop_config.json`
- Windows：`%APPDATA%\\Claude\\claude_desktop_config.json`

### 6.3 Claude Code / 其它支持远程 HTTP 的客户端

```bash
claude mcp add --transport http maodouchat \
  https://chat.example.com/v1/mcp \
  --header "Authorization: Bearer <access-token>"
```

如果客户端不支持自定义 HTTP header，请使用 `mcp-remote` 之类的 stdio 桥接，
不要把 token 放进 URL query（会进入访问日志 / Referer）。

### 6.4 超时、重试与限流

- 客户端超时建议 60–90 秒：服务端 Netty 读/写超时是 60 秒，数据库连接获取超时是
  5 秒（见 4.5）。超时后可以重试，但不要无限重放。
- 十个工具都是只读的，重试是安全的；建议串行或小并发 + 指数退避。服务端没有
  MCP 级配额，客户端并发过高会直接压到数据库连接池。
- 生产环境请在反向代理（Caddy/Nginx）按 IP 或 token 做限流。`/v1/mcp` 自身
  不返回 429；代理返回 429 时按 `Retry-After` 退避。

## 7. 真实协议走查

2026-12-14 在本地独立 H2（`PORT=18082`、`SEED_DEMO_USERS=true`）实跑，
服务端 `serverInfo.version=1.0.0`，基准 commit `c6333d6fe`（该次收口补齐
`nextCursor`、未知工具 `-32601` 与 405/406/413/415 的 JSON-RPC 错误体）。
以下 token 已脱敏。

```bash
# 0) 登录拿 access token
TOKEN=$(curl -sS http://127.0.0.1:18082/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email":"alex@example.com","password":"password123"}' | jq -r .token)

# 1) initialize
curl -sS http://127.0.0.1:18082/v1/mcp \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}'

# 2) tools/list
curl -sS http://127.0.0.1:18082/v1/mcp \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}'

# 3) tools/call
curl -sS http://127.0.0.1:18082/v1/mcp \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"get_me","arguments":{}}}'
```

真实响应（节选；完整 transcript 见本节示例）：

`initialize`：

```json
{
  "jsonrpc": "2.0",
  "id": 1,
  "result": {
    "protocolVersion": "2025-06-18",
    "capabilities": { "tools": { "listChanged": false } },
    "serverInfo": {
      "name": "maodouchat-server",
      "title": "Maodouchat MCP Server",
      "version": "1.0.0"
    },
    "instructions": "Read-only access to the signed-in Maodouchat account. Message bodies are end-to-end encrypted and are not available to the server."
  }
}
```

`tools/list`（10 个只读工具，完整名称：
`get_me`、`list_chats`、`get_chat`、`list_friends`、`search_users`、
`list_friend_requests`、`list_blocked_users`、`list_posts`、`get_post`、
`list_post_comments`；下面展开第一个，`nextCursor` 为真实空值）：

```json
{
  "jsonrpc": "2.0",
  "id": 2,
  "result": {
    "tools": [
      {
        "name": "get_me",
        "title": "Get current account",
        "description": "Return the authenticated Maodouchat account: id, display name, username and status. Email and credentials are never returned.",
        "inputSchema": {
          "$schema": "https://json-schema.org/draft/2020-12/schema",
          "type": "object",
          "properties": {},
          "required": [],
          "additionalProperties": false
        }
      }
    ],
    "nextCursor": ""
  }
}
```

`tools/call` `get_me`：

```json
{
  "jsonrpc": "2.0",
  "id": 3,
  "result": {
    "content": [
      {
        "type": "text",
        "text": "{\"id\":\"u1\",\"name\":\"陈亚历克斯\",\"username\":\"\",\"status\":\"在线\"}"
      }
    ],
    "isError": false
  }
}
```

未知工具（真实响应）：

```json
{
  "jsonrpc": "2.0",
  "id": 4,
  "error": {
    "code": -32601,
    "message": "Unknown tool: no_such_tool"
  }
}
```

`notifications/initialized`：HTTP `202 Accepted`，响应体 0 字节。

## 8. 测试

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
cd server

# H2 路由单测
../gradlew test --tests 'com.maodouchat.server.AiMcp*' --max-workers=2

# 真 PostgreSQL 集成（需要可用的 POSTGRES_TEST_DATABASE_URL）
POSTGRES_TEST_DATABASE_URL='jdbc:postgresql://127.0.0.1:5432/maodouchat_test?user=maodouchat_test&password=maodouchat_test_password' \
../gradlew postgresIntegrationTest --tests 'com.maodouchat.server.PostgresAiMcpRouteTest' --max-workers=2
```

覆盖：

- `initialize` / `tools/list` / `tools/call` / `ping` / `notifications/initialized`；
- 未知方法/未知工具 `-32601`、坏 JSON `-32700`、非法请求 `-32600`、参数类型错 `-32602`；
- 无 token / 无效 token 401、GET 405、`Accept` 406、错误 Content-Type 415；
- 工具级 scope 过滤与拒绝；
- 真 PG：`list_chats` / `get_chat` / `list_posts` / `get_post` 读取真实数据，
  非成员读私有群返回 `isError: true`。
