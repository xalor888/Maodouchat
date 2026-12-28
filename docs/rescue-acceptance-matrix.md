# Maodouchat 复核整改验收矩阵（Round 68 快照）

> 用途：把独立复核提出的**每条意见**映射到「当前状态 + 可复核证据 + 复核命令」，供验收者逐条核对。
> 本文只记录**有代码或实跑输出支撑**的结论；未完成项显式标注「未完成」，不做模糊表述。
> 数字快照：2026-12-23（HEAD `807a6d9d1`）。逐提交历史见 `docs/rescue-progress.md`，状态看板见 `docs/rescue-status-report.md`。

## A. Phase 2 核心重构

| 复核意见 | 当前状态 | 证据 / 复核命令 |
|---|---|---|
| 模块 12 个，目标 4 个 | **已达成：4 个** | `./gradlew -q projects` → `:app` `:core` `:domain:core` `:feature:matrix` |
| `BotRoutesAssembly.kt` 手工串联 261 个路由文件 | 已收敛：bot 表驱动 **38 个表文件**（表内 `path = ` 字面量 147 条，逐条可 grep；运行时候选 `ApiRouteSurfaceSnapshot` 中 `/api/bot/*` **247 条**），admin 另 20 条 / 3 张表；`bot/routes/` 有 **2 个**非同构路由文件（多数已只是薄装配或单路由）；运行时 `/api/bot/*` **247 条** | `ls server/src/main/kotlin/com/maodouchat/server/plugins/bot/table/*.kt \| wc -l` → **38**；`ls …/bot/routes/*.kt \| wc -l` → **2**；`grep -c ' /api/bot/' ApiRouteSurfaceSnapshot.kt` → **247**；运行时基线 `ApiRouteSurfaceSnapshot.kt` **598**（含 Inline Query / WebApp / 频道评论等真实新端点） |
| admin 92 个路由文件 | **已表驱动 20 条 / 3 张表**，其余非同构 | `server/src/test/kotlin/com/maodouchat/server/admin/*RouteTableTest.kt` 三套 |
| 无 `SERVER_PROFILE=lite\|full` | **已落地**（默认 full；lite 不注册 Bot/Admin/Developer 路由面，非法值 fail-closed） | `bb49e5589`；`config/ServerProfileConfigTest`；lite 实跑证据见 `docs/rescue-progress.md` Round 41（`/health/ready` 200、`/admin/stats` 404、`/api/bot/health` 404） |
| `ChatDetailViewModel` 631 行 | **已拆：610 行（当前实测）+ AI/已读/位置三 Store**<br>`wc -l app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailViewModel.kt` | `e4e60ddeb`；`ChatDetailViewModel*Store` 文件 |
| `WebRTCManager` 1189 行 | **已拆：395 行 + Media/Peer/GroupCall 三控制器** | `fcd7e07d8`；`WebRTCManager*Controller` 文件 |
| `MaodouchatApp` 663 行 | **已拆：360 行 + `bootstrap` 协调器/后台维护 + `di/AppGraph` + `di/AccountSessionComponent`** | `9a3051647`、`71608d03f` |
| `plugins` 物理子包 | 已搬 `routes/parse/assembly/table/support`（bot 227 + admin 86 = 313 文件 R100 纯重命名）；**未做**：真实 Kotlin `package` 声明 | `f850f2f87` |

## B. Phase 4 统一事件流

| 复核意见 | 当前状态 | 证据 / 复核命令 |
|---|---|---|
| 无单同步游标 / 群密文单份+指针 | **已实现**：迁移 v17 `user_events`（id 即 pts）+ `user_sync_points`；群消息 O(1) 哨兵（`user_id="*"`）；`GET /api/v2/sync`、`POST /api/v2/sync/ack` | `bd1be1a7b`；`UserSyncRoutesTest`；真库 `PostgresUserSyncCursorConcurrencyTest` |
| 生产事件覆盖 | CONVERSATION（含**新建会话** `payloadRef=created`）· PRESENCE（翻转 + 30s 节流）· MESSAGE/GROUP_MESSAGE | `b07617aaa`、`693600135`、`ad35db554` |
| 保留窗口清理 | `purgeEventsOlderThan`（1..365 天、分批 1000/批、JobLease 6h）+ 迁移 v18 索引（真库 10 万行：Seq Scan→Index Only Scan，约 468×） | `02f01a3df`、`5696fe646` |
| 群事件入群时间截断 | `EXISTS ... created_at >= joined_at`；且 **`joined_at` 陈旧默认值已移除**（遗漏赋值立刻 NOT NULL 失败） | `7f669f8e8`、`2e8066db1`、`ChatParticipantJoinedAtContractTest` |
| 实网联调 | **`scripts/sync-http-e2e.sh`：当时 **25 断言**全 PASS（现总 **51**）**（真服务端 + 真 HTTP + 真 WS：设备绑定 409、pts 递增、分页、ack 不回退、续拉、会话过滤、跨用户/群哨兵隔离、PRESENCE 与 30s 节流、Bot 群消息 `GROUP_MESSAGE` 与非成员隔离、Bot 私聊 `MESSAGE`、非法参数 400、清理无残留） | `bash scripts/sync-http-e2e.sh`；证据 `docs/sync-http-e2e-evidence.md` |
| E2EE 密文信封路径 | **已完成**（`b5b1ac53a`）：libsignal 真加密 → `POST /api/v2/messages` 202 → u1/u2 双方 `MESSAGE` 事件、非成员不可见、三类负向 4xx 且不写事件；当时 **30 断言**全 PASS（现总 **51**）（后续 `29d414415` 扩展到 37 断言，含解密回环与群哨兵） | `bash scripts/sync-http-e2e.sh`；`docs/sync-http-e2e-evidence.md` |
| 解密回环 + 群哨兵 | **已完成**（`29d414415`）：u2 收件箱取密文并经 libsignal 解出原文、ack 后不再返回；群聊 `SENDER_KEY`+`DATA` 真实密文 → 成员共享同一 `GROUP_MESSAGE` 哨兵、非成员不可见、错误 `groupRevision` 409 且不写事件 | `bash scripts/sync-http-e2e.sh`（当时 37 断言；现总 51） |
| 多设备独立游标 | **已完成**（`2e19e4cb0`）：第二会话 + device2 密钥上传 + device1 真 Curve25519 签名确认 → 两设备各自 ack 与「不带 since 续拉」互不影响，ack 不回退 | `bash scripts/sync-http-e2e.sh`（当时 42 断言；现总 51） |
| 群扇出 + 群接收侧解密 | **已完成**（`0783908b2`）：3 名人类成员共享**同一** `GROUP_MESSAGE` 哨兵（O(1)）；u2/u3 各自处理 SKDM 后 `GroupCipher.decrypt` 解出同一明文 | `bash scripts/sync-http-e2e.sh`（当时 51 断言；现总 51） |

## C. OIDC 硬防护

| 复核意见 | 当前状态 | 证据 / 复核命令 |
|---|---|---|
| 只校验字面量 IP（DNS 可绕过） | **已修**：发请求前 `InetAddress.getAllByName` 解析，任一地址命中回环/私网/链路本地/未指定/组播/CGNAT/ULA 即拒 | `d3f950517`；`auth/OidcProviderClientTest` |
| JWKS 强刷无冷却 | **已修**：`jwksForceRefreshCooldownMs` 默认 30s，冷却内 `force` 返回缓存 | `d3f950517`；`auth/OidcProviderClientTest` |
| Android `pendingAttempt` 仅内存 | **已修**：持久化到 SharedPreferences（只存 baseUrl + startedAt），进程重建可恢复、一次性消费 | `290a62300` / `1f2eb9980`；`app/src/test/java/com/maodouchat/login/OidcCallbackBusPersistenceTest.kt` |
| 真机浏览器→App E2E | **未完成**（本机无真机/模拟器） | — |

## D. 生产数据库与关键链路验证

| 复核意见 | 当前状态 | 证据 / 复核命令 |
|---|---|---|
| `test` 排除 postgres 标签、无 Postgres XML | **已有独立任务与实跑 XML**：`postgresIntegrationTest` **26 suites / 73 tests / 0 failed**（真实 PG 16.16 本机实例，Round 252 `--rerun-tasks` 复跑） | `POSTGRES_TEST_DATABASE_URL=… ../gradlew postgresIntegrationTest`；`server/build/test-results/postgresIntegrationTest/` |
| v12–v18 迁移矩阵 | 覆盖（空库→最新、旧库只补缺失版本、并发只记一次、升级数据保留） | 同上 |
| OIDC 服务端/客户端测试复跑 | **Round 254 实测**：服务端 8 suites / 80 tests / 0 fail、客户端 3 suites / 17 tests / 0 fail（覆盖 SSRF 全地址校验、JWKS 30s 强刷冷却、`pendingAttempt` 跨进程持久化） | `../gradlew test --tests '*Oidc*'`（server）；`./gradlew :app:testDebugUnitTest --tests '*Oidc*'` |
| 5000 人频道 EXPLAIN | **已跑**：点查命中 `pk_chat_participants` / `idx_chat_participants_user_id`（0.002–0.0xx ms），含对照组 | `adbda91cc9`（Round 20 报告内表） |
| Redis 集成 | **已完成本地实测**（`brew install redis` 8.12.2 → 临时实例随机端口 → `redisIntegrationTest` **1 suite / 1 test / 0 failed**）；一键脚本 `bash scripts/redis-integration.sh`（未设 `REDIS_TEST_URL` 时自动起临时 redis 并清理）；CI 早已有 `redis` service 并跑 `redisIntegrationTest` | `bash scripts/redis-integration.sh`；`server/build/test-results/redisIntegrationTest/` |

## E. 用户愿景

| 愿景项 | 状态 | 证据 |
|---|---|---|
| 通用插件体系（声明式） | **已落地**：`maodou-plugin/1` 纯数据清单（禁 script/code/eval/wasm/dex，深度≤32、≤256KB）、主题槽位快照回滚、装饰规则、SAF 导入；装饰徽标已渲染到气泡（后台增量缓存、组合期零重算） | `d3590c933`、`9e50194a0` |
| 插件来源完整性 | **已落地**：可选 `signature`（ECDSA P-256）+ **TOFU 公钥固定**+「信任新公钥」确认弹窗 + 指纹展示；换 key/降级安装均拒绝 | `5a3ecc0f1`、`5ebd1d02f` |
| 消息级「想曰」水印 | **端到端可用**：`mw/1` 可逆载荷 + HMAC；开关（默认关）；出站嵌水印/本地保持原文；**`kw/1` 跨设备密钥分发**（首次按 `(chatId,kid)` 注入一次）→ 接收侧剥离 + 对端命名空间 TOFU 存钥 → 气泡「可验证溯源水印」徽标 + 详情 | `2473547e3`、`db0c9d88c`、`e98fb224f`、`ac2aebc9c`、`570403ee9` |
| Bot Inline Query | **服务端 + 客户端闭环**：用户发起/拉取 + bot `answerInlineQuery`（内存注册表 TTL 120s/4096）；附件菜单入口 + 查询弹窗（300ms 防抖、PENDING 轮询、六态、重试），点击结果复用既有发送链路 | `ea208adf7`、`6921dd9c9` |
| Stories（文字 + 图片 + 语音 + 视频 + 互动 + 治理） | **服务端 + 客户端跨设备闭环**：迁移 v23 三表 + v26 图片媒体列/唯一索引 + v27 `story_reactions` + v30 语音时长；可见性/密友/拉黑/过期/孤儿/配额/账号注销清理、`STORIES_CHANGED` 轻量实时刷新；图片重编码剥离 EXIF，语音校验 M4A/MP4 音频轨/1.5MB/30s，视频校验 MP4 音频与显示轨/8MB/30s/4K 并以流式二进制落盘；三类媒体按故事可见性实时鉴权；客户端离线缓存、选图/压缩、语音录制/播放、视频选片/首帧预览/限时离开缓存/播放器与查看者弹窗；举报复用现有工作流并支持管理员删除/作者限制/审计与 `alreadyGone` 结案，自动化审核策略仍待 | `0c96d3fab`、`2fae3be82`、`be772ded9`、`995e735ee`、`docs/stories-e2e.md` |
| 聊天记录安全导出 | **聊天详情可用的 SAF 导出闭环**：JSON/文本与近期 200/2000 本地解密范围，跳过系统/过期消息、剥离密钥/附件与 `<meta>`、脱敏阅后即焚/撤回内容；步骤验证、账号/会话中途失效复核、流式写入、取消/失败清理与资源关闭；不导出媒体文件，密聊/锁定会话拒绝 | `21020fd4a` |
| 群聊 Topics | **端到端闭环**：迁移 v24 元数据/归属两表 + v25 已读状态表；群成员/角色/禁言/关闭权限、消息归属、话题内直发（V2 `topicId` 同事务原子归属，不改 E2EE 信封）与话题级未读/已读水位；单话题/全部已读 API、本人多端 `CHAT_TOPIC_READ_CHANGED`、未读筛选/分隔线/首条定位/顶栏角标；服务端只读传输元数据，不读取信封/正文；非群聊保留本地模式；通知标题带话题名，点击可定位到具体话题与消息（失败/已删回退主会话）；逐消息已读回执仍缺 | `2e0b48f91`、`36e7d7b87`、`docs/topics-e2e.md` |
| 频道多发布者权限 | **服务端 + 客户端一致**：V2 `DATA` 准入与频道附件上传统一允许 `OWNER`/`ADMIN`、普通订阅者只读，禁言/信封覆盖校验保持；频道署名偏好已升级为 per-user/per-channel 跨设备同步（迁移 v29 + 用户级事件 + 离线队列）；频道统计由服务端权威聚合（`GET /api/channels/{chatId}/stats?timezone=...`，零迁移、SQL 侧 `eligible_posts` CTE + 有界窗口/阅读聚合与 Top 5，不读密文/正文/评论/Star/反应）；公开频道目录完成治理闭环（`/api/public/channels`、`/api/admin/channels`、PUBLIC/HIDDEN/BANNED、停权与封禁联动、`GET /ch/{username}`/`/channels` 轻量 HTML、ETag/限流/CSP），管理后台已接入「频道治理」页面（搜索/筛选/分页/状态变更/审计抽屉/键盘焦点陷阱）；仍保留 >5000 订阅广播扩展作为后续项 | `d40fc0068`、`911fab15f`、`9fdc37967`、`f15dfa93e`、`9cfe33f93`、`46d9647c2` |
| **语音转文字**（语音消息转写） | **已落地（客户端链路 + 网关调用）**：`ChatDetailViewModel.transcribeVoiceMessage`（`ChatDetailAiVoiceAnalysis.kt`）→ `LocalAiGateway.transcribe(context, audioBase64, mimeType)` → `LocalAiFileTasks.transcribe`；入口在语音气泡菜单（`MediaVoiceBubble` 的 `chat_transcribe`），并有 `PendingAiAction.TranscribeVoice` 走统一的 AI 操作跟踪。**三道守卫**：密聊会话直接拒绝（解密明文不得送服务端 AI）、`RuntimeFlags.AI_MASTER` 关时提示未开启、同一消息在途去重。用例：`ChatAiOperationModelTest`。**产品口径**：转写发生在"AI 提供方"这一层，服务端没有独立的 ASR 端点——所以它的可用性取决于配置的 AI 服务，不是一个自研语音模型 | `ChatDetailAiVoiceAnalysis.kt`、`LocalAiGateway.kt`、`LocalAiFileTasks` |
| 类 TG bot/频道/在线状态/第三方登录/审查 | 在线状态（presence-exceptions/last-seen 档位）、频道 @username + 阅读数、OIDC 登录、可配置消息审查均已落地 | 见 `rescue-status-report.md` §3 |
| 频道讨论群 / 评论（全部） | **已完成**：绑定 v19 + 评论 v20 + 编辑时间 v21；客户端面板/CRUD/已编辑/评论数角标/`CHANNEL_COMMENT` 通知/面板静默刷新/**@提及**（`core` 的 `MentionScanner` 单一实现 + 通知 + 主题色高亮）/**服务端裁定的 `canDelete`**（管理员可删他人评论，编辑仍限作者）/讨论群镜像 B8 | `4d858e31b`、`849c211e2`、`23e41896e`、`ce5749e1a`、`34733e633`、`3a107b029`、`9c010a318`、`4fa6d295d`、`ad55d29d1`、`3f99fe3de`、`7d78816d4` |
| 水印非对称签名 | **已完成**：ECDSA P-256 六步全链路（原语 → `sw/1` 帧 → 密钥存储 → 发送签名 → 接收三档校验 → 三档徽标） | `00759dd42`→`6e33ff715` |
| ActivityPub S2S 联邦 | **已完成**（按能力列举，不写"第 N 片"这类不可复核的计数）：入站验签 / Digest / 时钟偏移 300s / 重放票据（`DbActivityPubReplayGuard`，**跨实例落库**，协程事务与原子去重）/ 远端取钥 / Follow·Accept·Undo 双向 / 出站签名 + 队列（内存与 `DbActivityPubDeliveryQueue` 两实现，协程事务、并发重试与列投影）+ worker + HTTP + 退避策略 / 启动装配 / **频道侧主动关注入口** `POST /api/channels/{chatId}/federation-follow` / **出站 SSRF 策略** `FederationOutboundGuard` / **双实例端到端回路测试**。单开关 `FEDERATION_INBOUND_ENABLED` 默认关闭。 | 代码：`plugins/public/`、`db/FederationTables.kt`、`common/FederationOutboundGuard.kt`；测试：`ActivityPubTwoInstanceLoopTest`、`ActivityPubInboxProcessorTest`、`ActivityPubPersistenceBehaviorTest`、`FederationOutboundGuardTest`、`ChannelFederationFollowRouteTest`；提交：`01c60240a`、`fef1d4d4a`、`ce003901b` |
| **仍未做** | ① ~~Bot Mini App **客户端容器**~~ **已落地**（`BotMiniAppScreen` WebView + `BotMiniAppPolicy`，initData 走 fragment；服务端 `ff8c8be31` initData 签发/校验 + 入口 URL 设置/带出）；② ~~**Matrix S2S（真 homeserver 侧）**~~ **已在真 Synapse 上跑通 E2EE live 用例**（`bash scripts/matrix-homeserver-e2e.sh`：colima+docker 起 Synapse → `adb reverse 18008` → 模拟器跑 `:feature:matrix:connectedDebugAndroidTest` → **7 用例 / 0 失败 / 2 跳过**，其中 `MatrixE2eeLiveTest#two_accounts_text_and_image_are_encrypted_and_decryptable` 与 `MatrixSameAccountVerificationTest#same_account_two_devices_verify_then_decrypt` **真跑通了**；2 条跳过是 `@Ignore`，原因是 matrix-rust-components 0.4.59 的 FFI 缺口，不是环境）；**仍未做**：跨用户 master-key 固定 / 房内验证（被同一 FFI 缺口阻塞）；③ 真单**文件**二进制（需 GraalVM native-image，本机未安装；自包含 app-image 已落地）；④ ~~插件 WASM 沙箱~~ **沙箱内核已落地**：`server/.../plugins/wasm/PluginWasmSandbox.kt`（纯 JVM 的 Chicory 1.7.5，零 JNI/无平台原生库）+ `PluginWasmSandboxTest` **8 条**边界用例——纯计算可跑通、**未授权导入在实例化前被拒**、死循环被墙钟切断、**超时后 Wasm 线程确实结束（不泄漏占满 CPU 的线程）**、垃圾字节不抛异常。**仍未做**：把它接到插件清单/加载器（执行链）与客户端侧；⑤ ~~真机 UI 冒烟~~ **已在模拟器上跑通**（`kd2` AVD，Android 16/arm64：`connectedDebugAndroidTest` **350 用例 / 0 失败**，另 56 条 e2e 用 `Assume` 门控、由 `scripts/two-device-http-e2e.sh` 单独跑出 **54/0**）；**OIDC「浏览器 → App 回跳」已在模拟器上端到端跑通且可复跑**：`bash scripts/oidc-browser-handoff-e2e.sh`——起本地假 IdP（`/authorize` 302 到 `maodouchat://oidc?oidc_code=…`）→ 模拟器内 Chrome 打开 → Chrome **跨应用**拉起 `com.maodouchat/.MainActivity`（logcat 断言 `BROWSABLE … cmp=com.maodouchat/`）→ **0 条 FATAL**，脚本输出 `PASS`。另：`am start` 直接喂深链也能冷启动成功。**仍缺**：真实 IdP（如 Keycloak/Auth0）的完整授权码换 token 链路——**且本机无法用"本地假 IdP"补齐**：生产 OIDC 客户端强制 https，且 `validateResolvedHost` 会拒绝解析到回环/私网的任何域名（`allowLoopbackHttp` 在生产路径从不置 true，见 `OidcProviderClient`），所以 `https://localhost` 的 IdP 会被自家 SSRF 防线挡掉——这是**设计正确**的结果，不是缺测试。证据：`OidcResolvedHostGuardTest` 三条域名用例（Round 292 补）。要真正跑通这一段，需要一个**公网可达的 https IdP**；⑥ ~~B1 频道侧「关注对端」入口~~ **已完成**（`01c60240a`：`POST /api/channels/{chatId}/federation-follow`，`followRemote` 已有生产调用方） | — |

## F. Maodouchat_Matrix 分支

| 复核意见 | 当前状态 | 证据 |
|---|---|---|
| branch 6 ahead / 476 behind，未合入 | **内容已合入**：phase 1–2 merge commit `0b9ee36a9`；**phase 3 内容**逐文件对齐合入 `1ffc99193`（46 文件 +3454/−190） | `git log` / 逐文件比对记录见 `docs/rescue-progress.md` |
| git ancestry | **已闭合**（`3ff1aeca8`：真实 `--no-ff` 合并，冲突取我方版本后零内容差异；分支当时领先 16 提交/落后 368） | `git merge-base --is-ancestor origin/Maodouchat_Matrix HEAD; echo $?` → **0** |

## G. 测试与门禁（本机实跑，可复核）

| 范围 | 结果 | 复核命令 |
|---|---|---|
| server 全量 | **1938 tests / 0 failed**（448 + 37 suites） | `cd server && ../gradlew test testSharedJvm` |
| 真实 PostgreSQL | **26 suites / 73 tests / 0 failed** | 见 §D |
| 真实 Redis | **1 suite / 1 test / 0 failed** | `bash scripts/redis-integration.sh` |
| `:app:testDebugUnitTest` | **6786 tests / 0 failed / 1 skipped** | `./gradlew :app:testDebugUnitTest` |
| `:core:test` | **1517 tests / 0 failed** | `./gradlew :core:test` |
| `:domain:core:test` | **7159 tests / 0 failed** | `./gradlew :domain:core:test` |
| `:feature:matrix:test` | **81 tests / 0 failed / 1 skipped**（skip 为需真实 homeserver） | `./gradlew :feature:matrix:test` |
| 字符串 parity | zh = en = **3592** | `python3 scripts/check-string-parity.py` |
| 路由集合不变量 | `/api` 运行时 **631**、源码字面量 **244**、**非 `/api` 公开面 57 条**、bot 表驱动 **38 张表**（运行时 `/api/bot/*` 247 条） | `ServerAuthzSurfaceRouteTest`、`ApiRouteSetInvarianceTest`、`RouteRegistrySplitTest`、`NonApiSurfaceRouteInvarianceTest` |
| Phase 4 实网 e2e | **51 断言全 PASS** | `bash scripts/sync-http-e2e.sh` |
| 自包含产物冒烟 | 236MB app-image + 4 行 PASS | `cd server && ../gradlew jpackageImage && bash scripts/smoke-app-image.sh` |
| 文档一致性 | 九类指标同值 + 六处章节 + **已退役陈述黑名单** | `python3 scripts/check-doc-consistency.py` |
| **一键快检** | **12 项全 PASS**（4 道门禁 + 模块数=4 + 表文件≥27 + 非 `/api`=54 + **维护模式全局写拦截** + ancestry） | `bash scripts/verify-fast.sh` |
| 内部组件伪造广播 | **已修并回归（两处）**：`exported=false` 在 API 36 上**挡不住 shell uid 的显式广播**（实测 `am broadcast` 送达并拉起 `MainActivity`），且 `getSentFromUid()` 未 opt-in 时返回 `-1` 使 uid 校验天然 fail-open。已加**不可伪造 token 门禁**（私有 prefs 里的随机值）：`ConversationWidgetProviderInstrumentedTest` 3/3；**同一洞的第二处** —— 通知快捷回复（`NotificationQuickReplyReceiver`，`ACTION_REPLY` 会**真发出一条消息**）原先也依赖同一句错误假设，现已一并要求 token；RemoteInput 的 fillIn 合并不丢 extras（instrumented 350/0 佐证）。机制抽成 `security/InternalIntentToken` 供两处共用 | `ConversationWidgetProviderInstrumentedTest`、`NotificationQuickReplyReceiverTest`、`security/InternalIntentToken.kt` |
| 事件契约对齐 | `UserEventKind↔SyncEventKind`（5）+ `UserEventPayloadRef↔SyncPayloadRef`（4） | `python3 scripts/check-event-kind-alignment.py` |
| Phase 4 实网 e2e | **51 断言全 PASS**（E2EE 密文信封、1:1 解密回环、群哨兵 O(1) 扇出、多设备独立游标、群接收侧 GroupCipher 解密） | `bash scripts/sync-http-e2e.sh` |
| 服务端能力位 | **`GET /api/server/info` 返回 `features{bots,developer,admin}`**（lite 全 false、full 全 true）；客户端解析为 `ServerInfo.botFeaturesAvailable` 等（缺省 true，前向兼容旧服务端），设置页据此隐藏「我的机器人」入口——Round 310 记录的"lite 上点进去 404"落差已消除 | `LiteProfileSurfaceTest`（lite/full 双档断言）、`ServerInfo` 模型 |
| lite 单容器 | **用仓库自带的 `deploy/docker-compose.lite.yml` 真起容器验证（可复跑）**：`bash scripts/lite-compose-e2e.sh` → `/health/ready` **200**、`/api/health` **200**、`/admin/stats` 与 `/admin` 与 `/api/bot/health` 均 **404**（档位按承诺关闭）、容器内 `/data/maodouchat.mv.db` **已创建**（嵌入式 H2，无 PostgreSQL/Redis）；脚本输出 9 个 ok + `[lite-e2e] PASS` | `bash scripts/lite-compose-e2e.sh`（前置 `./gradlew :server:installDist` + `colima start`） |
| 自包含单产物（自带 JRE） | **已落地并实测**：`jpackageImage` → 236MB app-image；`scripts/smoke-app-image.sh` 四行 PASS | `cd server && ../gradlew jpackageImage`；`bash scripts/smoke-app-image.sh` |

## H. 已知不稳定与限制（诚实记录）
- **已知 flaky（Round 235 实测）**：`PostgresLargeChannelPlanTest."5000-member channel critical queries use indexes on PostgreSQL"` 会**偶发**失败——断言要求命中 `pk_chat_participants`，但规划器在统计信息不同时会选 `idx_chat_participants_user_id`（**同样是索引扫描**）。单跑通过、`--rerun-tasks` 全量重跑通过。判定为**断言脆弱**而非功能缺陷；**已修复（Round 236）**：改为接受任一候选索引，断言目的回归到"不得退化为 Seq Scan"。
- **已知 flaky（Round 184 实测）**：`com.maodouchat.push.PushKeepAliveServiceTest."timeout stops service and prevents daemon resurrection"` 在全量运行中偶发 `io.mockk.MockKException: Bad recording sequence. State: SafeLoggingState`；**单独运行通过**（`./gradlew :app:testDebugUnitTest --tests 'com.maodouchat.push.PushKeepAliveServiceTest'`）。判定为测试隔离缺陷（MockK 静态 mock 状态跨用例泄漏），非产品缺陷；修复方向：在该类加 `@Before/@After` 清理 `mockkStatic` 或改为 `mockkObject` 显式 `unmockkAll()`。

- **已知 flaky（Round 387 实测）**：`com.maodouchat.ai.agent.AgentTaskReminderEndToEndTest."agent created task with due text lands in the reminder queue"` 在 `verify-all` 的「客户端四模块全量」阶段出现 1 次 `io.mockk.MockKException: Bad recording sequence`（栈顶 `TokenManager.getInstance` ← `AccountScopedPrefs.of`，在其 `@Before` 的 `every { TokenManager.getInstance(any()) }` 录制期）。**单独运行通过、紧接着的全量 `:app:testDebugUnitTest` 重跑 6400/0 通过**；与上面 `PushKeepAliveServiceTest` 同属 MockK 静态 mock 状态跨用例泄漏（该类 `@Before` 里 `mockkObject(TokenManager.Companion)`，`@After` 才 `unmockkAll()`），非产品缺陷。修复方向：把 `TokenManager` 的静态 mock 收进共享的 JUnit 规则 / 串行执行该类的 mockk 用例。
- `PushKeepAliveServiceTest` 曾在一次全量运行中出现 1 条 MockK 顺序抖动失败，独立复跑与后续全量均通过（既有测试，与本轮改动无关）。
- server 全量 stderr 偶见异步 Exposed 协程栈（`Please call Database.connect()…`），未导致任何测试失败。
- 零宽字符水印不抗主动裁剪；群聊中 `kw/1` 对称密钥对所有成员可见（伪造水印的前提），若要不可抵赖需改非对称签名。
- **拉黑语义逐面核对（Round 354–355）**——七个面全部一致，其中频道评论是最后补上的：

  | 面 | 过滤位置 |
  |---|---|
  | 动态 feed | SQL `Posts.authorId notInList blockedUserIds` + `isPostVisibleTo` |
  | 动态单条 | 同上 `isPostVisibleTo`（列表与详情同口径） |
  | 动态评论列表 | 内存 `filter { it.author.id !in blockedUserIds }`（该面无 total，故无计数口径问题） |
  | 动态事件扇出 | 通知目标过滤（`PostBroadcastVisibilityTest` 三条用例） |
  | 群玩法读（签到/接龙/PK/投票同步） | SQL |
  | 消息 / 附件下载 | 双向拉黑查询 |
  | **频道帖子评论列表** | **本轮补上**：SQL `notInList`，且 `total` 与分页同条件 |

- **封禁（`suspendedUntil`）审计方法与结论（Round 358）**——**第一次审错了**：我先按列名 grep `suspendedUntil`，
  看到"消息发送 / 发动态 / 传附件 三个文件 0 处"就以为漏了。实际上封禁有**三条**执行路径，只 grep 列名会漏掉后两条：

  | 机制 | 位置 | 覆盖 |
  |---|---|---|
  | `rejectIfSuspended(userRepo, userId)` | `RouteGuards.kt:18` | 直接调用点（频道评论、群管理、好友请求、poll 等）|
  | `rejectIfMessageRestricted` / `rejectIfPostRestricted` | `RouteGuards.kt:40/48`，**内部先调 `rejectIfSuspended`** | 附件上传、动态发布/编辑/评论/点赞 |
  | `MessageAdmissionPolicy`（服务层） | `messaging/v2/MessageAdmissionPolicy.kt:49` 检查 `suspendedUntil` | 消息发送（路由层确实没有守卫，但服务层拦得住）|

  按**守卫函数名**重扫：**86 个调用点 / 51 个文件**，四个高影响写（消息、动态、评论、附件）全部覆盖。
  **方法论教训**：审计横切规则要按**执行路径**枚举，而不是按列名 grep ——
  这是本会话第五次踩到"提取器比现实窄"，只不过这次提取器是我临时敲的那条 grep。

- **软删（`deletedAt`）逐表核对（Round 356）**——四张带软删的表，读路径都带过滤，无泄漏：

  | 表 / 面 | 核对结果 |
  |---|---|
  | `Users.deletedAt` | **登录**（`CredentialLogin.kt` `loginWithFactors` 直接拒）、**token 轮换**（`AuthTokenRotation`）、好友/好友请求/批量 TOTP/频道订阅/机器人 webhook 入队全部过滤；`toPublicUser` 把注销账号渲染成「账号已注销」墓碑而非隐藏（保留引用完整性） |
  | `ServiceMessages.deletedAt` | `getById` / `list` 均带 `isNull()` |
  | `ChannelPostComments.deletedAt` | `listComments`（分页 + `total`）、`findActiveCommentAuthorInTx`、`validateAccessInTx` 均带 |
  | `AccountDeletion.deletedAt` | 非空列，是注销记录本身，语义不同（不参与"隐藏"判定） |

- ~~产品语义待定（Round 353 核实）~~ **已修（Round 354）**：`ChannelPostCommentRepository.listComments` 现在按双向拉黑过滤，且**分页查询与 `total` 计数用同一套条件**（只过滤列表会造成"显示 2 条、列出 1 条"）。用例 `blocked author comments are hidden from the list and from total` 覆盖两条断言，并做了**变异验证**（把 `blockedCondition` 换成 `Op.TRUE` 后该用例如实变红）。以下是当时的核实记录：已核实的产品内其他面**都尊重拉黑**——动态 feed 在查询里 `Posts.authorId notInList blockedUserIds` + `isPostVisibleTo(...)`（`service/FeedPostReads.kt:36,70,80`）、群玩法读（`PollQueries` / `GroupChainQueries` / `GroupPkQueries` / `CheckinReads` 各 2–3 处）、动态事件扇出（`PostBroadcastVisibilityTest` 三条用例明确"public post events exclude users blocked either way"）。**唯独频道帖子评论列表不做拉黑过滤**：`ChannelPostCommentRepository.listComments` 只按 channel/post/游标过滤，客户端 `ChannelCommentsController` 也不过滤。**没有改的原因**：评论列表的 `total` 是服务端算的，若只过滤列表而不过滤计数，会出现"显示 12 条评论但只列出 9 条"的新不一致；要改需要同时决定计数口径（TG 的做法是连计数一起降）。这属于产品决策而非实现缺陷，因此**如实登记而不是单方面改行为**。

## I. Net LOC 账目（`Net LOC ≤ 0` 契约）

复核基线：`802e09dc0`。当前 HEAD 实测（`git diff --shortstat 802e09dc0..HEAD`）：

```text
6340 files changed, 168750 insertions(+), 406992 deletions(-)   # 当前 HEAD 实测，净 −238,242
```

- **净变化 = −238,242 行**（截至快照 HEAD `f418c0b11`）（即 168,750 新增 − 406,992 删除；删除约为新增的 2.4 倍），**满足「Net LOC ≤ 0」契约**。
- 这个数由 `scripts/check-doc-consistency.py` **与现实对账**（直接跑 `git diff --shortstat` 比对），写错即红。
- 新旧代码规模对比（`os.walk` 统计 `.kt`/`.java`，排除 `build/`、`.git/`、`reference/`、`.gradle/`、`node_modules/`）：

| 范围 | 基线（Round 1 记录） | 当前（Round 80 实测） |
|---|---:|---:|
| 生产 | 3,530 文件 / 287,888 行 | **3,558 / 302,833** |
| 测试 | 1,931 / 293,652 | **2,029 / 314,717** |
| 合计 | 5,461 / 581,540 | **5,587 / 617,550** |

- 说明：净删来自删除同义反复 FuzzTest/Oracle 类（约 970 个类）、死代码与僵尸 FCM 栈；新增集中在**用户愿景功能**（OIDC、频道、presence、主题包、水印全链路、插件与签名、Inline Query、WebApp initData、频道评论、联邦发现层、Phase 4 事件流）与对应测试。**结构性重构本身（模块 12→4、bot 路由表驱动 −6900 行）为净删**。
- 复核命令：`git diff --shortstat 802e09dc0..HEAD`；文件/行数统计脚本见本节说明。
