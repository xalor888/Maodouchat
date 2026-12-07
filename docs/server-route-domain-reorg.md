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

各域均验证：`compileKotlin` 通过、`ApiRouteSetInvarianceTest` 绿、`ServerArchitectureTest` 绿、
对应行为测试不变。

## 剩余与风险

按前缀统计的剩余大域（`ls plugins/*.kt | sed -E 's/^([A-Z][a-z]+).*/\1/' | sort | uniq -c`）：

| 域 | 文件数 | 备注 |
|---|---|---|
| Bot | 261 | 端点由 `RouteRegistrySplitTest` 的 `BOT_ROUTE_MODULES` 按**扁平文件名**逐条读取并计数（当前 940） |
| Admin | 92 | 同上，`ADMIN_ROUTE_MODULES` 按扁平名读取并计数（当前 326） |
| Group | 27 | — |
| Developer | 24 | — |
| 其余 | … | Secret/Messaging/Moderation 等 |

**前置阻塞已解除**：`RouteRegistrySplitTest.source(name)` 与
`ConversationRouteServiceBoundaryTest.locate(relative)` 都已改成「先扁平、再递归」查找，
搬 Bot/Admin（353 个文件）不再需要同步改测试。回退证明：把 `BotCoreRouting.kt` 临时移进子目录后，
递归版绿、扁平版红（cannot locate）。

**建议顺序**：按「文件数从少到多」搬：Developer → Group
→ Admin → Bot（Signal/Call/Attachment/Public/Poll 已完成）。每个域一条 `git mv` commit，跑
`ApiRouteSetInvarianceTest` + `ServerArchitectureTest` + 该域行为测试。

## 与 service 边界的关系

路由重组的目的是物理可读性，不改变分层。分层边界由 `ServerArchitectureTest`（route 层零裸事务、
零 Exposed import）与 `ConversationRouteServiceBoundaryTest`（`/api/chats` 路由族不直连仓储）看守。
