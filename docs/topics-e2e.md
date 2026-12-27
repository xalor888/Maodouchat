# 群聊 Topics 端到端实现与边界

## 数据模型

群聊话题只同步组织元数据，不同步消息正文：

- `chat_topics`：`chat_id`、标题、图标、置顶/关闭状态、创建者与时间；同一群内标题规范化后唯一；
- `chat_topic_messages`：`(chat_id, message_id)` 到 `topic_id` 的归属关系，记录操作者与时间。

实现入口：

- `server/src/main/kotlin/com/maodouchat/server/db/ChatTopicTables.kt`
- `server/src/main/kotlin/com/maodouchat/server/repository/ChatTopicRepository.kt`
- `server/src/main/kotlin/com/maodouchat/server/plugins/conversation/ChatTopicRoutes.kt`
- 迁移 `v24`（`server/src/main/kotlin/com/maodouchat/server/db/migration/DatabaseMigrations.kt`）

## API 与权限

| 方法 | 路径 | 语义 |
| --- | --- | --- |
| `GET` | `/api/chats/{chatId}/topics` | 群成员读取话题、消息归属与服务端权限位 |
| `POST` | `/api/chats/{chatId}/topics` | 群主/管理员创建话题 |
| `PUT` | `/api/chats/{chatId}/topics/{topicId}` | 群主/管理员编辑、置顶、关闭话题 |
| `DELETE` | `/api/chats/{chatId}/topics/{topicId}` | 群主/管理员删除话题及归属 |
| `PUT` | `/api/chats/{chatId}/messages/{messageId}/topic` | 管理任意消息归属，或普通成员调整本人消息归属 |
| `POST` | `/api/v2/messages` | `DATA` 消息可携带可选 `topicId`，服务端原子校验并写入话题归属 |

约束：

- 仅 `GROUP` 会话启用跨设备话题；`DIRECT`、`CHANNEL`、`SECRET` 返回 `TOPIC_NOT_GROUP`，客户端保留本机模式；
- 非管理成员不能创建、编辑、置顶或删除话题，也不能调整他人消息；
- 禁言成员不能新增/修改归属；
- 已关闭话题只能由管理员调整归属；
- 单个群最多 50 个话题、2000 条消息归属，写入有独立限流。
- V2 发送携带 `topicId` 时，非群聊、非 `DATA`、话题不存在、普通成员向已关闭话题发送、禁言/角色限制及 2000 条归属上限都会在消息落库的同一事务内拒绝，不留下孤儿消息；`topicId` 纳入幂等摘要，重放不会重复归属。

## E2EE 边界

服务端只从 `messaging_v2_messages` 校验消息存在、会话归属与发送者元数据，不读取、不解密、不保存消息正文或每设备信封。`topicId` 是公开组织元数据：客户端通过 V2 发送请求顶层的可选字段提交，服务端在同一事务写入 `chat_topic_messages` 并刷新 `chat_topics.updated_at`；它不进入 E2EE 正文，也不改变每设备信封线格式。`MessageMeta.topicId` 只用于客户端本地投影与离线恢复，转发时会剥离，避免把源群话题 ID 带到目标会话。话题视图仍从客户端本地解密后的时间线投影。

实时事件 `CHAT_TOPICS_CHANGED` 只携带 `chatId`，客户端收到后重新拉取快照；不会在 WebSocket 携带消息正文或话题内消息内容。V2 发送成功且不是幂等重放时，服务端会向群成员（含发送者多端）广播该事件，使新归属立即跨设备可见。

## 客户端同步

- `app/src/main/java/com/maodouchat/network/api/ChatTopicApiClient.kt`：HTTP、错误映射与快照解码；
- `app/src/main/java/com/maodouchat/data/repository/ChatTopicNetworkRepository.kt`：会话令牌委托；
- `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTopicState.kt`：群聊远端同步、权限位、`CHAT_TOPICS_CHANGED`/群成员 revision 刷新、`ChatTopicPreferences` 离线缓存与账号守卫；
- `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatTopicsSheet.kt`、`ChatDetailTopicView.kt`：按角色/禁言/关闭状态展示可用操作和服务端错误。
- `ChatDetailTopicView.kt` 内提供话题输入栏；发送走既有 V2 outbox，只对 `DATA` 消息附带 `topicId`，瞬态失败保留发件箱行与 `topicId` 以便自动/手动重试，永久失败上报稳定错误码。`SENDING`/`FAILED` 消息只投影到当前话题，不污染已确认计数。
- 发送被守卫拒绝时保留草稿；禁言到期通过 `muteExpiry` 联动刷新权限。服务端确认返回归属时先派发 `Assigned` 再完成 outbox，避免 `SENDING → SENT` 闪烁。

普通群成员首次进入时即使没有本地好友/角色缓存，也能使用服务端下发的 `canManageTopics` / `canAssignOwnMessages` 权限位；所有写操作仍由服务端最终裁定。

## 生命周期

- 迁移 `v24` 创建两张表与唯一索引，重复运行幂等；
- 删除会话时清理 `chat_topic_messages` 与 `chat_topics`；
- 账号注销/会话清理沿用现有 `ConversationStateDeletion` 与 `AccountChatsCleanup` 事务边界。

## 验证

- `server/src/test/kotlin/com/maodouchat/server/ChatTopicRouteTest.kt`：角色/禁言/关闭、归属权限、非群聊拒绝、幂等与清理；
- `server/src/test/kotlin/com/maodouchat/server/ChatTopicRouteTest.kt` 同时覆盖 `/api/v2/messages` 原子归属、关闭话题/禁言/非群聊/非 `DATA`、幂等重放、`topicId` 冲突、2000 上限与 WebSocket 隐私边界；
- `server/src/test/kotlin/com/maodouchat/server/db/migration/ChatTopicsMigrationTest.kt`：`v24` 迁移；
- `app/src/test/java/com/maodouchat/network/ChatTopicApiClientTest.kt`：错误映射与快照；
- `domain/core/src/test/kotlin/com/maodouchat/domain/conversation/ChatTopicPolicyTest.kt`：权限与纯策略；
- `domain/core/src/test/kotlin/com/maodouchat/domain/messaging/OutboxTopicIdTest.kt`：发件箱载荷解析与透传；
- `app/src/test/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTopicsUiTest.kt`：状态机与 UI；
- `app/src/test/java/com/maodouchat/messaging/v2/MessagingV2OutboxTopicSendTest.kt`：话题出站、重试与终止态。

## 尚未实现

- 话题级未读水位、通知路由与读取回执；
- 真机跨设备、弱网和大量消息归属的性能验收。
