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

## 8. 第 12 轮：门禁之外的缓存与派生读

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
