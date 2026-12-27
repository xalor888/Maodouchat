# Stories 端到端实现与边界

## 数据模型

文字 Stories 使用三张表（迁移 `v23`）：

- `stories`：作者、文本、补充说明、背景预设、可见范围、创建与过期时间；
- `story_views`：`(story_id, viewer_id)` 幂等阅读记录；
- `story_close_friends`：作者的密友名单，按 `(owner_id, friend_id)` 唯一。

服务端实现位于：

- `server/src/main/kotlin/com/maodouchat/server/db/StoryTables.kt`
- `server/src/main/kotlin/com/maodouchat/server/repository/StoryRepository.kt`
- `server/src/main/kotlin/com/maodouchat/server/plugins/social/StoryRoutes.kt`
- `server/src/main/kotlin/com/maodouchat/server/service/StoryBroadcastAudience.kt`

## API

所有路由都使用现有 JWT 认证：

| 方法 | 路径 | 语义 |
| --- | --- | --- |
| `GET` | `/api/stories` | 返回当前用户可见的有效故事、已读 id 与服务端时间 |
| `POST` | `/api/stories` | 发布文字故事 |
| `PUT` | `/api/stories/{id}/privacy` | 作者修改可见范围 |
| `DELETE` | `/api/stories/{id}` | 作者删除故事 |
| `POST` | `/api/stories/{id}/view` | 可见用户幂等标记已读 |
| `GET` | `/api/stories/close-friends` | 读取自己的密友名单 |
| `PUT` | `/api/stories/close-friends` | 替换自己的密友名单 |

发布、隐私修改和删除继续经过维护模式、账号限制/封禁与速率限制；错误码使用 `STORY_*`，测试引用与基线见错误码守卫。

## 可见性与数据边界

- `EVERYONE` 对未双向拉黑的有效用户可见；
- `CONTACTS` 只对有效好友关系中的查看者可见；
- `CLOSE_FRIENDS` 只对作者名单内的查看者可见；
- `ONLY_ME` 只对作者可见；
- 已注销作者、双向拉黑关系与已过期故事不进入 feed；
- 作者的 `viewCount` 不把自己计入，其他查看者拿不到该字段；
- 新故事、隐私切换、删除、密友名单变化、首次阅读只广播 `STORIES_CHANGED`（payload 仅含 `authorId`），客户端收到后重新拉取，不在实时通道携带正文。

**重要边界**：Stories 是公开发布内容，不是 Messaging V2 的密聊正文。服务端需要存储文字以支持跨设备与可见性校验；不要把私聊或私有频道密文复用为 Story 存储。未来若加入图片/语音，需要单独定义媒体加密、过期删除与审核策略。

## 客户端同步

- `app/src/main/java/com/maodouchat/network/api/StoryApiClient.kt`：HTTP 与错误映射；
- `app/src/main/java/com/maodouchat/data/repository/StoryNetworkRepository.kt`：会话令牌与好友候选委托；
- `app/src/main/java/com/maodouchat/ui/screen/stories/StoryUiState.kt`：本地首屏缓存、`ON_RESUME` 与 `STORIES_CHANGED` 触发同步、版本号防覆盖、服务端时间偏移；
- `app/src/main/java/com/maodouchat/util/StoryPreferences.kt`：按账号隔离的离线缓存，不是权威源。

同步保证：

- 本地先读缓存，离线时仍可查看已有数据；
- 服务端 feed 返回后以服务端时间过滤过期内容，并在打开查看器中核对被撤销/删除的故事；
- 用户交互与后台拉取通过 `mutationVersion` 防止旧请求覆盖新修改；
- 账号切换使用 `CurrentSession.ownerUserId()` 与 `BackgroundSessionGate` 双重守卫；
- 实时事件只作为刷新提示，最终状态仍由 `GET /api/stories` 决定。

## 生命周期

- feed 查询与查看接口过滤 `expires_at <= now`；
- `MaintenanceRunner` 定期分批清理过期故事及其阅读记录；
- 账号注销在同一清理流程中删除作者故事、该用户的阅读记录与密友关系；
- 删除故事会同时清理其 `story_views`。

## 验证

主要证据：

- `server/src/test/kotlin/com/maodouchat/server/StoryRouteTest.kt`：隐私矩阵、拉黑、过期过滤/清理、账号注销、幂等已读、查看计数与实时信号；
- `server/src/test/kotlin/com/maodouchat/server/db/migration/StoriesMigrationTest.kt`：v23 迁移与数据保留；
- `domain/core/src/test/kotlin/com/maodouchat/domain/conversation/StoryPolicyTest.kt`：本地归一化、版本化缓存与同步合并；
- `app/src/test/java/com/maodouchat/network/StoryApiClientTest.kt`、`app/src/test/java/com/maodouchat/ui/screen/stories/StoryUiTest.kt`：API 解码、错误映射、关闭/同步/查看器行为。

## 未完成项

- 图片、视频与语音故事及媒体上传/生命周期；
- 举报、审核、敏感内容处理；
- 故事的回复、表情互动和通知；
- 真机跨设备与弱网验收（当前以 JVM、H2/路由与模拟器级测试为主）。
