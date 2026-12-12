# AI 设置持久化、工具结果上限、会话搜索/归档 审计（R8）

审计范围：`app/src/main/java/com/maodouchat/ai/`、`ui/screen/ai/`、
`ui/screen/settings/` 的 AI 部分、`domain/messaging/` 的 Agent 协议层，
以及 `server/` 的 `client-prefs` 路由。结论按“已证实 / 缺功能 / 未改动”分开，
不把推断写成结论。

## 1. AI 设置存在哪，多设备是否同步

### 1.1 结论表

| 设置 | 存储位置 | 服务端 | 换设备可见 |
| --- | --- | --- | --- |
| 模型、Base URL、Key、温度、topP、maxTokens、上下文窗口、历史条数、超时 | Room `local_ai_providers`（按 `ownerUserId` 分行），旧版加密 prefs 仅作导入回退 | 无表、无路由 | 否 |
| “系统提示词” | **不存在该设置项**；Agent 的 system prompt 由代码生成，仅接受写作风格作为 `styleHint` | — | — |
| AI 开关、隐私授权、安全开关 | 本地加密 prefs，按账号隔离 | 无 | 否（有意为之） |
| 写作风格（启用/预设/自定义备注） | 本地 `ai_writing_style` prefs + 服务端 `client_prefs` 三列 | `GET/PUT /api/client-prefs` | **是** |
| AI 会话历史 | Room `agent_sessions`（按 `ownerUserId`），保留最近 12 条 | 无表、无路由 | 否 |

### 1.2 证据

- 模型端点是本地记录：`LocalAiProviderEntity` 的 `model` / `temperature` /
  `topP` / `contextWindowTokens` 等列（`app/src/main/java/com/maodouchat/data/local/entity/LocalAiProviderEntity.kt:26`、`:32`、`:33`、`:35`），
  读取入口 `LocalAiProviderCrud.activeProvider`（`app/src/main/java/com/maodouchat/ai/agent/LocalAiProviderCrud.kt:31`）。
  Key 存在 SQLCipher 库/`EncryptedSharedPreferences`（`app/src/main/java/com/maodouchat/ai/agent/LocalAiStorePrefs.kt:29`）。
- 服务端没有对应表或路由：
  `rg -n "agent_session|local_ai_provider|LocalAiProvider" server/src/main` 无命中。
- 服务端 `ClientPrefsDto` 只有写作风格三列，没有模型/温度/Key 字段
  （`server/src/main/kotlin/com/maodouchat/server/model/ChatModels.kt:48` 起，
  列定义在 `server/src/main/kotlin/com/maodouchat/server/db/IdentityTables.kt:123-125`）。
- 写作风格的双向同步：
  设备 A 写入走 `pushWritingStylePrefs`（`ui/screen/settings/SettingsAiPrivacyWritingStyleCluster.kt:46`）→
  `PUT /api/client-prefs`（`server/src/main/kotlin/com/maodouchat/server/plugins/ClientSyncPrefRoutes.kt:25`）；
  设备 B 冷启动 `ClientPrefsSync.apply` 写回本地（`app/src/main/java/com/maodouchat/util/ClientPrefsSync.kt:72`），
  进入 AI 设置页时 `refresh()` 再拉一次（`SettingsAiPrivacySyncCluster.kt:33`）。
- 会话历史：`agent_sessions` 按 `ownerUserId` 查询，只有 `replaceAllBlocking`
  整体替换与“清空某账号”语句，没有单条删除/搜索语句
  （`app/src/main/java/com/maodouchat/data/local/dao/AgentSessionDao.kt:12`、`:18`、`:22`）；
  保留上限 12 条（`domain/messaging/.../AgentSessionCodec.kt:12`）。

### 1.3 判断

- 模型/温度不同步是**产品缺口**，但不应把 API Key 一起上传服务器；
  若后续要做，只能同步非密钥字段（model/baseUrl/temperature/topP/maxTokens/
  contextWindow/historyLimit/timeout），Key 留在本机。
- “换设备后 AI 会话可见/可续”当前**不成立**：服务端没有会话表，设备 B 只能看到本机新会话。
- 写作风格是唯一已经多端一致的 AI 设置，冷启动与设置页刷新两条路径都会拉取。

### 1.4 顺带发现（未改，存疑）

`DefaultVersionedSettingsRepository.syncWithRemote` 把服务端快照的
`revision` 固定当成 `1`（`app/src/main/java/com/maodouchat/settings/repository/VersionedSettingsRepository.kt:217` 起），
而服务端并不存 revision。若本机 revision 已累加到 >1，远端更新会被
`PreferenceConflictPolicy` 判为“本地领先”并反向推回，覆盖另一台设备的修改。
当前 `updateRoamingPreferences` / `syncWithRemote` 在 `app/src/main` 除定义外无调用点
（`rg` 只命中接口与实现），属于**未接线路径**，本轮不修，避免扩大改动面。

## 2. 工具结果大小限制

已修（PR #2456）：模型侧 6,000 字符、UI 落库 500 字符的上限不变，但截断后
在最前面写入“原文 N 字符、仅保留前 M 字符”，模型和 80 字工具卡片都能看到；
切点不再劈开代理对。1MB / 10MB 用例在
`domain/messaging/src/test/kotlin/.../AgentToolResultClipTest.kt`。

## 3. AI 会话的搜索与归档：缺功能清单

以下能力**不存在**，本轮按要求只列缺口，不硬做：

1. **历史会话入口**：UI 只能 `newSession`（`MaodouAgentTopBar.kt:102`），
   没有会话列表/切换入口；`switchSession` 只在启动和新会话时被调用。
   旧会话仍在 Room 里，但用户无法回到旧会话。
2. **搜索历史会话**：DAO 没有按标题/内容查询的语句，`AgentSessionDao` 只有按 owner 全量查询。
3. **删除单条消息**：`MaodouAgentService.messages` 没有删除 API，消息列表每次整段重写。
4. **删除整个会话**：没有 `deleteSession`；`deleteForUserBlocking` 只服务于
   `replaceAllBlocking`（整表替换），不是用户可触发的删除。
5. **服务端一致性**：服务端没有 AI 会话存储，所以“删了之后服务端与本地是否一致”
   当前无对象可对；本地删了就是永久删了。

## 4. 本轮不做的原因

- 不改 `AgentSessionEngine.kt` / `MaodouAgentService.kt`：5 个未合 PR 正在改这两个文件。
- 不改 `server/` repository 与既有路由：新增 AI 会话同步表/路由超出本轮边界，
  且 Key 上云是安全回退。
- 会话历史 UI（列表/搜索/删除）需要新交互与双语文案，按任务约定作为缺功能列出，
  不与本轮两个缺陷修复混在一个 PR 里。
