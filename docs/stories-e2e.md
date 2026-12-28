# Stories 端到端实现与边界（文字、图片、语音与视频）

## 数据模型

Stories 使用四张表（迁移 `v23`，图片元数据由 `v26` 扩展，互动由 `v27` 扩展，语音时长由 `v30` 扩展；视频复用同一媒体列，零新迁移）：

- `stories`：作者、文本、补充说明、背景预设、可见范围、创建与过期时间；`v26` 增加可选 `media_type`、`media_url`、`media_filename`、`media_width`、`media_height` 与 `uidx_stories_media_filename` 唯一索引（允许多个 `NULL`，保证同一媒体不会被并发重复认领）；`v30` 增加 `media_duration_ms` 保存语音时长；
- `story_views`：`(story_id, viewer_id)` 幂等阅读记录；
- `story_reactions`：`(story_id, viewer_id)` 每人每条故事一个白名单表情，记录 `emoji` 与 `reacted_at`，与阅读记录并行；
- `story_close_friends`：作者的密友名单，按 `(owner_id, friend_id)` 唯一。

服务端实现位于：

- `server/src/main/kotlin/com/maodouchat/server/db/StoryTables.kt`
- `server/src/main/kotlin/com/maodouchat/server/repository/StoryRepository.kt`
- `server/src/main/kotlin/com/maodouchat/server/plugins/social/StoryRoutes.kt`
- `server/src/main/kotlin/com/maodouchat/server/service/StoryBroadcastAudience.kt`
- `server/src/main/kotlin/com/maodouchat/server/service/FileStorageStoryImage.kt`（图片校验、存储、归属与清理）
- `server/src/main/kotlin/com/maodouchat/server/service/FileStorageStoryVoice.kt`、`repository/StoryVoices.kt`（M4A/MP4 音频轨、时长与体积校验、归属与清理）
- `server/src/main/kotlin/com/maodouchat/server/service/FileStorageStoryVideo.kt`、`repository/StoryVideos.kt`（MP4 容器/音频轨/显示轨与旋转尺寸校验、临时文件原子落盘、归属与清理）
- `server/src/main/kotlin/com/maodouchat/server/service/FileStorageService.kt`（`stories` 命名空间，复用 JPEG 解码/重编码与尺寸上限）

## API

所有路由都使用现有 JWT 认证：

| 方法 | 路径 | 语义 |
| --- | --- | --- |
| `GET` | `/api/stories` | 返回当前用户可见的有效故事、已读 id 与服务端时间 |
| `POST` | `/api/stories` | 发布文字或图片故事；图片故事可传 `imageUrl`，允许空文本与叠字说明 |
| `POST` | `/api/stories/images` | 上传未认领的图片故事素材（每账号最多保留 5 张未认领图片，10/分钟） |
| `DELETE` | `/api/stories/images/{filename}` | 删除本人尚未被故事认领的图片 |
| `POST` | `/api/stories/voices` | 上传未认领的语音故事素材（M4A/MP4 纯音频，0.5–30 秒、≤1.5MB，独立配额/限流） |
| `DELETE` | `/api/stories/voices/{filename}` | 删除本人尚未被故事认领的语音 |
| `GET` | `/api/files/story-voice/{filename}` | 按故事实时可见性、拉黑、过期与作者存活校验后读取语音（`audio/mp4`、`private, no-store`、`nosniff`） |
| `POST` | `/api/stories/videos` | 流式上传未认领的视频故事素材（MP4、0.5–30 秒、≤8MB、≤4K，6 次/分钟与独立配额） |
| `DELETE` | `/api/stories/videos/{filename}` | 删除本人尚未被故事认领的视频 |
| `GET` | `/api/files/story-video/{filename}` | 按故事实时可见性、拉黑、过期与作者存活校验后读取视频（`video/mp4`、`private, no-store`、`nosniff`、`Content-Length`） |
| `GET` | `/api/files/story-image/{filename}` | 按故事实时可见性校验后读取图片（`private, no-store` + `nosniff`） |
| `PUT` | `/api/stories/{id}/privacy` | 作者修改可见范围 |
| `DELETE` | `/api/stories/{id}` | 作者删除故事 |
| `POST` | `/api/stories/{id}/view` | 可见用户幂等标记已读 |
| `GET` | `/api/stories/{id}/viewers?limit=` | 仅作者读取查看者/回应者列表、去重计数与表情汇总（上限 100） |
| `PUT` | `/api/stories/{id}/reaction` | 可见观众设置/切换白名单表情回应（60/分钟），并自动补写已读 |
| `DELETE` | `/api/stories/{id}/reaction` | 撤回本人表情回应 |
| `GET` | `/api/stories/close-friends` | 读取自己的密友名单 |
| `PUT` | `/api/stories/close-friends` | 替换自己的密友名单 |

发布、隐私修改和删除继续经过维护模式、账号限制/封禁与速率限制；错误码使用 `STORY_*`，测试引用与基线见错误码守卫。
图片上传会校验文件大小、尺寸与像素上限并重编码为 JPEG（剥离 EXIF）；`STORY_INVALID_IMAGE`、`STORY_IMAGE_CONFLICT`、`STORY_IMAGE_QUOTA_EXCEEDED` 与 `STORY_LIMIT_REACHED` 区分非法图片、重复认领、未认领配额和有效故事数量上限。语音上传校验 `ftyp` 品牌、`moov/mvhd` 时长与 `trak/mdia/hdlr` 仅有 `soun`（拒绝视频伪装），入库时长截断到 30 秒；`STORY_INVALID_VOICE`、`STORY_VOICE_CONFLICT`、`STORY_VOICE_QUOTA_EXCEEDED` 区分非法语音、重复认领与配额。视频流式上传跳过 `mdat` 只读受限 `moov`，校验品牌、时长、视频轨和 `tkhd` 旋转后的显示尺寸，0.5–30 秒/8MB/4K 边界；`STORY_INVALID_VIDEO`、`STORY_VIDEO_CONFLICT`、`STORY_VIDEO_QUOTA_EXCEEDED` 等区分非法、冲突与配额。
表情回应只接受白名单（`❤️`、`👍`、`😂`、`😮`、`😢`、`🔥`），作者不能回应自己的故事；非法表情返回 `STORY_INVALID_REACTION`。回应与撤回复用 Story 的可见性、双向拉黑、过期与作者存活校验。

## 举报与内容治理

- 客户端在他人 Story 查看器提供举报入口，复用统一 `ReportDialog`；举报期间暂停自动播放与媒体，切页/删除动态/会话切换自动收起，`REPORT_DISABLED` 与 `REPORT_FAILED` 映射为可访问反馈。
- 服务端复用现有 `reports` 工作流和 24h 去重唯一索引，`targetType=STORY` 在提交时重新校验可见性（`EVERYONE`/`CONTACTS`/`CLOSE_FRIENDS`/`ONLY_ME`）、过期、作者存活与双向拉黑；作者不能举报自己。
- 管理端对 `STORY` 支持 `DELETE_CONTENT`、作者限制（限言/发帖/消息/暂停）与审计：删除有效 Story 后清理媒体并广播 `STORIES_CHANGED`，对象已过期/已删时安全返回 `AlreadyGone` 结案并在管理端明确提示。自动化内容审核策略仍属后续项。

## 可见性与数据边界

- `EVERYONE` 对未双向拉黑的有效用户可见；
- `CONTACTS` 只对有效好友关系中的查看者可见；
- `CLOSE_FRIENDS` 只对作者名单内的查看者可见；
- `ONLY_ME` 只对作者可见；
- 已注销作者、双向拉黑关系与已过期故事不进入 feed；
- 作者的 `viewCount` 不把自己计入，其他查看者拿不到该字段；
- feed 中只有作者能看到 `reactionCount`；观众只能看到自己的 `myReaction`；`GET /viewers` 仅作者可读，并过滤双向拉黑与已注销用户，保证列表计数与 feed 计数一致；
- 新故事、隐私切换、删除、密友名单变化、首次阅读只广播 `STORIES_CHANGED`（payload 仅含 `authorId`），客户端收到后重新拉取，不在实时通道携带正文。
- 表情回应与撤回只向操作者多端与作者发送轻量 `STORIES_CHANGED`（仍仅 `authorId`），不携带表情、查看者或正文。
- 图片、语音与视频读取路由按数据库当前状态实时执行同一套可见性、过期、作者存活与双向拉黑校验；不把 URL 或媒体元数据放进实时事件。

**重要边界**：Stories 是公开发布内容，不是 Messaging V2 的密聊正文。服务端需要存储文字、**经校验、剥离 EXIF 的 JPEG**、经容器校验的 **M4A/MP4 语音**与 **MP4 视频**以支持跨设备与可见性校验；不要把私聊或私有频道密文复用为 Story 存储。图片、语音与视频 Stories 不做端到端加密，读取鉴权由服务端实时完成；媒体加密与内容审核仍需单独定义。

## 客户端同步

- `app/src/main/java/com/maodouchat/network/api/StoryApiClient.kt`：165 行门面，拆出 `StoryApiModels` / `StoryApiMappers` / `StoryApiTransport` / `StoryMediaClient` 与共享 `BoundedMediaDownloader`（有界流式下载、Origin/Bearer 守卫与错误映射）；
- `app/src/main/java/com/maodouchat/data/repository/StoryNetworkRepository.kt`：会话令牌与好友候选委托；
- `app/src/main/java/com/maodouchat/ui/screen/stories/StoryUiState.kt`：本地首屏缓存、`ON_RESUME` 与 `STORIES_CHANGED` 触发同步、版本号防覆盖、服务端时间偏移；
- `app/src/main/java/com/maodouchat/util/StoryPreferences.kt`：按账号隔离的离线缓存，不是权威源。
- `app/src/main/java/com/maodouchat/ui/screen/stories/StoryComposerDialog.kt`：`PickVisualMedia` 选图、本地预览/更换/移除，发布前压缩到最长边 1080px/质量 80 后上传；创建失败时尽力回收未认领图片。
- `app/src/main/java/com/maodouchat/ui/screen/stories/StoryVoiceComposerSection.kt`、`StoryVoicePlayer.kt`、`app/src/main/java/com/maodouchat/util/StoryVoiceCache.kt`：复用 `VoiceRecorder` 录制 0.5–30 秒语音、权限/预览/重录/移除；独立 `USAGE_MEDIA` 播放器与 AudioFocus、按账号隔离缓存、失败回滚未认领语音。
- `StoryVideoComposerSection.kt`、`StoryVideoPlayer.kt`、`util/StoryVideoCache.kt`：`PickVisualMedia.VideoOnly` 选片、首帧/时长预览、8MB/30s/4K 校验、缓存临时拷贝与失败回滚未认领视频；`VideoView` 播放器带静音、暂停/恢复、错误重试、播放完成自动切页与账号隔离媒体缓存。
- `app/src/main/java/com/maodouchat/ui/screen/stories/StoryViewerDialog.kt`：图片适配、上下渐变遮罩、加载期间暂停自动切页与失败重试；复用 Coil 的 `/api/files/` 鉴权与账号隔离缓存键。
- `app/src/main/java/com/maodouchat/ui/screen/stories/StoryViewerDialog.kt` 同时渲染观众表情回应栏（选中高亮、切换、再次点击撤回）与作者查看者入口；`StoryViewersDialog.kt` 打开时暂停播放、按事件刷新、故事失效自动关闭。

同步保证：

- 本地先读缓存，离线时仍可查看已有数据；
- 服务端 feed 返回后以服务端时间过滤过期内容，并在打开查看器中核对被撤销/删除的故事；
- 用户交互与后台拉取通过 `mutationVersion` 防止旧请求覆盖新修改；
- 账号切换使用 `CurrentSession.ownerUserId()` 与 `BackgroundSessionGate` 双重守卫；
- 实时事件只作为刷新提示，最终状态仍由 `GET /api/stories` 决定。

## 生命周期

- feed 查询与查看接口过滤 `expires_at <= now`；
- `MaintenanceRunner` 定期分批清理过期故事及其阅读记录与表情回应；
- 账号注销在同一清理流程中删除作者故事、该用户的阅读记录、表情回应、密友关系与 `stories` 命名空间图片/语音/视频；
- 删除故事会同时清理其 `story_views`、`story_reactions` 与已认领图片/语音/视频文件；过期清理在事务提交后删盘；
- `OrphanGcJob` 回收超过 1 小时未被任何故事认领的图片、语音与视频，清理前在同一锁内再次确认无引用。

## 验证

主要证据：

- `server/src/test/kotlin/com/maodouchat/server/StoryRouteTest.kt`：隐私矩阵、拉黑、过期过滤/清理、账号注销、幂等已读、查看计数、图片/语音/视频上传/认领/冲突/配额/越权读取、查看者列表/表情回应权限与实时信号；
- `server/src/test/kotlin/com/maodouchat/server/db/migration/StoriesMigrationTest.kt`：v23/v26/v27/v30 迁移、图片/语音列、`story_reactions` 与数据保留；
- `domain/core/src/test/kotlin/com/maodouchat/domain/conversation/StoryPolicyTest.kt`：本地归一化、版本化缓存与同步合并；
- `app/src/test/java/com/maodouchat/network/StoryApiClientTest.kt`、`network/api/StoryApiMappersAndMediaTest.kt`、`network/api/BoundedMediaDownloaderTest.kt`、`util/StoryVoiceCacheTest.kt`、`util/StoryVideoCacheTest.kt`、`ui/screen/stories/StoryUiTest.kt`：API/图片/语音/视频上传解码、共享有界下载、缓存隔离、错误映射、关闭/同步/查看器、语音与视频播放、查看者弹窗与表情栏行为。

## 未完成项

- 自动化内容审核策略与敏感内容处理模型；
- 故事回复（不伪造 E2EE 私聊）与通知；
- 真机跨设备与弱网验收（当前以 JVM、H2/路由与模拟器级测试为主）。
