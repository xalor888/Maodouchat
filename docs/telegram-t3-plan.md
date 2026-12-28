# Telegram 表 3 未对齐功能落地拆解

> 基线：`origin/main` @ `be91ade2c`，分支 `docs/parity-t3-plan`。
> 本轮只做静态分析：未修改生产代码、未修改测试、未使用 Gradle 构建/测试、未使用模拟器/真机。
> 表 3 原文见 `docs/telegram-parity.md:118`，该文基线为 `84a371bb4`；本文按当前 main 重新核对了每一项。
>
> **2026-12-28 校正**：第 3–9 轮已落地规则文件夹、话题、频道发现/统计/多发布者与故事等客户端模型、界面和账号隔离偏好；第 11 轮接通文字 Stories 服务端持久化、同步、隐私、过期与实时刷新；第 12 轮接通群聊 Topics 元数据与权限同步；第 13 轮将频道 OWNER/ADMIN 多发布者权限落到服务端 V2 消息与附件上传；第 14 轮补齐话题内直发、V2 原子归属、跨设备刷新与转发隔离；第 15 轮补齐话题级未读/已读水位、未读 UI 与用户隔离的跨设备同步（迁移 v25）；第 16 轮补齐图片 Stories 的选图/上传/存储/隐私鉴权/清理/查看（迁移 v26）；第 17 轮补齐 Story 查看者列表、表情回应/撤回与跨设备刷新（迁移 v27）；第 18 轮把 `ChatFolderRule` 动态规则接入 `chat_folders` 跨设备同步与三路合并（迁移 v28）；第 19 轮补齐频道署名偏好 per-user/per-channel 云同步、离线优先与 v29 迁移；第 20/21 轮补齐频道统计服务端权威聚合、话题感知通知与点击深链定位、语音 Stories（v30）；第 22 轮补齐公开频道目录治理与匿名网页预览、视频 Stories（复用既有媒体列）、`MaodouchatApp`/主题编辑器/故事网络等轻量化。下表将“本地原型”与“端到端完成”分开记账。

## 读法与优先级口径

- **当前代码现状**只写仓库里真实存在的文件与行号；找不到实现时写“未实现”，不拿计划中的文件名冒充现状。
- **工作量**按单人或单 bot 一个 PR 的粒度估算：`S` ≤ 1 天，`M` 2–4 天，`L` ≥ 1 周。
- **风险**分四类：数据库迁移、传输协议/加密元数据、外部服务/合规、设备验收。
- **优先级**：
  - `P0`：改动面小、无协议/迁移、能立即提升 Telegram 对标度。
  - `P1`：需要跨 UI/domain 或存在前置项，但边界清楚、可独立排期。
  - `P2`：新子系统、需产品决策，或功能已存在只需验收。
- 标 **需实测确认** 的地方，表示静态代码无法证明行为或 Telegram 侧取值尚未复核，不能当成结论。

## 总表

| # | 能力 | 当前状态 | 工作量 | 主要风险 | 依赖 | 优先级 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | 滑动动作全局配置 | 已实现（`ChatListSwipePreferences` 账号隔离左滑动作 + 通用设置入口） | M | 手势回归；设备验收 | 无 | P0 |
| 2 | 聊天列表三行模式 | 已实现（`ChatListLayoutPolicy` 两行 70dp / 三行 76dp；`ChatListLayoutPreferences` + 设置入口） | M | 列表密度/滚动；设备验收 | 可与 1 共用设置入口 | P0 |
| 3 | 长按会话的「文件夹」动作 | 已有动作与手动/规则文件夹；规则模型、编辑框、账号隔离离线缓存、`chat_folders` 跨设备同步、冲突标记与客户端三路合并已实现（迁移 v28） | M | 旧客户端/多端并发回归 | 无 | P2 |
| 4 | 消息「在主题中查看」 | 群聊话题 CRUD、消息归属、角色/禁言/关闭权限、迁移 v24/v25、跨设备/实时同步、话题内直发与话题级未读/已读水位已实现（V2 `topicId` 原子归属，不改 E2EE 信封），非群聊保留本地模式；话题感知通知标题与点击定位到具体话题/消息已实现，逐消息回执未实现 | M | 设备验收、E2EE 线格式 | 4 | P2 |
| 5 | 消息「查看回复 / 讨论串」 | 已实现（`ChatDetailThreadView` / `ChatDetailViewModelReplyThread`；长按面板「查看回复」） | L | DB 迁移、E2EE 元数据、设备验收 | 无（4/18 的前置） | P1 |
| 6 | 消息「翻译」内置 | 已实现（`MessageActionOrderPolicy` 固定槽位 `TRANSLATE`；AI 翻译） | S（只调位次）/ M（去掉 AI 依赖） | AI 同意、密聊、设备验收 | 8 | P1 |
| 7 | 消息「举报」 | 已有；已在管理组尾部，接近 TG 尾序 | S | 面板顺序回归 | 8 | P1 |
| 8 | 面板项副标题 | 已实现（`MessageActionSheetItem` 支持 subtitle；查看回复行显示回复数） | M | 面板高度/滚动/无障碍 | 无（6/7 的前置） | P1 |
| 9 | 消息已读详情（谁看过） | 已实现 | S（验收） | 设备验收 | 无 | P2 |
| 10 | 表情回应（消息级 reaction） | 已实现 | S（验收） | 设备验收 | 无 | P2 |
| 11 | 消息撤回时限提示 | 已实现 | S（验收） | 设备验收；撤回窗口本身另需对照 | 无 | P2 |
| 12 | 付费 / Stars | 未实现，无支付/钱包/订阅模型 | L | 支付合规、DB、协议 | 产品决策 + 支付渠道 | P2 |
| 13 | 频道 / 广播 | 频道设置、公开查找、统计页、多发布者 UI 已实现；服务端 V2 消息与附件上传已统一允许 OWNER/ADMIN 发布、普通订阅者只读；频道署名偏好已完成 per-user/per-channel 跨设备同步（迁移 v29 + 用户事件 + 离线队列）；频道统计已完成服务端权威聚合（`/api/channels/{chatId}/stats` 按时区聚合，不读密文/正文/评论）；公开频道目录完成 PUBLIC/HIDDEN/BANNED 治理、停权/封禁/注销联动、`/api/public/channels`、`/ch/{username}` 与 `/channels` 匿名轻量 HTML、缓存/ETag/CSP/限流 | M | 频道治理、设备验收 | >5000 订阅广播扩展 | P1 |
| 14 | 贴纸商店 / 贴纸包管理 | 已实现客户端商店：`StickerStorePolicy` + `StickerPackStoreContent`（内置/商店两标签、搜索/筛选/已下载徽标/缓存概况/清缓存/补全/移除）；服务端仍为静态 manifest | M | 服务端元数据、资产审核 | 商店产品定义 | P2 |
| 15 | Telegram Passport | 未实现，无 KYC/证件模型 | L | 合规、隐私、外部 KYC | 产品决策 | P2 |
| 16 | 故事（Stories） | 文字、图片、语音与视频故事端到端已实现：服务端表/API/迁移 v23/v26/v27/v30、图片重编码、M4A 语音、MP4 视频流式上传/轨校验/8MB/30s/4K 边界、实时隐私鉴权/配额与清理、查看者列表与表情回应、跨设备同步、离线缓存；举报、管理员删除/作者限制与审计已落地 | M（自动化审核与真机验收剩余） | 媒体生命周期、内容治理 | 自动审核、真机验收 | P2 |
| 17 | 消息搜索面板 | 已实现，且是会话内 panel，不是独立搜索页 | S（验收） | 设备验收 | 无 | P2 |
| 18 | 消息线程回复计数徽章 | 已实现（`UnifiedBubbleChrome` 的 `ReplyCountBadge`；`state.replyCounts` → `replyCount`） | M | E2EE 下计数口径 | 5 | P1 |

## A. 会话列表

### 1. 滑动动作全局配置

**当前代码现状**：

- `SwipeableChatItem` 是固定动作集：右滑只露出「置顶 + 已读」，左滑只露出「免打扰 + 归档 + 删除」，见 `app/src/main/java/com/maodouchat/ui/component/SwipeableChatItem.kt:79`、`:84`、`:236`、`:245`、`:254`、`:274`、`:283`。
- 动作回调由调用点逐个写死；没有“动作配置”参数，见 `app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListContent.kt:356`。
- 通用设置页涵盖主题、壁纸、字体、语言、链接预览、未读优先、回车发送、媒体自动下载、清缓存等行，没有滑动动作入口，见 `app/src/main/java/com/maodouchat/ui/screen/settings/SettingsGeneral.kt:184`、`:197`、`:201`、`:205`、`:212`。
- 偏好模型 `MultiDevicePreferences` / `PreferencesPatch` 没有 swipe 字段，见 `core/model/src/main/kotlin/com/maodouchat/core/model/PreferencesModels.kt:25`、`:65`；同步 DTO 同样没有，见 `core/model/src/main/kotlin/com/maodouchat/core/model/AuthApiModels.kt:213`、`:232`。
- 滑动释放阈值已经按 TG 的行宽 45% / 3500 px/s 对齐（`SwipeableChatItem.kt:71`），本项只差“动作可配置”，不是阈值问题。

**改动面**：

- UI：`SwipeableChatItem.kt` 改成接收动作列表/动作枚举；`ChatListContent.kt` 从配置生成回调；`SettingsGeneral.kt` 增加“聊天列表 → 左滑动作”入口与选择对话框。
- domain：新增 `SwipeAction`（置顶/已读/归档/免打扰/删除/文件夹等）与 `SwipeActionPolicy`，建议放 `domain/conversation`，负责动作集合、默认值、去重与非法组合校验。
- server：若只做本机配置则不动服务端；若要跨设备同步，才需要给 `ClientPrefsDto` / `ClientPrefsUpdateRequest` 和 `MultiDevicePreferences` 加字段，并补服务端 `client_prefs` 列迁移。建议先做本地配置，避免把纯 UI 偏好升级成协议改动。

**工作量与风险**：

- `M`。主要成本在配置 UI、动作枚举到现有回调的映射、以及手势/无障碍回归。
- 风险：手势阈值不能回退；配置切换后已展开的滑动行要立即收敛；需要真机验收左右滑与长按不冲突。

**依赖**：

- 无。可与第 2 项共用“聊天列表行为”设置分组，但建议分开提交，避免一个 PR 同时改手势和行布局。

**建议优先级**：

- `P0`。纯 UI + 本地偏好，无数据库/协议迁移，投入产出比最高。

### 2. 聊天列表三行模式

**当前代码现状**：

- 当前 `ChatListItem` 的结构是“标题 1 行 + 副标题最多 2 行”，没有 `threeLine` / `useThreeLinesLayout` 配置，见 `app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListComponents.kt:125`、`:164`、`:221`。
- 行高由字体行高和内边距推导，没有固定 70dp/76dp 行高约束；标题/副标题字号与行高见 `app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListTypography.kt:16`、`:19`、`:22`。
- `ChatListUiState` 没有布局模式字段，见 `app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListUiStateModels.kt:11`；通用设置页同样没有三行模式开关（`SettingsGeneral.kt:184`–`:216`）。
- 设计 token 里可复用的行高只有设置页的 `listRowMinHeight = 50.dp`，见 `app/src/main/java/com/maodouchat/ui/theme/MaodouDesign.kt:150`–`:151`，没有会话列表行高 token。
- 当前“副标题两行”不等于 TG 的三行布局；三行行高 76dp 见表 1（`docs/telegram-parity.md:23`），但三行模式的文本分配与切换条件 **需实测确认**。

**改动面**：

- UI：`ChatListItem` 增加布局变体（两行/三行），三行模式按固定行高与三行文本分配渲染；`ChatListContent.kt` 把布局模式传进行项；`SettingsGeneral.kt` 增加开关。
- domain：新增 `ChatListLayout` 枚举与 `ChatListLayoutPolicy`（默认两行、三行模式的预览行数/行高/是否省略）。
- server：本机偏好即可，不动服务端；若要跨设备同步，再扩 `PreferencesModels` 与 `ClientPrefsDto`。

**工作量与风险**：

- `M`。主要是布局变体、设置入口和列表滚动/末项留白回归。
- 风险：三行模式会改变列表密度、FAB 遮挡与滚动位置；必须真机验收长列表、字体放大、窄屏/横屏。三行模式的文本分配与切换条件 **需实测确认**（行高 76dp 见表 1）。

**依赖**：

- 与第 1 项共用“聊天列表行为”设置分组；没有强依赖，可先做第 1 项再做本项。

**建议优先级**：

- `P0`。UI/本地偏好，无迁移；是表 3 里最容易形成可见差异的一项。

### 3. 长按会话的「文件夹」动作

**2026-12-28 校正**：在原有手动单归属文件夹之外，已有 `ChatFolderRule` / `ChatFolderRulePolicy` / `ChatFolderRuleJsonPolicy`、`ChatFolderRuleDialog` 与 `ChatFolderRulePreferences`；第 18 轮补齐 `ChatFolderRuleSyncPolicy`、`ChatFolderDto.rule/ruleUpdatedAt/baseRuleUpdatedAt/ruleConflict` 与迁移 v28，把规则随 `GET/PUT /api/chat-folders` 跨设备同步，支持乐观基准校验、`SECRET` 会话过滤、旧客户端保留、墓碑与字段级三路合并。手动单归属语义保持不变，规则作为独立的云端动态过滤层。

**原基线观察（以下旧结论由上方 2026-12-28 校正覆盖）**：

- 长按菜单已经有“文件夹管理”项，点击后进入移动会话的文件夹弹层，见 `app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListScreenDialogs.kt:160`。
- 弹层列出“显示全部”与全部自定义文件夹，点击调用 `moveChatToFolder(chat.id, folder.id)`，见 `app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListFolderDialogs.kt:258`、`:264`、`:266`。
- 文件夹模型与控制器存在：`ChatFolder`、`ChatFolderPolicy`、`ChatFolderController`，见 `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatFolderPolicy.kt:5`、`domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatFolderController.kt:169`。
- 当前移动语义是“单归属”：`moveChatToFolder` 先从所有文件夹移除，再加入目标文件夹，见 `ChatFolderPolicy.kt:119`–`:134`。这不是 Telegram chat folder 的规则过滤器/多归属语义。
- 服务端已有云同步接口与表：`GET/PUT /api/chat-folders` 见 `server/src/main/kotlin/com/maodouchat/server/plugins/ClientSyncFolderRoutes.kt:21`、`:26`；表 `chat_folders` 见 `server/src/main/kotlin/com/maodouchat/server/db/ChatFeatureTables.kt:29`。

**改动面**：

- UI：动作本身已存在。若只做验收，补“当前所在文件夹”勾选状态与更准确的入口文案即可；若做 TG 规则过滤器，则需要新的文件夹编辑页（包含/排除规则、多文件夹归属）。
- domain：`ChatFolderPolicy` 从“手动列表 + 单归属”升级为规则模型需要新增 include/exclude/类型/关键词等策略；这会改变 `moveChatToFolder` 的语义。
- server：现有 `chat_folders` 只存 `chat_ids_json`，要存规则需新增 JSON/列或新表，并做迁移；同时要处理旧客户端兼容。

**工作量与风险**：

- `S`（仅验收现有动作与文案）/ `M`（升级为 TG 规则文件夹）。
- 风险：现有云同步是全量 PUT，升级模型要避免旧客户端把新规则覆盖掉；需要迁移与双读兼容。

**依赖**：

- 无。现有文件夹云同步可继续复用。

**建议优先级**：

- `P2`。表 3 已注明动作存在；真正要做的是文件夹语义升级，属于中大型改造。

## B. 聊天详情

### 4. 消息「在主题中查看」

**2026-12-28 校正**：群聊话题已补齐服务端 `chat_topics` / `chat_topic_messages`（迁移 v24）、API、角色/禁言/关闭权限、实时刷新与客户端同步，`ChatTopicPreferences` 继续作为离线缓存；`DIRECT`/`CHANNEL`/`SECRET` 保留本地模式。服务端只校验 `messaging_v2_messages` 元数据，不读取正文或信封。第 14 轮已补齐话题视图内直发与 `MessageMeta.topicId` 本地投影：V2 发送请求可选 `topicId`，与消息落库同一事务写入归属并刷新快照、非重放成功广播 `CHAT_TOPICS_CHANGED`，转发会剥离 `topicId`；E2EE 正文与每设备信封线格式不变。第 15 轮加入 `chat_topic_read_states`（迁移 v25）与单话题/全部已读 API，按 `(server_timestamp, message_id)` 单调合并水位，未读计数与首条未读仅从消息传输元数据推导；`CHAT_TOPIC_READ_CHANGED` 只推给操作者本人多端，客户端补齐未读筛选、全部已读、未读分隔线、首条定位与顶栏角标。第 21 轮补齐话题感知通知标题与点击深链：通知与通知中心携带清洗后的 `topicId`，冷启动/复用导航等待本地与一次同步后打开具体话题、定位并高亮目标消息，失效/同步失败回退主会话。逐消息已读回执与真机验收仍属后续项。

**原基线观察（以下旧结论由上方 2026-12-28 校正覆盖）**：

- 消息元数据里与归属/回复树相关的字段只有 `replyToId`，没有 `topicId` / `threadId` / `forumTopicId`，见 `core/model/src/main/kotlin/com/maodouchat/core/model/MessageModels.kt:23`、`:25`。
- `Chat` 没有 topic/forum 字段；现有类型/群标记只有 `chatType` / `isGroup` / `isChannel`，见 `core/model/src/main/kotlin/com/maodouchat/core/model/Chat.kt:7`、`:15`、`:32`。
- 长按操作面板没有“在主题中查看”，只有表情、选择、回复、复制、AI、管理组，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailMessageActionsSheet.kt:83`、`:89`、`:96`、`:105`、`:119`、`:131`。
- 会话顶栏溢出菜单包含提醒、通话记录、聊天锁、收藏、媒体、搜索、跳日期、清空历史等，没有“话题”入口，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTopBar.kt:240`–`:326`。
- 仓库内没有 group topic / forum 的路由、表或 UI；本项 **未实现**。

**改动面**：

- UI：群详情增加“话题列表/话题头”；聊天详情增加话题上下文、话题内发送与“在主题中查看”跳转。
- domain：新增 `ChatTopic` / `TopicPolicy`，消息元数据增加 `topicId` 或 `threadRootId`；需要定义话题内排序、未读、静音、置顶与跨话题引用。
- server：需要 `group_topics` 表（chat_id、topic_id、标题、图标、排序、置顶、创建者等）与 CRUD/路由；消息侧需要能让服务端按话题路由/分页的明文元数据。E2EE 正文不能给服务端做话题聚合。

**工作量与风险**：

- `L`。DB 迁移 + 协议元数据 + 群详情/聊天详情两套 UI，且要兼容现有群聊。
- 风险：这是新的消息组织模型，容易把“引用回复”和“话题”混在一起；必须先定清楚 topic 与 thread 的关系。设备验收不可省。

**依赖**：

- 依赖第 5 项先定义 thread/root 模型；本项可在其上加 topic 分组，避免做两套消息树。

**建议优先级**：

- `P2`。大型功能，且必须先做第 5 项；不建议和表 3 的 UI 快赢项同批。

### 5. 消息「查看回复 / 查看讨论串」

**当前代码现状**：

- 当前只有单层“引用回复”：`MessageMeta.replyToId` 表示被回复的消息 id（`core/model/src/main/kotlin/com/maodouchat/core/model/MessageModels.kt:25`）。
- 气泡会渲染引用预览，点击引用预览会 `jumpToMessage(replyTo)`，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTimelineItems.kt:191`、`:202`、`:253`–`:256`。
- 长按面板的“回复”只是设置 `replyTarget`，没有“查看回复/进入讨论串”入口，见 `ChatDetailMessageActionsSheet.kt:96`–`:104`。
- 仓库内没有 `threadId` / `rootMessageId` / `replyCount` 字段，也没有讨论串列表/面板；本项 **未实现**。

**改动面**：

- UI：消息行增加“查看 N 条回复/进入讨论串”入口；新增讨论串面板或独立页；讨论串内复用消息气泡、输入栏和已读/回应能力。
- domain：新增 `MessageThread` / `ThreadPolicy`，定义根消息、回复计数、成员可见性、已读水位与排序；`MessageMeta` 增加 `threadRootId`（或独立 thread 表）。
- server：需要能让群成员共享 thread 结构的明文元数据/索引；正文仍是 E2EE 密文，服务端不能统计明文回复。若只用本地 Room 统计，则跨设备计数会不一致，必须明确口径。

**工作量与风险**：

- `L`。这是表 3 里最基础也最容易被低估的一项：它同时是第 4、18 项的前置。
- 风险：DB 迁移、协议元数据、E2EE 下计数一致性、讨论串内未读/通知去重；需要设备验收。

**依赖**：

- 无前置；第 4、18 项依赖本项。

**建议优先级**：

- `P1`。先定义 thread 模型，再让话题和回复计数复用，避免后面返工。

### 6. 消息「翻译」内置

**当前代码现状**：

- 翻译入口在 AI 动作组内，而不是长按菜单的固定位次：`ChatDetailMessageActionsSheet.kt:119` 调 `ChatDetailMessageAiActions`，翻译按钮在该文件 `:49`–`:68`。
- 翻译入口只对 `TEXT` / `MARKDOWN` / `SYSTEM` 且 AI 上下文动作包含 `TRANSLATE` 时出现；密聊、AI 关闭或 `chatAiSurfacesVisible == false` 时不展示，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailMessageAiActions.kt:31`–`:40`、`:49`–`:52`。
- 实际翻译走用户配置的 AI Provider（`LocalAiGateway.translate(...)` 门面），见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailAiGeneration.kt:263`–`:267`；密聊直接拒绝（`:219`–`:223`），AI master 关闭直接报错（`:224`–`:227`）。
- 另有一处静态不一致：`MessageAiActionPolicy` 对 `SYSTEM` 也返回 `TRANSLATE`（`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/MessageAiActionPolicy.kt:12`–`:13`），但 `translateTextMessage` 只查找 `TEXT`/`MARKDOWN`（`ChatDetailAiGeneration.kt:235`）；若系统消息可长按打开面板，会得到 `CONTEXT_MISSING`。该组合是否在设备上可达需实测确认。
- 翻译结果写回 `MessageMeta.translations`，见 `core/model/src/main/kotlin/com/maodouchat/core/model/MessageModels.kt:30`。
- 因此当前是“AI 翻译入口”，不是 Telegram 那种不依赖用户配置的内置翻译；位次和可用性都未对齐。

**改动面**：

- UI：把“翻译”从 AI 组提到长按面板固定位次；AI 不可用时是否仍展示、是否需要“配置 AI”引导，需要产品定义。
- domain：新增 `MessageActionOrderPolicy`（固定顺序）和翻译的可用性策略；如果保留本机 AI，翻译仍属于 AI 能力，不应伪装成无条件可用。
- server：当前没有服务端翻译接口；若要做到不依赖用户 AI 配置，需要接入服务端/第三方翻译服务，并补隐私同意、配额与审计。

**工作量与风险**：

- `S`（只调位次）/ `M`（去 AI 依赖，接服务端翻译）。
- 风险：消息正文送第三方翻译的隐私风险；密聊必须继续拒绝；AI 关闭/无模型时的降级体验要明确。

**依赖**：

- 依赖第 8 项的统一动作行组件；若只做位次，可独立于第 8 项先改顺序。

**建议优先级**：

- `P1`。先做位次对齐，是否接服务端翻译另立产品决策。

### 7. 消息「举报」

**当前代码现状**：

- 举报动作已经存在，且在管理组末尾：撤回 → 举报 → 删除，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailMessageManageActions.kt:129`、`:140`、`:149`。
- 举报入口受 `MessageActionAvailabilityPolicy.canReport(isOwn, message.type)` 限制，见 `ChatDetailMessageManageActions.kt:140`；点击后打开举报对话框，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailMessageToolDialogs.kt:36`–`:42`。
- 服务端已有 `POST /api/reports` 与频率限制，见 `server/src/main/kotlin/com/maodouchat/server/plugins/ReportUserReportRoutes.kt:21`–`:36`；客户端请求见 `app/src/main/java/com/maodouchat/network/api/ApiAdminEndpoints.kt:27`–`:41`。
- 当前与 TG 的差异主要是整个面板的顺序（复制/AI 组插在回复与举报之间），不是“举报缺失”。

**改动面**：

- UI：把举报放到统一动作顺序里的固定位置；不改变举报对话框和服务端接口。
- domain：由 `MessageActionOrderPolicy` 统一决定顺序；`canReport` 规则保留。
- server：无。

**工作量与风险**：

- `S`。纯顺序与面板布局调整。
- 风险：举报是破坏性动作，顺序调整不能改变确认/取消行为；需要设备验收。

**依赖**：

- 依赖第 8 项（统一动作行/顺序策略）。

**建议优先级**：

- `P1`。与第 6、8 项同一批做，避免单独改一次面板。

### 8. 面板项副标题

**当前代码现状**：

- 消息操作面板的每一项都是 `TextButton` + 单个 `Text`，没有副标题参数；见 `ChatDetailMessageActionsSheet.kt:89`–`:148`。
- 复制组同样全部是单行 `TextButton`，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailMessageCopyActions.kt:45`、`:62`、`:78`、`:102`、`:143`、`:160`、`:172`。
- AI 组和管理组也都是单行 `Text`，见 `ChatDetailMessageAiActions.kt:51`–`:68`、`ChatDetailMessageManageActions.kt:40`–`:155`。
- 面板整体是 `Column + verticalScroll`，最大高度 640dp，见 `ChatDetailMessageActionsSheet.kt:67`–`:74`；没有可复用的“标题 + 副标题 + 48dp 最小高”动作行。

**改动面**：

- UI：新增共享 `MessageActionRow`（title、subtitle、leading icon、destructive、enabled、48dp 最小高），替换操作面板四个组件里的 `TextButton`；保留现有 lambda 回调，不改业务动作。
- domain：可新增 `MessageActionSpec` / `MessageActionSubtitle` 的纯数据模型，统一由策略生成；副标题文案放 app 字符串资源。
- server：无。

**工作量与风险**：

- `M`。动作行数量多，要保证点击区域、破坏色、禁用态、无障碍朗读和滚动位置都不回退。
- 风险：面板高度与滚动；13sp 副标题在小屏/大字体下可能挤压主标题；需要设备验收。

**依赖**：

- 无前置；第 6、7 项依赖本项。

**建议优先级**：

- `P1`。它本身是表 3 的缺项，也是 6/7 的前置，建议作为面板重构的第一笔。

### 9. 消息已读详情（谁看过）

**当前代码现状**：

- 已实现：管理组在 `ReadReceiptPolicy.canViewReceipts(...)` 通过时展示“已读详情”，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailMessageManageActions.kt:96`–`:111`。
- 已读详情面板包含已读/未读人数、进度条、成员搜索、头像与已读时间，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailReadReceiptsSheet.kt:81`、`:109`、`:120`、`:155`、`:162`、`:192`、`:219`。
- 已读回执走 Messaging v2 事件，不是明文 REST 表：`readReceiptEvent(...)` 见 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/OutboxReceiptEvents.kt:15`–`:20`。
- 表 3 已标注“有”；当前实现与表 3 一致，不需要新建能力。

**改动面**：

- UI：无功能改动；如要做视觉对齐，仅调整面板字号/行高。
- domain：无；`ReadReceiptPolicy` 已存在。
- server：无；回执已在 v2 事件链路中。

**工作量与风险**：

- `S`（验收）。风险仅在设备上确认群聊权限、空回执、搜索和无障碍。

**依赖**：

- 无。

**建议优先级**：

- `P2`。已实现，纳入验收清单即可。

### 10. 表情回应（消息级 reaction）

**当前代码现状**：

- 已实现：消息操作面板顶部有 `ReactionPickerRow`，见 `ChatDetailMessageActionsSheet.kt:83`–`:88`。
- 消息模型有 `MessageReaction`，见 `core/model/src/main/kotlin/com/maodouchat/core/model/MessageModels.kt:65`–`:70`。
- 消息气泡有 `ReactionSummaryRow` 汇总展示，见 `app/src/main/java/com/maodouchat/ui/component/ReactionSummaryRow.kt:23`、`:31`、`:44`、`:57`；文本/媒体/文件等气泡都接入了该行（例如 `TextMessageBubble.kt:665`）。
- 切换回应由 `ConversationReactionCoordinator` 负责乐观更新与回滚，见 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/ConversationReactionCoordinator.kt:18`、`:44`、`:54`、`:61`。
- 本地持久化字段为 `reactionsJson`，见 `app/src/main/java/com/maodouchat/data/local/entity/MessageEntity.kt:48`、`:69`。

**改动面**：

- UI：无功能改动；可做视觉验收（汇总行位置、长按反应条）。
- domain：无；`ReactionMutationPolicy` / coordinator 已存在。
- server：无；用户 reaction 走 v2 加密事件，服务端只保存 bot 明文 reaction 的特殊表，见 `server/src/main/kotlin/com/maodouchat/server/db/ServiceMessageTables.kt:23`。

**工作量与风险**：

- `S`（验收）。风险：确认密聊/群聊/媒体消息都能显示汇总，且撤回后 reaction 被清理。

**依赖**：

- 无。

**建议优先级**：

- `P2`。已实现，纳入验收清单。

### 11. 消息撤回时限提示

**当前代码现状**：

- 已实现：撤回按钮显示“撤回（剩余 %1$d 分钟）”，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailMessageManageActions.kt:129`–`:139`，字符串在 `app/src/main/res/values/strings.xml:610`。
- 窗口计算为 5 分钟，向上取整分钟，见 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/MessageEditWindowPolicy.kt:8`–`:15`。
- 撤回动作走消息 mutation 与 v2 事件，撤回后本地消息变 `REVOKED`；本地投影见 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/MessageOptimisticTransforms.kt:9`。
- 表 3 只要求“撤回项附带剩余分钟数”，该点已满足；**TG 的实际撤回窗口是否也是 5 分钟需另行核对**，不在本项范围。

**改动面**：

- UI：无功能改动；如要视觉对齐，调整文案/行高。
- domain：无；窗口策略已有。
- server：无；撤回走 v2 事件。

**工作量与风险**：

- `S`（验收）。风险：设备上确认倒计时在 5 分钟内正确递减、过期后按钮消失。

**依赖**：

- 无。

**建议优先级**：

- `P2`。已实现，纳入验收清单；撤回窗口本身另开产品/协议项。

### 12. 付费 / Stars

**当前代码现状**：

- 未实现。全仓没有 Stars 钱包、余额、标价消息、群组订阅或支付订单模型；`MessageMeta` 没有金额/价格/订阅字段（`core/model/src/main/kotlin/com/maodouchat/core/model/MessageModels.kt:23`–`:63`），`Chat` 也没有订阅/价格字段（`core/model/src/main/kotlin/com/maodouchat/core/model/Chat.kt:7`–`:36`）。
- 设置页入口清单没有钱包/Stars/订阅，见 `app/src/main/java/com/maodouchat/ui/screen/settings/SettingsScreen.kt:174`–`:224`。
- 现有 `StarMessages` 是“收藏消息”表（`server/src/main/kotlin/com/maodouchat/server/db/ChatFeatureTables.kt:7`），不是 Telegram Stars；`AiCostBillingHint` 只处理 AI 计费提示（`domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/AiCostBillingHint.kt:15`–`:35`）。
- 仓库内没有支付网关/应用内购买/订单路由；本项 **未实现**。

**改动面**：

- UI：消息标价/付费内容、钱包余额、群组订阅、购买记录、退款/对账入口。
- domain：`StarsWallet`、`PaidMessage`、`Subscription`、`PaymentOrder` 等模型与策略；金额/币种/精度必须统一。
- server：钱包账本、订单、订阅、幂等/对账、支付回调、审计；需要数据库迁移与外部支付渠道接入。

**工作量与风险**：

- `L`。这是完整支付子系统，不是单页 UI。
- 风险：支付合规、退款/拒付、应用商店结算政策、账本一致性、隐私；自建服务端没有 Telegram Stars 的现成结算体系。

**依赖**：

- 产品决策（是否做、用哪个支付渠道）+ 合规评估；无代码前置。

**建议优先级**：

- `P2`。除非产品明确要求商业化，否则不建议纳入本轮 Telegram 几何/交互对标。

### 13. 频道 / 广播

**2026-12-28 校正**：已新增频道设置（公开 `@username` 与讨论群）、公开频道查找（`ChannelDiscoveryPolicy` + `PublicChannelLookupDialog`）、频道统计页（`ChannelStatisticsPolicy` + `ChannelStatisticsRepository`）和多发布者设置/签名展示（`ChannelPublisherPolicy` + `ChannelPublishersSection`）。服务端 V2 `DATA` 消息与频道附件上传现已统一放行 `OWNER`/`ADMIN`，普通成员仍被拒绝；发布者自定义签名偏好已升级为 per-user/per-channel 跨设备同步（迁移 v29 + `CHANNEL_PUBLISHER_SETTINGS` 用户事件 + 离线优先队列）；频道统计已新增服务端权威聚合 API（`GET /api/channels/{chatId}/stats?timezone=...`，复用既有表零迁移，按时区聚合订阅/管理员/讨论群/发帖/活跃/阅读/Top 5，只读传输元数据且不读 E2EE 密文、正文、评论、Star 或反应；客户端服务端优先并按错误码回退本地）；公开频道目录也已完成治理闭环（目录/隐藏/封禁/停权联动、匿名频道页与目录页、ETag/CSP/限流缓存）。

**原基线观察（以下旧结论由上方 2026-12-28 校正覆盖）**：

- 已有 `CHANNEL` 会话类型与 `isChannel`，见 `core/model/src/main/kotlin/com/maodouchat/core/model/Chat.kt:15`、`:32`–`:33`。
- 已有创建频道入口：会话列表 FAB 菜单 `ChatListFab.kt:92`–`:95`、会话列表顶部菜单 `ChatListScaffoldChrome.kt:231`–`:234`，创建对话框见 `app/src/main/java/com/maodouchat/ui/screen/contacts/ContactsCreateDialogs.kt:151`–`:234`。
- 服务端创建频道时校验开关、订阅者上限 5000，见 `server/src/main/kotlin/com/maodouchat/server/plugins/ConversationCreateRoutes.kt:51`–`:64`、`RoutingConstants.kt:16`–`:17`。
- 发送侧限制“仅创建者可发”，见 `server/src/main/kotlin/com/maodouchat/server/plugins/MessagingV2SendRoutes.kt:145`–`:149`；客户端订阅者输入栏只读，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailComposerSection.kt:239`–`:249`。
- 群详情对频道展示订阅者数量/只读提示，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/GroupDetailOverview.kt:57`–`:87`。
- 缺口：没有公开频道目录、频道用户名/handle、频道管理员/多发布者、频道统计等模型；`Chat` 没有 username/公开发现字段（`Chat.kt:7`–`:36`）。当前是“群聊 + 单向发送限制”的频道，不是完整 Telegram 频道体系。

**改动面**：

- UI：频道发现/搜索、频道主页、订阅/退订、管理员与发布者身份、频道统计；群详情需要从“群成员管理”里拆出频道管理。
- domain：`ChannelPolicy`（公开/私有、发布者角色、订阅上限、审核/禁言）、`ChannelDirectory` 查询模型。
- server：公开频道目录/用户名索引、频道角色与管理路由、订阅关系查询；若复用 `ChatParticipants`，需要明确 OWNER/ADMIN/PUBLISHER/SUBSCRIBER 语义。

**工作量与风险**：

- `M`。基础单向广播已有，增量主要是公开发现、角色和治理。
- 风险：频道是公开面，涉及滥用/举报/限流；DB 迁移与协议查询都可能要动；需要设备验收订阅者与发布者两种视角。

**依赖**：

- 无。可在现有 CHANNEL 类型上增量做。

**建议优先级**：

- `P1`。基础能力已在，补齐公开频道与角色比从零做便宜。

### 14. 贴纸商店 / 贴纸包管理

**当前代码现状**：

- 已有表情/贴纸面板与包管理入口：`ChatDetailExpressionPanel.kt:69`–`:107`；管理对话框支持内置包开关与远程包下载，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/StickerPackManagerDialog.kt:40`–`:169`。
- 远程贴纸包按需拉取/下载/缓存已实现：`OnDemandStickerStore` 见 `app/src/main/java/com/maodouchat/slim/OnDemandStickerStore.kt:52`、`:138`、`:165`、`:221`。
- 服务端只提供静态 manifest 与静态文件：`GET /api/stickers/manifest.json`、`GET /static/stickers/{packId}/{name}`，见 `server/src/main/kotlin/com/maodouchat/server/plugins/StickerRoutes.kt:33`–`:70`。
- 远程清单模型只有 `id + stickers(name/url/sha256)`，没有包名、作者、封面、描述、分类、下载量等商店元数据，见 `domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/OnDemandStickerStoreModels.kt:12`–`:14`、`StickerManifestPolicy.kt:15`–`:48`。
- 因此“包管理/远程下载”已有，“贴纸商店”仍缺；表 3 的“无商店”部分成立，但不是“只有表情面板”。

**改动面**：

- UI：贴纸商店列表/分类/搜索/预览/安装/卸载；当前管理框里的远程包 id 列表升级为可读的包卡片。
- domain：扩展 `RemotePack` 为商店包元数据（名称、作者、封面、标签、大小、校验），新增 `StickerStorePolicy`。
- server：manifest 从静态文件升级为商店 API（或扩展 manifest schema），补包元数据/审核/版本；静态文件仍可作为 CDN 资产。

**工作量与风险**：

- `M`。存储与下载已经存在，主要成本在商店元数据、UI 和服务端清单治理。
- 风险：贴纸资产审核与版权、manifest 兼容（旧客户端只认 `id/stickers`）、缓存上限；需要设备验收下载/失败/淘汰。

**依赖**：

- 商店产品定义（官方包/用户包、是否允许投稿）；无代码前置。

**建议优先级**：

- `P2`。基础能力已可用，商店化是增量产品功能。

### 15. Telegram Passport

**当前代码现状**：

- 未实现。设置页没有 Passport/KYC 入口，见 `app/src/main/java/com/maodouchat/ui/screen/settings/SettingsScreen.kt:174`–`:224`。
- 仓库内没有证件、KYC、Passport 文件或验证记录模型；现有 `identityVerificationController` / `SignalIdentityTrustService` 是 Signal 设备安全码/身份信任，不是 Passport，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailViewModel.kt:501`–`:505`、`app/src/main/java/com/maodouchat/crypto/SignalIdentityTrustService.kt:70`–`:71`。
- 现有 `EmailVerificationSend` 是邮箱验证码，不是身份认证，见 `server/src/main/kotlin/com/maodouchat/server/service/EmailVerificationSend.kt:20`。
- 本项 **未实现**，且 Telegram Passport 本身是独立 WebApp，不能按普通设置页功能估算。

**改动面**：

- UI：Passport 授权页/文件上传/授权记录；需要独立 WebView 或原生表单。
- domain：证件类型、加密存储、授权范围、过期与撤销模型。
- server：KYC 服务商接入、文件加密存储、验证结果与审计；涉及敏感个人信息，必须单独做合规评估。

**工作量与风险**：

- `L`。外部 KYC + 敏感数据存储 + 合规，远超普通功能。
- 风险：隐私/合规/数据跨境、证件伪造、授权撤销；不建议自建证件库。

**依赖**：

- 产品决策 + 合规/KYC 供应商；无代码前置。

**建议优先级**：

- `P2`。除非业务明确要求实名/KYC，否则不做。

### 16. 故事（Stories）

**2026-12-28 校正**：文字、图片、语音与视频 Stories 已完成端到端闭环——服务端新增 `stories` / `story_views` / `story_reactions` / `story_close_friends`（迁移 v23/v27），`v26` 扩展可选 `media_*` 列与唯一文件索引，`v30` 增加 `media_duration_ms`；图片经校验/重编码（剥离 EXIF）存入独立 `stories` 命名空间，语音校验 M4A/MP4 音频轨、0.5–30 秒与 1.5MB 上限；视频流式上传并校验 MP4 轨/时长/显示尺寸，8MB/0.5–30 秒/4K 上限，读取按实时可见性、拉黑与过期校验，删除/过期/账号注销/孤儿 GC 清理文件。`v27` 支持作者查看查看者列表、观众白名单表情回应/撤回，feed 仅向作者暴露计数、向观众暴露 `myReaction`，实时刷新仍只携带 `authorId`。客户端以 `StoryPreferences` 作离线缓存，接入 API/仓库同步，并支持选图/压缩、语音录制/试听、视频选片/首帧/独立缓存与查看器播放、查看者弹窗与表情栏；举报复用现有 `reports` 工作流，管理员可删除 Story、限制作者并审计/结案。自动化内容审核策略仍未实现。

**原基线观察（以下旧结论由上方 2026-12-28 校正覆盖）**：

- 未实现。会话列表顶部是文件夹条、未读优先提示/未接来电/归档建议等卡片与归档快捷行，没有故事条，见 `app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListContent.kt:214`–`:226`、`:260`–`:277`、`:344`–`:354`。
- 设置页没有故事入口/故事隐私设置，见 `SettingsScreen.kt:174`–`:224`。
- 仓库内没有 story/stories 的模型、表、路由或录制 UI；本项 **未实现**。
- 仓库里唯一的 `STORY:` 常量是群玩文字接龙，与 Telegram Stories 无关，见 `domain/groups/src/main/kotlin/com/maodouchat/domain/groups/GroupPlayClassicDelegates.kt:63`。

**改动面**：

- UI：会话列表顶部故事条、故事查看器（进度、暂停、左右切换）、录制/发布页、隐私范围选择。
- domain：`Story` / `StoryRing` / `StoryPrivacy` / 过期策略；需要处理已读、回复、截图提示。
- server：故事表、媒体存储、过期清理、隐私/可见范围、举报；若沿用 Explore 帖子模型会混淆语义。

**工作量与风险**：

- `L`。媒体生命周期 + 过期清理 + 隐私 + 列表顶部新布局。
- 风险：故事内容审核、过期删除、媒体存储成本、未读环与列表滚动性能；需要设备验收。

**依赖**：

- 产品决策（是否做、与 Explore 帖子/状态的关系）；无代码前置。

**建议优先级**：

- `P2`。大型新功能，不建议与表 3 的轻量对齐项混排。

### 17. 消息搜索面板

**当前代码现状**：

- 已实现，且是会话内 panel：顶栏溢出菜单“搜索”切换 `search.showSearchBar`，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTopBar.kt:312`–`:315`。
- 搜索区以 `AnimatedVisibility` 挂在聊天详情内，包含搜索栏与结果面板，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailSearchAndSelection.kt:30`–`:104`。
- 搜索栏支持关键词/语义模式、范围（全部/文本/语音/翻译/收藏/媒体/提及）和时间窗，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatSearchBar.kt:56`–`:181`；枚举定义见 `domain/conversation/src/main/kotlin/com/maodouchat/domain/conversation/ChatSearchModels.kt:6`–`:10`。
- 命中集合以独立结果面板展示，可点击定位，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatSearchResultsPanel.kt:46`–`:108`。
- 表 3 的“有独立搜索页，非面板”已过时；当前是 panel，且比原表描述更完整。

**改动面**：

- UI：无功能改动；可做视觉/交互验收（面板高度、键盘、结果滚动）。
- domain：无；`ChatSearch*` 已存在。
- server：无；搜索主要走本地索引/本地 AI。

**工作量与风险**：

- `S`（验收）。风险：设备上确认大字体、横屏、密聊禁用 AI 搜索、结果定位高亮。

**依赖**：

- 无。

**建议优先级**：

- `P2`。已实现，纳入验收清单即可。

### 18. 消息线程回复计数徽章

**当前代码现状**：

- 未实现。消息元数据里与回复树相关的字段只有 `replyToId`，没有 thread root / reply count 字段，见 `core/model/src/main/kotlin/com/maodouchat/core/model/MessageModels.kt:23`–`:25`。
- 消息气泡只渲染引用预览和“点击引用跳转”，不显示“N 条回复”徽章，见 `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTimelineItems.kt:191`–`:215`、`:253`–`:256`。
- 长按面板没有“查看回复/回复数”，见 `ChatDetailMessageActionsSheet.kt:89`–`:148`。
- 仓库内没有 `replyCount` / `threadId` 字段或聚合查询；本项 **未实现**。

**改动面**：

- UI：消息气泡旁/脚注增加回复数徽章，点击进入讨论串；讨论串根消息也显示计数。
- domain：`ThreadReplyCountPolicy`（计数口径：全部回复/去重成员/是否含已删除）；thread 模型复用第 5 项。
- server：如果计数要跨设备一致，需要明文 thread 元数据或服务端可读的计数索引；只靠本地 Room 统计只能得到“本机可见计数”，必须明确标注。

**工作量与风险**：

- `M`。UI 本身不大，难点是 E2EE 下的计数一致性与删除/撤回后的重算。
- 风险：不能为了计数把消息正文或回复关系明文上传；需要协议/元数据设计；设备验收讨论串跳转与未读。

**依赖**：

- 依赖第 5 项；没有 thread 模型就没有可靠的 reply count。

**建议优先级**：

- `P1`。跟随第 5 项一起设计，避免先做本地计数再返工。

## 建议落地顺序

1. **批次 A（P0，纯 UI/本地偏好）**：第 1 项滑动动作配置 → 第 2 项三行模式。两项共用“聊天列表行为”设置分组，但分开提交。
2. **批次 B（P1，面板与消息树）**：第 8 项动作行副标题 → 第 6/7 项翻译/举报固定位次；同时启动第 5 项 thread 模型，第 18 项跟随。
3. **批次 C（P1，频道）**：第 13 项公开频道/角色/订阅语义，基于现有 CHANNEL 增量做。
4. **批次 D（P2，验收或产品决策）**：第 3 项文件夹语义、第 14 项贴纸商店；第 9/10/11/17 项直接进验收清单；第 4/12/15/16 项先做产品决策。

## 验证记录

- 本文所有 Maodouchat 侧引用均为 `git grep -n` / `rg -n` 后回读源文件得到；没有使用计划中的文件名冒充现状。
- 本轮未修改生产代码、未修改测试、未使用 Gradle 构建/测试、未使用模拟器/真机；设备相关结论统一标“需实测确认”。推送钩子曾自动触发 `lintDebug`，因本机 JDK 27 `jlink` 环境失败，未作为本文验证依据。
- 表 3 的 18 行已逐条覆盖。相对原表需要更新的关键事实：第 17 项已是会话内搜索面板（原表“独立搜索页”已过时）；第 13/14 项是“部分实现”（频道有单向发布、贴纸有包管理+远程下载，缺公开目录/商店）；第 6/7/9/10/11 项功能已在，差异在入口位次或仅需验收；第 3 项动作已存在，差异是文件夹语义。
- 结构校验：18 个小节均包含现状/改动面/工作量与风险/依赖/优先级；文档内 93 处 `文件:行号` 与 52 个行号区间均未越界；`markdownlint-cli2`（临时关闭 MD013）0 error。
- 本轮只新增 `docs/telegram-t3-plan.md`，未改其他文件。
