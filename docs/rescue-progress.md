# Maodouchat 拯救重构进度

基准：`802e09dc0`（2026-12-19 审计基线）。执行窗口：2026-12-21 → 2026-12-26。
本文件只记录实际落到 `main` 的提交与验证口径。

## 已落地（按时间顺序）

| 提交 | 内容 |
|---|---|
| 383b21c03 | 重构前注释清洗与空态文案基线（1,587 文件；原工作区脏改动先落基）。 |
| 590d1c16f | 清理 54K 行历史截图/证据、废弃脚本与仓库垃圾（docs 75MB → 2.7MB）。 |
| bae1ba054 | 裁掉 438 个同义反复 Oracle 伪 FuzzTest（-185.8K 行）并移除 290s 的 GroupPlayPolicyTest 全仓正则。 |
| ade17aa03 | 废除 `frozenHotspotLineCaps` 零余量行数棘轮与 RouteRegistrySplitTest 坏正则，仅保留真实架构边界门禁。 |
| 753a58c7d | 删 3,640L 本地 androidx 图标覆盖与 AiMcpToolCatalog 死代码；V2 路由阻塞退到 IO；PUSH_HMAC 不再拒启。 |
| 6ff63ae59 | 协议 5 项 P0：HoL 分区键、群 DELIVERY_RECEIPT 风暴、SenderKeyRetryDistributor 双重加密、senderDeviceId 覆盖、伪 Sealed Sender 绿标。 |
| e7d6bae60 | 客户端 UI 5 项：Avatar 脉冲、Widget 主线程降优、通知开关刷新、悬浮球空轮询、附件截断、好友缓存串号。 |
| 503d31184 | Phase 0 收尾：`.dockerignore` 封漏（signing/*.jks/reference 等 16 条）；`signing/` 与 `.env.production` 移至 `~/.maodouchat-secrets`（700）；两处旧测试预期校正。 |
| a46a35910 | `FutureEpoch` 自动修复：刷新群 memberRevision → 清重试计数 → 重解或触发 SenderKey 修复。 |
| 713237b21 | HoL 闭环：同步循环 continue、inbox 分区索引 v51、SenderKey 判态改用 ApiException 字段、退群清理、扫码好友缓存串号、blockedPeer 过滤下沉 repository。 |
| 6571967fe | WebRTC `.so` 回 APK 内置；服务端 JAR 19M → 9.3M（-51%）；`.so` 16KB 对齐。 |
| 0ec62e8e4 | 发消息热路径：snapshot 60s TTL 缓存 + PreKey 快路径；10+ HTTP → 1 次 POST（409/覆盖不一致强刷纠偏）。 |
| d1d559bf0 | 绿区死代码：悬浮球全链、DeviceEventConsistencyGuard、零引用 core:util + core:serialization 等 -642L。 |
| ffeaf2976 | Sealed Sender 假文案/空转轮询收口；通知开关回页重读；附件菜单 14/15 项限高可滚。 |
| 0b61d54d7 | 新增 docs/rescue-progress.md 进度单一事实源。 |
| b5b94063f | 内联删除 2 个单调用方 NetworkRepository（Announcement/Push，-49L）；其余 4 个受 ui 禁直连 ApiService 棘轮暂缓。 |
| 6d38e1e57 | `inlineMarkdown` 按 (text,color) `remember` 缓存，不再每次重组重跑 93 分支解析。 |
| 1ee8ba4da | 媒体气泡性能：`SubcomposeAsyncImage`→`AsyncImage` + ImageRequest remember + 按像素解码；语音气泡按 messageId 局部订阅；组合期 MediaCache IO 移出。 |
| 202ed305f | 再裁 485 个同义反复 Oracle FuzzTest（-126,583L），仅留 47 个安全/解析守卫；同步修 TestPartitionPolicyTest 阈值。 |
| 7c903aa64 | 复核收口：恢复误删的 4 个有效安全/策略测试（789L）；snapshot cache 归属不明不入缓存；恢复 loading 指示条宽。 |
| a91dedfeb | 去掉 `expectedDeviceIds == null` 的本地旧会话快路径：无快照期望设备时不再跳过新设备发现（改测为仍发现新设备 5）。 |
| 97ea5cdcd | Phase 3 设置首页去重：删 12+ 条重复假别名入口（7→1 通用、5→1 安全中心、壁纸去重），-155L。 |
| d4c4a7256 | 删除僵尸 FcmPush 空壳栈（5 生产文件 + 2 测试，-1074L），清全链路 no-op 传参；push/verify-key 契约保留。 |
| 04e4930fb | `/v1/mcp` 接入全局限流门（此前完全绕过 RateLimitInstall）；AiMcpRouteTest 47s 绿灯。 |
| 7a4bef4ef | 愿景 P0-1：`content_moderation_enabled` 统一审核总开关（关键词+AI 总闸，默认 true 保原行为，admin 三处暴露）。 |
| 6f76d0915 | 修 `RuntimeConfigService.refreshScope` 停机从不 cancel（审计 7 处协程作用域泄露之一）。 |
| 813e7401a | 愿景 P1：TG 式 last seen 模糊档位（RECENTLY/WITHIN_WEEK/WITHIN_MONTH/LONG_AGO/HIDDEN）+ 互惠降级；`UserResponse.lastSeenBucket` 可选字段（默认 null，线上 JSON 不变）。 |
| f42d88aaa | 客户端展示 last seen 档位：`UserDto/User/UserPresenceSnapshot` 透传 `lastSeenBucket`，`ContactProfileSheet` 映射 4 档文案（HIDDEN/UNKNOWN 回退离线），字符串 parity 2977=2977。 |
| bcdd5da25 | 愿景 P1：频道公开 `@username` 发现 + 自助订阅 + 管理员设置用户名；迁移 v12（`chats.channel_username` 唯一索引）；3 新路由；38 项测试绿。 |
| ed9f4882d | 客户端频道闭环：`PublicChannelScreen` 预览页 + `/ch/{username}` 与 `maodouchat://ch` 深链（避开 ChatDetail 的 `/c/`）+ 订阅跳转；`PublicChannelPolicy` 纯逻辑单测；字符串 parity 2997。 |
| e4fe146b2 | 修 Bot 开发者能力清单虚报：移除无任何生产出口的 `inline_query` / `member_join` / `member_leave`。 |
| 76c344ad6 | Bot 只读 surface（`getSecretSurfaceFlags` + `burnz` 等 8 个 healthz）补 per-bot 限流 120/min，堵住 `logCommand` 写风暴。 |
| 5c9f047eb | WS 空闲鉴权兜底复检 30s→5min（token 到期瞬间仍精确复检）：1000 闲置连接的 DB 查询从 ~2000/min 降到 ~200/min；吊销路径本就主动踢线。 |
| e75fd82d5 | 愿景 P1 主题生态：`maodou-theme/1` 主题包导出/导入/分享（严格 JSON 校验 + 64KB 上限 + `.attheme` 兼容），14 条中英文案；app 6154、domain:messaging 4109 测试绿。 |
| 8ca5afb0d | Telegram 体感：会话列表冷启动离线优先——本地 SQLCipher 缓存会话先上屏（isLoading=false），远端返回后按原逻辑替换；弱网不再卡骨架屏。 |
| 663e31b7c | Telegram 体感：聊天详情离线优先——有本地缓存时先应用聊天头+最近消息（initialTimelineReady=true），远端 fetchChatById 落定后再执行回执/阅后即焚/附件补齐等副作用一次；保留 initialUiRevision 防 SenderKey 漏失效。 |
| bbccada7c | Telegram 体感：允许快速连发——`pendingSendCount` 跟踪在途发送，去掉 ChatSendGuard 的 isSending 硬拒与 UI 按钮置灰；并发成功/失败互不影响，双击由清空后的 BLANK 守卫拦截。 |
| 7940ec5bb | 连发收尾：新增共用 `beginSend()/endSend()`，附件/静态位置/实时位置/语音发送全部接入计数；不再误清并发文本 isSending，文本在途可发附件；app 6159、domain:messaging 4118、core:model 816 全绿。 |
| 6b6b9e56a | 复核高危修复：lastSeen 尊重 target 自身 showOnline/onlineVisibility（nobody/非好友 contacts 不泄露精确或档位）；RuntimeConfigService shutdown 后同 JVM 可重建 scope 且 invokeOnCompletion 兜底复位；会话列表离线首帧过滤已删会话、同步 secretChatIds、不覆盖已有新状态。 |
| 17886cf01 | 复核修复（服务端）：频道 join 遵守单频道 member_limit、单候选 EXISTS 拉黑查询；PUT username 加 channels_enabled 门禁且同名更新幂等不 bump revision；WS 到期后异常/宽限改 5s 短重试。 |
| 6278b8cb6 | 复核修复（客户端）：pendingSendCount 异常/取消/已取消 scope 恰好 endSend 一次；话题串回复同步锁防同帧双击；离线首帧后远端返回不再翻回 hasMoreOlderMessages；主题哨兵用 contains 保留 #80000000、主题包剥 UTF-8 BOM。 |
| 394546741 | 主题包解析前线性扫描 JSON 嵌套深度（>64 拒绝），堵住 64KB 深嵌套 JSON 触发 StackOverflowError；字符串字面量内括号不计数。 |
| 0610bc9fc | 离线优先收尾：聊天详情缓存首帧即执行回执/阅后即焚武装（恰好一次），退出/取消不再丢阅读侧效果；远端返回若首帧已执行则不重复。 |
| 1a3b27b62 | 愿景 P1-3 续：presence_exceptions 表 + 迁移 v13，`GET/PUT /api/privacy/presence-exceptions` 例外名单（ALLOW/DENY，DENY 优先，各≤200）；接入 shouldShowOnlineTo / onlineVisibleViewerIds / getPublicById；测试绿。 |
| 4d75054c7 | 客户端接线在线状态例外名单：`PresenceExceptionsDto`/`UpdatePresenceExceptionsRequest`、`ApiSocialEndpoints.getPresenceExceptions/updatePresenceExceptions`、`AccountSecurityNetworkRepository` 方法与序列化/转发单测（UI 待接）。 |
| 6262a57f1 | 修全量门禁：把两条 presence-exceptions 新路由登记进 `ApiRouteSurfaceSnapshot` 与 `ApiRouteSetInvarianceTest` 冻结基线（ServerAuthzSurfaceRouteTest/ApiRouteSetInvarianceTest 13s 绿）。 |
| 45497226e | 在线状态例外名单 Android UI：隐私弹窗加入口 + 二级弹窗，好友三态（默认/总是共享/永不共享）、加载/重试/保存/取消；保留服务端非好友 ID；8 条中英文案；10 条单测/Robolectric 绿。 |
| (Round33 验证) | 全量复跑口径更新：app **6173**、domain:messaging **4132**、core:model **820**、server **919** 全绿；字符串 parity 3019。 |
| b8fef9d4f | 主题编辑器实时聊天预览：11 槽位按 草稿→已保存→主题家族默认 解析，浅/深变体切换与取色器拖动即时更新；3 条中英文案（parity 3022）；6 条单测/Robolectric 绿。 |
| 7c36e5b97 | 频道阅读数（服务端）：`channel_message_views` 表 + 迁移 v14（同用户去重），`POST/GET /api/channels/{chatId}/messages/{messageId}/views`，成员/频道/消息归属校验；路由基线同步；36 定向测试绿。 |
| 155d942f2 | 频道阅读数客户端数据/网络/仓库接线：`ChannelViewCountDto`、`ApiSurface.recordChannelMessageView/getChannelMessageViews`、`ContactNetworkRepository.recordChannelView/channelViewCount` + 单测（消息气泡 UI 待接）。 |
| b2c4eee1e | 频道阅读数 Android 闭环：`ChatDetailUiState.channelViewCounts` + `ChatMessageRowState.channelViewCount`；气泡下方显示 `N 次浏览`；可见列表项 `snapshotFlow` 触发 `ChannelViewTracker` 按 chatId:messageId 去重上报、失败静默/取消回滚；16 新测试绿。 |
| 12c83a3aa | 复核修复：`PrivacyService` 解耦 showOnline 总闸与 onlineVisibility nobody（nobody+ALLOW 可达，显式 showOnline=false 仍全隐）；`PresenceExceptionRepository` 替换锁 owner 行；PUT 例外限流 30/min；频道阅读上报校验 expectedChatId 与 message.chatId。 |
| 2a644c711 | 频道阅读数复核续修：`ChannelViewRepository` 仅接受 `MessagingV2Messages.recordClass == MESSAGE`（排除 EVENT/INTERNAL）；views 路由 per-user 600/min 限流。 |
| fc224884c | 复核风险收尾：注销时清理 `presence_exceptions`（owner/target 双向）且读路径过滤已注销目标；`ChannelViewTracker` 去重集合 FIFO 封顶 4096 防无限增长。 |
| cd3fdf904 | 主题预览配色逐项对齐真实 `applyOverrides`（chat_inText 覆盖 primaryText/incomingText、接收气泡边框 alpha 0.25、hint/system 文本不被覆盖）；新增严格一致性测试；settings 81 tests 绿。 |
| (Round42 设计) | 新增 `docs/oauth-oidc-design.md`：第三方授权登录（Authorization Code + PKCE、state/nonce、JWKS 验签、绑定表、安全清单与分阶段测试计划），尚未实现。 |
| 1f2eb9980 | OIDC P0：ServerConfig OIDC 配置与校验；`OidcSupport` PKCE S256/state/nonce/verifier/redirectTo 清洗/ID Token claims 校验（iss/aud/exp/iat/nbf/nonce/sub/email_verified）/JWKS RSA≥2048 与 EC P-256 解析/RS256+ES256 验签；25 测试绿（路由/DB/HTTP 客户端待 P1）。 |
| 80c699c02 | OIDC Provider HTTP 客户端：discovery/JWKS 1h 缓存单飞、kid miss 仅刷新一次、token exchange 脱敏、verifyIdToken 全链路、仅 https/禁重定向/10s 超时/256KB 上限；15 测试绿（路由/DB/会话签发待做）。 |
| 858470c11 | OIDC 数据层：迁移 v15（`oidc_login_states`/`oauth_identities`）；`OidcSecretCipher` AES-256-GCM + HKDF 域分离加密 verifier/nonce；`OidcAuthRepository` 单次 state 消费（FOR UPDATE+DELETE）、绑定/解绑/查邮箱；45 定向测试绿。 |
| 6ecc7db5d | OIDC 路由 P1a：`GET /api/auth/oidc/status`（匿名能力）与 `POST /api/auth/oidc/start`（PKCE S256/state/nonce 落库、redirectTo 清洗、每 IP 20/min、discover 失败 502/503 统一文案、复用客户端缓存）；两条进公开白名单与路由基线；7 测试 + 门禁 25 绿。 |
| 6c7c9bfcb | OIDC P1b 登录闭环：迁移 v16 `oidc_exchange_codes`；`GET /api/auth/oidc/callback`（state 单次消费、code exchange、ID Token 验签、email_verified、已绑定账号查找、302 带 60s 一次性 oidc_code）；`POST /api/auth/oidc/exchange`（单次消费换 AuthResponse）；`POST /api/auth/oidc/unlink`（auth-jwt，防最后登录方式锁死）；门禁与测试绿（不按邮箱自动合并/自动注册后置）。 |
| 4368ada12 | 维护任务 `authSessionExpiry` 顺带清理过期 `oidc_login_states` / `oidc_exchange_codes`；MaintenanceRunner 测试绿。 |
| ebe545506 | OIDC Android 闭环：服务端精确放行 `maodouchat://oidc` 回调；DTO/AuthApi 3 方法/仓库；LoginScreen 状态显示按钮→浏览器 start→深链回调进 `OidcCallbackBus`→`exchangeOidcCode` 复用会话落盘/Signal 初始化；Manifest host oidc；parity 3026；app/server 测试绿。设置页 unlink UI 待做。 |
| ad5ace9da | OIDC 解绑 UI：安全中心 `AccountSecurityOidcUnlinkSection`（enabled 才显示、确认弹窗、`unlinkOidc`、成功/未绑定/409 唯一登录方式/失败映射）；AuthApi/AuthApiClient/AuthNetworkRepository 增 unlinkOidc；9 条中英文案（parity 3035）；5 条控制器单测；server 全量 1001 绿（17m07s）。 |
| 8e4ba8df2 | OIDC 安全复核修复：多 aud 必须 azp=client_id（防 aud 混用）、sub≤255 且无控制字符/首尾空白；callback 剔除 redirectTo 已有 oidc_code（防参数污染）；注销清理 oauth_identities；Android 挂起尝试绑定 baseUrl+10min TTL（防 Login CSRF/跨服误投）、busy 不消费 code、已登录不换会话、切服重置 oidcEnabled。 |
| 8b6329af8 | OIDC 风险续修：exchange 对本地启用 TOTP 的用户 fail-closed（403 OIDC_TOTP_REQUIRED，防绕过第二因子）；`error` 回调顺手消费 state；exchange code TTL 从落定时刻计时；Android 授权 URL 强制 https（仅 loopback http 例外）。 |
| (Round53 验证) | 全量复跑：server **1002 tests / 0 failed**（16m52s，含 OIDC 全链路 + 迁移 v15/v16）；app **6195 tests / 0 failed / 1 skipped**（2m13s，含 OIDC Android 登录/解绑 UI）。 |
| e1a43e819 | OIDC SSRF 加固：issuer/discovery 返回的 authorization/token/jwks 端点拒绝字面量私网/回环/链路本地/元数据 IP（含 IPv4 CGNAT、IPv6 ULA），仅显式 allowLoopbackHttp 测试模式放行回环；OidcProviderClientTest 15→16 绿。 |
| (Round55 指标) | 当前生产 3,530 文件 / 287,842 行，测试 1,931 / 293,652，合计 581,494；相对基线净删约 35.2 万行（+27,719/−379,713，3,334 文件，123 提交）。 |
| 186530c9a | OIDC 可选自动注册：`OIDC_ALLOW_REGISTRATION=true` + 全局允许注册 + 已验证邮箱 + 非黑名单域名 → 创建全新账号（随机不可猜密码）并绑定 subject；邮箱已存在时绝不自动合并仍 403 OIDC_ACCOUNT_NOT_LINKED；OIDC 路由/客户端测试绿。 |
| 3fcf98a35 | OIDC 可选自动关联：仅当运维显式 `OIDC_AUTO_LINK_VERIFIED_EMAIL=true` 时，已验证 provider 邮箱匹配的既有账号自动 `bindIdentity` 后登录；默认仍禁止按邮箱合并（防接管）。OIDC 路由测试绿。 |
| (Round58 验证) | server 全量 **1003 tests / 0 failed**（16m46s，含 OIDC 可选注册/自动关联、SSRF/TOTP/azp 修复后的最终回归）；app 最近全量 6195 / 0 failed / 1 skipped；指标更新至 2cbca02e5。 |
| dbdd94ea0 | OIDC 深链严格化：`maodouchat://oidc` 仅接受唯一 `oidc_code` 参数，拒绝额外/重复/尾随参数；AppLinkRouterTest 绿。 |
| (Round60 验证) | 严格深链解析后 app 全量复跑 **6195 tests / 0 failed / 1 skipped**（2m10s）；server 最近全量 1003 绿（16m46s）；parity 3035。 |
| d3f950517 | 复核整改：OIDC JDK transport 发请求前解析域名并拒绝解析到回环/私网/链路本地/CGNAT/ULA 的任一地址（字面量拦截之外）；JWKS force refresh 默认 30s 冷却防未知 kid/错签洪泛绕过 1h 缓存；OidcProviderClientTest 18 绿。 |
| 290a62300 | 复核整改：Android OIDC pendingAttempt 持久化到 SharedPreferences（仅 baseUrl+startedAt，不存 code/token），进程重建后深链回调仍可恢复并一次性消费清 prefs；8 条持久化/恢复测试 + OIDC/深链测试 22 绿。 |
| (复核 PG 验证) | 启动本地真实 PostgreSQL 16.16（127.0.0.1:55432），`POSTGRES_TEST_DATABASE_URL=... ../gradlew postgresIntegrationTest`：**22 suites / 60 tests / 0 failed / 0 skipped**（1m21s），含 PostgresMigrationMatrixTest（v1→v16）、PostgresUpgradeDataPreservationTest、PostgresLegacySchemaUpgradeTest 等。 |
| bb49e5589 | 复核整改 Phase2 切片：新增 `SERVER_PROFILE=lite|full`（默认 full）；lite 不注册 Bot/Admin/Developer 路由面、保留核心 IM/E2EE/频道/隐私/OIDC；非法值 validate fail-closed；ServerProfileConfigTest + full 路由快照门禁绿。 |
| 0b9ee36a9 | **Maodouchat_Matrix 分支收尾**：合并到 main（`:feature:matrix` 独立模块 + Rust SDK 客户端切片 + MatrixActivity/SyncService/通知中心）；冲突仅 `ClientArchitectureTest`（取 main 版本，避免旧分支整段覆盖）；`:feature:matrix` 39 tests（1 opt-in 跳过）、app 6204 tests / 0 failed、androidTest 编译通过。 |
| 27f8bc355 | **Phase 2 批次 1：core 模块合并**：`:core:network` `:core:realtime` `:core:crypto` `:core:session` → 单一纯 JVM 模块 `:core:platform`（包名不变，125 个 .kt 字节级迁移、零逻辑改动，220 处 app import 无需改）；settings 由 12 模块降为 9；验证 platform 563 / testing 3 / model 832 / domain(messaging 4138、conversation 1546、groups 423、contacts 232、calls 592) / app 6204 全绿，androidTest 与 server 追溯门禁通过。 |
| c0c5ea8fb | **Phase 2 批次 2：domain 模块合并**：`:domain:messaging` `:domain:conversation` `:domain:contacts` `:domain:groups` `:domain:calls` → 单一纯 JVM 模块 `:domain:core`（包名不变，1928 个 .kt 字节级迁移、零逻辑改动，349 处 app import 无需改）；settings 由 9 模块降为 **6**（app / core:model / core:platform / core:testing / domain:core / feature:matrix）；引入 junit-vintage 同跑原 JUnit4 用例；验证 :domain:core **6931**（强制重跑）/ testing 3 / platform 563 / model 832 / app 6204 全绿，androidTest 与 server 追溯+MCP 目录门禁通过。 |
| d3590c933 | 愿景 P1 插件生态切片：`maodou-plugin/1` 声明式插件清单 + 加载器（**纯数据，不执行任何第三方代码**）：禁 script/code/eval/wasm/dex 等键、JSON 深度 ≤32、体积 ≤256KB、色值严格校验、槽位白名单；主题插件安装/卸载按 ARGB 快照精确回滚；装饰规则 API；主题编辑器「插件」分区 SAF 导入/卸载 + 启动载入容错；18 条中英文案（parity 3053）；PluginManifest 13 + PluginRegistry 5 测试绿，app 全量 6222 绿。 |
| 2473547e3 | 愿景「想曰」消息级水印协议 `mw/1`（server 新包 `com.maodouchat.server.textwatermark`）：**模式 A 可逆载荷**（JSON{id,ts,kid} + HMAC-SHA256 16B tag，零宽字符逐位承载，base32 严格解码）与**模式 B 不可见溯源标记**（HMAC 派生短标记，可判定归属不可解载荷）；KDoc 诚实声明不抗裁剪/无机密性/碰撞率/体积膨胀/ZWJ emoji 副作用；13 测试绿（强制重跑），ServerArchitectureTest 8 绿。 |
| bd1be1a7b | **Phase 4 第一切片：服务端统一同步游标 user_pts**（迁移 v17）：`user_events`（单份指针事件，id 兼作 pts）+ `user_sync_points`（每设备水位）；**群消息 O(1) 扇出**（`user_id="*"` 群哨兵 + conversation 维度过滤），私聊写收发双方；`GET /api/v2/sync?since&limit&conversationId` 与 `POST /api/v2/sync/ack`（设备绑定校验、ack 单调只增）；与现有 inbox（设备级密文信箱）共存；12 新测试 + 迁移 27 项 + 路由/架构门禁全绿。 |
| f20bfe718 | **Phase 2 批次 3：Bot 路由表驱动**——新建 `BotRouteTable.kt`（60 条声明式注册表：8 布尔探针 + 19 healthz + 20 旗标探针 + 13 旗标投影），合并删除 12 个同构路由文件（-631L）；路由集合**零变化**（ApiRouteSetInvariance 343 基线、ServerAuthz 582 基线均不变，冻结快照未改）；BotRouteTableTest 5 绿；server 全量 **1037 tests / 0 fail**（16m55s）。 |
| fcd7e07d8 | **Phase 2 批次 4：WebRTCManager 三块拆分**——1189 行 → 薄门面 395 行 + `WebRTCMediaController`(277) 本地媒体 / `WebRTCPeerController`(446) 直连与 ICE / `WebRTCGroupCallController`(416) 群 Mesh；公开 API 43 个成员零增删、锁语义与释放顺序不变、调用方零改动；app 全量 **6222 tests / 0 fail / 1 skip**（2m45s，我独立复跑）。 |
| 9a3051647 | **Phase 2 批次 5：手写 AppGraph / AccountSessionComponent**——`MaodouchatApp` 663→599 行；进程级依赖与 6 组事件总线迁入 `di/AppGraph.kt`(180)，账号作用域依赖（realtime/secure session/sender-key retry/messaging runtime/会话世代）迁入 `di/AccountSessionComponent.kt`(178)；**62 个公开成员签名零增删**（javap 交叉核对）、`@Volatile` 后备字段语义不变、调用方零改动；app 全量 **6222 tests / 0 fail / 1 skip**（2m41s，我独立复跑）。 |
| e4e60ddeb | **Phase 2 批次 6：ChatDetailViewModel 三 Store 拆分**——631→566 行；`ChatDetailAiStore`(91，24 个 AI 委托) / `ChatDetailReadReceiptStore`(9) / `ChatDetailLocationStore`(20) 以**同包扩展属性**读写 `deps.*`，调用方与 import 零改动；成员名集合比对 REMOVED=[]（仅 `deps` 由 private 放宽为 internal 以支持同包扩展访问）；app 全量 **6222 tests / 0 fail / 1 skip**（2m54s，我独立复跑）。 |
| 5c5846155 | **Phase 2 批次 7：Admin 批量设置路由表驱动**——`AdminBulkSettingRoutes` 5 条声明式 spec（searchable 固定 true/false + 参数化、showStatus、showOnline），合并删除 2 个同构文件（-148L）；**audit action / detail 格式 / 响应键逐字不变**（单测逐条断言），路由集合零变化（582 基线快照未改）；server 全量 **1041 tests / 0 fail**（子代理跑，14.5 分钟），我另跑定向门禁 8 条绿。 |
| cef68976d | **Phase 2 批次 8：Admin 批量清除处置路由表驱动**——`AdminBulkClearRoutes` 8 条声明式 spec（message-unrestrict / clear-message-restrict / post-unrestrict / clear-post-restrict / clear-all-restrictions / clear-message-and-post-restrict / clear-suspend / unban），合并 1 个文件并从 4 个文件抽出清除块（-186L）；auditAction 与 detail 文案逐字保留、审计仍在事务内落 ModerationAuditLog；路由集合零变化（582 基线快照未改）；server 全量 **1044 tests / 0 fail**（子代理跑），我强制重跑 AdminBulkClearRouteTableTest 3 条绿。 |
| 0c3ded90e | **Phase 2 批次 9：Admin 定时限制/停权批量路由表驱动**——`AdminBulkTimedRoutes` 7 条声明式 spec（DAYS/UNTIL × parseOrder × daysRule/untilRule × extend/set × detail 分隔符 × 吊销条件 × 响应键序），**删 6 个同构文件**（Ban/MessageRestrict/Timed/Toggle/PostRestrict/Suspend）；天数上下限、时间戳别名与错误文案、`bulk-ban` 的 `banned` 键与 reasonCode、会话吊销副作用全部逐条保留；路由集合零变化（582 快照未改）；server 全量 **1048 tests / 0 fail**（子代理跑），我强制重跑定时表 4 条绿。 |
| 808337ed0 | **Phase 2 批次 10：Bot Hint Spec 五文件合一表驱动**——CALL_THEME/FEEL_MOTION/NOTIFY/SECRET_LEAK/SECRET_PRIVACY 共 **34 条** spec 合并为 `BOT_HINT_SPEC_TABLE` 单表（处理体逐字 diff 一致、spec 34/34 逐字比对一致），6 文件 → 2 文件（**-337L**）；路由集合零变化（582 快照未改，34 条路径全在快照内）；server 全量 **1051 tests / 0 fail**（子代理 17m07s），我强制重跑定向 4 条绿。 |
| a03a218f3 | **Phase 2 批次 11：Bot 展示提示路由表驱动**——`BOT_PRESENTATION_HINT_TABLE` **12 条**声明式 spec（守卫顺序与 disabledError、defaultHint、contentPrefix、parseMode 逐条保留），删 13 个文件（**-936L**）；`sendSecretHint` 410 墓碑形态不同故保留原实现；运行时 **582 基线快照零变化**（13 条 hint 路径全在快照内）；字面量基线 `ApiRouteSetInvarianceTest` 同步 343→331（模板化路由不再以字面量出现）；server 全量 **1054 tests / 0 fail**（子代理），我强制重跑定向 7 条绿。 |
| (Round18 PG 复验) | **真实 PostgreSQL 16.16 复跑 v17 迁移**（本地实例 127.0.0.1:55432）：`postgresIntegrationTest` **22 suites / 60 tests / 0 failed / 0 skipped**（1m18s），含 `PostgresMigrationMatrixTest`（空库→最新版本 `expectedMigrationVersion()`=**17**、旧库只补缺失版本、并发只记一次）、`PostgresUpgradeDataPreservationTest`、`PostgresLegacySchemaUpgradeTest`、`PostgresRestoreUpgradeTest`；测试后已停止实例。 |
| a564f47f9 | **Phase 4 客户端切片：Android 统一 pts 消费**——`core/platform` 新增 `SyncEvent`/`SyncPage`/`SyncAck*` 契约（与服务端逐字对齐）、`SyncApi` 接口、单调只增 `SyncCursorStore`、`SyncCoordinator`（Mutex 串行 + 分页上限 50 + 保守失败：fetch/listener/ack 任一失败都不推进水位，CancellationException 原样重抛）；app 侧 `SyncApiClient` 复用既有 `ApiService.send`（含 401 自动刷新与 409 DEVICE_NOT_READY 映射）、`SharedPrefsSyncCursorStore` 按 userId 账号隔离；app **6229**（1 skip）/ core:platform **576** 全绿（我独立复跑）。 |
| 10d94b665 | **Phase 4 客户端接线：SyncCoordinator 接入 V2 会话收敛**——`convergeTransportStages` 新增可选 `user_events` stage（顺序 inbox→outbox→user_events，任一失败隔离，失败交既有 `onDeferred` 延后重试）；`MessagingV2Runtime.syncOnce` 在既有 `isLocalCryptoReadyFor` + `getDeviceId()` 门禁下调用 coordinator（按 ownerUserId 重建实例 + 账号隔离游标，`stop()` 清理）；`AppSyncEventListener` 只把 MESSAGE/GROUP_MESSAGE 指针**唤醒既有 inbox 密文通道**（不解密不写库），CONVERSATION 仅失效内存快照、PRESENCE 仅日志；app **6239**（1 skip）全绿（我独立复跑），新增 AppSyncEventListener 5 + MessagingV2TransportConvergence 5 测试。 |
| adbd91cc9 | **真实 PG：5000 人频道查询计划验证**——新增 `@Tag("postgres")` `PostgresLargeChannelPlanTest`（5000 users + 1 channel + 5000 participants，批量插入 87ms + VACUUM ANALYZE）；对 10 条**取自仓库真实仓储 SQL** 的查询做 `EXPLAIN (ANALYZE, BUFFERS)`：点查路径命中 `pk_chat_participants` / `idx_chat_participants_user_id`（0.002–0.039ms，**无 Seq Scan**），单群 100% 选择率路径的 Seq Scan 属优化器有意选择（0.26–1.47ms）；含**对照组**（无索引列 `role` → Seq Scan + Rows Removed 4996）确保断言可失败；`postgresIntegrationTest` **23 suites / 61 tests / 0 fail**（我独立 `--rerun-tasks` 复跑）。 |
| b07617aaa | **Phase 4 服务端事件生产扩展**——统一事件流开始生产 `CONVERSATION`（成员变更/群资料/个人会话设置共 **18 个落库点**，群共享走 `user_id="*"` 哨兵 + 读路径白名单扩为 GROUP_MESSAGE|CONVERSATION，O(1) 扇出）与 `PRESENCE`（`Users.setOnline` 行锁内「状态翻转 + 30s 最短间隔」节流，DB 时间戳为权威、多实例一致）；`payloadRef` 契约常量 `membership_changed`/`metadata_changed`/`presence`；全部与原业务**同事务**；server 全量 **1060 tests / 0 fail**（子代理 17m11s），我强制重跑 3 个 sync 套件 15 条绿。 |
| 693600135 | **Phase 4：Bot/系统服务消息写入统一事件流**——`enqueueServiceMessageInTransaction` 同事务写 `user_events`：私聊按**已过滤可投递收件人**（拉黑/排除/无 CONFIRMED 设备者均无事件）各写 1 条 `MESSAGE`，群/频道写 1 条 `GROUP_MESSAGE` 哨兵（O(1)）；**重放幂等不重复写**（`publish` 返回 Rejected / `idempotentReplay=true` 均只 1 条事件）；`EDIT`/`DELETE`/`REACTION_SET` 等 EVENT 类变更**不写**指针（避免客户端按指针取不到内容）；server 全量 **1064 tests / 0 fail**（子代理 17m10s），我强制重跑 12 条绿。 |
| 39502c0d2 | **Phase 4：实时唤醒帧携带 per-user 最新 pts**——服务端 5 处 `INBOX_AVAILABLE_V2` 统一收口到 `publishInboxAvailableV2Wakeups`（按收件人分别取 `currentPts`；读取失败降级 `{}` 且**不影响消息发送**，CancellationException 透传）；客户端**最小破坏**方案：保留 `data object InboxAvailableV2`，新增 `InboxAvailableV2WithPts(pts)` + `RealtimeDomainEvent.Wake.serverPts` + `SyncCoordinator.recordServerPtsHint`（只单调取大的只读提示，KDoc 明示**服务端 pts ≠ 已消费水位、严禁当 since 或写入游标**）；顺手修复 `InboxAvailableV2WakeupTest` 一条表达式体用例未被 JUnit 计入的静默漏跑；core:model 833 / core:platform 578 / app 6241 全绿（我独立复跑），server 定向 6 条绿。 |
| 02f01a3df | **Phase 4：user_events 保留窗口清理作业**——`USER_EVENT_RETENTION_DAYS` 默认 **30 天**（coerceIn 1..365，非整数回退默认）+ validate 防御断言；`purgeEventsOlderThan` 按 `created_at < cutoff` **分批删除**（默认 1000/批，独立短事务，终止条件用「本批查出数 < batchSize」避免并发下提前退出）；接入 `MaintenanceRunner` 6 小时周期 `userEventsPurge`（带 JobLease 租约与 BackgroundTaskHealth 上报）；KDoc 明示「长期离线设备跳过已清理区间」是预期语义（密文仍由 inbox 独立投递）；server 全量 **1075 + 146 全绿**（子代理），我强制重跑 17 条绿。 |
| 7f669f8e8 | **Phase 4 收尾：群共享事件按入群时间截断**——读路径改为相关 `EXISTS` 子查询（`user_events.created_at >= chat_participants.joined_at`），新成员看不到入群前的群事件指针；**自己入群事件仍可见**（入群事务共用同一 `now`，`joined_at == created_at`，闭区间 `>=`）；`currentPts` 与 `eventsSince.nextPts` 共用同一 predicate 避免越界；4 条真实入群路径（addMembers / invite+accept / consumeToken / joinChannel）集成测试钉死；server 全量 **1078 tests / 0 fail**（子代理 17m13s），我强制重跑 20 条绿。 |
| 2135638b9 | **Phase 2 批次 12：Bot 只读 GET 探针路由表驱动**——`BotReadProbeTable` **12 条** spec（getVersion/healthz/uptime/echoTime/versionz/statusz/getTrustFlags/getServerTime/whoami/ping/getMyDescription/getMyName），响应**键序**、command、surface 逐字保留；`getTrustFlags` 的 **47 键全序**用脚本与 HEAD 原文件比对 `EQUAL ORDER: True`；删 5 个文件（**-351L**）；`getMyStats`/`listChatPolls`/`getChatHistory`/`health`/`getMe` 因依赖仓储统计或参数鉴权**保留原实现**；运行时 **582 快照零变化**，字面量基线 331→319 同步；server 全量 **1083 tests / 0 fail**（子代理），我强制重跑 9 条绿并独立脚本核对键序。 |
| 1700cf812 | **Phase 2 批次 13：Bot 消息发送变体路由表驱动**——`BotSendVariantTable` **3 条** spec（SILENT/MARKDOWN/NUDGE）：守卫（`isSilentSendEnabled`/`isMarkdownEnabled`/`isNudgeEnabled`）与 403 文案、parse 函数与 400 缺失文案、内容构造与消息 type、**响应键序**逐条保留；删 4 个文件（**-255L**）；`sendMessage`（独立限流 30/min + meta 拼接 + webhook 通知）等形态差异大的**保留原实现**；运行时 **582 快照零变化**，字面量基线 319→316；server 全量 **1089 tests / 0 fail**（子代理），我强制重跑 10 条绿。 |
| f850f2f87 | **Phase 2 批次 14：`plugins` 真实子包**——`plugins/bot`(227) 与 `plugins/admin`(86) 的 **313 个**平铺文件用 `git mv` 搬入子包（bot: routes 100/parse 87/assembly 32/table 5/support 3；admin: routes 54/parse 17/assembly 10/table 3/support 2）；**全部 313 条为 R100 纯重命名**（`0 insertions(+), 0 deletions(-)`），**零内容/零 import/零 package 声明改动**（Kotlin 允许目录≠包名，故 import 全不用动）；`RouteRegistrySplitTest` 按名递归查找天然兼容，无需改；server 全量 **1089 绿**、app **6241 绿**（1 skip）、parity **3053=3053**。 |
| 3595ea3a3 | **愿景：mw/1 水印编解码迁到共享模块 `core/platform`**——server 是**独立 Gradle 构建**（无法 `project(":core:platform")`），故用 `sourceSets` 精确共享 `core/platform/.../core/watermark` 源码 + server 侧 `typealias` 转发（**单一实现、零漂移**）；Encoder/Decoder 逐字零改动（diff 空），Format 仅 6 处 `internal`→`public`；Dockerfile 与 CI 路径过滤同步纳入该目录；core:platform 591 绿、server 1089 绿，两侧水印测试各 13 条通过。 |
| 620dcf89a | **Phase 2 批次 15：:core:model 与 :core:platform 合并为单一 `:core`**——目录复用 `core/model`（`settings.gradle.kts` 用 `project(":core").projectDir`），包名全部不变（model/network/realtime/crypto/session/watermark）；134 个文件搬移，`internal`→`public` 仅 2 处（`QrSafetyScan` 扩展函数）；依赖可见性维持最小暴露（`org.json`/`libsignal` 不转 api，避免重复类）；**server 共享水印源码路径同步**到 `core/model/...`（build.gradle.kts/Dockerfile/ci.yml/MessagingInvariantTraceabilityTest）；core **1424**、core:testing 3、domain:core 6931、app **6241**、server **1089** 全绿，parity 3053。 |
| 90346ee8f | **Phase 2 批次 16：`:core:testing` 并入 `:core`，模块数 5→4**——ArchUnit A01 门禁迁入 `:core`（包名不变），`:core` 启用 `useJUnitPlatform()` + `kotlin-test-junit5` + `junit-vintage-engine` + `archunit-junit5`，**既有 1424 条测试数量与结果不变**（合并前 161 suites/1424 → 合并后非门禁 161/1424 + ArchitectureTest 1/3 = 162/1427）；棘轮 `inputs`（app ui 目录 + 3 个热点文件）原样挂到 `:core` 的 test 任务；`gradlew projects` 实测 4 个模块：`:app` `:core` `:domain:core` `:feature:matrix`；core 1427（我强制重跑）、app 6241、domain:core 6931、server 1089 全绿，`checkArchitecture` 与 parity 3053 通过。 |
| 2325c673d | **Phase 2 批次 17：Bot 简单发送路由表驱动**——`BotSimpleSendTable` **3 条** spec（sendToast / sendKeyValue / sendNotice：守卫仅 keyValue 有 markdown、parse 与缺失文案各异、内容构造与 messageType 逐条保留、响应键序 ok/messageId/type）；删 4 个文件（**-247L**）；运行时 **582 快照零变化**，字面量基线 316→313；server 全量 **1095 tests / 0 fail**（子代理），我强制重跑 10 条绿。 |
| 335c8fcc0 | **Phase 2 批次 18：Bot 骰子发送路由表驱动**——`BotDiceSendTable` **2 条** spec（sendDice / sendDiceCustom：groupPlay 守卫**位置不同**（一者在成员校验后、一者在 parse 前）、守卫文案不同（`group play disabled` vs `group_play_disabled`）、内容构造不同、**响应键序不同**（value,sides vs sides,value））；运行时 **582 快照零变化**，字面量基线 313→311；server 全量 **1100 tests / 0 fail**（子代理 17m16s），我强制重跑 9 条绿。 |
| 9e50194a0 | **愿景 P1：插件装饰徽标接入聊天气泡**（插件体系的第一条生产链路）——`PluginRegistry.messageDecorationsFor` 的结果经 `ChatDetailViewModel` **后台**（Dispatchers.Default）按 `(messageId, type, content)` **增量缓存**（插件安装/卸载触发清缓存全量重算）后经状态链注入 `ChatMessageRowState`，在气泡下方渲染徽标胶囊（与频道阅读数脚注同级）；**组合期零匹配、零锁、零新增 State 读**（无徽标时不进入组合，组合预算与行稳定性棘轮仍绿）；明文不可得（密文信封/解密占位）时降级为仅 `type` 规则命中；徽标带 `contentDescription`；app **6248**、core **1428**、domain:core **6931** 全绿，parity 3053。 |
| db0c9d88c | **愿景：文本水印接入客户端发送链路**——`MessagingV2MessageGateway` 新增**带默认值**的 `watermarkPolicy`（默认 null = 零行为变化，**默认关闭**）；生效时**仅出站 outbox body** 嵌 `mw/1`，**本地展示/复制/编辑/FTS 搜索保持原文**；嵌入失败（密钥缺失/载荷超限/异常）一律吞掉返回原文，**绝不阻塞发送**；密钥用 `EncryptedSharedPreferences`+Keystore `MasterKey(AES256_GCM)` 存本机 32B 密钥（keyId 形如 `w1-<8hex>`），威胁模型与局限写入 KDoc；另提供 `InboundTextWatermarkInspector` 只读 API（未接 UI）；app **6267** 绿（1 skip）、core 1428 绿，parity 3053。 |
| 105f4366c | **Phase 2 批次 19：Bot 媒体发送路由表驱动**——`BotMediaSendTable` **7 条** spec（sendSticker/sendPhoto/sendVideo/sendAnimation/sendVoice/sendAudio/sendDocument：**守卫顺序**各异、parse 与缺失文案各异、大小上限 4/5/8/10/12MB 与 413 文案各异、坏 base64 仅 photo/document 报 400、响应键序各异）；删 4 个文件（**-471L**）；`GET /api/bot/getFile` 因含 E2EE 信封判定**保留原实现**；运行时 **582 快照零变化**，字面量基线 311→304；server 全量 **1107 tests / 0 fail**（子代理），我强制重跑 11 条绿。 |
| e98fb224f | **愿景：消息溯源水印用户开关**——设置页「通用设置」新增开关（默认关闭、按账号隔离存储、关闭不删密钥）；`TextWatermarkPolicyFactory` 惰性创建 Keystore（装配期不碰 Keystore，主线程无 IO）；`ChatDetailDataAccess` 与 `AppSendFacadeCache` 网关装配按开关注入策略，开关关闭即时回退原文；中英文案成对（parity 3055）；app **6274** 绿（1 skip）。 |
| e9d4b485e | **Phase 2 批次 20：Bot 成员移除路由表驱动**——`BotMemberRemoveTable` **2 条** spec（banChatMember / kickChatMember：command、失败前缀 `ban`/`kick`、结果键 `removed`/`kicked` 逐条保留）；`unbanChatMember` 与 `getChatInviteLink` 保留原实现；运行时 **582 快照零变化**，字面量基线 304→302；server 全量 **1111 tests / 0 fail**（子代理 14.7 分钟），我强制重跑 8 条绿。 |
| 33d464911 | **Phase 2 批次 21：Bot 群资料写路由表驱动**——`BotChatProfileWriteTable` **2 条** spec（setChatTitle / setChatDescription：400 文案、**TooLong 仅 description 可达**（表里 `tooLongError = null` 如实表达）、失败文案、通知 reason `GROUP_RENAMED`/`ANNOUNCEMENT_UPDATED`、响应字段 `title`/`description`（空串归一）逐条保留）；删 `BotChatAdminWriteRoutes.kt` 整文件；运行时 **582 快照零变化**，字面量基线 302→300；server 全量 **1116 tests / 0 fail**（子代理 17m20s），我强制重跑 9 条绿。 |
| 5696fe646 | **Phase 4 债务清偿：迁移 v18 补 `user_events(created_at, id)` 索引**——保留窗口清理查询在 **真实 PG16**（10 万行合成数据 + ANALYZE）实测：`Seq Scan`（buffers **855**、2.809ms）→ `Index Only Scan`（buffers **3**、0.006ms），稳态空闲清理约 **468×** 加速；稀疏乱序过期 216×；大批同序过期 PG 仍选主键扫描（如实记录）。双轨落地（`UserEvents.init` 新库带索引 + v18 裸 SQL `CREATE INDEX IF NOT EXISTS` 补既有库）；同步 **12 个**钉死版本号的迁移测试到 18，新增 `UserEventsCreatedAtIndexMigrationTest` 4 条；migration 子集 31 绿（我 `--rerun-tasks`）、**真实 PG 集成 23 suites/61 tests 绿**（我强制重跑，并用 `pg_indexes` 独立确认索引存在且列为 `(created_at, id)`）、server 全量 **1120 tests / 0 fail**。 |
| ebe74c2e0 | **愿景：lite 单容器自托管部署档**——`ServerConfig` 新增 `LITE_EMBEDDED_H2`（默认 false，fail-closed）并把生产 DB 校验抽成纯函数 `validateProductionDatabase(profile, optIn, url)`：`jdbc:h2:file:` **仅** `SERVER_PROFILE=lite` 且显式 opt-in 时放行（full 或未 opt-in 仍按原文案拒绝，`jdbc:h2:mem:` 永拒），放行时打单实例/弱并发 WARN；新增 `deploy/docker-compose.lite.yml` **单容器**（无 Caddy/PostgreSQL/Redis，具名卷 `/data` + `/app/uploads`，`REDIS_URL` 留空走 `LocalRealtimeBus`）+ `docs/self-host-quickstart.md` lite 一节 + CI `docker compose config` 校验；**我独立实跑**：以 `APP_ENV=production SERVER_PROFILE=lite LITE_EMBEDDED_H2=true` 启动 installDist 产物 → `/health/ready` **200**（database/migrations/storage/backgroundTasks 全 ok）、`/admin/stats` **404**、`/api/bot/health` **404**、日志出现预期 WARN、生成 `maodou.mv.db` 143KB；config 测试 23 绿（新 `LiteEmbeddedH2ConfigTest` 7 条，我 `--rerun-tasks`）、`docker compose config` 通过；server 全量 **1127 tests / 0 fail**（子代理）。 |
| e98fb224f (附带修复) | **修掉一个随机变红的测试判据**：`ExploreImageViewerOffMainThreadTest.isMainThread()` 原来用 `Looper.myLooper() == Looper.getMainLooper()`，Robolectric PAUSED looper 下**后台线程也可能持有主 Looper**，导致非主线程被误判为主线程（实测报 `DefaultDispatcher-worker-12` 却判为主线程）；改为线程身份判定 `Thread.currentThread() === Looper.getMainLooper().thread`；连续两次全量 `--rerun-tasks` 6274 全绿。 |

## 验证

- `:app:testDebugUnitTest`：6,147 tests，0 failed（2026-12-21，Fuzz 瘦身后）。
- server `../gradlew test`：1001 tests，0 failed（2026-12-21，含 OIDC 迁移 v15/v16 与路由/仓储新增用例，17m07s）。
- `:app:compileDebugAndroidTestKotlin`、`:core:testing:test`、`checkArchitecture`、`check-string-parity.py`、pre-push lint 均通过。

## 运行保障

- `~/.dsh/scripts/antigravity_auto_switch.py`：6 个 Antigravity 账号的 `agy usage --json` 余额轮询 +
  `accounts.json.activeAccountId` 热切换；已实测 primary(88%) → acc_...4a2006c8(100%)，新子代理
  `sessions.json.accountId` 确认生效；`watch` 进程 120s 轮询（≤5% 自动切换）。
