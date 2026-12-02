# 服务端会话/群组授权矩阵（角色 × 资源 × 动作）

- 分支：`qa/server-authz-matrix`，base `origin/main`（`d1813204a`，含 #2414）
- 方法：真实路由 + 真 JWT 的 JVM 矩阵测试（H2 内存库），以及隔离服务端（127.0.0.1:18088，H2 内存库）的真实 HTTP transcript
- 共享实例 `localhost:8080`：只读，未 kill / restart / 写入
- 角色：匿名（无 token）、非成员、普通成员、管理员（ADMIN）、群主（OWNER）、被拉黑者、被封禁账号（`users.suspended_until`）
- 判定：任何“应当拒绝却返回 200/201”的组合即缺陷；单纯状态码语义差异记入观察项

## 结论摘要

- 覆盖组合：JVM 矩阵 201 条 `expect` 断言 + 独立审计用例 5 条，HTTP transcript 203 次真实请求（216 条脚本断言）；合计约 290 条角色×资源×动作断言。
- 缺陷：**1 个**。普通群成员（以及频道订阅者）可读 `/api/chats/{id}/audit` 完整审计日志（200）。已修复为 403。
- 其余所有“应拒绝”组合均返回 401/403/404/409，未发现其它 200/201 越权。
- #2414 的 `dissolve` / `member-limit` 已在 main 上完成运行时验证，非 PENDING。
- 完整 server 测试：`1614 tests, 0 failures, 0 errors, 0 skipped`。
- caps：`entries=54 mismatches=0`。

## 角色定义

| 角色 | 种子账号 | 说明 |
|---|---|---|
| 匿名 | 无 | 不带 Authorization |
| 非成员 | `u3` / `bob@example.com` | 与目标群无任何关系 |
| 普通成员 | `u2` / `alice@example.com` | `MEMBER` |
| 管理员 | `u4` / `elena@example.com` | 群主提升为 `ADMIN` |
| 群主 | `u1` / `alex@example.com` | `OWNER` |
| 被拉黑者 | `u5` / `sarah@example.com`，或 HTTP 脚本中的 blocking 关系 | `blocked_users` 双向判定 |
| 被封禁账号 | `u6` / `arthur@example.com`（JVM）；`suspended_until` | 认证层直接拒绝 |

## 矩阵

### 1. 会话读写 / 设置 / 退群

| 动作 | 期望 | 实际 | code | 证据 |
|---|---|---|---|---|
| `GET /api/chats/{id}` 成员 | 200 | 200 | — | `ServerAuthzMatrixRouteTest.conversation read settings and leave matrix` |
| `GET /api/chats/{id}` 管理员 | 200 | 200 | — | 同上 |
| `GET /api/chats/{id}` 非成员 | 404 | 404 | — | 同上 |
| `GET /api/chats/{id}` 匿名 | 401 | 401 | — | 同上 |
| `PUT /api/chats/{id}/settings` 成员写自己 | 200，不影响他人 | 200；群主 `pinnedAt=0` / `markedUnread=false` | — | 同上 |
| `PUT /api/chats/{id}/settings` 非成员 | 404 | 404 | — | 同上 |
| `PUT /api/chats/{id}/settings` 管理员写自己 | 200，不写群主设置 | 200；群主未变化 | — | 同上 |
| `DELETE /api/chats/{id}` 非成员 | 403 | 403 | — | 同上 |
| `DELETE /api/chats/{id}` 普通成员（退群） | 200 | 200 | — | 同上 |
| `DELETE /api/chats/{id}` 群主且有成员 | 409 | 409 | `GROUP_OWNER_TRANSFER_REQUIRED` | 同上 |
| `DELETE /api/chats/{id}` 单人群主（删群） | 200 | 200 | — | 同上 |
| `DELETE /api/chats/{id}` 转让后原群主 | 200 | 200 | — | 同上 |
| `GET/PUT/DELETE /api/chats/{id}/messages` | 端点不存在 | 404 | — | HTTP transcript「absent endpoints」；实际消息面为 v2 |
| `GET /api/v2/conversations/{id}/snapshot` 成员 | 200 | 200 | — | `messaging v2 snapshot send matrix` |
| 同上 非成员 | 403 | 403 | — | 同上 |
| 同上 匿名 | 401 | 401 | — | 同上 |
| `POST /api/v2/messages` 成员 | 202 | 202 | — | 同上 |
| 同上 非成员 | 403 | 403 | — | 同上 |
| 同上 频道订阅者广播 | 403 | 403 | — | 同上 |
| 同上 频道主广播 | 202 | 202 | — | 同上 |
| 同上 被禁言成员 DATA | 403 | 403 | — | 同上 |
| 被封禁账号所有写操作 | 401（认证层） | 401，token 仍有效但被拒绝 | — | `suspension write matrix` |

### 2. 群资料 / 头像 / 成员列表

| 动作 | 期望 | 实际 | code | 证据 |
|---|---|---|---|---|
| 改名：普通成员 / 非成员 | 403 / 403 | 403 / 403 | `GROUP_PERMISSION_DENIED` | `group profile and member list matrix` |
| 改名：管理员 / 群主 | 200 / 200 | 200 / 200 | — | 同上 |
| 公告：普通成员 | 403 | 403 | `GROUP_PERMISSION_DENIED` | 同上 |
| 公告：群主 | 200 | 200 | — | 同上 |
| 头像上传：普通成员 / 非成员 | 403 / 403 | 403 / 403 | `GROUP_PERMISSION_DENIED` | 同上 |
| 头像上传：管理员（非法图） | 400（已过权限门） | 400 | `GROUP_AVATAR_INVALID` | 同上 |
| `GET /members`：成员 / 非成员 / 匿名 | 200 / 403 / 401 | 200 / 403 / 401 | — | 同上 |
| `GET /avatar/file/{filename}`：成员 | 200 | 200 | — | 同上（合法 PNG 头像实测） |
| 同上：管理员 | 200 | 200 | — | 同上 |
| 同上：非成员 | 403 | 403 | — | 同上 |
| 同上：文件名不属于该群 / 伪造文件名 | 404 / 404 | 404 / 404 | — | 同上 |
| 同上：匿名 | 401 | 401 | — | 同上 |
| 频道订阅者读审计 | 403 | 403 | — | `message pin and audit role gates` |

### 3. 成员管理 / 角色 / 禁言

| 动作 | 期望 | 实际 | code | 证据 |
|---|---|---|---|---|
| 加人：普通成员 / 非成员 | 403 / 403 | 403 / 403 | `GROUP_PERMISSION_DENIED` / `GROUP_ACTOR_NOT_MEMBER` | `member management matrix` |
| 加人：管理员 | 200 | 200 | — | 同上 |
| 加被拉黑用户（管理员） | 403 | 403 | `GROUP_MEMBER_BLOCKED` | 同上 |
| 踢人：普通成员 / 非成员 | 403 / 403 | 403 / 403 | — | 同上 |
| 管理员踢群主 | 403 | 403 | `GROUP_OWNER_PROTECTED` | 同上 |
| 管理员踢自己 | 400 | 400 | `GROUP_SELF_ACTION_NOT_ALLOWED` | 同上 |
| 管理员踢普通成员 | 200 | 200 | — | 同上 |
| 改角色：普通成员 / 管理员 | 403 / 403 | 403 / 403 | `GROUP_PERMISSION_DENIED` | 同上 |
| 改角色：群主升/降 | 200 / 200 | 200 / 200 | — | 同上 |
| 转让群主：管理员 | 403 | 403 | `GROUP_PERMISSION_DENIED` | 同上 |
| 转让群主：群主 | 200 | 200 | — | 同上 |
| 禁言：普通成员 | 403 | 403 | `GROUP_PERMISSION_DENIED` | 同上 |
| 禁言：管理员对普通成员 | 200 | 200 | — | 同上 |
| 管理员禁言群主 / 自己 | 403 / 400 | 403 / 400 | `GROUP_OWNER_PROTECTED` / `GROUP_SELF_ACTION_NOT_ALLOWED` | 同上 |
| 全员静音：普通成员 / 管理员 | 403 / 200 | 403 / 200 | — | 同上 |
| 改头衔：普通成员 / 管理员改群主 | 403 / 403 | 403 / 403 | — | 同上 |
| 改头衔：管理员改普通成员 | 200 | 200 | — | 同上 |
| 改自己群昵称：成员 / 非成员 | 200 / 403 | 200 / 403 | — | 同上 |
| 封禁管理员加人/踢人 | 401 / 401 | 401 / 401 | — | 同上 |

### 4. 邀请 token / 邀请队列

| 动作 | 期望 | 实际 | code | 证据 |
|---|---|---|---|---|
| 签发 `invite-token`：普通成员 / 非成员 | 403 / 403 | 403 / 403 | `GROUP_PERMISSION_DENIED` / `GROUP_ACTOR_NOT_MEMBER` | `invite token matrix` |
| 签发：管理员 / 群主 | 200 / 200 | 200 / 200 | — | 同上 |
| 频道签发邀请 | 403 | 403（频道不支持邀请链接） | — | 同上 + HTTP transcript |
| 消费 `join-by-invite`：非成员首次 | 200 | 200 | — | 同上 |
| 同 token 重放（`maxUses=1` 已用尽） | 拒绝 | 404（不重复入群） | — | 同上 + transcript |
| `maxUses` 用尽后第三人 | 404 | 404 | — | 同上 |
| 过期 token | 404 | 404 | — | 同上 |
| 被封禁账号凭邀请 | 401（认证层） | 401 | — | 同上 |
| 被拉黑者凭邀请 | 403 | 403 | `GROUP_INVITE_BLOCKED` | 同上 + transcript |
| 邀请队列 `GET /invitations`：普通成员 | 403 | 403 | `GROUP_PERMISSION_DENIED` | 同上 |
| 邀请队列：管理员 / 群主 | 200 / 200 | 200 / 200 | — | 同上 |
| 邀请队列：非成员 | 404 | 404 | — | 同上 + transcript |
| 非受邀人 accept / 撤销 | 403 / 403 | 403 / 403 | — | 同上 |
| 已拒绝邀请再 accept | 409 | 409 | — | 同上 |

### 5. 群玩法：投票 / 接龙 / 打卡 / PK

| 动作 | 期望 | 实际 | code | 证据 |
|---|---|---|---|---|
| 创建投票：非成员 | 403 | 403 | — | `group play matrix` |
| 创建投票：成员 / 管理员 | 200 / 200 | 200 / 200 | — | 同上 |
| 非成员投票 | 拒绝 | 400（legacy 语义，非 200） | — | 同上；观察项 |
| 成员投票 | 200 | 200 | — | 同上 |
| 普通成员关闭他人投票 | 403 | 403 | — | 同上 |
| 创建者关闭投票 | 200 | 200 | — | 同上 |
| 投票列表 / 详情：非成员 | 403 / 404 | 403 / 404 | — | 同上 |
| 投票列表 / 详情：成员 | 200 / 200 | 200 / 200 | — | 同上 |
| 投票同步 `polls/sync`：成员 / 非成员 | 200 / 403 | 200 / 403 | — | 同上 |
| 创建接龙：非成员 | 403 | 403 | — | 同上 |
| 创建接龙：成员 | 200 | 200 | — | 同上 |
| 接龙列表：非成员 / 成员 | 403 / 200 | 403 / 200 | — | 同上 |
| 接龙详情：非成员 / 成员 | 404 / 200 | 404 / 200 | — | 同上 |
| 参与接龙：非成员 / 成员 | 403 / 200 | 403 / 200 | — | 同上 |
| 打卡：非成员 / 成员 | 403 / 200 | 403 / 200 | — | 同上 |
| 打卡排行 / 我的打卡：非成员 | 403 / 403 | 403 / 403 | — | 同上 |
| 创建 PK：非成员 | 403 | 403 | — | 同上 |
| PK 详情：非成员 / 成员 | 404 / 200 | 404 / 200 | — | 同上 |
| PK 投票：非成员 / 成员 | 403 / 200 | 403 / 200 | — | 同上 |
| 关闭他人 PK / 创建者关闭 | 403 / 200 | 403 / 200 | — | 同上 |
| 禁言成员创建投票/接龙/PK/打卡 | 403 | 403 | — | 同上 |

### 6. 附件：上传会话 / 直传 / 下载 / 删除

| 动作 | 期望 | 实际 | code | 证据 |
|---|---|---|---|---|
| 创建上传会话：非成员 | 403 | 403 | — | `attachment ownership matrix` |
| 创建上传会话：成员 | 201 | 201 | — | 同上 |
| 查询上传状态：上传者 / 他人 / 群主 | 200 / 404 / 404 | 200 / 404 / 404 | — | 同上 |
| 删除未提交附件：他人 / 群主 | 404 / 404 | 404 / 404 | — | 同上 |
| 删除未提交附件：上传者 | 200 | 200 | — | 同上 |
| 下载未提交附件：非成员 | 404 | 404 | — | 同上 |
| 直传 `POST /api/attachments`：非成员 / 匿名 | 403 / 401 | 403 / 401 | — | `committed attachment download and direct upload matrix` |
| 直传：成员 | 201 | 201 | — | 同上 |
| 已提交附件下载：群主 / 上传成员 | 200 / 200 | 200 / 200，hash 头一致 | — | 同上 |
| 已提交附件下载：非成员 / 匿名 | 403 / 401 | 403 / 401 | — | 同上 |
| 已提交附件删除（未提交删除端点） | 404 | 404（上传者/非成员/群主） | — | 同上 |
| `verifyEncryptedAttachmentReady` | 服务端无此端点 | 404 | — | transcript；客户端组合 status + create-session |

### 7. 置顶 / 审计 / 密钥分发

| 动作 | 期望 | 实际 | code | 证据 |
|---|---|---|---|---|
| 置顶消息：普通成员 / 非成员 | 403 / 403 | 403 / 403 | — | `message pin and audit role gates` |
| 置顶消息：管理员（消息不存在） | 404（已过权限门） | 404 | — | 同上 |
| 置顶列表：成员 / 非成员 | 200 / 403 | 200 / 403 | — | 同上 |
| 审计 `/audit`：普通成员 | **403** | 修复前 200（缺陷），修复后 403 | — | RED/GREEN；`ServerAuthzAuditVisibilityTest` |
| 审计：非成员 / 匿名 | 403 / 401 | 403 / 401 | — | 同上 |
| 审计：管理员 / 群主 | 200 / 200 | 200 / 200 | — | 同上 |
| 审计：频道订阅者 / 频道管理员 | 403 / 200 | 403 / 200 | — | 同上 |
| 发送者密钥分发：非成员 / 成员 | 403 / 200 | 403 / 200 | — | 同上 |

### 8. #2414 新端点

| 动作 | 期望 | 实际 | code | 证据 |
|---|---|---|---|---|
| `POST /dissolve` 缺确认 / `confirm=false` | 400 / 400 | 400 / 400 | `GROUP_DISSOLVE_CONFIRMATION_REQUIRED` | `dissolve owner only confirmation and cascade matrix` + transcript |
| 解散：普通成员 / 管理员 | 403 / 403 | 403 / 403 | `GROUP_PERMISSION_DENIED` | 同上 |
| 解散：非成员 | 403 | 403 | `GROUP_ACTOR_NOT_MEMBER` | 同上 |
| 解散：封禁群主 | 401 | 401（认证层） | — | 同上 |
| 解散：群主 | 200 `{"status":"dissolved"}` | 200 | — | 同上 |
| 解散后群主/成员/管理员 `GET` | 404 | 404 | — | 同上 |
| 解散后会话列表 | 不含该群 | 不含 | — | 同上 + transcript |
| 解散后重复解散 | 404 | 404 | `GROUP_NOT_FOUND` | 同上 |
| 解散后审计 | 拒绝 | 403（参与者校验先失败） | — | 同上 |
| 级联删除 | participants / audit / chats 行清空 | 0 行 | — | 同上（DB 断言） |
| 直聊解散 | 404 | 404 | `GROUP_NOT_FOUND` | 同上 |
| `PUT /member-limit` 普通成员 / 非成员 | 403 / 403 | 403 / 403 | `GROUP_PERMISSION_DENIED` / `GROUP_ACTOR_NOT_MEMBER` | `member limit owner admin and range matrix` + transcript |
| 上限 0 / 负数 / 1 / 201 / 501 | 400 | 400 | `GROUP_MEMBER_LIMIT_INVALID` | 同上 |
| 上限 200（全局默认边界） | 200 | 200 | — | 同上 |
| 管理员 / 群主改上限 | 200 / 200 | 200 / 200，`memberLimit` 回显 | — | 同上 |
| 封禁管理员改上限 | 401 | 401 | — | 同上 |
| 直聊改上限 | 404 | 404 | `GROUP_NOT_FOUND` | 同上 |
| 上限=当前人数后再加人 / 凭邀请入群 | 409 / 409 | 409 / 409 | `GROUP_MEMBER_LIMIT_EXCEEDED` | 同上 |
| 初始群信息 | `memberLimit=null`, `memberLimitDefault=200` | 同 | — | 同上 |

#### #2414 静态审读（合入前）

在 #2414 合并前，只读 `origin/feat/group-dissolve-cap` 做了静态审读，结论与合入后的运行时实测一致：

- `GroupDissolveRoutes` 先校验 `confirm`，再进 `dissolveGroup`；`dissolveGroup` 锁 `chats` 行后校验 `isGroup`、actor 是参与者、角色 `OWNER`，非 owner 一律 `NOT_OWNER` → 403。
- 级联顺序：`ConversationStateDeletion.deleteConversation` 先删消息/附件/投票/接龙/PK/邀请/设置/审计/参与者，最后删 `Chats` 行；附件 blob 和群头像在事务提交后由路由删除，避免回滚丢文件。
- `member-limit` 走 `updateAdminField` → `GroupMutationTransaction.lockForAdmin`，只允许 `OWNER`/`ADMIN`；范围 `[2, effectiveGroupMaxMembers()]`。
- 残余设计点（非越权）：`confirm` 是普通布尔值，没有密码/二次认证；`member-limit` 允许把上限设到低于当前成员数（已有成员不被移除，后续新增被拒）。两者记入「仍存疑项」。

## 缺陷与修复

### 缺陷 1：普通成员可读群审计日志

- 现象：`GET /api/chats/{chatId}/audit` 对普通 `MEMBER` 返回 200 和完整审计条目（操作者、目标用户、动作、时间）。频道订阅者同样可读。
- 根因：`GroupAdminAuditLogRoutes` 只对 `CHANNEL` 类型要求 `isOwnerOrAdmin`，普通群只校验“是参与者”。
- 修复：所有群类型统一要求“参与者 + owner/admin”，普通成员/订阅者 403。
- 影响面：`server/src/main/kotlin/com/maodouchat/server/plugins/GroupAdminAuditLogRoutes.kt` 单行条件收紧。
- RED→GREEN：
  - `docs/evidence/server-authz/red-audit-member-read.log`
  - `docs/evidence/server-authz/red-audit-member-read.xml`
  - `docs/evidence/server-authz/green-audit-member-read.log`
- 回归：`ServerAuthzAuditVisibilityTest` + 矩阵 `message pin and audit role gates`（含频道订阅者）。

## 不存在 / 未覆盖端点

以下不是“通过”，而是服务端确实没有该形状的端点，或超出本矩阵范围：

| 端点/能力 | 实际情况 |
|---|---|
| `GET/PUT/DELETE /api/chats/{id}/messages` | 不存在（404）。消息读取为 `GET /api/v2/conversations/{id}/snapshot`，发送为 `POST /api/v2/messages` |
| `PUT /api/chats/{id}` | 不存在。资料修改走 `/name`、`/announcement`、`/avatar`；`DELETE /api/chats/{id}` 是退群/删群语义 |
| `verifyEncryptedAttachmentReady` | 服务端无同名端点；客户端由 `GET /api/attachment-uploads/{id}` 状态 + 创建/直传会话 + v2 消息提交组合完成 |
| 草稿 | 服务端无 draft 端点（404），草稿为客户端本地状态 |
| 接龙关闭 | 无关闭端点；投票/PK 有 `close`，接龙没有 |
| 频道邀请链接 | 明确拒绝（403，频道不支持 invite-token） |
| `/api/admin/**` 管理后台 | 未覆盖：需要站长/管理员账号体系，不属于会话/群组角色矩阵 |
| Bot 专用群管理端点 | 未覆盖：需要 bot token 与 bot 入群关系，另属 bot 权限面 |
| 附件“已提交后删除” | 服务端没有用户侧删除已提交附件的端点（404），只有管理员审核删除路径 |

## 观察项（非越权）

1. **封禁账号统一 401**：`suspended_until` 在 JWT 认证阶段直接拒绝，返回 401「Token 无效或已过期」，不会进入路由层 403。客户端应把 401 当会话失效处理，而不是权限不足。
2. **非成员投 legacy 投票返回 400**：`POST /api/polls/{id}/vote` 对非成员返回 400「投票失败」，不是 403；不构成 200 越权，但与其它群资源 403 口径不一致。PK/接龙/打卡均为 403。
3. **邀请 token 重放返回 404**：`maxUses` 用尽后同一 token 再次提交返回 404（不重复入群、不泄露群信息），不是幂等 200。
4. **解散后审计 403**：群行删除后审计路由先做参与者校验，返回 403 而非 404；仍是否决访问。
5. **`member-limit` 可低于当前人数**：例如 5 人群设上限 3 会成功（200），已有成员保留，后续新增被 409 拒绝。是否应拒绝该设置属于产品决策，不是授权绕过。
6. **解散只有布尔 confirm**：没有密码/2FA/短时确认 token。会话被盗时可一次请求解散；建议后续产品评估 step-up 认证。
7. **`member-limit` 参数校验先于角色校验**：普通成员提交 1/0/201 会得到 400 而不是 403；合法值仍是 403。范围信息本来就通过 `memberLimitDefault` 公开，不构成信息泄露。

## 验证命令与结果

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 21)

# 矩阵专项
./gradlew -p server test --offline --max-workers=1 \
  --tests 'com.maodouchat.server.ServerAuthzMatrixRouteTest' \
  --tests 'com.maodouchat.server.ServerAuthzAuditVisibilityTest'

# 完整 server 套件（日志：docs/evidence/server-authz/server-full-green.log）
./gradlew -p server test --offline --max-workers=1

# 隔离服务端真实 HTTP（独立端口 18088 + H2 内存库）
bash docs/evidence/server-authz/run-http-matrix.sh

# caps
python3 /tmp/md/check_caps.py <worktree>
```

结果：

- 矩阵：12 + 1 个测试类，全绿；201 条矩阵 `expect` + 5 条审计断言。
- 完整 server：`1614 tests, 0 failures, 0 errors, 0 skipped`（366 个 XML testsuite 汇总）。
- HTTP transcript：203 次请求、216 条脚本断言、0 `ASSERT FAIL`，见 `docs/evidence/server-authz/api-transcript.txt`。
- caps：`entries=54 mismatches=0`。
