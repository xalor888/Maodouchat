# AI 数据边界审计（第 9 轮）

范围：本机 Agent 工具、会话画像/周报、模型凭证与日志。结论按「代码 + 测试」给出，未验证的项单独标注。

## 1. AI 能读到什么

工具目录共 53 个（调试面板可见），读类工具与实际数据如下。所有读工具都经
`AgentMessagingReadGates.requireReadableChat`（会话级）或列表级过滤（`blockedChatIds` / `secretPeerIds`）。

| 工具 | 读到的数据 | 门闩 |
| --- | --- | --- |
| `list_chats` | 会话标题、最后一条预览、置顶/免打扰/归档/未读 | 列表过滤密聊与未解锁 PIN |
| `get_chat` / `get_chat_history` | 单会话元数据 / 最近 N 条已解密消息 | `requireReadableChat` |
| `search_messages` | 本机消息索引命中的正文片段 | 命中后按 chatId 过滤密聊/PIN |
| `list_starred_messages` | 星标消息正文 | 同上 |
| `list_pinned_messages` | 置顶消息（服务端 pin API） | `requireReadableChat` |
| `list_drafts` / `get_draft` | 未发送草稿 | 列表过滤 + `requireReadableChat` |
| `list_local_tasks` / `list_notifications` | 本地待办、通知中心条目 | 按 chatId/callerId/mergeKey 过滤密聊与 PIN |
| `list_missed_calls` | 未接来电 | 按密聊对端 id 过滤 |
| `get_contacts` / `get_me` / `list_friends` / `search_users` / `list_blocked_users` | 本地联系人缓存与服务端好友关系 | 不含消息内容 |
| `list_posts` / `get_post` / `list_post_comments` | Explore 可见内容 | 服务端权限过滤 |

写类工具全部走一次性审批凭证（#2453），本轮未改动。

## 2. 密聊与 PIN 锁

三层：

1. 工具层 `AgentMessagingReadGates.requireReadableChat`：控制器缓存与数据库事实取并集，任一说是密聊就拒绝；PIN 会话未解锁拒绝。
2. 列表层 `blockedChatIds` / `secretPeerIds`：搜索、星标、草稿、待办、通知、未接来电逐条过滤。
3. 派生能力层 `AiConversationScopePolicy`（本轮新增）：会话画像与群周报在生成前直接拒绝密聊/未解锁 PIN，避免把摘要发到模型或落缓存。

测试：

- `app/src/test/java/com/maodouchat/ai/agent/AgentMessagingReadGatesTest.kt`：真实 Room + 真实控制器的接线测试，含「控制器缓存过期也拦得住」。
- `domain/.../AiConversationScopePolicyTest.kt` + `app/src/test/java/com/maodouchat/ai/AiConversationScopeTest.kt`：画像/周报对密聊返回空。
- 既有 `AgentSecretGatePolicyTest`、`ConversationPrivacyPolicyTest`：纯判定。

## 3. 凭证与日志

- 模型 baseUrl / apiKey / 额外请求头只存本机 `local_ai_providers`（Room + SQLCipher，口令在 EncryptedSharedPreferences/Keystore），不上传服务端；账号级同步只同步 model/temperature/topP/maxTokens/systemPrompt。
- 登录 token 存 `TokenManager` 的 EncryptedSharedPreferences；`Log.w` 只打印失败的 pref key 名，不打印值。
- AI 相关代码没有打印请求体/消息正文的日志；调试轨迹（请求体、响应、工具结果）只存进程内内存，#2464 已补「换账号即清空」。

## 4. 第 10 轮补审计：跨会话功能

按「搜索 / 导出 / 统计 / 推荐」逐项确认：

| 功能 | 读范围 | 门闩 |
| --- | --- | --- |
| 全局文本搜索 | 本机搜索索引 | 结果按 PIN 锁 ∪ 密聊过滤；密聊明文从不入索引 |
| AI 语义搜索 | 全局搜索候选片段 | 候选先过同一隐藏集合，再发给本机模型 |
| 会话导出 | 当前会话 | 密聊直接拒绝；PIN 会话需先解锁才能进入会话 |
| 会话画像 / 群周报 | 单会话消息 | #2468 已补 `AiConversationScopePolicy` |
| 智能归档建议 | **全部会话** | 本轮补：取消息前排除 PIN 锁与密聊 |
| 图片自动 OCR | 全库最新图片 | 密聊与未解锁 PIN 会话逐张跳过 |

归档建议是唯一漏项：它在会话列表入口自动跑，会逐会话读最近 4000 条消息判断
「收尾信号」，并把建议写进 AI 画像库；此前没有排除 PIN 锁会话。修复后先取
`chat_locks` 与 `SECRET` 会话集合，命中即跳过，不读正文也不落建议。回归测试
`AiArchiveScopeTest` 在修复前得到 `[c-locked, c-open]`，修复后只保留 `[c-open]`。

## 5. 本轮修复

- 画像 / 周报此前只在注释里写「密聊不参与」，`AiProfileBuild.build` 与 `AiWeeklyReportGeneration.generate` 实际没有门；已补 `AiConversationScopePolicy` 并在生成前拦截（回归测试先红后绿）。
- 读工具门闩此前只信控制器缓存（缓存未初始化且数据库读取异常时会 fail-open 成普通会话）；现在同时读库取并集。

## 6. 未验证 / 已知限制

- 跨设备 AI 设置同步：共享 `10.0.0.145:8080` 为旧构建，`/api/ai/settings` 404，只验了本机持久化；服务端路由有 `AiSettingsRouteTest`。
- 通知中心里「无 chatId、只有密聊对端昵称」的条目无法按 id 识别，仍依赖 mergeKey/deeplink 中带 chatId；未构造到这种数据。
- 工具层的密聊拒绝文案是英文常量（模型可读），未做本地化。
- 自动 OCR 读 `chat_locks` 失败时的 fail-open 已在第 11 轮改为 fail-closed（见下节）。

## 7. 第 11 轮：可取会话总闸

连续两轮各补一个漏洞（画像/周报、归档建议），说明问题在结构而不在单点。本轮把
「AI 能读哪些会话」收敛成一个对象：`AgentReadableScope`（:domain:messaging 纯判定）
由 `AgentReadableScopes.forUser()/forDatabase()`（app 侧唯一查库入口）装配。

判定规则：

- `SECRET` 会话一律不可读；
- `chat_locks` 里有行且当前会话未解锁 → 不可读；本次会话已解锁则放行；
- 事实查询抛异常（DAO 失败等）→ `degraded`，**全部不可读**（fail-closed）；
- 密聊对端 id 集合用于通知/未接来电这类「只有 callerId 没有 chatId」的条目。

全量对照表（本轮逐项核对，不是抽样）：

| AI 功能 | 读了什么 | 密聊门 | PIN 门 | 测试 |
| --- | --- | --- | --- | --- |
| `list_chats` | 会话表、最后一条预览 | 总闸 | 总闸 | `AgentReadableScopesTest` |
| `get_chat` / `get_chat_history` | 单会话元数据 / 最近消息 | 控制器+库 ∪ 总闸 | 同左 | `AgentMessagingReadGatesTest` |
| `search_messages` | 本机搜索命中 | 总闸 | 总闸 | `AgentReadableScopesTest` |
| `list_starred_messages` | 星标消息正文 | 总闸 | 总闸 | `AgentReadableScopesTest` |
| `list_pinned_messages` | 服务端置顶 | 单会话门闩 | 单会话门闩 | `AgentMessagingReadGatesTest` |
| `list_drafts` / `get_draft` | 未发送草稿 | 总闸 | 总闸 | `AgentReadableScopesTest` |
| `list_local_tasks` | 本地待办 | 总闸 | 总闸 | 总闸接线 |
| `list_notifications` | 通知中心条目 | 总闸 | 总闸（degraded 直接空） | 总闸接线 |
| `list_missed_calls` | 未接来电 | 对端 id 总闸 | 不适用（无 chatId） | 总闸接线 |
| 会话画像 | 单会话最近 800 条 | 总闸 | 总闸 | `AiConversationScopeTest` |
| 画像叙事摘要 | 单会话最近 200 条 | 总闸（兜底） | 总闸 | `AiConversationScopeTest` |
| 群周报 | 单会话本周消息 | 总闸（取数与缓存前） | 总闸 | `AiConversationScopeTest` |
| 智能归档建议 | **全部会话** × 4000 条 | 总闸 | 总闸 | `AiArchiveScopeTest` |
| 分类统计 | 单会话最近 2000 条 | 总闸 | 总闸 | 本轮补门 |
| 情绪回复 | 单会话最近 16 条 | 总闸 | 总闸 | 本轮补门 |
| 图片自动 OCR | 全库最新图片 | 总闸 | 总闸 | `ImageOcrScopeGateTest` |

源码门禁（`AiReadScopeGateTest`）两条：

1. `app/.../ai` 下只有 `AgentReadableScopes.kt` 允许出现 `listSecretChatIds(` /
   `listLockedChatIds(` / `getAllChatsDirect(`；
2. 任何出现 `getSearchableMessagesForChat(` 的 AI 文件必须同时引用 `AgentReadableScopes.`。

红→绿证据：接线前第 1 条报 6 个文件（ImageOcrScan、AiArchiveScoring、
AgentMessagingChatReads、AgentMessagingReadGates、AgentTaskDraftReads、
AgentMessagingMessageReads），第 2 条报 6 个文件（AiWeeklyReportGeneration、
AiChatClassificationStats、AiArchiveScoring、AiProfileBuild、AiProfileNarrative、
AiEmotionReply）；接线后两条全绿。

## 8. 第 12 轮：工具读审计与审批预览

### 工具读审计

每次**只读**工具执行后写一条 `agent_tool_audit`（主库 SQLCipher）：
`ownerUserId` / `toolName` / `chatId`（列表级工具可空）/ `resultCount` / `createdAt`。
不存消息正文；写工具与 `rewrite_text` 不记（审批卡已覆盖写入路径）。

查询入口 `AiToolAudit.recent(context)` / `AiToolAudit.forChat(context, chatId)`，
按当前登录账号隔离，最多保留每账号 500 条。审计只在本机，不上传服务端——
所以“管理员远程查用户读过什么”在架构上不存在，用户本人可随时在设备上查。

条数规则在 `AgentToolAuditPolicy`：逐行计数，`Error:` 行与既有「无结果」文案计 0。

### 写工具执行前预览

审批卡的 “要执行的操作” 来自 `AgentToolPreview`。本轮补齐三个此前缺预览、
只能退化成原始参数 JSON 的写工具：`update_group_announcement` /
`cancel_friend_request` / `remove_friend`。

`AgentToolPreviewCoverageTest` 遍历工具目录里所有 `WRITE` / `SEND` 工具，
缺可读预览即红——以后新增写工具不会静默绕过审批卡的可读说明。

执行后仍由工具状态条展示结果摘要（`AgentServiceMessagePolicy.toolResultStored`
截断到 500 字符，状态条展示前 80 字符）；本轮不做写操作撤销。

## 9. 第 15 轮：未读摘要（跨会话）

目标不是「更稳」，而是「真的有用」：用户打开 App 后一次点击就知道未读里什么重要。

| 项 | 实现 |
| --- | --- |
| 入口 | AI 页欢迎页主卡「总结未读」+ 顶栏更多菜单「总结未读」 |
| 读范围 | `AgentReadableScopes.snapshot`；密聊、未解锁 PIN 会话在取消息前排除 |
| 取数 | `AgentUnreadDigestReads`：只取收到的消息，跳过 AI 自己生成的文本 |
| 成本 | 单会话 30 条 / 总会话 20 个 / 总消息 120 条 / 12k 字符单次预算 |
| 超预算 | 截断并显式提示「只覆盖最近 X 条（共 Y 条未读）」，不静默丢数据 |
| 审计 | 每读一个会话落一条 `get_chat_history` 元数据（chatId + 条数），无正文 |
| 状态 | 加载 / 成功 / 无未读 / 只有媒体没有文本 / 失败+重试；读取范围不可用单独报错 |
| 跳转 | 成功态列出参与摘要的会话，点击关闭面板并跳到对应会话 |

失败语义：模型调用失败按既有 `AgentErrorPresentationPolicy` 分类显示本地化文案；
读范围事实取不到（`degraded`）时**不**显示「没有未读」，而是报「读取范围暂不可用」。

未做：第 15 轮的第二项「@我 / 问题 / 时间约定提取成可勾选清单」留到下一轮。
现有的 `ai_tasks` + `AiTasksScreen` 已具备清单与完成态，但把自然语言消息可靠地
提取成任务需要结构化输出与去重策略，本轮不冒险半做。

（第 16 轮已完成该项，并与未读摘要合并为「AI 收件箱」，见 §10。）

## 10. 第 16 轮：AI 收件箱（未读摘要 + 提取清单）

一个入口、两个页签，避免 AI 页出现「总结未读」「提取待办」两个并列入口。

| 项 | 实现 |
| --- | --- |
| 入口 | 欢迎页主卡与顶栏更多菜单都只开「AI 收件箱」；页签内切换摘要 / 提取 |
| 共享取数 | `AgentInboxReads`：摘要与提取都用 `AgentReadableScopes.snapshot`，密聊 / 未解锁 PIN 在取消息前排除 |
| 预算 | 同一份 12k 字符预算；提取清单把每行的编号与发送时间开销（24 字符/行）也计入，避免 `take(12k)` 从头部丢最新消息 |
| 提取协议 | 提示词给每行编号；模型只输出「类型 \t 编号 \t 时间原文」，会话 id / 发送者 / 正文都在本地按编号回查，不采信模型转述 |
| 类型 | `mention` / `question` / `commitment`；同一编号最多两条，去重后上限 40 项 |
| 时间 | `AgentTimeExpressionParser` 只解析能确定的口径（明天/后天、周几、月日、24 小时制、上午/下午）；「明天3点」这类没有时段的 1~6 点返回未解析，界面原样显示「明天3点」，不猜 |
| 勾选 | 只在本机内存里记录已处理（key = 类型 + 会话 + 正文 + 时间原文），不回写消息、不改未读、不写库 |
| 审计 | 两个页签都经共享取数，每读一个会话落一条 `get_chat_history`（chatId + 条数），正文不进入审计 |
| 状态 | 摘要与提取都有加载 / 空 / 只有媒体 / 失败+重试；加载中可取消（关闭面板同时取消在途任务） |
| 摘要打磨 | 成功态的会话行可点进对应会话；正文超过 220 字或 4 行默认折叠，可展开 / 收起 |

失败语义沿用第 15 轮：读范围不可用报「读取范围暂不可用」，不显示「没有未读」；
模型返回空 / 无法解析成行协议时报失败，不把「解析不出来」伪装成「没有事项」。

隐私：模型调用只携带本次取到的会话标题、发送者、正文与发送时间；不写日志、
不落会话、不写审计正文。

（第 17 轮把勾选状态改成按账号持久化，见 §11；进程内存不再是唯一来源。）

## 11. 第 17 轮：任务提醒链路与收件箱勾选持久化

### 11.1 AI 建的任务从不提醒（已修）

缺陷链：`AgentTaskWriteTools.createTask` 只写 `dueText` 原文，`dueAt` 恒为 null；
`AiTaskReminderSchedulePolicy.shouldSchedule` 要求 `dueAt != null`；
`AiTaskRepository.saveTasks` 与 6 小时对账在 dueAt 为 null 时都走取消分支。
于是任务列表能看到「明天下午3点」，WorkManager 里没有任何提醒。
另外 `createTask` 走 `aiTaskDao().upsertAll` 直写，不经 `AiTaskRepository.saveTasks`，
即使补上 dueAt 也要等下一次对账才会入队。

| 项 | 实现 |
| --- | --- |
| 解析 | 新增 domain 纯策略 `AgentTaskDueResolution.resolve(dueText, nowMillis, zoneId)`：复用 `AgentTimeExpressionParser`，参考时刻 = 调用当下，时区 = 系统默认，与 `AgentInboxExtractPolicy.assemble` 同口径 |
| 边界 | 空串 / 纯空白 / 「无」「没有」「none」「null」「-」「—」 / 解析不出 → null，`dueText` 原样保留；解析出 → 该时刻的 epoch millis |
| 落库 | `createTask` 写 `dueAt`，并通过 `AgentToolPorts.onTaskCreated` 立刻交给 `AiTaskReminderScheduler`（生产实现走 WorkManager，测试可注入断言），不再等对账 |
| 读侧 | `AgentTaskLinePolicy.taskLine` 追加 `dueResolved=<bool>`：模型读任务列表时能区分「有原文但提醒不会触发」与「已解析、会提醒」 |

群 AI 待办路径现状（本轮核实，未改）：`parseGroupAiTasks` 只从回答行里取标题
（`AiGroupTask(title = line.take(300))`），既不产出 `dueText` 也不产出 `dueAt`；
`ChatDetailAiResults.saveGroupAiTasks` 原样透传后落库两条都是 null，因此该路径的任务
同样不会提醒。要修得先让群助手回答解析出时间原文（改动面在回答解析与提示词，不在本轮范围）。

### 11.2 收件箱勾选跨进程丢失（已修）

`MaodouInboxExtract.handled` 原是 `mutableStateOf` 纯内存，杀进程后全部回到未处理。
新增 `MaodouInboxHandledStore`：SharedPreferences（`ai_inbox_handled`），只存提取项
生成的 key（已含 chatId 与正文摘要，不额外存消息明文），键按 userId 分区，
最多保留最新 500 条（与进程内上限一致）。`open()` 先 `restoreHandled`；
换号时删除上一账号整组 key；无登录态读取直接清空整份文件；
登出/换号清理挂在 `SecureSessionManager` 的账号本地数据清理段（`clearForUser`）。
不写库表、不动 Room 版本。

## 12. 第 18 轮：把「时间约定」接进待办与提醒

### 12.1 群 AI 待办路径（已补时间）

第 17 轮核实过：`parseGroupAiTasks` 只取标题，`dueText`/`dueAt` 恒为 null，
`saveGroupAiTasks` 落库的两列也是 null，因此群待办从不提醒。本轮把回答协议补成
「标题 \t 时间原文」：

| 项 | 实现 |
| --- | --- |
| 提示词 | 只改 tasks 模式：要求「只列待办，每行一条；有截止时间的在标题后用一个制表符附上消息里的时间原文，不要改写时间」；summary/decisions/timeline/risks/answer 逐字不变 |
| 解析 | `parseGroupAiTasks` 按**最后一个**制表符切分；标题去前后空白后截 300 字；时间原文截 120 字（与 `GroupAiTaskDrafts` 同上限，不套用标题截断） |
| 解析时间 | 时间原文走 `AgentTaskDueResolution.resolve`，不另写解析；解析不出时 `dueAt = null` 但 `dueText` 原样保留 |
| 落库 | `ChatDetailAiResults.saveGroupAiTasks` 的映射抽成 `groupAiTaskEntities`，保存按钮测试与生产走同一函数；`AiTaskRepository.saveTasks` 逐条 `scheduleTask` |
| 验证 | `GroupAiTasksPersistRoomTest`：真实 Room + WorkManager，落库实体 `dueAt != null`、`shouldSchedule` 为 true、作业 ENQUEUED |

### 12.2 收件箱「建待办」（新增）

提取清单每条（`InboxExtractItem` 已带 chatId / text / dueRaw / due）增加次级动作
「建待办」，成功后原地显示「已建待办」：

| 项 | 实现 |
| --- | --- |
| 字段 | chatId 原样；title = 已截 240 字的正文再截 300；dueText = dueRaw 截 120；dueAt 直接用 `item.due.dateTime` 换算 epoch millis，不二次解析 |
| 门禁 | 写前再走一次 `AgentMessagingReadGates.denySecretOrLockedChat`（提取后会话可能被锁/转密聊） |
| 落库 | `AiTaskRepository.saveTasks`，与 AI 工具同一条落库 + 调度路径（真实 Room 测试断言 ENQUEUED） |
| 状态 | `built`/`building` 为进程内状态，按提取项 key 去重，防连点重复建任务 |
| 未做 | 「查看待办」跳转：AI 收件箱回调只到会话跳转层，新增 AI tasks 路由需要穿透 3 层导航；本轮按任务允许的降级路径原地显示已建状态 |

### 12.3 提醒点击链路与权限降级

点击链路逐段核对，缺的两段补本机测试：

| 段 | 覆盖 |
| --- | --- |
| `ReminderNotificationService` 点击 intent | 抽出 `aiTaskTapIntent`（行为不变）；测试断言 `EXTRA_OPEN_AI_TASKS_CHAT_ID`、owner、taskId data URI |
| `NotificationIntentConsumer` → `NotificationTarget.AiTasks` | 本机 Robolectric 测试：extra → AiTasks(chatId/owner)，非法 chatId 不导航，消费后清 extra |
| `NavTargets.toDestination` → `AppLinkDestination.AiTasksChat` | 既有 `NavTargetsFuzzTest` 固定映射与 `ai_tasks/{chatId}` 路由 |
| `AppLinkRouter.sanitizeChatIdStrict` | 新增 `maodouchat:ai_tasks:<bad/chat#frag>` 与通知 extra 两条拒绝断言 |
| 通知权限被撤后的重排 | 既有 `AiTaskReminderNotifyRetryPolicy` 3 次 / 15 分钟；本轮补「第 3 次后停止重排」边界断言 |

未验证：真机/模拟器系统托盘点击与权限撤销后的系统通知展示未在本轮操作；
本报告只覆盖纯映射、Room/WorkManager 与本机 Intent 层。

## 13. 第 19 轮：查看待办跳转、建待办幂等与失败反馈

第 18 轮记的两处欠账（跳转降级、跨进程幂等）本轮补齐，并修掉一处静默失败。

### 13.1 「查看待办」跳转（补 §12.2 的降级项）

`Routes.AGENT` 与 `Routes.AI_TASKS` 注册在同一个 `NavHost` 里，`Routes.aiTasks(chatId)`
也早已存在——第 18 轮认为的「穿透 3 层导航」实际只有回调透传一条路径：

| 层 | 改动 |
| --- | --- |
| `MaodouAgentScreen` | 新增 `onOpenAiTasks: (String) -> Unit = {}`（默认空，预览/测试可直接调用） |
| `AgentContentPane` → `AiInboxPanel` → `InboxExtractSection` | 与 `onOpenChat` 完全同一路径透传 |
| `ExtractItemRow` | 「已建待办」状态下并排一个「查看待办」按钮，点击带 `item.chatId` |
| `SettingsDestinations` | `Routes.AGENT` 接 `navController.navigate(Routes.aiTasks(chatId))`（`launchSingleTop`） |
| 关闭面板 | 跳转前先 `MaodouAiInbox.close()`，否则返回时仍停在收件箱面板（与 `onOpenChat` 同款处理） |

### 13.2 建待办的跨进程幂等

「已建待办」`built` 只在进程内，进程一重建同一条提取项又显示「建待办」；此前 id 是
`ai_task_${UUID.randomUUID()}`，再点一次会落两行同内容任务、排两个提醒。

| 项 | 实现 |
| --- | --- |
| 主键 | `AgentInboxTaskIdPolicy.taskId(key)` = `ai_task_` + SHA-256(key) 前 16 个十六进制字符，放 `domain:messaging`（纯函数，可单独测） |
| 覆盖 | `AiTaskDao.upsertAll` 本来就是 `OnConflictStrategy.REPLACE`，同 key 覆盖成一行；提醒的唯一作业名按 taskId 派生，`ExistingWorkPolicy.REPLACE` 也只留一个 |
| 边界 | 空 key 返回 null（与 `buildTask` 的空 key 早退一致，不建）；超长 key 整串哈希不截断（截断会让前缀相同的两条撞成同一个 id） |
| 两类同句 | key 形如 `kind|chatId|正文|时间原文`，同一句话既是「问题」又是「约定」时得到两个 key、两条独立待办；`sourceQuery` 仍是 `inbox:<kind>`，这是预期，不做跨分类合并 |
| 反例 | 不同 key 必须不同 id；同一 key 两次必须同 id（`AgentInboxTaskIdPolicyTest` 钉住已知向量） |
| 已知取舍 | `REPLACE` 是整行覆盖：同一条提取项再点一次会把该行的 `isCompleted`/`remindedAt` 复位成实体默认值。这是「重新建这条待办」的语义，不会产生第二行、第二个提醒 |

### 13.3 建待办失败不再静默

门禁拒绝时 `persistTask` 返回 false，而 `buildTask` 忽略返回值：`building` 移除、
`built` 不加入，按钮恢复可点——用户点了没有任何反馈。本轮为两类失败各给一个可见状态：

| 失败 | 状态 | 文案 |
| --- | --- | --- |
| 密聊 / 未解锁 PIN（`AgentMessagingReadGates` 拒绝） | `BuildFailure.GATE_DENIED` | 「该会话是密聊或已锁定，未创建待办。」 |
| 落库或调度异常（`saveTasks` 抛出，`CancellationException` 照旧上抛） | `BuildFailure.WRITE_FAILED` | 「保存待办失败，请重试。」 |

`buildErrors` 是 `Map<item.key, BuildFailure>`（同一清单可多条同时失败），在该条目下方以
`labelMedium` + `colorScheme.error` 展示，按钮保持可点；`close()` / `retry()` / 进程内
复位时清空。门禁口径未改——拒绝是正确的，缺的只是反馈。

## 14. 第 20 轮：提醒生命周期（打开待办页不再取消未来提醒）

（第 19 轮已占用 §13 编号，本节顺延为 §14。）

### 14.1 四个概念的关系

| 概念 | 存放位置 | 生命周期 |
| --- | --- | --- |
| 托盘通知 | `NotificationManager`，`AI_TASK_TAG` + group `ai_tasks_{chatId}` | 提醒触发时由 `ReminderNotificationService.showAiTaskReminder` 弹出；用户打开待办页/会话、点通知、清空提醒时移除 |
| WorkManager 作业 | 唯一作业名 `AiTaskReminderWorkNaming.taskWorkName(taskId)` | `dueAt` 决定 initialDelay；成功后自然结束，失败按指数退避重试（15 分钟起） |
| `remindedAt` | `ai_tasks.remindedAt` | Worker 成功展示通知后写库；非空表示「这条已经发过」，以后不再排提醒 |
| 6h 对账 | `UNIQUE_PERIODIC_WORK` + 按需 `UNIQUE_RECONCILE_WORK` | 每 6 小时把 `isCompleted = 0 && dueAt != null && remindedAt == null` 的任务重新入队（`getPendingReminders`），冷启动 `ensureScheduled` 也会触发一次 |

队列筛选条件（`AiTaskReminderSchedulePolicy.shouldSchedule`）只放行
「未完成、未提醒、`dueAt != null`、提醒开关打开」四者同时成立的任务；任何一项不满足都会走
取消分支。因此 `remindedAt` 与 `isCompleted` 是任务「已经没有未来提醒」的两个终态。

### 14.2 打开待办页会取消未来提醒（已修）

缺陷链：`AiTasksScreen` 的 `LaunchedEffect(Unit)` 除了清托盘，还调用
`AiTaskReminderCleanup.cancelForChatAsync`；后者取 `getIdsByChatId(chatId)` 的**全部**任务 id
逐个 `cancelTask`，而 `cancelTask` 会 `WorkManager.cancelUniqueWork(taskWorkName)`——包括
`dueAt` 还在未来、`remindedAt == null`、从未发过提醒的任务。

影响面：用户只是打开「AI 待办」页看一眼（包括从提醒通知点进来），该会话所有未来提醒的
作业都被撤销；要等下一次 6 小时对账或下次冷启动才会重排，期间到点的提醒延迟最多 6 小时
甚至不响。

修法：

| 项 | 实现 |
| --- | --- |
| 托盘与作业分开 | `AiTaskReminderCleanup.cancelForChatAsync(context, chatId)` 先整会话清托盘，再只回收「已结算」任务的作业，两条路径不再共用一个全量 id 列表 |
| 已结算口径 | 新增 `AiTaskDao.getSettledIdsByChatId`：`remindedAt IS NOT NULL OR isCompleted = 1`。未提醒且未完成的任务（含已到期但还没成功发出的）不进集合 |
| 未到期任务 | 一律不取消：它们是用户的未来提醒。已到期但 `remindedAt == null` 的也保留——马上就会触发，失败由 Worker 自己的退避重排负责，不需要「看一眼列表」替它取消 |
| 打开页面 | `AiTasksScreen` 只调 `cancelForChatAsync` 这一条清理路径；页面本身不再直接取消任何作业 |
| 降级 | App 单例/仓库暂时不可用时 `daoProvider` 返回 null，跳过作业回收但仍清托盘，不抛 NPE |

守卫测试（`app/src/test/java/com/maodouchat/ai/AiTaskReminderCleanupTest.kt`）：

- `future reminder survives opening the tasks page`：`dueAt = now + 2h` 的任务，打开页面后仍 ENQUEUED（修复前此条红）；
- `already reminded task is cleaned up on opening the tasks page`：`remindedAt != null` → 作业取消、托盘清空；
- `completed task is cleaned up on opening the tasks page`：`isCompleted = true` → 作业取消、托盘清空；
- `port sequence is ids then cancel each then tray` / `missing repository degrades to tray cleanup without cancelling work` / `unavailable app instance does not throw and still clears the tray`：可注入端口断言调用序列与降级行为；
- `explicit setCompleted/delete/cancelAll still cancels the queued reminder`：显式取消路径行为不变。

### 14.3 显式取消路径（刻意保持不变）

| 路径 | 行为 |
| --- | --- |
| `AiTaskRepository.setCompleted(id, true)` | 写库后 `cancelTask`：取消作业 + 该条托盘；`setCompleted(id, false)` 重新按实体调度 |
| `AiTaskRepository.delete(id)` | 先 `cancelTask` 再删行 |
| `AiTaskRepository.deleteByChatId` / `deleteCompletedByChatId` | 逐 id `cancelTask` 后删行（后者只取消已完成项） |
| `AiTaskReminderScheduler.cancelAll` | 取消 `TAG_ALL`、周期对账、按需对账、全部托盘（设置页关闭提醒时使用） |

这些是「用户明确要求取消」的路径，和「打开页面看一眼」语义不同，本轮未改。

未验证：真机/模拟器系统托盘的实际消失动画与 WorkManager 在 Doze 下的触发时刻不在本轮覆盖；
本节只覆盖 Room + WorkManager 测试环境与代码路径。

## 15. 第 22 轮：审批生命周期

### 15.1 状态图（内存 → 落库 → 进程重建 → 过期 → 拒绝/批准）

```
引擎产出 NeedsApproval
        │  MaodouAgentApprovalPersistence.persist
        ▼
内存 pendingApproval ───────────────┐
        │                           │ 进程被杀 / 系统回收
        │ 用户点批准                 ▼
        │                    agent_pending_approvals 行
        │                    （ownerUserId + sessionId + id）
        │                           │
        │                           │ 重开 App / 切回该会话
        │                           ▼
        │                    TTL 未过期？──否──→ 删除行 + 审计 expired
        │                           │是
        │                           ▼
        │                    恢复展示（restoredFromDisk）
        │                           │
        │                           │ 原一次性凭证已随进程消失
        │                           ├── 批准 → 拒绝本次批准，提示重发
        │                           └── 拒绝 → 删除行 + 审计 rejected
        ▼
execute 该工具 → 删除行（审批已消费）
```

### 15.2 边界与约束

| 场景 | 行为 | 落库 |
| --- | --- | --- |
| 正常批准 | 走原 `approvePending` → `AgentToolHost.execute`；凭证语义不变 | 删除该行，不另写审批审计 |
| 正常拒绝 | 写一条 `agent_tool_audit`（`toolName` 为原工具名，`reason=rejected`），并回一条工具回执 | 删除该行 |
| 进程重建后批准 | **不允许**。恢复行标记 `restoredFromDisk`，批准按钮禁用并提示「请拒绝后重发」 | 保留行，等用户拒绝/过期 |
| 进程重建后拒绝 | 与正常拒绝同一路径 | 删除该行 + rejected 审计 |
| 超过 10 分钟 | 启动/切会话时 `purgeExpired` 删除并写 `reason=expired` | 删除该行 |
| 换账号/登出 | `MaodouAgentApprovalPersistence.clearForUser` 只删该账号的行，并清内存卡片 | 删除该账号所有行 |
| 删除 AI 会话 | `LocalAiSessionStorage.purgeSessionRows` 在同一事务里删该会话审批行 | 删除该会话所有行 |
| 参数 JSON 损坏 | 丢弃该行、不恢复、不崩溃 | 删除该行 |

### 15.3 为什么恢复后不能批准（凭证不复用）

本分支的引擎批准路径是 `runTurn(approvedCall = ...)`：审批凭证只存在于引擎进程内，
一旦进程结束就无法证明「这次批准确实来自当时那张卡」。如果恢复后允许直接重放旧的
`approvedCall`，等于把任意落库行变成一次免审批执行——这正是 #2453 要堵住的绕过。
因此恢复行只做两件事：展示（告诉用户上一轮被打断）与拒绝（清理并留审计）；
继续执行必须由用户明确重发请求，让引擎重新签发凭证。

### 15.4 数据敏感度

`agent_pending_approvals` 只存工具名、参数 JSON、AI 会话 id、创建/过期时间，
与 `agent_tool_audit` 同一口径；不存消息正文、不存模型回复、不上传服务端。
审批卡的 `preview` 在恢复时由工具名 + 参数重新生成，不从库读正文。

测试：`MaodouAgentApprovalRecoveryTest`（真实 Room 文件库 + 模拟进程重建）覆盖
恢复/拒绝/拒绝后审计/过期清理/并发拒绝/坏 JSON/会话级联/账号隔离；
`AppDatabaseMigrationTest.migrate44To45AddsPendingApprovalsAndAuditReason` 覆盖 v44→v45。

### 15.5 拒绝的两种来源与共同回执语义

拒绝有两个入口，但结算逻辑只有一份：

| 来源 | 入口 | 共同动作 |
| --- | --- | --- |
| 内存态（同一进程正常弹出） | `approvePending`/`rejectPending` 持有的 `PendingAgentApproval(restoredFromDisk=false)` | `settleRejected` → 删库行 + `reason=rejected` 审计 + 一条 `role="tool"`、`toolCallId == call.id` 的拒绝回执 |
| 恢复态（进程重建后读回） | `restorePendingApproval` 读回的 `PendingAgentApproval(restoredFromDisk=true)` | 同上；恢复行不允许批准，只允许拒绝 |

共同回执语义：无论卡片来自内存还是磁盘，拒绝后会话历史里都必须出现与该
`toolCall.id` 对应的工具结果，否则模型下一轮看到「这次调用没有任何结果」，
会再次尝试同一个写操作。审计的 `chatId` 列存的就是这个工具调用 id。

幂等边界：

- 同一 `toolCall.id` 被重复交付（重复点击、两个恢复入口先后读回同一行）只产生
  一条拒绝回执、一条 `rejected` 审计：`settleRejected` 先查会话里是否已有该 id 的
  工具回执，`recordRejected` 再按「该 id 是否已有 rejected 审计」判定是否写审计。
- 过期清理**不产生回执**：`purgeExpiredNotices` 只删行并写 `reason=expired`，不伪造工具结果。
- 参数 JSON 损坏的行直接丢弃，不产生任何回执或结算审计。

### 15.6 过期提示的一次性规则

恢复会话时 `purgeExpiredNotices` 会清掉过期行；只有过期时间落在最近 24 小时内
（`NOTICE_WINDOW_MS`）的行才会被记为「刚过期」，由服务层把
`expiredApprovalNotice` 置 true，底部栈显示一条本地化横幅
（`ai_approval_expired_notice`），说明「有一次工具审批已过期，请重新发起」。

一次性规则：

- 提示状态只在**首次读回**时置位；界面消费后调用
  `dismissExpiredApprovalNotice()` 清空，再次打开/切回同一会话不会重复弹。
- 行在返回提示前就被删除并写了 `expired` 审计，因此同一行不可能在后续恢复中
  再次触发提示；更早（超过 24 小时）的过期行只清理、不提示。
- 提示不进入会话消息、不发给模型；它只是本机的可见状态。

### 15.7 批准能力矩阵

| 卡片来源 | 批准 | 拒绝 | 原因 |
| --- | --- | --- | --- |
| 内存态（同一进程） | 允许 | 允许 | 原一次性审批凭证仍在引擎进程内；`approvePending` → `runTurn(approvedCall)` → `executeTool`，工具结果以同一 `toolCallId` 写回 `messages` |
| 恢复态（进程重建后） | **禁止** | 允许 | 审批凭证随进程消失；允许恢复行批准等于把任意落库行变成一次免审批执行（#2453 的绕过） |

验收：`MaodouAgentApprovalEndToEndTest` 用注入的假模型与假工具走
`pending → approvePending → executeTool → tool 回执 → IDLE`，证明非恢复路径的
批准真的执行工具、结果写回且带上 `toolCallId`；`MaodouAgentApprovalRecoveryTest`
证明恢复行批准被挡住、拒绝写回执与审计、过期只清理并提示一次。

## 11. 第 12 轮：门禁之外的缓存与派生读

第 11 轮门禁只盯「按会话查消息」，漏掉了**缓存/派生数据**这条旁路：会话后来被
加锁或转密聊，缓存里仍有旧画像、旧周报、旧分类统计；归档建议列表也会继续展示
锁住会话的理由。本轮把这些读路径也并进总闸，并扩了第三条源码门禁。

| 读路径 | 数据 | 修复 |
| --- | --- | --- |
| 画像缓存 `AiProfileCached.cached` | 本地画像统计/叙事 | 读库前先 `blocksChat`，密聊/PIN 未解锁返回 null |
| 周报缓存 `AiWeeklyReportCache.readCached/history` | 历史周报正文 | 同上，`AiWeeklyReport.history` 增加 database 参数 |
| 分类缓存 `AiChatClassificationStats.cached` | 会话类别统计 | 同上，`AiMessageClassifier.cached` 透传 database |
| 归档建议 `AiArchiveSuggestion.cached` | 跨会话归档建议 | 读出后按当前 scope 过滤；degraded 返回空 |

第三条源码门禁（`AiReadScopeGateTest.per-chat cache reads must pass through the
scope entry`）覆盖 `getProfile(` / `getChatClasses(` / `getWeeklyReport(` /
`listWeeklyReports(` / `listArchiveSuggestions(` / `getStarredMessages(` /
`getImageMessages(`：出现这些调用的 AI 文件必须引用 `AgentReadableScopes.`。

红→绿证据：只回退 `AiProfileCached.kt` 时门禁报 `AiProfileCached.kt`，行为测试
`AiCacheScopeTest` 的「锁住/密聊画像返回 null」「事实取不到全拒」两例同时红；
恢复后 8 例全绿。

### 服务端

服务端没有 AI 会话读取接口，也没有 MCP 端点：

- `/v1/mcp`、`/api/ai/settings|chat|read|history|audit|semantic-search|
  global-semantic-search|summary-sync|group-assistant` 全部 404；
- 聊天推理已下放到客户端自配模型，服务端 `AiGateway.classifyContent` 只被
  `ModerationEngine` 调用，`ModerationEngine.combine(` 的调用点只有三个动态/评论路由；
  聊天密文/明文不会进入服务端 AI。

回归门禁 `server/.../AiServerReadSurfaceGateTest`：路由 404 + 源码扫描
（服务端不得出现 `"/v1/mcp` / `"/api/ai/` 路由字面量；`ModerationEngine.combine(`
只允许三个动态/评论路由文件）。
