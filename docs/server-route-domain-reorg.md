# 服务端路由文件按域重组

`server/src/main/kotlin/com/maodouchat/server/plugins/` 有 609 个 `.kt` 文件平铺在一个目录里。
本文件记录把它们按域收进子目录的约定、已完成的部分，以及剩余工作量与注意事项。

## 约定

- **纯搬移**：只用 `git mv`，不改文件内容、不改包名。Kotlin 不要求目录名等于包名，所以文件搬进
  `plugins/<domain>/` 后 `package com.maodouchat.server.plugins` 保持不变，同包内的可见性
  （`internal`/包私有 helper）与调用方全部不受影响。
- **可执行证据**：`ApiRouteSetInvarianceTest` 冻结了全部 330 条 `/api` 路由（`VERB path` 文本集合）。
  任何一次搬移后该集合必须精确相等——丢一条、多一条、动词/路径改一个字都会红。
- **域内命名**：`plugins/<domain>/` 下的文件保留原名（`<Domain>...Routes.kt`），便于按名字搜索。

## 已完成

| 域 | 目录 | 文件数 | 说明 |
|---|---|---|---|
| announcement | `plugins/announcement/` | 9 | `Announcement*Routes.kt` + `AnnouncementShared.kt` |
| friend | `plugins/friend/` | 7 | `Friend*Routes.kt` + `FriendRequestNotify.kt` + `FriendRouting.kt` |
| conversation | `plugins/conversation/` | 9 | `Conversation*Routes.kt` + `ConversationRoutesAssembly.kt` |
| auth | `plugins/auth/` | 16 | `Auth*Routes.kt` + `AuthRoutesAssembly.kt` + `AuthTotpCodeParse.kt` |
| account | `plugins/account/` | 20 | `Account*Routes.kt` + `AccountRouting.kt` + `AccountRequestParamsParse.kt` |
| social | `plugins/social/` | 16 | `SocialPost*Routes.kt` + `SocialPostRoutesAssembly.kt` + `SocialQueryParse.kt` |
| signal | `plugins/signal/` | 11 | `Signal*Routes.kt` + `SignalCallRoutesAssembly.kt` + `SignalEnvelopeValidation.kt` + `SignalKeyQueryParse.kt` |
| call | `plugins/call/` | 5 | `CallSignaling*Routes.kt` + `CallSignalingRouting.kt` + `CallSignalingQueryParse.kt`（`CallPrincipal.kt` 是通用 `call.requireUserId()`，留在扁平层） |
| attachment | `plugins/attachment/` | 11 | `Attachment*Routes.kt` + `AttachmentRoutesAssembly.kt` + `AttachmentShared.kt` + `AttachmentUploadSessionSupport.kt` |
| public | `plugins/public/` | 15 | `Public*Routes.kt` + `PublicSite*` + `PublicProfile*` + `PublicUpdateRouting.kt` |
| poll | `plugins/poll/` | 14 | `Poll*Routes.kt` + `PollPlayShared.kt` + `PollPlayParse.kt` + `PollLegacy*Parse` |
| developer | `plugins/developer/` | 24 | `Developer*Routes.kt` + `Developer*Parse.kt` + `DeveloperRouting.kt` + `DeveloperApiModels.kt` |
| group | `plugins/group/` | 27 | `GroupAdmin*Routes.kt` + `GroupInvitation*Routes.kt` + `Group*Routing.kt` + `GroupMutationHttpPolicy.kt` |
| admin | `plugins/admin/` | 92 | 全部 `Admin*`：`Admin*Routes.kt` + `Admin*Parse.kt` + `AdminRouting.kt` + `AdminManagementRouting.kt` + `AdminSupport.kt` |
| bot | `plugins/bot/` | 261 | 全部 `Bot*`：`Bot*Routes.kt` + `Bot*Parse.kt` + `Bot*Routing.kt` + bot 域共享 helper |

各域均验证：`compileKotlin` 通过、`ApiRouteSetInvarianceTest` 绿、`ServerArchitectureTest` 绿、
对应行为测试不变。

## 剩余与风险

按前缀统计的剩余扁平文件（`ls plugins/*.kt | sed -E 's/^([A-Z][a-z]+).*/\1/' | sort | uniq -c`）：

| 域/类别 | 文件数 | 备注 |
|---|---:|---|
| Secret | 6 | `SecretSurface*`，密聊扩展 |
| Routing / 组装 | 6 | `Routing.kt` 等跨域注册门面，不按域搬 |
| Rate | 5 | `RateLimit*` |
| Moderator | 5 | 审核队列查询/操作 |
| Messaging | 4 | `MessagingV2*` 装配 |
| Health | 4 | 健康检查/指标 |
| 其余 | 45 | User/Report/Realtime/Client/Socket/Server/Serialization 等小簇与共享 helper |

总计 **75 个扁平 `.kt`**，已无 100+ 文件的大域；剩余多为跨域装配文件或本身只有
2–6 个同前缀文件的小簇，不值得再按域拆目录（会制造单文件目录）。

**前置阻塞已解除**：`RouteRegistrySplitTest.source(name)` 与
`ConversationRouteServiceBoundaryTest.locate(relative)` 都已改成「先扁平、再递归」查找，
搬 Bot/Admin（353 个文件）不再需要同步改测试。回退证明：把 `BotCoreRouting.kt` 临时移进子目录后，
递归版绿、扁平版红（cannot locate）。

**建议顺序**：Admin 92 于第 15 轮搬完，Bot 261 于第 16 轮一次搬完；剩余 75 个扁平文件
按需再分小域即可（Secret/Messaging/Moderation 优先，其余可保留扁平）。

## 与 service 边界的关系

路由重组的目的是物理可读性，不改变分层。分层边界由 `ServerArchitectureTest`（route 层零裸事务、
零 Exposed import）与 `ConversationRouteServiceBoundaryTest`（`/api/chats` 路由族不直连仓储）看守。

## 第 14 轮：Developer + Group 落地

- `plugins/Developer*.kt`（24 个）→ `plugins/developer/`，`plugins/Group*.kt`（27 个）→
  `plugins/group/`，全部 `git mv`，包名与文件内容零改动（Kotlin 目录不必等于包名）。
- 搬前搬后路由集合不变：`ApiRouteSetInvarianceTest` 源码字面量口径 **330 → 330**、
  `ServerAuthzSurfaceRouteTest` 运行时口径 **567 → 567**，两处均绿；`ServerArchitectureTest`
  8 例全绿（棘轮未动）；`RouteRegistrySplitTest` 6 例全绿（Bot 940 / Admin 326 计数不变）。

## 第 15 轮：Admin 落地

- `plugins/Admin*.kt`（92 个）→ `plugins/admin/`，全部 `git mv`，包名与文件内容零改动。
- 守卫：`ApiRouteSetInvarianceTest`（330 条 `/api` 文本集合不变）、`RouteRegistrySplitTest`
  （`ADMIN_ROUTE_MODULES` 递归查找，326 端点计数不变）、`ServerArchitectureTest`、Admin 域行为测试全绿。
- 剩余仅 Bot 261 个文件。

## 第 16 轮：Bot 落地

- `plugins/Bot*.kt`（261 个）→ `plugins/bot/`，全部 `git mv`，包名与文件内容零改动。
- 守卫：`ApiRouteSetInvarianceTest`（330 条 `/api` 源码文本集合不变）、
  `RouteRegistrySplitTest`（`BOT_ROUTE_MODULES` 940 端点计数不变）、
  `ServerArchitectureTest` 8 例、bot 域行为测试全绿。
- 搬后 `plugins/` 扁平层只剩 75 个 `.kt`（Secret 6 / Rate 5 / Moderator 5 / Messaging 4 /
  Health 4 / 跨域装配与共享 helper 51），无大域待搬。
