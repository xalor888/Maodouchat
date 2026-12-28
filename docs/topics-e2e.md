# 群聊 Topics 端到端实现与边界

## 数据模型

群聊话题只同步组织元数据，不同步消息正文：

- `chat_topics`：`chat_id`、标题、图标、置顶/关闭状态、创建者与时间；同一群内标题规范化后唯一；
- `chat_topic_messages`：`(chat_id, message_id)` 到 `topic_id` 的归属关系，记录操作者与时间。
- `chat_topic_read_states`：每个 `(chat_id, topic_id, user_id)` 的 `last_read_message_id`/`last_read_timestamp`、`marked_unread` 与 `updated_at`；只保存已读游标与手动未读标记，不保存正文或信封。

实现入口：

- `server/src/main/kotlin/com/maodouchat/server/db/ChatTopicTables.kt`
- `server/src/main/kotlin/com/maodouchat/server/repository/ChatTopicRepository.kt`
- `server/src/main/kotlin/com/maodouchat/server/plugins/conversation/ChatTopicRoutes.kt`
- 迁移 `v24`（话题与归属）与 `v25`（已读状态）（`server/src/main/kotlin/com/maodouchat/server/db/migration/DatabaseMigrations.kt`）

## API 与权限

| 方法 | 路径 | 语义 |
| --- | --- | --- |
| `GET` | `/api/chats/{chatId}/topics` | 群成员读取话题、消息归属（含发送者/服务端时间）、本人已读状态/未读计数与服务端权限位 |
| `POST` | `/api/chats/{chatId}/topics` | 群主/管理员创建话题 |
| `PUT` | `/api/chats/{chatId}/topics/{topicId}` | 群主/管理员编辑、置顶、关闭话题 |
| `DELETE` | `/api/chats/{chatId}/topics/{topicId}` | 群主/管理员删除话题及归属 |
| `PUT` | `/api/chats/{chatId}/messages/{messageId}/topic` | 管理任意消息归属，或普通成员调整本人消息归属 |
| `POST` | `/api/v2/messages` | `DATA` 消息可携带可选 `topicId`，服务端原子校验并写入话题归属 |
| `PUT` | `/api/chats/{chatId}/topics/{topicId}/read` | 幂等推进本人该话题已读水位，或保留水位并标为未读 |
| `POST` | `/api/chats/{chatId}/topics/read` | 原子将本人本群全部话题标为已读 |

约束：

- 仅 `GROUP` 会话启用跨设备话题；`DIRECT`、`CHANNEL`、`SECRET` 返回 `TOPIC_NOT_GROUP`，客户端保留本机模式；
- 非管理成员不能创建、编辑、置顶或删除话题，也不能调整他人消息；
- 禁言成员不能新增/修改归属；
- 已关闭话题只能由管理员调整归属；
- 单个群最多 50 个话题、2000 条消息归属，写入有独立限流。
- V2 发送携带 `topicId` 时，非群聊、非 `DATA`、话题不存在、普通成员向已关闭话题发送、禁言/角色限制及 2000 条归属上限都会在消息落库的同一事务内拒绝，不留下孤儿消息；`topicId` 纳入幂等摘要，重放不会重复归属。
- 已读水位属于调用者本人，按 `(server_timestamp, message_id)` 单调推进；旧客户端/乱序回执不会回退水位。禁言成员与已关闭话题仍可标已读/未读；非群聊、非成员、缺失消息会被拒绝。
- 单话题已读变更只向操作者本人多端广播 `CHAT_TOPIC_READ_CHANGED`，不扇出给其他群成员；全部已读只向本人多端发 `CHAT_TOPICS_CHANGED`。

## E2EE 边界

服务端只从 `messaging_v2_messages` 校验消息存在、会话归属与发送者元数据，不读取、不解密、不保存消息正文或每设备信封。`topicId` 是公开组织元数据：客户端通过 V2 发送请求顶层的可选字段提交，服务端在同一事务写入 `chat_topic_messages` 并刷新 `chat_topics.updated_at`；它不进入 E2EE 正文，也不改变每设备信封线格式。`MessageMeta.topicId` 只用于客户端本地投影与离线恢复，转发时会剥离，避免把源群话题 ID 带到目标会话。话题视图仍从客户端本地解密后的时间线投影。

已读状态只查询 `messaging_v2_messages` 的传输元数据（`id`、`sender_user_id`、`server_timestamp`、`record_class`）计算未读计数与首条未读消息，不读取正文或信封；`chat_topic_read_states` 只存消息 ID/时间戳游标与 `marked_unread`。

实时事件 `CHAT_TOPICS_CHANGED` 只携带 `chatId`，客户端收到后重新拉取快照；`CHAT_TOPIC_READ_CHANGED` 只推送给操作者本人多端，载荷是本人已读游标/未读计数/首条未读消息 ID，不含正文、标题或信封。V2 发送成功且不是幂等重放时，服务端会向群成员（含发送者多端）广播 `CHAT_TOPICS_CHANGED`，使新归属立即跨设备可见；发送者本人水位也在同一事务推进。

## 客户端同步

- `app/src/main/java/com/maodouchat/network/api/ChatTopicApiClient.kt`：HTTP、错误映射与快照解码；
- `app/src/main/java/com/maodouchat/data/repository/ChatTopicNetworkRepository.kt`：会话令牌委托；
- `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTopicState.kt`：群聊远端同步、权限位、已读版本隔离与失败回滚、`CHAT_TOPICS_CHANGED` / `CHAT_TOPIC_READ_CHANGED` / 群成员 revision 刷新、`ChatTopicPreferences` 离线缓存与账号守卫；
- `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatTopicsSheet.kt`、`ChatDetailTopicView.kt`：按角色/禁言/关闭状态展示可用操作和服务端错误；话题列表支持未读总数、`全部/未读` 筛选、全部已读与标已读/未读，话题内支持未读分隔线、首条未读定位、回到最新与滚动渐进上报；
- `ChatDetailTopBar.kt` 在存在未读话题时显示角标，并在话题菜单项展示未读计数。
- `ChatDetailTopicView.kt` 内提供话题输入栏；发送走既有 V2 outbox，只对 `DATA` 消息附带 `topicId`，瞬态失败保留发件箱行与 `topicId` 以便自动/手动重试，永久失败上报稳定错误码。`SENDING`/`FAILED` 消息只投影到当前话题，不污染已确认计数。
- 发送被守卫拒绝时保留草稿；禁言到期通过 `muteExpiry` 联动刷新权限。服务端确认返回归属时先派发 `Assigned` 再完成 outbox，避免 `SENDING → SENT` 闪烁。

普通群成员首次进入时即使没有本地好友/角色缓存，也能使用服务端下发的 `canManageTopics` / `canAssignOwnMessages` 权限位；所有写操作仍由服务端最终裁定。

## 通知与点击定位

- 群消息通知从 `MessageMeta.topicId`、本地 `messageTopicIds` 与该会话内的回复链解析话题；标题只使用话题名称，不把消息正文带入通知载荷或实时事件。
- 群通知标题呈现 `Group · Topic`，脱敏场景（应用锁/PIN 锁/密聊隐藏详情）不展示话题标题；托盘 Intent 与通知中心条目携带经严格清洗的可选 `topicId`。
- 点击通知进入聊天详情后，客户端等待会话与话题本地缓存就绪；本地缺失时只触发一次远端同步，成功后打开具体话题并优先定位/高亮目标消息。话题已删除、同步失败或权限不足时，回退到主会话定位并给出短提示；非法 `topicId` 仅丢话题上下文，不阻断会话/消息打开。
- `core/model/AppLinkDestination`、`domain/.../NotificationTarget` 与导航路由均透传可选 `topicId`；`launchSingleTop` 复用详情页时会合并观察新的消息与话题目标，避免第二次点击丢失定位。

## 生命周期

- 迁移 `v24` 创建话题/归属两表与唯一索引，`v25` 创建 `chat_topic_read_states` 及两个查询索引，重复运行幂等；
- 删除话题级联清理归属与已读状态；删除会话时清理 `chat_topic_messages`、`chat_topics` 与 `chat_topic_read_states`；
- 退群/被移出/账号注销/会话清理沿用 `ConversationStateDeletion` 与 `AccountChatsCleanup` 事务边界，同步清理本人已读状态。

## 验证

- `server/src/test/kotlin/com/maodouchat/server/ChatTopicRouteTest.kt`：角色/禁言/关闭、归属权限、非群聊拒绝、幂等与清理；
- `server/src/test/kotlin/com/maodouchat/server/ChatTopicRouteTest.kt` 同时覆盖 `/api/v2/messages` 原子归属、关闭话题/禁言/非群聊/非 `DATA`、幂等重放、`topicId` 冲突、2000 上限与 WebSocket 隐私边界；
- `server/src/test/kotlin/com/maodouchat/server/db/migration/ChatTopicsMigrationTest.kt`：`v24` 迁移；
- `server/src/test/kotlin/com/maodouchat/server/db/migration/ChatTopicReadStatesMigrationTest.kt`：`v25` 迁移；
- `app/src/test/java/com/maodouchat/network/ChatTopicApiClientTest.kt`：错误映射与快照；
- `domain/core/src/test/kotlin/com/maodouchat/domain/conversation/ChatTopicPolicyTest.kt`：权限、未读计数/水位合并/首条未读与纯策略；
- `domain/core/src/test/kotlin/com/maodouchat/domain/messaging/OutboxTopicIdTest.kt`：发件箱载荷解析与透传；
- `app/src/test/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTopicsUiTest.kt`：未读筛选/全部已读/已读版本隔离/未读分隔线与 UI；
- `app/src/test/java/com/maodouchat/messaging/v2/MessagingV2OutboxTopicSendTest.kt`：话题出站、重试与终止态。

## 尚未实现

- 话题级通知路由（逐话题静音/提及策略/推送）与逐消息已读回执展示；
- 真机跨设备、弱网和大量消息归属的性能验收。
