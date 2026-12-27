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

约束：

- 仅 `GROUP` 会话启用跨设备话题；`DIRECT`、`CHANNEL`、`SECRET` 返回 `TOPIC_NOT_GROUP`，客户端保留本机模式；
- 非管理成员不能创建、编辑、置顶或删除话题，也不能调整他人消息；
- 禁言成员不能新增/修改归属；
- 已关闭话题只能由管理员调整归属；
- 单个群最多 50 个话题、2000 条消息归属，写入有独立限流。

## E2EE 边界

服务端只从 `messaging_v2_messages` 校验消息存在、会话归属与发送者元数据，不读取、不解密、不保存消息正文或每设备信封。话题归属是独立的公开组织元数据表；话题视图仍从客户端本地解密后的时间线投影。

实时事件 `CHAT_TOPICS_CHANGED` 只携带 `chatId`，客户端收到后重新拉取快照；不会在 WebSocket 携带消息正文或话题内消息内容。

## 客户端同步

- `app/src/main/java/com/maodouchat/network/api/ChatTopicApiClient.kt`：HTTP、错误映射与快照解码；
- `app/src/main/java/com/maodouchat/data/repository/ChatTopicNetworkRepository.kt`：会话令牌委托；
- `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTopicState.kt`：群聊远端同步、权限位、`CHAT_TOPICS_CHANGED`/群成员 revision 刷新、`ChatTopicPreferences` 离线缓存与账号守卫；
- `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatTopicsSheet.kt`、`ChatDetailTopicView.kt`：按角色/禁言/关闭状态展示可用操作和服务端错误。

普通群成员首次进入时即使没有本地好友/角色缓存，也能使用服务端下发的 `canManageTopics` / `canAssignOwnMessages` 权限位；所有写操作仍由服务端最终裁定。

## 生命周期

- 迁移 `v24` 创建两张表与唯一索引，重复运行幂等；
- 删除会话时清理 `chat_topic_messages` 与 `chat_topics`；
- 账号注销/会话清理沿用现有 `ConversationStateDeletion` 与 `AccountChatsCleanup` 事务边界。

## 验证

- `server/src/test/kotlin/com/maodouchat/server/ChatTopicRouteTest.kt`：角色/禁言/关闭、归属权限、非群聊拒绝、幂等与清理；
- `server/src/test/kotlin/com/maodouchat/server/db/migration/ChatTopicsMigrationTest.kt`：`v24` 迁移；
- `app/src/test/java/com/maodouchat/network/ChatTopicApiClientTest.kt`：错误映射与快照；
- `domain/core/src/test/kotlin/com/maodouchat/domain/conversation/ChatTopicPolicyTest.kt`：权限与纯策略；
- `app/src/test/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTopicsUiTest.kt`：状态机与 UI。

## 尚未实现

- 在话题视图内直接发消息并让 `MessageMeta` 携带 `topicId`（当前只做归属同步，不改变 E2EE 线格式）；
- 话题级未读水位、通知路由与读取回执；
- 真机跨设备、弱网和大量消息归属的性能验收。
