# 群聊成员管理实测与修复（W32 簇 4）

- 仓库：`xalor888/Maodouchat`
- 分支：`qa/group-members-audit`（base `main`，PR 不合并）
- 开工基线：`a7b3ed5fb75d7cfce84c597f8f77a07a3d5f10e9`（开工时 `origin/main`）。
  审计期间远端 `main` 前进至 `31f718937`（#2409，通话/密聊审计与证据）；本分支未 rebase，
  PR 仍以 `main` 为 base，合并时由主 bot 复核冲突。
- 实测日期：2026-12-02

## 环境

- JDK 21：`export JAVA_HOME=$(/usr/libexec/java_home -v 21)`；所有 Gradle 构建带 `--offline`。
- 共享服务端 `localhost:8080` 只读，未重启、未杀进程。
- 实测使用隔离实例：`127.0.0.1:18086`，独立 H2 内存库
  `jdbc:h2:mem:gm_audit3;DB_CLOSE_DELAY=-1`（矩阵轮次）与
  `jdbc:h2:mem:gm_audit4;DB_CLOSE_DELAY=-1`（D6/D7 修复后复验），`DEV_LOG_CODES=true`，
  `STORAGE_DIR=/tmp/md/gm-audit/uploads`，`MASTER_ADMINS=u1`，`SEED_DEMO_USERS=true`。
- 未使用 `emulator-5554`，未跑 `connectedDebugAndroidTest`。本轮证据是 HTTP API、JVM 单测与静态客户端路径。
- 实测账号：种子账号 `u1`（陈亚历克斯）、`u2`（Alice）、`u3`（Bob）、`u4`（Elena）；
  另用 `gm2-*@example.test` 注册独立账号做双账号/三账号隔离验证。原始账号与请求见
  `docs/evidence/group-members/matrix-round1.txt`、`matrix-round2.txt`。

## 实测矩阵

说明：状态码与响应体来自真实 HTTP 请求；客户端路径是当前 worktree 的实际代码位置。
“通过”只表示本轮验证的行为符合当前产品实现或明确的权限设计；产品预期不明确处标“存疑”。

| # | 场景 | 请求 | 状态 | 响应摘要 | 客户端代码路径 | 结论 |
|---|---|---|---|---|---|---|
| 1.1 | owner 邀请 B | `POST /api/chats/{id}/members {"participantIds":["u2"]}` | 200 | 群成员仍只有 owner，B 收到待处理邀请 | `GroupDetailScreen.kt`（`canManageGroup` 才显示候选人）；`GroupMutationController.addMember` | 通过 |
| 1.2 | 重复邀请（B 仍待处理） | 同上 | 200 | 幂等，不重复建邀请 | 同上 | 通过 |
| 1.3 | B 接受邀请 | `POST /api/group-invitations/{inviteId}/accept` | 200 | `{"status":"accepted","chatId":"..."}` | `ContactsGroupInviteController.acceptGroupInvite` | 通过 |
| 1.4 | 已是成员后再邀请 | `POST /api/chats/{id}/members` | 200 | 幂等返回群信息，不新增邀请 | `GroupMutationController.addMember` | 通过 |
| 1.5 | 普通成员 B 邀请外部用户 D | 同上（B 的 token） | 403 | `GROUP_PERMISSION_DENIED` / `当前角色无权执行该操作` | `GroupDetailScreen.kt` 候选人区被 `state.canManageGroup` 门控，普通成员无入口 | 通过（设计：仅 owner/admin 可邀请） |
| 1.6 | 非成员 C 邀请 B | 同上（C 的 token） | 403 | `GROUP_ACTOR_NOT_MEMBER` / `操作者已不是群成员` | `GroupMutationController.errorMessage` | 通过 |
| 1.7 | 被邀请人已拉黑发起人（管理员） | B 邀请 C，C 已拉黑 B | 403 | `GROUP_MEMBER_BLOCKED` / `无法邀请已屏蔽的用户`，body 不含 userId | `GroupMutationController.errorMessage` | 通过（修复前 body 曾带 userId） |
| 1.7b | 被邀请人已拉黑群主 | C 拉黑 owner A，A 邀请 C | 403 | `GROUP_MEMBER_BLOCKED` / `无法邀请已屏蔽的用户` | 同上；见 `live-fix-verify4.txt` | 通过 |
| 1.8 | 邀请不存在用户 | `participantIds:["u_nonexistent"]` | 404 | `GROUP_USER_NOT_FOUND` / `用户不存在`，body 不含 userId | 同上 | 通过（修复前 `用户不存在: u_nonexistent`） |
| 2.1 | owner 踢普通成员 | `DELETE /api/chats/{id}/members/{memberId}` | 200 | `{"status":"ok"}` | `GroupMemberSection` 操作菜单；`GroupMutationController.removeMember` | 通过 |
| 2.2 | 管理员踢普通成员 | 同上（管理员 token） | 200 | `{"status":"ok"}` | 同上 | 通过 |
| 2.3 | 普通成员踢人 | 同上（普通成员 token） | 403 | `GROUP_PERMISSION_DENIED` | `GroupMutationController.errorMessage` | 通过 |
| 2.4 | 管理员/成员踢 owner | 同上（目标 owner） | 403 | `GROUP_OWNER_PROTECTED` / `不能对群主执行该操作` | 同上 | 通过 |
| 2.5 | owner 踢自己 | 同上（目标自己） | 400 | `GROUP_SELF_ACTION_NOT_ALLOWED` / `不能对自己执行该操作` | 同上 | 通过 |
| 2.6 | 踢不存在的人 | 同上（目标 `u_nope`） | 404 | `GROUP_TARGET_NOT_MEMBER` / `该用户不是群成员` | 同上 | 通过 |
| 3.1 | owner 设置管理员 | `PUT /api/chats/{id}/members/{u2}/role {"role":"ADMIN"}` | 200 | `{"status":"ok"}` | `GroupMemberSection` 角色菜单 | 通过 |
| 3.2 | owner 取消管理员 | 同上 `{"role":"MEMBER"}` | 200 | `{"status":"ok"}` | 同上 | 通过 |
| 3.3 | 普通成员自提管理员 | 同上（普通成员 token） | 403 | `GROUP_PERMISSION_DENIED` | `GroupMutationController.errorMessage` | 通过 |
| 3.4 | 非成员设置管理员 | 同上（非成员 token） | 403 | `GROUP_ACTOR_NOT_MEMBER` | 同上 | 通过 |
| 3.5 | 管理员改公告 | `PUT /api/chats/{id}/announcement` | 200 | 公告更新成功（`matrix-round2.txt` 3.4） | `GroupEditScreen`、`GroupMutationController.updateAnnouncement` | 通过 |
| 3.6 | 管理员踢 owner | `DELETE .../members/{owner}` | 403 | `GROUP_OWNER_PROTECTED` | 同上 | 通过 |
| 3.7 | 非法角色值 | `{"role":"OWNER"}` | 400 | `GROUP_ROLE_INVALID` / `角色只能是 ADMIN 或 MEMBER` | `GroupMutationController.errorMessage` | 通过（修复前无 code） |
| 4.1 | owner 改公告 | `PUT /api/chats/{id}/announcement` | 200 | `groupAnnouncement` 更新 | `GroupEditScreen`、`GroupMutationController.updateAnnouncement` | 通过 |
| 4.2 | 管理员改公告 | 同上（管理员 token） | 200 | `groupAnnouncement` 更新 | 同上 | 通过 |
| 4.3 | 普通成员改公告 | 同上（普通成员 token） | 403 | `GROUP_PERMISSION_DENIED` | 同上 | 通过 |
| 4.4 | 公告 1201 字符 | 1201 个 `A` | 400 | `GROUP_ANNOUNCEMENT_TOO_LONG` / `群公告不能超过 1200 字符` | 同上 | 通过（修复前无 code） |
| 4.5 | 公告 1200 字符 | 1200 个 `A` | 200 | 公告保存成功 | 同上 | 通过 |
| 4.6 | 成员端可见公告 | `GET /api/chats/{id}`（成员 token） | 200 | `groupAnnouncement` 返回 1200 字符公告 | `GroupDetailLoader` 写入 `groupAnnouncement` | 通过 |
| 5.1 | 改名（标准 body） | `PUT /api/chats/{id}/name {"groupName":"Plain Rename"}` | 200 | 群名更新成功 | `GroupApiClient.renameGroup` 旧实现发 `CreateChatRequest`；服务端现已兼容两种 body | 通过（修复前 400） |
| 5.2 | 改名（旧客户端 body） | `{"participantIds":[],"isGroup":true,"groupName":"Legacy"}` | 200 | 群名更新成功；管理员 token 亦实测通过（`matrix-round2.txt` 3.6） | `GroupApiClient.renameGroup` | 通过 |
| 5.3 | 改名 51 字符 / 空白 | `{"groupName":"x"*51}`、空白 | 400 | `GROUP_NAME_INVALID` / `群名长度需 1-50 字符` | `GroupMutationController.errorMessage` | 通过（修复前无 code） |
| 5.4 | 群头像非法 base64 | `POST /api/chats/{id}/avatar {"base64Data":"..."}` | 400 | `GROUP_AVATAR_INVALID` / `仅支持 JPG、PNG、GIF 或 WebP 图片` | `GroupMutationController.uploadGroupAvatar` | 通过 |
| 5.5 | 群头像损坏但魔数合法 | 截断 PNG | 400 | `GROUP_AVATAR_INVALID` / `群头像无法解析` | 同上；见 `live-fix-verify3.txt` | 通过（修复前 500 `internal_error:...`） |
| 5.6 | 群头像合法 2×2 PNG | 合法 PNG base64 | 200 | `{"status":"ok","avatarUrl":"..."}` | 同上；见 `live-fix-verify3.txt` | 通过 |
| 5.7 | 进群验证开关 | 无端点/字段可查（`PUT /settings` 仅聊天设置） | — | 不存在 per-group join-verification 开关；邀请默认需被邀请人接受 | `GroupEditScreen` 无该开关 | 存疑/缺失功能 |
| 5.8 | 全员禁言（管理员） | `POST /api/chats/{id}/mute-all` | 200 | `{"status":"ok","updated":1}` | `GroupMemberSection`、`GroupMutationController.muteAllMembers` | 通过 |
| 5.9 | 全员禁言（普通成员） | 同上（普通成员 token） | 403 | `GROUP_PERMISSION_DENIED` | 同上 | 通过 |
| 5.10 | 禁言 31 天 | `POST /mute-all` 或成员禁言 | 400 | `GROUP_MUTE_TOO_LONG` / `禁言最长不能超过 30 天` | `GroupMutationController.errorMessage` | 通过（修复前无 code） |
| 5.11 | 禁言 30 天 | 同上 | 200 | `updated` 计数返回 | 同上 | 通过 |
| 5.12 | 成员端看到禁言状态 | `GET /api/chats/{id}/members` | 200 | 成员条目带 `mutedUntil` | `GroupMemberSection` / 成员 DTO | 通过 |
| 5.13 | 成员上限（全局运行时设置） | `PUT /api/admin/settings {"max_group_size":2}`，创建 3 人群 | 400 | `GROUP_MEMBER_LIMIT_EXCEEDED` / `成员不能超过 2 人` | `ContactsChatCreationController` 已映射 | 通过 |
| 5.14 | 成员上限（邀请超限） | 2 人群邀请第 3 人 | 409 | `GROUP_MEMBER_LIMIT_EXCEEDED` / `群成员数量已达上限` | `GroupMutationController` 已映射 | 通过 |
| 5.15 | 每群独立成员上限 | 无端点/字段 | — | 只有全局 `max_group_size`，无 per-group 设置 | `GroupEditScreen` 无该开关 | 存疑/缺失功能 |
| 6.1 | 普通成员退群 | `DELETE /api/chats/{id}` | 200 | `{"status":"ok"}` | 聊天列表删除入口 → `ChatListMutationCoordinator.deleteChat` | 通过 |
| 6.2 | 退群后 GET 群信息 | `GET /api/chats/{id}` | 404 | `聊天不存在`（无 code） | `GroupDetailLoader` → D7 映射；见 `live-fix-verify3.txt` | 通过（修复前客户端直出中文） |
| 6.3 | 退群后成员列表 | `GET /api/chats/{id}/members` | 403 | `NOT_PARTICIPANT` / `你不在该群聊中` | `GroupDetailLoader` → D7 映射为 `group_error_actor_not_member`；见 `live-fix-verify3.txt` | 通过（修复前客户端直出中文） |
| 6.4 | 重复退群 | `DELETE /api/chats/{id}` | 403 | `无权操作该聊天`（无 code） | `ChatListMutationCoordinator` → 本地化 `chat_leave_failed`（不直出 detail） | 通过 |
| 6.5 | owner 有成员时退群 | `DELETE /api/chats/{id}`（owner） | 409 | `GROUP_OWNER_TRANSFER_REQUIRED` / `群主需先转让群主身份再退出群聊` | `requiresGroupOwnershipTransfer` → `showOwnerTransferRequired` | 通过 |
| 6.6 | owner 作为最后成员退群 | 同上 | 200 | `{"status":"ok"}`，会话删除 | `ChatListMutationCoordinator.deleteChat` | 通过 |
| 6.7 | owner 解散有成员的群 | 无用户端解散端点；`DELETE /api/chats/{id}` 返回 409 | 409 | `GROUP_OWNER_TRANSFER_REQUIRED` | `GroupEditScreen` 无“解散群”入口 | 存疑/缺失功能 |
| 6.8 | 管理员解散群 | `DELETE /api/admin/chats/{id}` | 200 | `{"status":"dissolved"}` | 管理端路由（非用户端） | 通过（仅管理员能力） |
| 6.9 | 解散后成员端 | `GET /api/chats/{id}`、`GET /api/chats` | 404 / `[]` | `聊天不存在`，列表无该群 | `GroupDetailLoader` → D7 映射；聊天列表 | 通过（修复前客户端直出中文） |
| 7.1 | 群改名失败文案 | 见 5.3 | 400 | `GROUP_NAME_INVALID` | `GroupMutationController.errorMessage` → `ERROR_NAME_INVALID` | 通过（修复前 client 直接显示中文 detail） |
| 7.2 | 成员操作失败文案 | 见 2.x/3.x | 4xx | 稳定 `GROUP_*` code | `GroupMutationController.errorMessage` → `GroupMutationMessage.ERROR_*` | 通过（修复前 `message = fb.detail`） |
| 7.3 | 群邀请接受/拒绝失败文案 | 见 1.x | 4xx | `GROUP_INVITE_*` code | `ContactsGroupInviteController.inviteErrorMessage` → `ContactsMessage.CONTACTS_GROUP_INVITE_*` | 通过（修复前 `error.message`） |
| 7.4 | 建群失败文案 | 超限/非法名/缺成员 | 4xx | `GROUP_MEMBER_LIMIT_EXCEEDED` / `GROUP_NAME_INVALID` / `GROUP_USER_NOT_FOUND` | `ContactsChatCreationController.creationErrorMessage` | 通过（修复前 `error.message`） |
| 7.5 | 群详情加载失败文案 | 退群后加载成员/群信息 | 403/404 | `NOT_PARTICIPANT` / `聊天不存在`（中文 detail） | `GroupDetailLoader.onFailure` → `groupDetailFailureMessage` | 通过（D7 修复前 `fb.detail` 直出） |
| 7.6 | 群邀请二维码加载失败文案 | 403/404/无 code 的 400 | 403/404/400 | `GROUP_PERMISSION_DENIED` / `GROUP_NOT_FOUND` / 中文 detail | `GroupInviteLoadController.onFailure` → `groupDetailFailureMessage` | 通过（D7 修复前 `fb.detail` 直出） |

## 缺陷清单与修复

### D1. 群改名 API 要求 `participantIds`，标准 body 被误判为长度错误

- 现象：`PUT /api/chats/{id}/name` 传 `{"groupName":"X"}` 返回 400
  `{"error":"群名长度需 1-50 字符"}`；只有带 `participantIds` 的旧客户端 body 才能成功。
- 根因：路由用 `CreateChatRequest` 解析改名请求，`participantIds` 无默认值，缺失时整体解析失败，
  随后被当成 `groupName` 为空。
- 修复：新增 `RenameGroupRequest(groupName: String? = null)`，路由改用它；保留 `ignoreUnknownKeys`
  兼容旧 body；长度错误返回稳定 code `GROUP_NAME_INVALID`。
- 证据：`docs/evidence/group-members/red-rename-test.log`（400/断言失败）、
  `green-rename-test.log`（BUILD SUCCESSFUL）、`live-fix-verify.txt`（plain/legacy 均 200）。
- commit：`8cbfc06ee fix(group): accept groupName-only rename payloads`

### D2. 成员/建群错误把内部 userId 回显给客户端

- 现象：邀请不存在用户返回 `用户不存在: u_nonexistent`；频道添加被屏蔽用户返回
  `无法添加已屏蔽的用户: <userId>`；建群缺成员返回 `参与者不存在: <userId>`。
- 根因：路由直接拼接 `result.missingUserId` / `result.blockedUserId` / `outcome.missingUserId`。
- 修复：错误文案去掉 ID；保留稳定 code `GROUP_USER_NOT_FOUND` / `GROUP_MEMBER_BLOCKED`。
- 证据：`red-id-leak-test.log`（body 含 `u_nonexistent`）、`green-id-leak-test.log`、
  `live-fix-verify.txt`（`用户不存在`，无 ID）。
- commit：`ce32d9421 fix(group): stop echoing user ids in membership errors`

### D3. 群变更错误直接显示服务端中文 / 无稳定 code

- 现象：英文界面下，改名/公告/禁言/角色/头像/成员操作失败时，对话框直接显示
  `当前角色无权执行该操作`、`群公告不能超过 1200 字符` 等中文；部分 400 没有 code。
- 根因：`GroupMutationController.onFailure` 直接 `message = fb.detail ?: OPERATION_FAILED`；
  服务端角色、公告长度、禁言时长、头像、成员列表等错误未返回 code。
- 修复：
  - 服务端补 `GROUP_ROLE_INVALID`、`GROUP_ANNOUNCEMENT_TOO_LONG`、`GROUP_MUTE_TOO_LONG`、
    `GROUP_AVATAR_INVALID`、`GROUP_AVATAR_RATE_LIMITED`、`GROUP_MEMBERS_INVALID`、
    `GROUP_MEMBERS_TOO_MANY`、`GROUP_NICKNAME_TOO_LONG`、`GROUP_TITLE_TOO_LONG`、
    `GROUP_TARGET_DEACTIVATED` 等 code，并给转让群主错误补 code。
  - `GroupMutationController` 新增 code → `GroupMutationMessage.ERROR_*` 映射；`ERROR_PERMISSION`
    兜底为本地化权限文案，`ERROR_CONFLICT` 兜底为本地化冲突文案，`ERROR_FATAL` 兜底为
    “操作失败”；只有网络/重试类失败保留本地异常 detail（既有 `boom` 测试不变）。
  - 中文/英文字符串同步新增 22 条 `group_error_*`；app 映射与枚举入口全量更新。
- 证据：`matrix-round2.txt`（修复前中文）、`live-fix-verify.txt`（修复后 code）、
  `green-localized-message-test.log`（`server group errors use localized message keys`）、
  `green-group-mutation-test.log`、`green-app-mapping-test.log`。
- commit：`90e0d5c40 fix(group): localize group mutation errors`

### D4. 建群失败文案直接显示服务端中文

- 现象：建群超成员上限时 `ContactsChatCreationController` 直接显示 `成员不能超过 2 人`；
  非法群名、缺成员等同样直接显示中文。
- 根因：失败分支 `errorMessage = error.message ?: CONTACTS_CREATE_CHAT_FAILED`；
  建群失败响应大多没有稳定 code。
- 修复：服务端给成员列表/群名/成员上限/邀请创建失败补 code；
  `ContactsChatCreationController.creationErrorMessage` 按 code 映射到新增
  `ContactsMessage.CONTACTS_GROUP_*`；中英字符串同步。
- 证据：`red-group-create-copy-test.log`（raw 中文）、`green-group-create-copy-test.log`。
- commit：`6fc409782 fix(group): localize group creation failures`

### D5. 群邀请接受/拒绝失败直接显示服务端中文

- 现象：重复接受邀请 409 `邀请已处理` 直接进入 `ContactsUiState.errorMessage`；
  邀请不存在/不属于你/被屏蔽/成员上限同样。
- 根因：`ContactsGroupInviteController` 的 `onFailure` 使用 `error.message`；
  接受/拒绝路由没有 `GROUP_INVITE_*` code。
- 修复：接受/拒绝路由补 `GROUP_INVITE_NOT_FOUND`、`GROUP_INVITE_ALREADY_HANDLED`、
  `GROUP_INVITE_NOT_INVITEE`、`GROUP_INVITE_BLOCKED`、`GROUP_INVITE_ACCOUNT_RESTRICTED`、
  `GROUP_INVITE_NOT_FOUND_OR_HANDLED`；controller 按 code 映射到新增
  `ContactsMessage.CONTACTS_GROUP_INVITE_*`；中英字符串同步。
- 证据：`red-invite-copy-test.log`（raw `邀请已处理`）、`green-invite-copy-test.log`、
  `live-fix-verify.txt`（重复接受返回 code）。
- commit：`3e3d89fbd fix(group): localize group invite decision failures`

### D6. 损坏群头像触发 500 并把 ImageIO 内部错误透给客户端

- 现象：上传“有 PNG 魔数但数据截断”的群头像返回
  `500 {"error":"服务器内部错误: Error reading PNG image data","code":"internal_error:..."}`。
- 根因：`FileStorageService.decodeImage` 未捕获 `ImageIO` 的 `IIOException`（`IOException`），
  路由只捕获 `IllegalArgumentException`，最终落到 500。
- 修复：`decodeImage` 捕获 `IOException`，转为带标签的 `IllegalArgumentException`
  （`群头像无法解析`）；头像路由已有 `GROUP_AVATAR_INVALID` 400 映射。
- 证据：`red-truncated-avatar-test.log`（IIOException/EOFException）、
  `green-truncated-avatar-test.log`、`live-fix-verify3.txt`（修复后合法 2×2 PNG 返回 200；
  同一批中截断 PNG 返回 400 `GROUP_AVATAR_INVALID` / `群头像无法解析`）。
- commit：`0d31e55d1 fix(group): reject corrupt group avatars as invalid input`

### D7. 群详情/邀请加载失败把服务端中文 detail 直接弹给用户

- 现象：成员退群或被移出后，群详情重新加载成员列表收到
  `403 {"error":"你不在该群聊中","code":"NOT_PARTICIPANT"}`；`GroupDetailLoader.onFailure`
  将 `fb.detail` 原样写入 `state.message`，英文界面会直接显示中文。群邀请二维码加载失败同样
  `message = fb.detail`，403/404 时直出 `当前角色无权执行该操作` / `聊天不存在`。
- 根因：两个加载控制器只做了失败分类，没有把服务端 detail 替换成本地化 key；app 侧
  `GroupDetailLoadMessage` 也没有权限/群不存在/非成员三类文案。
- 修复：`GroupDetailLoadMessage` 新增 `ERROR_NOT_MEMBER`、`ERROR_PERMISSION_DENIED`、
  `ERROR_GROUP_NOT_FOUND`；新增 `groupDetailFailureMessage` 只按稳定 code 归类
  （`NOT_PARTICIPANT` / `GROUP_ACTOR_NOT_MEMBER`、`GROUP_PERMISSION_DENIED`、
  `GROUP_NOT_FOUND` / `CHAT_NOT_FOUND`），其余一律回退到本地化 `LOAD_FAILED` /
  `INVITE_FAILED`。app 映射复用既有 `group_error_*` 中英字符串，`feedback.detail` 仅保留给
  诊断，不再进入 `state.message`。中文/英文字符串数量不变（复用既有 key）。
- 证据：`red-group-detail-copy-test.log`（3 个新单测直出 `你不在该群聊中` / `聊天不存在` /
  `当前角色无权执行该操作` 而失败）、`green-group-detail-copy-test.log`（同 3 个单测通过）、
  `live-fix-verify3.txt`（退群后真实 403/404 响应与 `NOT_PARTICIPANT` code）。
- commit：`c496fd608 fix(group): localize group detail load errors`

## 红 → 绿输出（摘录）

```text
# D1 红：GroupRenameContractRouteTest
expected: <200 OK> but was: <400 Bad Request>
{"error":"群名长度需 1-50 字符"}

# D1 绿
> Task :test
BUILD SUCCESSFUL

# D2 红：GroupMembershipErrorCopyRouteTest
{"error":"用户不存在: u_nonexistent","code":"GROUP_USER_NOT_FOUND"}

# D2 绿
> Task :test
BUILD SUCCESSFUL

# D4 红：ContactsControllersTest
expected: <[CONTACTS_GROUP_MEMBER_LIMIT:]> but was: <群成员数量已达上限>

# D5 红：ContactsControllersTest
expected: <[CONTACTS_GROUP_INVITE_ALREADY_HANDLED:]> but was: <邀请已处理>

# D6 红：FileStorageCoreFuzzTest
Caused by: javax.imageio.IIOException ... Caused by: java.io.EOFException

# D6 绿
> Task :test
BUILD SUCCESSFUL

# D7 红：GroupDetailLoaderTest / GroupInviteLoadControllerTest
GroupDetailLoaderTest > membership failure uses localized key instead of server chinese FAILED
GroupDetailLoaderTest > missing group failure uses localized key instead of server chinese FAILED
GroupInviteLoadControllerTest > permission failure uses localized key instead of server chinese FAILED
15 tests completed, 3 failed

# D7 绿
> Task :domain:groups:test
BUILD SUCCESSFUL
```

D3 的修复前/后对照以真实 API 为准：`matrix-round2.txt` 中
`groupAnnouncement` 超长、非法角色等响应无 code 或为中文；`live-fix-verify.txt` 中
同一批请求返回 `GROUP_ANNOUNCEMENT_TOO_LONG` / `GROUP_ROLE_INVALID` 等 code。
客户端单测 `green-localized-message-test.log` 断言 403 中文 detail 不再写入
`state.message`，而是写入 `ERROR_PERMISSION_DENIED` key。

## 验证命令与结果

| 命令 | 结果 |
|---|---|
| `python3 /tmp/md/check_caps.py <worktree>` | `entries=54 mismatches=0` |
| `python3 scripts/check-string-parity.py` | `zh=2734 en=2734 only_zh=0 only_en=0` |
| `./gradlew -p server test --offline --tests 'com.maodouchat.server.GroupRenameContractRouteTest' --tests 'com.maodouchat.server.GroupMembershipErrorCopyRouteTest' --tests 'com.maodouchat.server.MinimalRouteTest'` | `BUILD SUCCESSFUL` |
| `./gradlew :domain:groups:test --offline --tests '...GroupMutationControllerFuzzTest' --tests '...GroupMutationControllerTest'` | `BUILD SUCCESSFUL` |
| `./gradlew :domain:contacts:test --offline --tests '...ContactsControllersTest' --tests '...ContactsGroupInviteControllerFuzzTest' --tests '...ContactsChatCreationControllerFuzzTest'` | `BUILD SUCCESSFUL` |
| `./gradlew :app:testDebugUnitTest --offline --tests '...GroupMutationMessageMappingFuzzTest'` | `BUILD SUCCESSFUL` |
| `./gradlew -p server test --offline --tests '...FileStorageCoreFuzzTest'` | 红→绿（见 D6） |
| `./gradlew :domain:groups:test --offline --tests '...GroupDetailLoaderTest' --tests '...GroupInviteLoadControllerTest' --tests '...GroupInviteLoadControllerFuzzTest' --rerun-tasks` | `BUILD SUCCESSFUL`（D7 绿） |
| `./gradlew -p server cleanTest test --offline` | `BUILD SUCCESSFUL in 22m 33s`（完整 server 套件，见 `full-server-test.log`） |
| `./gradlew :domain:groups:test --offline` / `:domain:contacts:test --offline` | 两个完整 domain 套件均 `BUILD SUCCESSFUL` |
| `./gradlew :app:testDebugUnitTest --offline --tests 'com.maodouchat.ClientArchitectureTest'` | `BUILD SUCCESSFUL`（frozenHotspotLineCaps 未放宽） |

## 存疑 / 未验证

- **未做真机/模拟器 UI 验证**：本轮按任务约束只用 API + JVM 单测 + 静态路径；无法证明对话框
  在真实 Compose 渲染下的视觉效果。客户端结论来自单测与映射代码，不是截图。
- **进群验证开关不存在**：没有 per-group join-verification 端点或字段；群邀请默认需要被邀请人
  接受，但没有可开关的产品能力。未实现新功能。
- **每群独立成员上限不存在**：只有全局 `max_group_size` 运行时设置；不能按群覆盖。未实现新功能。
- **用户端“解散群”不存在**：owner 在有成员时只能转让后退群（409）；管理员可用
  `DELETE /api/admin/chats/{id}` 解散。未新增用户端端点。
- **普通成员邀请为 403**：服务端 `lockForAdmin` 限定 owner/admin，客户端候选人区也用
  `canManageGroup` 门控。按“设计限制”记录，未改成所有成员可邀请。
- **部分 5xx/网络错误仍保留 detail**：`GroupMutationController` 对 `ERROR_RETRYABLE` 保留本地异常
  detail（既有 `boom` 契约）；矩阵内未观察到 5xx 中文透出。若后续要求 5xx 也统一兜底，需要另行调整
  feedback 携带 status 的契约。
- **管理员设置/解散依赖隔离实例**：共享 `localhost:8080` 未做任何写操作；管理员设置证据来自
  `18086` 隔离实例。

