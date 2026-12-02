# 聊天详情剩余簇审计（位置 / 编辑 / 群公告 / 置顶 / 多选 / 长按 / 搜索 / 草稿）

## 1. 环境与基线

| 项 | 值 |
|---|---|
| 仓库 | `xalor888/Maodouchat` |
| 分支 | `qa/chatdetail-remainder` |
| 基线 | `origin/main` @ `8451ea61f`（PR 前如 main 再动会 rebase） |
| JDK | Java 21（`/usr/libexec/java_home -v 21`） |
| 构建 | 全部 `--offline`；未改 wrapper / AGP / ktor / Exposed 版本 |
| 设备 | **未使用模拟器/真机**：`emulator-5554` 被附件 worker 独占，本轮限定静态审计 + JVM/Robolectric 单测 |
| 服务端 | `localhost:8080` 只读，未重启、未改数据 |
| 禁止项 | 未跑 `connectedDebugAndroidTest`；未改 `server/**`、`app/lint-baseline.xml`、`ClientArchitectureTest.frozenHotspotLineCaps`、`MainActivity.kt`、`reference/**` |

范围说明：任务背景提到约 99 个 `ui/screen/chatdetail/` 文件未被近期审计覆盖。本轮按任务给出的 8 个优先级簇审计相关入口、状态与共享策略，**不是对 99 个文件逐行全覆盖**；未列入优先级的功能（AI 任务、通话、密聊门禁、媒体中心等）不在本矩阵结论内。

## 2. 结论摘要

| 簇 | 结论 | 修复数 |
|---|---|---|
| 1 位置消息 | 权限/会话/载荷/非法坐标/离场收尾静态通过；地图无处理器时静默失败已修；实时位置错误原文已修 | 2 |
| 2 编辑消息 | 自己 + 5 分钟 + 文本/Markdown 门禁、译文失效、乐观回滚通过；失败横幅原文已修 | 1 |
| 3 群公告 | 1200 字上限、管理员门禁、空公告清空、成员端横幅通过；公告已读状态未实现/未定义 | 0 |
| 4 置顶消息 | 角色/类型门禁、20 条上限、多条轮播/跳转、删除与过期清理通过；失败横幅服务端 code 已修 | 1 |
| 5 多选 / 批量转发 | 进入退出、全选过滤、部分成功/整体失败/密聊拦截文案通过（#2406 已修，本轮回归） | 0 |
| 6 长按菜单 | 各消息类型菜单项、禁用态、删除/撤回确认通过；表情回应失败横幅原文已修 | 1 |
| 7 会话内搜索 | #2315 回归：关键词、高亮、上/下条、空态、星标/媒体/提及筛选通过 | 0 |
| 8 草稿 / 未读分隔线 | 防抖/代际/账号门禁、发送清空、重启恢复、分隔线位置与点击跳转通过；双栏切换 VM 复用风险在导航边界外 | 0 |

## 3. 逐项矩阵

状态定义：**通过**＝静态路径 + 现有 JVM 单测与预期一致；**缺陷已修**＝有本轮红→绿证据；**未确认/边界外**＝有代码依据但本轮无法构造稳定证据或修复超出允许边界。

### 3.1 位置消息

| 检查项 | 结论 | 证据 |
|---|---|---|
| 发送定位的登录/会话门禁 | 通过。token 或 owner 为空时拒绝发送并提示会话过期；定位前后各检查一次 `BackgroundSessionGate`，避免定位期间切号后仍发出 | `ChatDetailStaticLocation.kt:21-48` |
| 权限拒绝 / 服务关闭 / 超时或不可用 | 通过。`LocationException.failure` 映射为权限、定位服务、不可用三类本地化文案；未知异常落“位置不可用”，不直出异常 message | `ChatDetailStaticLocation.kt:68-74`、`ChatDetailLiveLocationSharing.kt:23-31` |
| 用户取消定位 | 通过。`CancellationException` 只把 `isSending` 复位后原样抛出，不写错误横幅 | `ChatDetailStaticLocation.kt:76-79`、`ChatDetailLiveLocationSharing.kt:109-110` |
| 静态位置载荷 | 通过。精度只在 `hasAccuracy` 时保留；采集时间 <=0 回退当前时间 | `LocationPayloadPolicy.kt:8-27`、`LocationPayloadPolicyTest.kt` |
| 位置卡片渲染 / 非法坐标 | 通过。JSON 或 bot 文本解析后统一校验 `isFinite` 与纬度 [-90,90]、经度 [-180,180]；越界回退非法位置气泡，不把 NaN 传给地图 | `MessageDerivedContent.kt:19-28`、`MessageDerivedContentTest.kt`（含 91.0 越界与 abc 用例） |
| 点击位置卡片打开地图 | **缺陷已修**。`geo:` 无处理器时 `startActivity` 抛 `ActivityNotFoundException`，此前整段在 `runCatching` 里被吞掉，点击无任何反馈；现在显示本地化 Toast | `MediaLocationStickerBubbles.kt:136-143`、`MediaLocationStickerBubblesTest.kt` |
| 实时位置开始 / 时长 | 通过。会话 id 每次新建；时长钳制在 `LiveLocationPolicy.DURATION_OPTIONS_MS` 范围；发送成功后才登记 active 状态并启动更新 | `ChatDetailLiveLocationSharing.kt:60-102`、`LiveLocationPolicyTest.kt` |
| 实时位置停止 / 离开页面 | 通过。停止时先清 cancel/job 再发终态，避免双击竞态；终态走 `AppRuntime.applicationScope`，`onCleared` 路径也能送达对端；到期与账号切换会停止更新 | `ChatDetailLiveLocationSharing.kt:119-147`、`ChatDetailLiveLocationUpdates.kt:40-77`、`ChatSessionTeardownController.kt:40-48`、`ChatSessionTeardownControllerTest.kt` |

### 3.2 编辑消息

| 检查项 | 结论 | 证据 |
|---|---|---|
| 编辑入口可见性：自己 / 他人 / 超时 / 媒体 | 通过。仅本人、5 分钟内、`TEXT`/`MARKDOWN` 可编辑；旧弹窗与底部操作层共用同一策略 | `MessageActionAvailabilityPolicy.kt:9-12`、`ChatDetailMessageManageActions.kt:119`、`ChatDetailMessageActionsDialog.kt:60-83`、`MessageActionAvailabilityPolicyTest.kt`、`MessageEditWindowPolicyTest.kt` |
| 编辑后本地缓存与列表更新 | 通过。正文修改同时作废 AI/译文等内容派生 meta；乐观更新经 `MessageMutationProjection.Set` 写回列表，并持久化 outbox + 本地缓存 | `ChatMessageMutationController.kt:120-162`、`MessageEditMetaPolicy`、`ChatMessageMutationControllerTest.editInvalidatesTheTranslationsOfThePreviousBody` |
| 离线编辑 | 通过（静态）。编辑先写 V2 持久 outbox，再写本地投影；网络恢复由 outbox flusher 重试；本次未做真实断网设备验证 | `MessagingV2MutationFacade.kt:84-111`、`ConversationMessageMutationCoordinator.kt:46-61` |
| 编辑失败回滚 | 通过。`execute` 在乐观投影后捕获异常，按 ticket 回滚到原消息；本轮新增断言编辑失败后正文仍是旧值 | `ConversationMessageMutationCoordinator.kt:67-105`、`ChatMessageMutationControllerTest.editFailureUsesLocalizedFallbackAndRollsBack` |
| 编辑失败横幅不直出服务端 code | **缺陷已修**。`secret_chat_disabled` 等 `Throwable.message` 此前直出；现在统一走 `UserFacingErrorPolicy.resolve`，内部码/异常细节回退本地化“编辑失败” | `ChatMessageMutationController.kt:186`、`ChatMessageMutationControllerTest.kt`、`docs/evidence/chatdetail-remainder/edit-failure-*.txt` |

### 3.3 群公告

| 检查项 | 结论 | 证据 |
|---|---|---|
| 创建/编辑/删除权限 | 通过。群资料编辑页只从 `canManageGroup` 分支进入；服务端端点继续按角色校验。删除等价于保存空公告，controller 使用“公告已清空”成功文案 | `GroupDetailScreen.kt:180-240`、`GroupDetailOverview.kt:73-97`、`GroupMutationController.kt:91-101` |
| 空公告 | 通过。空字符串可保存并清除公告；群概览卡片回退“暂无公告”占位；会话顶部横幅在 `trim().isNullOrBlank()` 时不显示 | `GroupMutationController.kt:92-100`、`GroupOverviewAnnouncement.kt:81-83`、`ChatDetailBanners.kt:63-70` |
| 长文本 | 通过。输入侧按服务端一致上限 1200 字符截断，计数器显示 `length/1200`；概览卡片 4 行折叠后可展开 | `GroupAnnouncementPolicy.kt:5-9`、`GroupOverviewAnnouncement.kt:47-83`、`GroupAnnouncementPolicyTest.kt`、`GroupAnnouncementPolicyFuzzTest.kt` |
| 公告未读提示 | **未实现/需求未定义**。成员端只有“有公告即显示、可手动收起”的会话顶部横幅；本地没有公告已读状态或服务端已读回执字段。收起状态用 `rememberSaveable` 保存，冷启动无持久未读计数 | `ChatDetailAnnouncementBanners.kt:45-90`、`ChatDetailConversationFlowStates.kt:18-70` |
| 成员端展示 | 通过。顶部横幅截断一行，点开全文弹窗；群概览卡片始终可读，管理员额外看到编辑入口 | `ChatDetailAnnouncementBanners.kt`、`GroupOverviewAnnouncement.kt`、`GroupDetailOverview.kt:56` |
| 清空草稿后的外部刷新竞态 | **未确认**。`LaunchedEffect` 在 `announcementDraft.isBlank()` 时会用服务端旧公告回填；若用户点“清空”后、保存前恰好有群资料刷新（改名/昵称等），草稿可能被旧值恢复。本轮无稳定 UI 复现，未改 | `GroupEditScreen.kt:72-92`、`GroupEditScreen.kt:198-205` |

### 3.4 置顶消息

| 检查项 | 结论 | 证据 |
|---|---|---|
| 置顶/取消置顶权限 | 通过。群聊仅 OWNER/ADMIN 可置顶；单聊可置顶；消息类型白名单排除系统/密钥分发/已撤回等 | `MessagePinPolicy.kt:9-34`、`ChatPinStarController.kt:74-80`、`ChatPinStarControllerTest.kt` |
| 20 条上限 | 通过。已置顶的取消操作不占新额度；批量置顶在写入前按“新增条数”检查上限并提示 | `MessagePinPolicy.kt:36-39`、`ChatPinStarController.kt:142-165`、`ChatPinStarControllerTest.kt:119-127` |
| 多条置顶 / 置顶条点击跳转 | 通过。横幅显示 `当前/总数`，点击跳转当前置顶消息并轮播到下一条；跳转走统一 `ChatSearchSelectionStateController.navigateTo` | `ChatDetailPinnedBanner.kt:37-65`、`ChatDetailBanners.kt:39-50`、`ChatJumpController.kt:56-62`、`ChatJumpControllerTest.kt` |
| 被删除消息的置顶残留 | 通过（有界）。本人删除/撤回成功后 controller 立即移除 pin；服务端在消息删除/撤回时同步删除 `pinned_messages` 行。远端删除且会话保持打开时，客户端依赖下次加载刷新 pin 列表；本轮不改实时 pin 推送 | `ChatMessageMutationController.kt:171-183`、`server/.../MessageMetadataStore.kt:59`、`server/.../ServiceMessageMutations.kt:71` |
| 阅后即焚过期消息 | 通过。过期消息的 pin 会在时间线派生时过滤；有单测 | `DisappearingMessageExpiryPolicy.kt:15-21`、`DisappearingMessageExpiryPolicyTest.kt` |
| 置顶/星标失败横幅 | **缺陷已修**。`ChatPinStarController` 直接写 `error.message`，会把 `pin_forbidden` 等内部码显示给用户；domain/conversation 不在本轮可改边界，因此在 app 网关把不安全 message 换成无 message 异常，让 controller 回退本地化文案 | `ChatDetailGateways.kt:27-38`、`ChatDetailErrorCopy.kt:22-33`、`PinStarFailureSanitizerTest.kt`、`docs/evidence/chatdetail-remainder/pin-star-copy-*.txt` |

### 3.5 消息多选 / 批量转发

| 检查项 | 结论 | 证据 |
|---|---|---|
| 进入/退出多选 | 通过。长按进入；返回键与工具条取消都清空选择集；批量删除/置顶/星标/复制完成后清空 | `ChatDetailBackHandler.kt:17`、`ChatDetailSelectionToolbar.kt:100-145`、`ChatDetailListDerived.kt:46-49` |
| 全选过滤 | 通过。SYSTEM、SK_DIST、SENDING、附件上传中消息不进入全选，避免删除与服务端 404 竞态 | `MessageSelectionToolbarPolicy.kt:56-70`、`MessageSelectionToolbarPolicyTest.kt` |
| 选择集跨旋转恢复 | 通过（静态）。`selectedMessageIds` 进入 `ChatDetailDraftState.Saver`，`rememberSaveable` 恢复后重新构造持有类 | `ChatDetailConversationFlowStates.kt:90-120` |
| 批量转发目标多选 | 通过。目标会话可多选；密聊源按白名单禁用非白名单目标；合并转发与逐条转发都走同一确认按钮 | `ChatDetailForwardPicker.kt:210-255`、`ChatDetailForwardPicker.kt:270-305` |
| 部分成功 / 整体失败 / 密聊拦截 | 通过（#2406 已修，本轮回归）。空结果集报失败而不是“已转发”；部分成功显示成功/失败条数；PIN 锁定与禁止转发显示密聊拦截；有可靠附件时优先报附件失败 | `ChatDetailForwarding.kt:53-95`、`ChatDetailForwarding.kt:108-155`、`ForwardBatchOutcomeTest.kt` |
| 批量转发到群 / 密聊 | 通过（静态）。目标列表来自 `loadForwardTargets`；密聊源白名单与 `PIN_LOCKED`/`FORBIDDEN` 结果分别映射为拦截文案 | `ChatDetailForwarding.kt:25-40`、`DefaultConversationForwardCoordinator.kt:214-246` |

### 3.6 长按菜单

| 检查项 | 结论 | 证据 |
|---|---|---|
| 文本 / Markdown | 通过。复制（原文/带发送者/带时间/译文/转写/消息 ID）、转发、回复、编辑、撤回、删除、星标、置顶、提醒、信息、举报按条件出现 | `ChatDetailMessageCopyActions.kt`、`ChatDetailMessageManageActions.kt:45-150`、`ChatDetailMessageActionsDialog.kt:45-100` |
| 图片 / GIF / 视频 / 文件 / 语音 / 位置 / 贴纸 | 通过。复制仅对文本/Markdown 展示；转发与回复对非系统类消息开放；置顶按 `MessagePinPolicy` 白名单；删除/撤回确认共用同一对话框 | `ChatMessageInteractionPolicy.kt:5-30`、`MessagePinPolicy.kt:23-34`、`ChatDetailMessageDialogs.kt:32-55` |
| 投票 | 说明：消息模型没有内联 `POLL` 类型，群投票是独立 `GroupPollScreen`，不在消息长按菜单内；本轮未把投票当消息类型 | `MessageType`、`ChatDetailFeatureGates.kt:17`、`GroupPollScreen` |
| 禁用态 | 通过。群置顶对非管理员不显示入口；撤回剩余分钟只在窗口内显示；失败消息只有本人显示重试；批量工具条在无权限时不显示批量置顶 | `ChatDetailMessageManageActions.kt:62-145`、`MessageSelectionToolbarPolicy.kt:30-34` |
| 删除 / 撤回确认 | 通过。删除按自己/他人显示不同确认文案；撤回确认按钮带剩余分钟数，确认后才调用 | `ChatDetailMessageDialogs.kt:23-55`、`ChatDetailMessageDialogs.kt:116-140` |
| 表情回应失败横幅 | **缺陷已修**。回应失败仍直出 `boom` / `messaging_v2_owner_session_changed`；现在与编辑/删除一致走 `UserFacingErrorPolicy`，回退本地化“表情回应失败” | `ChatMessageMutationController.kt:219-227`、`ChatMessageMutationControllerTest.reactionFailureUsesLocalizedFallback`、`docs/evidence/chatdetail-remainder/reaction-failure-*.txt` |

### 3.7 会话内搜索（#2315 回归，不重复造轮子）

| 检查项 | 结论 | 证据 |
|---|---|---|
| 关键词搜索 | 通过。按空格拆 token；正文、语音转写、译文参与打分；结果按分数与时间倒序 | `ChatSearchModel.kt:25-80`、`ChatSearchModelTest.kt` |
| 结果高亮 | 通过。结果面板用 `highlightedText` 对查询词着色；选中项有背景色与勾选图标 | `ChatSearchResultsPanel.kt:46-95` |
| 上一个 / 下一个 | 通过。索引循环取模；结果数量变化时把越界索引钳回最后一条；空结果禁用按钮 | `ChatDetailSearchAndSelection.kt:73-83`、`ChatSearchBar.kt:138-141`、`ChatDetailNavigationEffects.kt:76-78` |
| 空态 | 通过。关键词模式无结果显示“未找到匹配消息”；语义搜索无结果显示独立空态 | `ChatSearchBar.kt:170-180` |
| 星标 / 媒体 / 提及筛选 | 通过。空关键词也允许出结果；STARRED/MEDIA/MENTIONS 各自过滤；媒体范围支持类型关键词 | `ChatSearchModel.kt:25-75`、`ChatSearchBar.kt:90-130` |
| 搜索状态跨重建恢复 | 通过。查询、模式、范围、窗口、索引都进 Saver；关闭搜索保留模式/范围/窗口 | `ChatDetailSearchState.kt`、`ChatDetailSearchStateSaverTest.kt` |

### 3.8 草稿与未读分隔线

| 检查项 | 结论 | 证据 |
|---|---|---|
| 切换会话草稿保留 | 通过。草稿按 `(ownerUserId, chatId)` 存 Room；离开页面 `onCleared` 落盘；恢复时账号与“用户已编辑”双重门禁 | `ChatDraftPolicy.kt:7-26`、`ChatDetailDraft.kt:17-100`、`ChatSessionTeardownController.kt:65-100`、`ChatDraftPolicyTest.kt` |
| 发送后清空 | 通过。发送路径调用 `clearDraft()`：取消防抖 job、递增 generation 使在途 upsert 失效、`NonCancellable` 删除旧草稿 | `ChatDetailDraft.kt:83-98`、`ChatDetailDeps.kt:488` |
| 重启后状态 | 通过。空白草稿按清除处理，不写空行；恢复时若输入框已有内容或用户已编辑则不覆盖 | `ChatDraftPolicy.kt:19-26`、`ChatDetailDraft.kt:17-38` |
| 未读分隔线位置 | 通过。只插一次，优先放在未读起点消息前；起点不在当前窗口时放在最旧消息前；日期分隔线与消息 key 不冲突 | `ChatTimelineModel.kt:87-122`、`ChatTimelineModelTest.kt` |
| 分隔线点击跳转 | 通过。分隔线可点击，跳转到第一条未读消息 | `ChatDetailTimelineItems.kt:130-146`、`ChatJumpController.kt:56-62` |
| 双栏切换会话时 VM 复用 | **边界外/未确认**。双栏用 `launchSingleTop` 打开同一路由的不同 `chatId`，而 `ChatDetailScreen` 使用未带 key 的 `viewModel()`；`ChatDetailViewModel.activeChatId` 只在构造时赋值，`setActiveChatId` 端口没有调用方。若 Navigation 2.7.7 复用同一 `NavBackStackEntry`/ViewModelStore，切会话可能仍读写第一个会话。修复需要改 `ui/navigation/**`，超出本轮边界 | `MainContainerRoute.kt:229`、`TwoPaneDetailHost.kt:75-80`、`ChatDetailScreen.kt:23`、`ChatDetailViewModel.kt:38`、`ChatDetailDeps.kt:734` |

## 4. 缺陷清单（现象 / 根因 / 修复 / 证据）

### D1 编辑失败横幅直出服务端内部码

- 现象：编辑消息失败后顶部横幅显示 `secret_chat_disabled`、`boom` 等原始异常文本。
- 根因：`ChatMessageMutationController` 对 `Failed` 使用 `outcome.error.message ?: failureText`，未经过用户可见文案策略。
- 修复：改为 `UserFacingErrorPolicy.resolve(outcome.error, failureText)`；内部码/技术串回退本地化“编辑失败”，中文人话保留。
- 证据：`edit-failure-red.txt`（断言失败，实际 `boom`）→ `edit-failure-green.txt`；`ChatMessageMutationControllerTest.editFailureUsesLocalizedFallbackAndRollsBack`。

### D2 点击位置卡片但没有地图应用时静默无反馈

- 现象：设备没有可处理 `geo:` 的应用时，点击位置气泡没有任何反应。
- 根因：`runCatching { startActivity(...) }` 吞掉 `ActivityNotFoundException`，没有 Toast/错误态。
- 修复：失败分支显示 `chat_location_open_map_failed` Toast；中英文案同步。
- 证据：`map-open-failure-red.txt`（Robolectric 注入抛异常的 `LocalContext`，断言无 Toast 失败）→ `map-open-failure-green.txt`；`MediaLocationStickerBubblesTest.tappingLocationWithoutMapHandlerShowsFailureToast`。

### D3 实时位置失败横幅直出异常文本

- 现象：实时位置发送失败时横幅显示服务端 code 或异常 message，静态位置却已经是本地化文案，两个入口不一致。
- 根因：`sendLiveLocation` 的 `onFailure` 与顶层 `catch (Exception)` 直接使用错误 message；只有静态位置做了 `LocationFailureKind` 映射。
- 修复：抽出 `liveLocationFailureText`，按权限/定位服务/不可用三类映射；未知错误落“位置不可用”。
- 证据：`live-location-error-copy-red.txt` → `live-location-error-copy-green.txt`；`ChatLocationFailureCopyTest`。

### D4 置顶/星标失败横幅直出服务端内部码

- 现象：无权限置顶时横幅显示 `pin_forbidden`，而不是“没有权限”一类本地化文案。
- 根因：`ChatPinStarController` 在 `domain/conversation` 内直接写 `error.message`；该模块不在本轮允许修改的共享边界。
- 修复：app 侧 `PinStarNetworkGateway` 对 `Result.failure` 统一过滤；不安全 message 替换为无 message 异常，让 controller 落到自己的本地化兜底；`CancellationException` 不包装。过滤函数放在 `ChatDetailErrorCopy.kt` 适配器，满足 `UserFacingErrorDirectReadGuardTest` 的静态门禁。
- 证据：`pin-star-copy-red.txt`（内部码与 `boom` 两例失败）→ `pin-star-copy-green.txt`；`PinStarFailureSanitizerTest`。

### D5 表情回应失败横幅直出异常文本

- 现象：表情回应失败时横幅显示 `messaging_v2_owner_session_changed` 或 `boom`。
- 根因：`setMessageReaction` 的 `ConversationReactionOutcome.Failed` 分支仍使用 `outcome.error.message ?: REACTION_FAILED`，没有走 D1 的统一策略。
- 修复：同一分支改走 `UserFacingErrorPolicy.resolve`；fuzz oracle 同步按策略建模 mutation/reaction 两类失败。
- 证据：`reaction-failure-red.txt` → `reaction-failure-green.txt`；`ChatMessageMutationControllerTest.reactionFailureUsesLocalizedFallback`、`ChatMessageMutationControllerFuzzTest.randomCases/boundaryCases/pinnedCases`。

## 5. 未覆盖 / 环境阻塞

1. **所有交互点击都未在真机/模拟器上执行**：本轮禁止使用 `emulator-5554`，也没有第二台设备。位置权限弹窗、系统地图跳转、实时位置对端地图、长按菜单实际布局、通知/群公告横幅视觉均只做了代码路径 + JVM/Robolectric 验证。
2. **真实 GPS / 权限拒绝**：`LocationProvider` 的行为依赖系统权限与定位服务；本轮只能确认调用方对 `LocationFailureKind` 的映射，无法制造真实拒绝/超时。
3. **真实断网编辑/离线重试**：编辑写 outbox 的静态路径通过，但没有设备断网后恢复网络验证 outbox flusher 的最终落库。
4. **群公告已读/未读**：当前模型没有公告已读状态；如果产品要求“未读红点/已读回执”，需要新增服务端字段与客户端持久化，本轮不能凭空实现。
5. **双栏切换会话的 ViewModel 复用**：需要真实导航栈与 `ui/navigation` 修改；本轮只记录风险，未改。
6. **远端删除消息的置顶实时刷新**：服务端删除会清 pin，本人删除客户端也会立即清；但会话保持打开时，其他成员删除消息不会主动重新拉取 pin 列表。若要求实时消失，需要新增推送/刷新，本轮不改。
7. **搜索 #2315 只做回归**：未新增搜索实现，只跑现有策略与状态测试；未在设备上输入中文/长关键词验证 IME 行为。

## 6. 验证与证据索引

环境：`JAVA_HOME` = JDK 21；所有 Gradle 命令带 `--offline`。

| 门禁 | 结果 |
|---|---|
| `:domain:messaging:test` | 4985 tests，0 skipped，0 failed，0 errors |
| `:domain:conversation:test` | 1964 tests，0 skipped，0 failed，0 errors |
| `:app:testDebugUnitTest`（全量） | 5390 tests，0 skipped，0 failed，0 errors；含 `UserFacingErrorDirectReadGuardTest` |
| `:app:compileDebugKotlin` / `:app:compileDebugAndroidTestKotlin` | `BUILD SUCCESSFUL` |
| `scripts/check-string-parity.py` | `zh=2770 en=2770 only_zh=0 only_en=0` |
| `/tmp/md/check_caps.py .` | `entries=54 mismatches=0` |
| `:app:lintDebug` + `scripts/check-lint-active.py` | `BUILD SUCCESSFUL`；白名单之外零活跃 issue（移除 1 条历史未使用字符串，未新增 lint baseline） |

| 证据 | 内容 |
|---|---|
| `edit-failure-red.txt` / `edit-failure-green.txt` | 编辑失败文案：红 → 绿 |
| `map-open-failure-red.txt` / `map-open-failure-green.txt` | 地图无处理器 Toast：红 → 绿 |
| `live-location-error-copy-red.txt` / `live-location-error-copy-green.txt` | 实时位置失败文案：红 → 绿 |
| `pin-star-copy-red.txt` / `pin-star-copy-green.txt` | 置顶/星标内部码过滤：红 → 绿 |
| `reaction-failure-red.txt` / `reaction-failure-green.txt` | 表情回应失败文案：红 → 绿 |
| `gates-full.txt` | 最终全量 Gradle 门禁输出 |
| `lint-active.txt` | `:app:lintDebug` 后的活跃 lint 守卫输出 |
| `compile-after-cleanup.txt` | 移除未使用字符串后再次编译 debug / androidTest |
| `string-parity.txt` | `scripts/check-string-parity.py` 输出 |
| `caps.txt` | `/tmp/md/check_caps.py` 输出（要求 `mismatches=0`） |

### 本机可复现命令

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
./gradlew --offline :domain:messaging:test :domain:conversation:test \
  :app:compileDebugKotlin :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin
python3 scripts/check-string-parity.py
python3 /tmp/md/check_caps.py .
```
