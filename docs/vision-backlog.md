# Maodouchat 愿景对照与差距 Backlog

> 基线：HEAD `b370fff55`（2026-12-21 只读调研）。
> 范围：仅记录仓库现有代码证据与真实差距，不含性能主观评价或未验证结论；未修改任何业务代码。

> **2026-12-28 状态校正**：下表保留 2026-12-21 基线证据，但部分“缺失”结论已经过期，阅读时以本块为准：
> - 去中心化：ActivityPub S2S（验签、重放、Follow/Accept/Undo、队列 worker、双实例回路）与最小身份映射已落地；Android 另有 `:feature:matrix` 真 homeserver E2E。公开频道内容向对端的主动明文投递仍未接通，原因是公开内容与 E2EE 信任边界的取舍，不是传输协议缺口。
> - 身份与 Bot：通用 OIDC 服务端路由、Android 回调持久化、Bot Inline Query、Mini App 容器与 `initData` 签名均已落地；WASM 沙箱已有真实执行内核与管理员干跑入口，但尚未接进插件清单执行链。
> - 频道的公开 `@username`、讨论群、阅读数、频道统计、公开查找、多发布者界面与签名展示均已落地；服务端 V2 消息与附件上传现已允许 `OWNER`/`ADMIN` 发布，普通成员只读；自定义署名偏好已完成 per-user/per-channel 跨设备同步（迁移 v29 + 用户事件 + 离线队列），频道统计已完成服务端权威聚合（按时区汇总订阅/管理员/讨论群/发帖/活跃/阅读/Top 5，只读传输元数据且不读密文/正文/评论；客户端服务端优先并按错误码降级）；公开频道目录已完成 PUBLIC/HIDDEN/BANNED 治理、停权/封禁联动、匿名 `/ch/{username}` 与 `/channels` 轻量网页、缓存/ETag/CSP/限流。
> - 规则文件夹已完成动态规则的跨设备同步与三路合并（迁移 v28，仍保留本地离线缓存与手动文件夹契约）；群聊 Topics 已完成服务端元数据表/API、角色/禁言/关闭权限、跨设备同步、话题内直发与话题级未读/已读水位（V2 `topicId` 在消息事务内原子归属，`MessageMeta.topicId` 仅作本地投影，已读状态只存消息 ID/时间戳游标，不改 E2EE 信封；非群聊保持本地），并补齐话题感知通知标题与点击深链定位；Stories 的文字、图片、语音与视频能力已完成服务端表/API、图片/M4A 语音/MP4 视频存储及实时隐私鉴权、查看者列表与表情回应、跨设备同步、隐私/密友、过期/孤儿清理与实时刷新（迁移 v30 + 复用媒体列的视频），举报复用现有工作流并支持管理员删除/作者限制/审计，自动化审核仍未实现；聊天记录已提供步骤验证的本地安全导出与 SAF 保存。
> - 在线状态已有模糊时间档位、例外名单与互惠规则；第三方登录、Inline Query、Mini App、联邦与频道核心体验不应再按“零实现”重复立项。
> 下文“现状对照表”和“下一步”中仍写“缺失/未实现”的对应条目属于上述历史基线；后续排期应优先处理明确的端到端缺口、未闭环生命周期和跨模块一致性。

## 已完成更新（2026-12-21）

- **P0-1 审核统一总开关**：`content_moderation_enabled`（默认 true，关键词+AI 总闸）已落地 — `7a4bef4ef`。
- **P1-3 last seen 模糊档位 + 互惠 + 例外名单**：`RECENTLY/WITHIN_WEEK/WITHIN_MONTH/LONG_AGO` + 客户端展示 + target 隐私门禁 — `813e7401a` / `f42d88aaa` / `6b6b9e56a`；服务端 Always/Never Share With 例外名单 + 迁移 v13 — `1a3b27b62`；客户端数据层 — `4d75054c7`；Android 设置二级弹窗 UI — `45497226e`；`nobody + ALLOW` 可达修复 — `12c83a3aa`（显式 `showOnline=false` 仍为全局总闸，ALLOW 不覆盖它）。
- **P1-5 频道**：公开 `@username`（迁移 v12 + 匿名元数据发现 + 自助订阅 + 客户端 `/ch/{username}` 预览页）— `bcdd5da25` / `ed9f4882d` / `17886cf01`；阅读数服务端（`channel_message_views` + 迁移 v14 + views 路由）— `7c36e5b97` + 客户端数据层 — `155d942f2` + 消息气泡展示与可见上报 — `b2c4eee1e`；**讨论群评论区/网页 HTML 预览仍待做**。
- **P1-6 Bot**：能力清单去掉无出口类型 + 只读 surface 限流 — `e4fe146b2` / `76c344ad6`；**Inline Query 仍待做**。
- **P1-7 主题包 + 实时预览**：`maodou-theme/1` 导出/导入/分享 + 深度上限/BOM/哨兵修复 — `e75fd82d5` / `394546741` / `6278b8cb6`；主题编辑器实时聊天预览（草稿优先/变体切换/11 槽位）— `b8fef9d4f`。
- **Telegram 体感**：会话列表与聊天详情离线优先、快速连发（`pendingSendCount` + `beginSend/endSend`）— `8ca5afb0d` / `663e31b7c` / `bbccada7c` / `7940ec5bb` / `0610bc9fc` / `6278b8cb6`。
- **服务端清理/性能/安全**：删除 FcmPush 僵尸栈（-1074L）、`/v1/mcp` 限流、WS watchdog 30s→5min、`refreshScope` shutdown 且可重启 — `d4c4a7256` / `04e4930fb` / `5c9f047eb` / `6f76d0915` / `6b6b9e56a`。

## 愿景项现状对照表

| 愿景项 | 现状 | 证据（file:path） | 差距 / 下一步建议优先级 |
| --- | --- | --- | --- |
| 1. 服务端轻量 / 去中心化（单机、无 Federation） | **部分（单机可轻量化，但无去中心化/联邦）** | `docker-compose.yml:1-196`（Caddy + Postgres + Redis + Ktor server + coturn 五容器）；`README.md:52-54`（支持 `H2` 开发库 / `PostgreSQL` 生产库；`REDIS_URL` 留空即单进程 `LocalRealtimeBus`，配了才走 `RedisRealtimeBus`）；`server/src/main/kotlin/com/maodouchat/server/plugins/RedisRealtimeBus.kt:173-176`（`RealtimeBusFactory` 仅做同部署内多节点 pub/sub）；全库检索 `server/src/main` 无 ActivityPub / Matrix S2S / 联邦协议实现 | ① 缺乏「零 Redis、单二进制/SQLite 级」极端轻量自托管模式（生产 compose 默认强依赖 Postgres + Redis）；② 完全缺失跨实例联邦（S2S 身份、消息路由、签名校验、发现协议）与多服务器互通能力。**优先级：P2（单机精简可先做 P1，联邦为大架构变更 P2）** |
| 2. 插件体系 / 主题等本地自定义 | **部分（主题本地自定义已有基础，插件体系缺失）** | **主题**：`app/src/main/java/com/maodouchat/ui/theme/ThemeStyle.kt:15-63`（7 强调色、3 气泡圆角档、TG/Maodou 家族）；`app/src/main/java/com/maodouchat/ui/theme/ThemePresets.kt:12-100`（TG Classic/Dark 预设）；`app/src/main/java/com/maodouchat/util/CustomThemeStore.kt:22-78`（浅/深色槽位覆盖 + `.attheme` 文本部分兼容导入导出）；`app/src/main/java/com/maodouchat/ui/screen/settings/ThemeEditorScreen.kt:52,85,224`；`app/src/main/java/com/maodouchat/util/ChatAppearancePreferences.kt:31-68`（16 种预设壁纸 + 自定义图片壁纸）。<br>**插件**：`app/src/main/java` 下无通用插件接口、插件加载器或沙箱机制（检索 `Plugin`/`ExtensionLoader` 仅命中 `MessagingV2EnvelopeProcessor` 等内部接口） | ① 主题编辑器目前为本地颜色槽位覆盖与部分 `.attheme` 键兼容，缺主题包分发/分享/预览与更多组件槽位；② 客户端与服务端均无面向用户的「插件体系」（清单、权限模型、沙箱生命周期、安装/启停）。**优先级：插件机制设计 P2；主题生态完善 P1** |
| 3. 机器人（Bot）能力 | **部分（REST 路由面宽，但偏「开关探测/服务消息」，缺 TG 完整互动生态）** | `server/src/main/kotlin/com/maodouchat/server/plugins/bot/`（共 261 个文件）；`docs/bot-developer-api.md:1-120`（创建/轮换 token、Webhook 签名与 outbox、`getUpdates`、`listCapabilities`、大量 `get*Flags`/`*z`）；`BotCallbackQueryRoutes.kt:15-36`（`getUpdates`）；`BotCommandWriteRoutes.kt:19-35`（`setMyCommands`）；`BotCallbackWriteRoutes.kt:24`（`answerCallbackQuery`）；`BotCoreSendRoutes.kt:58`（明文 service 通道，不读用户 E2EE 密文） | 已有基础 Bot API（发消息、命令集、回调应答、轮询/Webhook、群管理接口），但与 TG Bot API 差距明显：① 检索 `server/src/main/kotlin/com/maodouchat/server/plugins/bot` 无 `inlineQuery`/`answerInlineQuery`；② 无 Mini App / WebApp 容器与 `initData` 签名体系；③ 大量路由为 runtime flag 查询与 healthz 探测（`BotPresentationRouting.kt:87`），需收敛文档与真实交互能力，补齐 inline 模式、按钮键盘与客户端交互体验。**优先级：P1** |
| 4. 消息审查可配置开关（moderation） | **部分（动态/评论审核有开关与规则库；聊天消息本体默认不入审查）** | `server/src/main/kotlin/com/maodouchat/server/service/ModerationEngine.kt:10-41`（仅用于动态/评论：关键词规则先跑 + `RuntimeConfigService.isAiContentModerationEnabled()` 控制可选 AI 分类，未配置/失败时 fail-open；注释明确「聊天密文不进这里」）；`server/src/main/kotlin/com/maodouchat/server/service/RuntimeSettingsRegistry.kt:48`（`KEY_AI_CONTENT_MODERATION_ENABLED` 默认 `false`）；`server/src/main/kotlin/com/maodouchat/server/repository/ModerationRuleEvaluation.kt:30-53` 与 `ModerationRuleCrud.kt:58,96`（单条关键词规则有 `enabled` 开关与 `scope`） | ① 缺乏面向「整个审核引擎（含关键词规则）」的全局统一总开关（目前总开关只控制 AI 分类，关键词需逐条停用）；② 非 E2EE 通道（如频道/公开群/Bot 通道/系统消息）是否支持管理员按需开启审查策略未形成统一配置模型；③ 若希望在保障 E2EE 下支持举报/客户端侧过滤，仍缺可选方案。**优先级：P0（统一开关与默认策略清晰化成本低、收益高）** |
| 5. 在线状态 TG 向（last seen / privacy 等） | **部分（有粗粒度三档与隐私开关，缺 TG 级细化与模糊时间展示）** | `server/src/main/kotlin/com/maodouchat/server/model/PrivacyNearbyModels.kt:9-25`（`showOnline`、`showStatus`、`searchable`、`defaultPostVisibility`、`onlineVisibility`）；`server/src/main/kotlin/com/maodouchat/server/service/PrivacyService.kt:14-80`（`onlineVisibility` 支持 `everyone` / `contacts` / `nobody`）；`server/src/main/kotlin/com/maodouchat/server/service/CredentialService.kt:43-55`（精确 `lastSeen` 仅对「存在 1:1 会话」的 viewer 返回，否则为 0）；`RuntimeConfigService.kt:80,153-154`（`presence_enabled`、`secret_presence_block_enabled`、`secret_last_seen_block_enabled`） | 缺少 TG 标志性在线隐私能力：① 无「总是允许 / 永不允许」例外名单（Always Share With / Never Share With）；② 无模糊时间分档（`recently` / `within a week` / `within a month` / `long time ago`），且当前 `onlineVisibility` 与 `lastSeenVisible` 逻辑分散在 `PrivacyService` 与 `CredentialService`，尚未统一为互惠可见规则（隐藏自己后不可见他人精确时间）。**优先级：P1** |
| 6. 频道 / channel | **部分（已有基础类型与只读/订阅人数上限，缺 TG 频道完整特性）** | `server/src/main/kotlin/com/maodouchat/server/db/ChatTables.kt:10-11`（`chat_type`: `DIRECT / GROUP / CHANNEL / SECRET`）；`server/src/main/kotlin/com/maodouchat/server/messaging/v2/MessageAdmissionPolicy.kt:74-78,230`（普通成员在 `CHANNEL` 中只读）；`server/src/main/kotlin/com/maodouchat/server/plugins/conversation/ConversationCreateRoutes.kt:48-49,61,112`（受 `isChannelsEnabled()` 控制）；`server/src/main/kotlin/com/maodouchat/server/plugins/RoutingConstants.kt:17`（`MAX_CHANNEL_SUBSCRIBERS = 5_000`） | 相比 TG 频道缺少：① 公开 `@username` 频道发现与免登录/网页预览；② 绑定讨论群（评论区）；③ 频道阅读量/转发统计与签名署作者名；④ 超过 5,000 订阅的广播扩展机制。**优先级：P1** |
| 7. 第三方授权登录（OAuth 等） | **缺失** | 全库检索 `server/src/main/kotlin` 与 `app/src/main/java` 中 `\b(oauth\|OAuth\|OIDC\|openid\|SSO\|googleLogin\|githubLogin\|appleLogin\|wechatLogin)\b`，仅命中 `server/src/main/kotlin/com/maodouchat/server/auth/JwtConfig.kt:142` 一处注释（解释 JWT `scope` claim 的空格分隔格式）；无任何 OAuth/OIDC 路由、回调、绑定表或客户端按钮 | 完全缺失第三方授权登录（作为 Provider 的 OAuth2/OIDC 接入外部登录如 GitHub/Google/Apple/自建 Authentik/Keycloak，以及账号绑定/解绑 UI）。**优先级：P1** |
| 8. 服务端配置可自定义（runtime config） | **已存在（功能开关面很全，基础设施/安全参数仍偏 env-only）** | `server/src/main/kotlin/com/maodouchat/server/service/RuntimeConfigService.kt:24-164`（`SystemSettings` 表持久化 + 不可变 `AtomicReference` 快照 5s TTL 缓存，约百余个 `KEY_*` 开关与数值上限）；`server/src/main/kotlin/com/maodouchat/server/service/RuntimeSettingsRegistry.kt:35-156`（单一事实源类型/默认值/范围注册表，供管理后台渲染类型化编辑器） | 已有很完整的运行时开关体系，但差距在于：① 数据库/Redis/端口/SMTP/TURN/限流阈值/存储配额/审核上游等运维配置仍仅通过 `docker-compose.yml` 环境变量传入，不支持后台热改或明确标记 `restartRequired`；② `RuntimeConfigService` 与 `RuntimeSettingsRegistry` 中存在 `@Deprecated` 退役键（如 `chat_export_enabled`、`nearby_enabled`）与少量历史命名混杂，需梳理分组与暴露面。**优先级：P1** |
| 9. 水印式消息加密（watermark） | **部分（已有图片与密聊整页 DWT+SVD 盲水印，但无「想曰」式文本/消息级加密水印）** | **已有**：`app/src/main/java/com/maodouchat/ui/component/SecretPageBlindWatermark.kt:17-68`（密聊整页 DWT+SVD 不可见盲水印 Overlay）；`app/src/main/java/com/maodouchat/watermark/SecretImageWatermark.kt:19-66`（图片嵌入/提取）；`server/src/main/kotlin/com/maodouchat/server/watermark/`（11 个文件：`Dct8.kt`、`FrequencyWatermark.kt`、`AdminWatermarkExtractor.kt` 等）。<br>**缺失**：全库检索 `想曰\|xiangyue\|stego\|text.?watermark\|文本水印` 零匹配；`ZWSP` 仅出现在测试边界用例中 | 目前只有「视觉媒体/页面级盲水印（防截屏溯源）」，没有面向普通文本消息的隐写/水印式加密协议（例如将载荷编码进文本或支持「想曰」风格的零宽/可验证水印密文编解码与密钥管理）。需先明确产品语义（是溯源水印还是可逆文本加密）再设计算法与端到端兼容性。**优先级：P2（需先定规格）** |
| 10. 语音转文字（STT） | **已存在（客户端 BYO OpenAI 兼容接口）** | `app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailAiVoiceAnalysis.kt:18-120`（密聊禁用、受 `RuntimeFlags.AI_MASTER` 控制、本地读取缓存音频 base64 后调用 `LocalAiGateway.transcribe`）；`app/src/main/java/com/maodouchat/ui/component/MediaVoiceBubble.kt:336-422`（气泡内联转写入口、展开/复制） | 主链路已可用，但差距在于：① 强制依赖用户自配 OpenAI 兼容 `/audio/transcriptions` 接口（服务端无可选自托管 Whisper/STT 代理）；② 无端侧离线模型（如 whisper.cpp/Sherpa-ONNX）支持，无网络/未配 API Key 时不可用；③ 音频以 base64 传递，长语音缺少流式/分片与本地缓存复用上限控制。**优先级：P2** |
| 11. 其他 TG 功能差距 | **部分（基础 IM/群聊/E2EE 较齐，缺若干 TG 高阶生态能力）** | 已有：`docs/feature-inventory.md` 与 `docs/telegram-parity.md` 记录了单聊/群聊、文件夹、置顶/归档、定时/阅后即焚、反应/投票/接龙/PK、音视频通话（WebRTC mesh）、密聊、Signal E2EE、TOTP 2FA、多设备。<br>缺失：`server/src/main/kotlin` 检索 `forum\|story\|stories\|mini.?app\|web.?app\|supergroup` 无对应业务模块（`topic` 仅用于群接龙 `GroupChains.topic`） | 除去用户明确排除的支付外，主要缺口：① **Forum / 群话题（Topics）**；② **Stories（限时动态圈子）**；③ **Mini Apps / WebApp 容器**；④ **大群 SFU 音视频会议**（当前为 1:1 + 群 mesh）；⑤ **iOS / 桌面 / Web 完整聊天客户端**（目前仅 Android + 官网/管理后台）；⑥ **Sealed Sender 与 PQXDH** 仍为半成品/未全量接通。**优先级：Topics / 跨端 P1–P2，其余按需求排期** |
| 12. 可自定义化（整体） | **部分** | 客户端：`ThemeStyle.kt`、`CustomThemeStore.kt`、`ChatAppearancePreferences.kt`（主题/强调色/气泡圆角/壁纸/字号）、`util/RuntimeFlags.kt`、`ui/screen/settings/SettingsServer`（运行时切换服务器地址）。服务端：`RuntimeSettingsRegistry.kt` | 配置维度分散在：本地 `SharedPreferences`、`/api/client-prefs` 云同步、服务端 `SystemSettings` 与 `.env` 四层，缺少统一的「导入/导出个人配置与外观包」以及面向用户的可视化自定义工作台（例如滑动动作自定义、布局密度开关）。**优先级：P1** |
| 13. 性能（服务端与客户端） | **部分（已有局部基线与回归测试，缺乏端到端真机与高并发压测基线）** | 客户端：`docs/perf-baseline-2026-12-14.md:40-118` 记录了 JVM 重组计数回归门禁（骨架屏/输入三点 `scopeEnters` 压至 0），但同文档 `:30-36,82-98` 明确记录「emulator SwiftShader 无分辨力、真机 janky 数字未拿到」。服务端：`RuntimeConfigService.kt:29-34`（无锁 `AtomicReference` 快照读）、`SchemaMigrationIndexes.kt` 已有关键索引，但无标准化 QPS/延迟/内存压测报告 | ① 缺真机稳定的 `gfxinfo` / Macrobenchmark 帧率与冷启动基线；② 缺服务端单机/多节点并发 WebSocket 与数据库负载压测数据（支撑「保障性能最高」目标）；③ 大文件（如 `ChatDetailViewModel` / `ChatDetailScreen` / `admin.js`）维护与潜在重组范围仍偏大。**优先级：P0（先建可复现压测与真机基准，再做针对性优化）** |

---

## 下一步最值得做的切片（按 P0 / P1 / P2）

### P0（低风险、高确定性、先立规矩与基准）

1. **消息审查总开关与策略收敛**：在 `RuntimeConfigService` / `RuntimeSettingsRegistry` 增加统一的「关键词审查总开关」（当前仅 AI 分类有 `ai_content_moderation_enabled`），明确区分「动态/评论（默认可配）」「非 E2EE 公开/频道/Bot 通道」「E2EE 聊天（不进服务端审查）」，并在管理后台一处展示与启停。
2. **真机与服务端性能基准落地**：补齐真机 `gfxinfo`/冷启动基准与服务端（单机 H2/Postgres + 并发 WebSocket）基线压测脚本与报告，避免无数据盲目优化；同时为 `RuntimeConfigService` 清理或归档已退役 `@Deprecated` 键。

### P1（核心 TG 向体验与自托管能力补齐）

3. **在线状态 TG 向完善**：在 `PrivacyService` 与 `CredentialService` 之间统一可见性规则，补齐「总是允许 / 永不允许」例外名单、模糊时间档位（最近 / 一周内 / 一月内 / 很久以前）以及互惠可见机制。
4. **第三方授权登录（OIDC / OAuth2）**：在服务端新增可配置的通用 OIDC 登录路由（支持回调校验、状态防 CSRF、与现有邮箱账号绑定/解绑，配置项走 runtime config 或 env），并在 Android 登录页按服务端返回的能力动态展示入口。
5. **频道核心体验补齐**：在现有 `CHANNEL` 类型之上，补齐公开 `@username` 链接与基础发现页、阅读数统计与作者署名开关、以及可选绑定讨论群（评论区）。
6. **Bot 生态实用化切片**：在现有 261 个 bot 路由文件基础上梳理并对外输出清晰的 `listCapabilities` 能力集，优先补齐 TG 常用的 Inline Query 基础链路与客户端按钮/键盘交互反馈，而非继续堆叠 flags/healthz 探测路由。
7. **主题与本地自定义深化**：在 `CustomThemeStore` 与 `ThemeEditorScreen` 上补齐完整 `.attheme` 键映射覆盖率、主题包导出/分享与实时预览，以及个人外观/交互偏好的本地备份导入导出。
8. **单机超轻量部署模式**：提供不强制依赖 Redis 的精简自托管 compose profile（或评估 SQLite/轻量 Postgres 方案），并在文档中明确区分「单机极简」与「多节点横向扩容」两套拓扑。

### P2（高成本架构演进与需先定规格项）

9. **「想曰」式水印消息加密规格与原型**：先确定协议定义（载荷来源、可逆加密 vs 不可见溯源水印、与 Signal E2EE 正文和跨客户端显示兼容关系），再实现独立的纯 Kotlin 编解码库与测试向量。
10. **去中心化联邦（Federation）与插件沙箱、离线 STT**：
    - 联邦协议：需独立设计服务端身份签名、跨实例发现与消息路由模型（不建议在单机主链路尚未收敛前强上）；
    - 插件体系：先定义只读/UI 扩展点与安全沙箱边界（避免动态代码执行带来安全风险）；
    - 离线语音转文字 & 群 Topics / Stories / Mini App：按产品优先级分期排入路线图。
