# 群管理缺失功能：解散群 + 每群独立成员上限

- 仓库：`xalor888/Maodouchat`
- 分支：`feat/group-dissolve-cap`（base `main`，PR 不合并）
- 开工基线：`3e01c68b6aed1cbbd1180d35a3eb2a12b69c9e27`（开工时 `origin/main`）
- 合入前 rebase：`8ed0c82d0`（`#2412` 合入后的 `origin/main`；解决 3 处与 `#2411` 的重叠，
  保留 `GroupMutationController.errorMessage` 的稳定 code 本地化）
- 功能/客户端验证点：`ca38d8112`（该提交的代码内容与最终 `1646f2771` 相同；
  `1646f2771` 仅更新 `api-transcript.txt` 的时间戳/ID，之后未再改代码）
- 实测日期：2026-12-02
- 前置审计：`docs/group-members-audit.md`（#2411，历史分支 `qa/group-members-audit`；
  本分支不改写该文件）

## 1. 目标与范围

补齐 #2411 实测确认的两个产品缺口：

1. owner 无法解散仍有成员的群：旧用户端只能走 `DELETE /api/chats/{id}`，服务端返回
   `409 GROUP_OWNER_TRANSFER_REQUIRED`；`GroupEditScreen` 也没有解散入口。
2. 只有全局运行时设置 `max_group_size`，没有群级成员上限字段、端点与 UI。

本轮交付服务端端点、客户端入口、服务端/客户端测试、隔离服务端真实 HTTP 证据。

## 2. 设计决定

### 2.1 解散端点：`POST /api/chats/{chatId}/dissolve`

选择新增显式动作端点，而不是复用 `DELETE /api/chats/{id}?force=true`：

- `DELETE /api/chats/{id}` 已有“成员退群 / 最后成员删除会话 / owner 需先转让”的稳定语义，
  在同一个 verb 上叠加 `force` 会让“退群”和“解散”共用入口，权限与审计含义不清晰。
- 解散是 owner 专属、不可恢复的高危动作，独立路径便于服务端强制二次确认、
  单独广播 `GROUP_DISSOLVED`，也便于客户端把危险项与普通退群分开。
- 仍复用现有整会话删除实现 `ConversationStateDeletion.deleteConversation`，
  不引入第二套级联删除规则。

请求体：

```json
{"confirm": true}
```

缺少 body、空 body 或 `confirm != true` 都返回
`400 GROUP_DISSOLVE_CONFIRMATION_REQUIRED`。

权限与状态码：

| 调用者 | 状态 | code |
|---|---|---|
| owner | 200 `{"status":"dissolved"}` | — |
| 群内普通成员/管理员 | 403 | `GROUP_PERMISSION_DENIED` |
| 非成员 | 403 | `GROUP_ACTOR_NOT_MEMBER` |
| 不存在 / 非群聊 | 404 | `GROUP_NOT_FOUND` |

成功后行为：

- 事务内级联删除会话、成员关系、消息/附件元数据、邀请、投票、接龙、签到、审计等
  （沿用 `ConversationStateDeletion.deleteConversation`）。
- 事务提交后删除磁盘附件与群头像文件。
- 向原成员广播 `GROUP_DISSOLVED` 群版本变更。
- `GET /api/chats/{id}` 404；所有成员的 `GET /api/chats` 不再包含该群。
- 重复解散返回 404 `GROUP_NOT_FOUND`。

### 2.2 每群成员上限：`chats.member_limit` + `PUT /api/chats/{chatId}/member-limit`

数据模型：

- `chats.member_limit INTEGER NULL`；`NULL` 表示继续使用全局 `max_group_size`。
- `ChatResponse` 新增：
  - `memberLimit: Int?`：群级上限，默认 `null`；
  - `memberLimitDefault: Int`：当前生效的全局上限（只读），供客户端展示“默认值”和输入边界。
- `memberLimit` 使用 `@EncodeDefault(ALWAYS)`，未设置时 JSON 仍显式返回 `"memberLimit":null`，
  便于非 Kotlin 客户端区分“字段缺失”和“使用默认值”。

端点：

```http
PUT /api/chats/{chatId}/member-limit
Content-Type: application/json

{"memberLimit": 3}
```

- owner/admin 可改；普通成员 403 `GROUP_PERMISSION_DENIED`；非成员 403
  `GROUP_ACTOR_NOT_MEMBER`；非群聊 404 `GROUP_NOT_FOUND`。
- 范围 `[2, 全局有效 max_group_size]`；越界返回
  `400 GROUP_MEMBER_LIMIT_INVALID`。
- 全局有效上限取 `RuntimeConfigService.effectiveGroupMaxMembers()`：
  `max_group_size` 默认 200，硬上限 500，与既有建群路径 `maxGroupMembers()` 一致。
- 成功响应返回刷新后的 `ChatResponse`，客户端可直接更新状态。

校验点（均读取同一个 `effectiveGroupMemberLimit(chat, globalMax)`）：

- 直接添加成员 `addMembers`；
- 添加机器人 `addOwnedBot`；
- 发起邀请 `inviteMembers`（含 pending 邀请占位）；
- 接受邀请 `accept`；
- 邀请 token 入群 `consumeToken`。

超过该群上限统一返回现有
`409 GROUP_MEMBER_LIMIT_EXCEEDED`，不新增同义错误码。

### 2.3 数据库迁移 v8

新增 `DatabaseMigrations` v8：

```sql
ALTER TABLE IF EXISTS chats ADD COLUMN IF NOT EXISTS member_limit INTEGER NULL
```

- H2 与 PostgreSQL 都支持该语法；新库由 Exposed `Chats` 表定义直接建列，
  迁移为幂等 no-op。
- 既有库补列后所有群保持 `NULL`，行为不变。
- 迁移测试覆盖：v7 -> v8、重复跑幂等、全新库到达 v8。

## 3. 客户端入口

### 3.1 群设置页

`GroupEditScreen` 新增：

- “成员上限”行：显示“默认（N 人）”或“X 人（默认 N 人）”，owner/admin 可点击，
  普通成员只读；点击打开数字输入对话框，范围错误本地化提示，保存调用
  `PUT /api/chats/{id}/member-limit`。
- “危险操作”分区（仅 owner）：红色“解散群聊”行，点击打开二次确认对话框，
  文案明确“永久删除、所有成员移出、不可恢复”；确认调用
  `POST /api/chats/{id}/dissolve`。
- 频道（`CHANNEL`）不显示以上两项，保持频道管理边界。

### 3.2 导航与列表清理

解散成功后：

1. `GroupMutationController` 将 `dissolved` 置为一次性完成标记，不重新拉取已删除的群；
2. `GroupDissolveCompletionEffect` 触发 `onDissolved`；
3. `ChatDestinations` 从主路由的 `ChatListViewModel` 调用
   `removeDissolvedChat(chatId)`，本地移除会话并清理缓存，不再发送第二次 `DELETE`；
4. `popBackStack(Routes.MAIN, inclusive = false)` 返回会话列表。

失败路径只按稳定 `GROUP_*` code 映射本地化文案，不直出服务端内部 detail/code。

## 4. 真实 HTTP 实测

环境：

- 隔离服务端 `127.0.0.1:18087`，H2 内存库
  `jdbc:h2:mem:group_admin_verify;DB_CLOSE_DELAY=-1`；
- JDK 21、`--offline`、`SEED_DEMO_USERS=true`、`DEV_LOG_CODES=true`；
- 共享 `localhost:8080` 未重启、未杀进程。
- 复现脚本：`docs/evidence/group-admin/run-isolated-server.sh`、
  `docs/evidence/group-admin/verify.sh`。

结果：**64/64 checks passed，failures=0**（脚本退出码 0）。

| 场景 | 实测响应 |
|---|---|
| 缺确认 body | `400 {"error":"需要二次确认才能解散群聊","code":"GROUP_DISSOLVE_CONFIRMATION_REQUIRED"}` |
| `{"confirm":false}` | 同上 400 |
| 普通成员解散 | `403 {"error":"只有群主可以解散群聊","code":"GROUP_PERMISSION_DENIED"}` |
| 非成员解散 | `403 {"error":"操作者已不是群成员","code":"GROUP_ACTOR_NOT_MEMBER"}` |
| owner 解散 | `200 {"status":"dissolved"}` |
| 解散后 owner/member GET | `404 {"error":"聊天不存在"}` |
| 解散后 owner + member 会话列表 | 均为 `200 []` |
| 重复解散 | `404 {"error":"群聊不存在","code":"GROUP_NOT_FOUND"}` |
| 初始群信息 | `200 {...,"memberLimit":null,"memberLimitDefault":200}` |
| 普通成员改上限 | `403 GROUP_PERMISSION_DENIED` |
| 上限 1 / 201 | `400 {"error":"成员上限需在 2–200 人之间","code":"GROUP_MEMBER_LIMIT_INVALID"}` |
| owner 设上限 3 | `200 {...,"memberLimit":3}` |
| 3 人时邀请第 4 人 | `409 {"error":"群成员数量已达上限","code":"GROUP_MEMBER_LIMIT_EXCEEDED"}` |
| 提升管理员后设上限 4 | `200 {...,"memberLimit":4}` |
| 4 人时邀请第 5 人 | `409 GROUP_MEMBER_LIMIT_EXCEEDED` |
| 4 人时 token 入群 | `409 {"error":"群成员已达上限","code":"GROUP_MEMBER_LIMIT_EXCEEDED"}` |
| 私聊调用解散 / 改上限 | `404 {"error":"群聊不存在","code":"GROUP_NOT_FOUND"}` |

关键响应见 `docs/evidence/group-admin/api-transcript.txt`；服务端日志见
`docs/evidence/group-admin/isolated-server.log`。

## 5. 测试红绿

### 5.1 服务端

- 真实红灯通过临时反向变更生产代码获得（不是改测试断言）：
  - 关闭解散确认门禁 -> `GroupDissolveRouteTest` 在“缺确认应 400”处失败：
    `expected: <400 Bad Request> but was: <200 OK>`；
  - 让 `effectiveGroupMemberLimit` 忽略 `chats.member_limit` -> `GroupMemberLimitRouteTest`
    在邀请/token 入群封顶处失败：`expected: <409 Conflict> but was: <200 OK>`。
  - 恢复生产代码后同一组测试转绿。日志：
    `docs/evidence/group-admin/red-dissolve-confirmation.log`、
    `red-member-limit-enforcement.log`、`green-server-route-tests.log`，
    JUnit 失败摘要见同目录。
- 全量：`./gradlew -p server test --offline`，结果
  **364 suites / 1601 tests，0 failures，0 errors，0 skipped，BUILD SUCCESSFUL**
  （日志 `docs/evidence/group-admin/server-full-green.log`）。

### 5.2 客户端/domain

- `:app:compileDebugKotlin`
- `:app:testDebugUnitTest`（包含 Robolectric Compose 群设置 UI 测试）
- `:app:compileDebugAndroidTestKotlin`

结果：

- `:app:compileDebugKotlin`：BUILD SUCCESSFUL；
- `:app:compileDebugAndroidTestKotlin`：BUILD SUCCESSFUL；
- `:app:testDebugUnitTest`：**5361 tests，0 failures，0 errors**（296 个测试套件）；
- 新增 `GroupAdminSettingsUiTest`：6 tests 全绿（默认值/当前值/只读、越界文案、不可恢复确认、
  解散完成导航各 1 条）；
- `GroupMutationMessageMappingFuzzTest`：3 tests 全绿（枚举映射 48 条）。
- `:domain:groups:test` 定向（完整 `com.maodouchat.domain.groups.*`）：641 tests，0 failures；
- `:domain:conversation:test` 定向（`ChatListMutationCoordinatorTest`）：15 tests，0 failures。
- `:domain:messaging:test` 全量（含新增 `GROUP_DISSOLVED` 成员端清理用例）：
  4955 tests，0 failures。

日志：`docs/evidence/group-admin/app-compile-green.log`、
`docs/evidence/group-admin/app-unit-green.log`、
`docs/evidence/group-admin/domain-groups-green.log`、
`docs/evidence/group-admin/domain-conversation-green.log`、
`docs/evidence/group-admin/domain-messaging-green.log`。

### 5.3 静态约束

- `python3 /tmp/md/check_caps.py <worktree>`：`entries=54 mismatches=0`
- `python3 scripts/check-string-parity.py`：`zh=2770 en=2770 only_zh=0 only_en=0`
- `:app:lintDebug`：BUILD SUCCESSFUL；`scripts/check-lint-active.py`：active lint guard OK（白名单之外零活跃 issue）。

## 6. 未覆盖项

- 真机/模拟器 UI 截图未覆盖：任务环境明确 `emulator-5554` 由另一 worker 占用，
  本轮不使用该模拟器，也不跑 `connectedDebugAndroidTest`。
  客户端验证以 Compose Robolectric 单测、domain 单测、`compileDebugKotlin` 与
  `compileDebugAndroidTestKotlin` 为准。
- 未在真实 PostgreSQL 实例上执行迁移；迁移由 H2 迁移测试与
  `ADD COLUMN IF NOT EXISTS` 的 PostgreSQL 兼容语法保证。仓库既有 Postgres
  测试矩阵在本机环境可运行时仍会走同一 `DatabaseMigrations`。
