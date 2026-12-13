# 通知中心 / 全局搜索 / 聊天内搜索 / 媒体中心 — 实测与修复

日期：2026-11-30 · 分支：`fix/notif-search-media` · 基线：`origin/main` @ `7f699c1f9`

## 结论摘要

- 通知中心是**纯客户端**（Room + StateFlow）聚合，没有服务端通知表/列表接口；服务端 `FcmPushService.isConfigured` 恒为 `false`（"FCM is gone"），因此**进程被杀后不可能收到通知**，这是需求缺口而非本页 bug。
- 全局搜索是本地消息索引（Room），不依赖服务端；服务端宕机时搜索仍可用，因此「断服务端搜全局」不会进入错误态。
- 聊天内搜索的空关键词范围（星标 / 媒体 / 提到）此前只有计数器、没有结果列表；已修。
- 媒体中心大图此前是单图查看器（无左右滑、无密聊水印、保存/转发各自实现）；已统一到 `FullscreenMediaGalleryDialog`。
- 通知中心 7 个筛选（All / Unread / Message / Missed call / AI task / Social / Friend request）中，Social（动态互动）当前**没有任何生产代码写入**，该筛选会长期为空；好友申请/群邀请的写入依赖通讯录页存活，属于跨模块缺口（详见「未修复」）。

## 功能地图

| 区域 | 入口 | 主要 Composable / ViewModel |
| --- | --- | --- |
| 通知中心 | 会话列表右上角 | `NotificationCenterScreen`、`NotificationCenterRows`、`NotificationCenterFilters`、`NotificationCenterDialogs`、`NotificationCenterViewModel` |
| 通知写入 | 消息到达 / 通话 / AI 提醒 / 好友申请 / 群邀请 | `MessagingV2ArrivalNotifier`、`CallNotificationService`、`ReminderNotificationService`、`SocialNotificationService`、`DefaultContactsRealtimeSyncCoordinator` |
| 通知点击 | 系统通知栏 → `MainActivity` | `MessageNotificationService`（PendingIntent）→ `NotificationIntentConsumer` → `NotificationTarget` |
| 全局搜索 | 会话列表搜索 → 全局搜索页 | `GlobalSearchScreen`、`GlobalSearchViewModel`、`GlobalSearchLocalCluster`、`GlobalSearchAiCluster`、`GlobalSearchFilterChips`、`GlobalSearchSections` |
| 会话内搜索 | 会话右上角 More → Search | `ChatDetailSearchSection`、`ChatSearchBar`、`ChatSearchResultsPanel`、`ChatDetailSearchState`、`ChatDetailSearchDerived`、`ChatDetailNavigationEffects` |
| 媒体中心 | 会话 More → Media / 会话长按 → 媒体中心 | `MediaCenterScreen`、`MediaCenterViewModel`、`MediaCenterCategoryContent`、`MediaCenterCategoryLists`、`MediaCenterContentGrid`、`FullscreenMediaGalleryDialog` |

## API 级造数验证（2026-11-30 11:30）

设备窗口前先用真实接口确认三类事件都能落到 Alice 账号（服务端 H2 + `DEV_LOG_CODES=true`）：

| 事件 | 接口 | 结果 |
| --- | --- | --- |
| B 给 A 发消息 | `POST /api/bot/sendMessage`（Bee Notify → Alice 会话） | `200 {"ok":true,"messageId":"bot_e3153c76befa4f47"}` |
| 好友申请 | `POST /api/friends/requests`（Group Tester b → Alice） | `201 fr_d6f957d7-57cd-4e30-b53c-28f147a7ba44`（PENDING） |
| 动态评论 | `POST /api/posts/p_2937e43e-…/comments`（Bob → Alice 动态） | `201 pc_3ca47b09-8406-4b5e-8c07-15c7d2e1557f` |

服务端接受三类事件；但通知中心写入在客户端（Room），消息需后台收到系统通知时才写入，
好友申请需通讯录页存活时由 `ContactsViewModel` 实时回调写入，动态评论当前完全无客户端接线
（见「未修复」）。

## 实测矩阵

状态：✅ 通过 · ❌ 有缺陷（已修 / 未修见括号） · ⚠️ 部分通过 · 🚫 无法测（原因）

### 通知中心

| # | 功能点 | 验证方式 | 结果 |
| --- | --- | --- | --- |
| 1 | 会话列表入口进入通知中心 | 真机 | 待真机 |
| 2 | All / Unread / Message / Missed call / AI task / Social / Friend request 七个筛选 | 真机 | 待真机 |
| 3 | 各筛选有内容 / 正确空态 | 真机 | 待真机 |
| 4 | 消息通知（后台收到）进入中心 | API + 真机 | 待真机 |
| 5 | 好友申请进入中心 | API + 真机 | 待真机（静态确认：仅通讯录页存活时写入） |
| 6 | 动态评论/点赞进入中心 | API + 代码检索 | ❌ 无生产代码调用 `SocialNotificationService.showPostInteraction`（未修：需 explore 侧接线） |
| 7 | 点击消息通知落到正确会话 | 真机（前台/后台/杀进程） | 待真机（杀进程 🚫 无 FCM/常驻服务） |
| 8 | 进入/离开后角标清除 | 真机 | 待真机 |
| 9 | 下拉刷新 | 代码 + 真机 | 🚫 通知中心无远程数据源，未实现下拉刷新（数据由 Room StateFlow 推送） |
| 10 | 左滑删除 | 真机 | 待真机（已实现） |
| 11 | 批量已读 / 全部清除 | 真机 | 待真机（按钮已存在） |
| 12 | 空态插画 / 文案 / 返回行动 | 真机 + 静态 | ✅ 文案与返回行动已补（`225b945fc`） |

### 全局搜索

| # | 功能点 | 验证方式 | 结果 |
| --- | --- | --- | --- |
| 1 | 搜索入口与关键词查询 | 真机 | 待真机 |
| 2 | All / Text / Images / Files / Voice / Videos / Links 各筛选有结果 | 真机 | 待真机 |
| 3 | 各筛选无结果空态 + 「全部」回退 | 静态 + 真机 | ✅ 代码已覆盖（`d74dd8ac6`），待真机复验 |
| 4 | 高亮（大小写 / 中文 / emoji） | 真机 | 待真机 |
| 5 | Recent searches 保留 / 点击重搜 / Clear | 真机 | 待真机 |
| 6 | 杀进程后 Recent searches 仍在 | 真机 | 待真机 |
| 7 | Recent searches 按账号隔离 | 静态 | ✅ `c26a029d8` |
| 8 | 输入防抖（10 字符不逐键查询） | 静态 | ✅ 180ms 防抖 + 计时器取消（`83da5c9f6` 起） |
| 9 | 服务端断开时的错误态 | API / 代码 | 🚫 全局搜索为本地索引，无网络调用；断服务端不影响结果 |
| 10 | 结果数量头部 | 静态 + 真机 | ✅ `da9230f2a` |

### 聊天内搜索

| # | 功能点 | 验证方式 | 结果 |
| --- | --- | --- | --- |
| 1 | More → Search 打开 | 真机 | 待真机 |
| 2 | 结果条数 / 当前第几条 | 真机 + 静态 | ✅ 计数器既有；空列表除零保护已补 |
| 3 | 上一条 / 下一条（含环形） | 真机 + 静态 | ✅ 补「上一个」按钮（`bcd367b94`） |
| 4 | 命中高亮 + 点击结果跳转并高亮 | 真机 + 静态 | ✅ 结果列表点击 → 滚动 + 1.8s 高亮（`bcd367b94`） |
| 5 | 无结果空态 | 真机 + 静态 | ✅ 既有文案 `chat_search_no_results` |
| 6 | 中文 / 英文 / 数字 / emoji | 真机 | 待真机 |
| 7 | 星标 / 媒体 / 提到范围空关键词出结果 | 静态 | ✅ `288718386` |

### 媒体中心

| # | 功能点 | 验证方式 | 结果 |
| --- | --- | --- | --- |
| 1 | 媒体 / 文件 / 语音 / 链接 / 位置五个 tab | 真机 | 待真机 |
| 2 | 图片网格缩略图 | 真机 | 待真机 |
| 3 | 点开大图 / 左右滑 / 保存 / 转发 | 真机 + 静态 | ✅ 改用全屏画廊（`621796c21`），待真机复验 |
| 4 | 文件列表 文件名 / 大小 / 时间 / 缓存状态 | 真机 + 静态 | ✅ 字段齐全 |
| 5 | 文件点开 / 打开失败提示 | 真机 + 静态 | ✅ 失败 Toast（`a5ed0dc79`） |
| 6 | 链接域名 / 点击开浏览器 | 真机 + 静态 | ✅ 域名 + 完整 URL，`AppLinkOpener` |
| 7 | 各分类空态 | 真机 + 静态 | ✅ 分类标题 + 说明（`aeb4099bb`） |
| 8 | 深色模式全链路 | 真机 | 待真机 |

## 已确认缺陷与修复

### 1. 全局搜索防抖期闪「无结果」

- 期望：输入后到查询完成前保持加载态。
- 实际：180ms 防抖窗口内 `isSearching=false`，界面先闪一次「无相关消息」再出结果。
- 修复：`GlobalSearchLocalCluster.scheduleLocalSearch` 在防抖开始时置 `isSearching=true`，成功/失败/空查询/会话失效各自复位。
- commit：`83da5c9f6`

### 2. 切换筛选时旧结果串页

- 复现：All 搜 `apple` → 切 Images。
- 期望：Images 页立即清空，只显示图片命中。
- 实际：切换瞬间仍挂着 All 的文本命中，且在途查询可覆盖新筛选结果。
- 修复：`setFilterType` 自增 `generation`、取消在途 Job、清空结果与排除计数。
- commit：`d81b00092`

### 3. 非 All 筛选无结果时没有行动

- 期望：说明当前筛选没有命中，并提供「全部」回退。
- 实际：只有一行文案（D9 修复后），用户只能手动点回 All。
- 修复：`GlobalSearchEmpty` 支持 action，非 All 筛选显示「全部」按钮并触发一次 All 查询。
- commit：`d74dd8ac6`

### 4. 筛选芯片 28dp 高、长英文裁字

- 期望：MD3 最小 48dp 触达高度、长标签自动换行。
- 实际：`Modifier.height(28.dp)` 强制压缩，`Images / Messages / Files` 在窄屏被竖向裁切。
- 修复：抽出 `GlobalSearchFilterChips`，`FlowRow` + MD3 默认高度与设计系统间距。
- commit：`eb4b2729e`

### 5. 全局搜索缺少结果计数

- 期望：结果列表头部显示「N 条结果」。
- 实际：只有列表，没有数量。
- 修复：`global_search_results_count` 复数资源 + LazyColumn 首项计数。
- commit：`da9230f2a`

### 6. 全局搜索键盘遮挡结果 / 回车无动作

- 期望：IME 弹出时结果不被遮住，按搜索键收起键盘。
- 实际：无 `imePadding`，IME Search 无 `KeyboardActions`。
- 修复：根 Column `imePadding()` + `KeyboardOptions(ImeAction.Search)` + `clearFocus()`。
- commit：`52e176b78`

### 7. 最近搜索跨账号共享

- 复现：A 搜索私密关键词 → 退出 → B 登录 → 打开全局搜索。
- 期望：B 看不到 A 的历史。
- 实际：`global_search_recent` 全局一份。
- 修复：按 `CurrentSession.ownerUserId()` 分库。
- commit：`c26a029d8`

### 8. 聊天内搜索看不到结果集合

- 期望：搜索栏下方列出命中，点任意一条跳到该消息并高亮；上下按钮可环形切换。
- 实际：只有 `1/N` 计数器与「下一个」，没有列表、没有「上一个」。
- 修复：新增 `ChatSearchResultsPanel`（命中摘要 + 时间 + 当前项选中态），补 `chat_search_previous`，空列表防护。
- commit：`bcd367b94`

### 9. 星标 / 媒体 / 提到范围只有计数没有列表

- 复现：会话内 Search → 清空关键词 → 点「星标」。
- 期望：列出全部星标消息。
- 实际：计数器有数（`1/N`），列表不渲染——面板条件要求 `query` 非空。
- 修复：面板只要求 `searchResults.isNotEmpty()`。
- commit：`288718386`

### 10. 通知中心空态没有返回行动

- 期望：空态有插画 + 标题 + 说明 + 「返回会话列表」。
- 实际：只有图标和两行字。
- 修复：`EmptyNotificationCenter` 增加可选 action，空态传入 `onBack`。
- commit：`225b945fc`

### 11. 通知中心不支持左滑删除

- 期望：左滑露出删除背景并删掉该条通知（同时清托盘）。
- 实际：只能点行尾小图标。
- 修复：`SwipeToDismissBox(EndToStart)` + `LaunchedEffect` 观察落点（不用已废弃的 `confirmValueChange`）。
- commit：`b9174a6cf`

### 12. 未读行条数徽标与未读底色同色

- 期望：未读行（`primaryContainer`）上的条数徽标可辨认。
- 实际：徽标也是 `primaryContainer`，在未读行上几乎不可见。
- 修复：徽标改 `secondaryContainer / onSecondaryContainer`。
- commit：`fb0ad007a`

### 13. 退出通知中心后角标不清

- 期望：看过通知中心，返回会话列表后红点消失。
- 实际：未读计数只随单条点击减少。
- 修复：页面离开组合时 `markAllRead()`（同时清理托盘影子通知）。
- commit：`b83ee2984`

### 14. 通知不足 5 条时搜索框残留

- 复现：≥5 条通知 → 输入关键词 → 清空/删除到 <5 条。
- 期望：搜索框收起且关键词清空。
- 实际：搜索框隐藏但 `searchQuery` 仍在，空列表显示「无匹配」。
- 修复：`LaunchedEffect(showSearch)` 在收起时清空关键词。
- commit：`002738de8`

### 15. 媒体中心大图能力缺失

- 期望：点开图片可左右滑、保存、转发；密聊加水印并禁止导出。
- 实际：自绘单图查看器，无分页滑动；保存/转发各写一套；密聊水印缺失。
- 修复：改用 `FullscreenMediaGalleryDialog`（HorizontalPager + 保存/分享 + FLAG_SECURE + 盲水印），删除 `MediaCenterImageViewer.kt`，画廊列表跟随当前搜索过滤。
- commit：`621796c21`

### 16. 媒体中心空态笼统

- 期望：不同 tab 说清楚缺什么（照片/文件/语音/链接/位置）。
- 实际：所有 tab 都是「这里还没有内容」。
- 修复：5 个分类标题 + 通用说明，中英同步。
- commit：`aeb4099bb`

### 17. 本地文件打开失败无反馈

- 期望：文件被清理/URI 失效时提示「打开失败」。
- 实际：`runCatching` 吞掉异常，点击无反应。
- 修复：失败时 `Toast(chat_open_file_failed)`。
- commit：`a5ed0dc79`

### 18. 系统通知栏点击只打开会话、不定位原消息

- 期望：点消息通知落到对应会话并高亮那条消息（与「稍后提醒」一致）。
- 实际：`showMessage` 的 PendingIntent 只带 `chatId`，`MainActivity` 的
  `EXTRA_OPEN_MESSAGE_ID` 通道只有提醒路径在用。
- 修复：消息通知补 `EXTRA_OPEN_MESSAGE_ID`，复用既有清洗与高亮链路。
- commit：`1385ecdcb`

### 19. 通知行尾删除按钮触达区只有 28dp

- 期望：MD3 最小 48dp 触达；点删除不会误进会话。
- 实际：`IconButton(Modifier.size(28.dp))` 把内部 48dp 最小触达压成 28dp，
  图标周围的点击落到整行 `combinedClickable` 上。
- 修复：删除按钮改 48dp，图标保持 16dp。
- commit：`b20148325`

### 20. 最近搜索会写入半截词

- 复现：慢速输入 `Apple`（每键间隔 > 180ms）→ 返回再进搜索页。
- 期望：最近搜索只有 `Apple`。
- 实际：`recordRecentSearch` 挂在 180ms 防抖查询里，`A` / `Ap` / `App` /
  `Appl` / `Apple` 全部入历史，最多 8 条会被一次输入占满。
- 修复：搜索仍在 180ms 防抖执行，历史改为输入稳定 800ms 后记录一次；
  切换 AI 模式或清空历史时取消在途记录任务。
- commit：`70856a0e4`

### 21. 关键词搜索失败的重试按钮写着「重试 AI 搜索」

- 期望：关键词模式失败时按钮文案是「重试搜索」。
- 实际：AI 与关键词两个分支共用 `global_search_ai_retry`，关键词错误横幅
  显示「重试 AI 搜索」。
- 修复：新增 `global_search_keyword_retry`（中英同步），关键词分支改用新文案。
- commit：`beb37a6fa`

### 22. 通知中心筛选条在 360dp 宽度下只能看到前 4 个分类

- 期望：All / Unread / Messages / Missed calls / AI tasks / Posts / Friends
  七个筛选全部可见，或至少一眼看出可横滑。
- 实际：单行 `Row + horizontalScroll`，右侧 3 个分类没有任何露出，用户以为
  筛选只有 4 个；实测点选 AI tasks / Posts / Friends 需要盲滑。
- 修复：改 MD3 `FlowRow` 两行自动换行，七个分类在 360dp 全部可见。
- commit：`528333315`

## 设备实测（2026-11-30，emulator-5554）

> 环境备注：设备窗口内服务端 H2 数据被重启清空，`a@test.local` /
> `w4@test.local` 登录均返回 `AUTH_INVALID`。为不阻塞实测，现场注册
> `w13tester@test.local`，用 API 创建 `W13 Audit Bot`
>（chat `c_b18cd649-7b1e-4d7c-b055-e7c1532353ae`）并灌入 20 条消息
>（含 `Apple Search Test 1`、`苹果 搜索测试 1`、`2026 数字 1`、
> `emoji 🍎 1`、`https://example.com/w13-audit`）后完成搜索实测。

### 通知中心

| 项 | 结果 | 证据 |
| --- | --- | --- |
| 空态：图标 + 标题 + 副标题 + 「Back to chats」行动 | 通过 | `w13-01-notif-empty.png` |
| 后台收到 bot 消息 → 系统通知栏 + 中心出现未读行 | 通过 | `w13-02-home-with-tray.png`、`w13-03-notif-all.png` |
| All / Unread / Messages 有内容 | 通过 | `w13-03-notif-all.png` |
| Missed calls / AI tasks / Posts / Friends 正确空态 | 通过（FlowRow 修复后 7 个分类全可见） | `w13-04-filter-*.png` |
| 点通知行落到正确会话 | 通过 | `w13-05-notif-open-chat.png` |
| 返回后离开中心即清角标 | 通过 | `w13-06` / `w13-07` |
| 好友申请进入 Friends 筛选并可点进 Contacts 好友申请区 | 通过 | `w13-09-notif-friends.png`、`w13-10-friend-tap-contacts.png` |
| 左滑删除单条通知 | 通过 | `w13-11-swipe-deleted.png` |
| Clear all 二次确认 → 清空回空态 | 通过 | `w13-12-clear-all-empty.png` |
| App 在后台时点系统通知栏 → 落到正确会话 | 通过 | `w13-13-tray-tap-chat.png` |

### 会话内搜索

| 项 | 结果 | 证据 |
| --- | --- | --- |
| 关键词 Apple → 结果面板、命中高亮、`1/1` 计数 | 通过 | `w13-22-chatsearch-apple.png` |
| 上一条 / 下一条按钮存在且可点（1 条结果不越界） | 通过 | `w13-22` / `w13-23-chatsearch-nav.png` |
| 无结果 zzzz → 面板显示 `No matching messages`、`0/0` | 通过 | `w13-24-chatsearch-empty-result.png` |
| 0 结果时点「上一条 / 下一条」不动作、不崩溃（空集合守卫） | 通过 | `w13-25-chatsearch-empty-nav.png` |
| 数字关键词 2026 → 命中 `1/1` | 通过 | `w13-26-chatsearch-2026.png` |
| 中文 / emoji 查询 | 本轮未测（AVD 重建后未装 ADBKeyboard） | — |

### 全局搜索 / 媒体中心

本轮未完成设备实测（设备窗口用于通知中心与会话内搜索，模拟器在窗口内
崩溃两次并重建 AVD）。代码级验证见上文各缺陷条目；全局搜索的空态、
防抖、最近搜索隔离已有单测/编译覆盖，仍需下一轮真机逐筛选确认。媒体
中心同样留待下一轮。

> 2026-12-14 说明：上面的「下一轮」指**人工按需推进**的后续批次，不是夜间自动循环；
> 原先驱动该循环的 automation 已由 owner 停用，勿再把它当成「到点自会有人做」。

### 设备侧新发现、边界外未修

| 问题 | 优先级 | 原因 |
| --- | --- | --- |
| 英文 UI 下好友申请通知标题仍是「好友申请」/「群邀请」 | P1 | 文案由 `ContactsViewModel` 回调原样写入；`ui/screen/contacts/**` 属其他 worker，边界外 |
| bot 位置消息气泡显示 `[Invalid location message]` | P3 | 位置气泡解析在 chatdetail 非搜索/媒体文件，属其他 worker；已留证据 `w13-13-tray-tap-chat.png` |

## 未修复 / 边界外

| 问题 | 影响 | 原因 |
| --- | --- | --- |
| 杀进程后收不到通知 | P1（Telegram 同等水平不达标） | 服务端 `FcmPushService` 是空壳（`isConfigured=false`），客户端没有 Firebase/常驻推送；需要服务端推送基础设施 |
| 前台收到别的会话消息没有系统通知 | P2 | `MessagingV2ArrivalPolicy` 在 `appInForeground=true` 时直接不尝试通知（`domain/messaging/**` 属 D2/D3 冻结范围） |
| 动态互动（Social）筛选永远为空 | P1 | `SocialNotificationService.showPostInteraction` 无生产调用；接线点在 `ui/screen/explore/**`（其他 worker 负责） |
| 好友申请/群邀请只在通讯录页存活时入中心 | P2 | 实时事件订阅在 `ContactsViewModel`；全局订阅需要改 `AppRuntime`/`AppMaodouchatApp` 或 contacts 模块 |
| 群邀请在中心里被标记为「好友申请」类型 | P3 | `ContactsViewModel` 回调统一写 `NotificationCenterType.FRIEND_REQUEST`，无 GROUP_INVITE 类型/筛选 |
| 通知中心没有 Mentions 筛选 | P2 | 消息通知聚合时没有 mention 标记，无法区分 @我；需要消息/通知模型扩展 |
| 全局搜索没有 Chats / Contacts / Music 筛选 | P2 | 现实现是消息全文索引；联系人搜索在通讯录页，音乐类型不存在。要做需产品定义 + 数据源 |
| 通知中心无下拉刷新 | P3 | 数据本地 Room，无远程拉取语义 |

## MD3 收敛

- 全局搜索筛选芯片：去掉强制 28dp，改 MD3 FilterChip 默认高度 + `FlowRow` 自动换行（`eb4b2729e`）。
- 会话内搜索范围/时间窗口芯片：自绘 pill 改 MD3 `FilterChip`（`bcd367b94`）。
- 通知中心：未读条数徽标改 `secondaryContainer`；左滑背景用 `errorContainer`；空态用 titleMedium/bodyMedium 层级（`fb0ad007a`、`b9174a6cf`、`225b945fc`）。
- 媒体中心：空态改 titleMedium + bodyMedium 两级文案（`aeb4099bb`）。

## 验证命令

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
./gradlew :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin --offline
./gradlew :app:testDebugUnitTest --offline
python3 scripts/check-string-parity.py      # zh=2608 en=2608（rebase 到 #2298 后）
python3 /tmp/md/check_caps.py .              # mismatches=0
```
