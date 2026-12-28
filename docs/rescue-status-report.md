# Maodouchat 拯救阶段状态报告

> **本文只描述"当前状态"，不写轮次号**——轮次号每轮都在变，写进来就会立刻过期（复核曾据此指出口径冲突）。
> 重构基线 `802e09dc0`（这是**参考点**，不是"最新"）；逐提交历史见 `docs/rescue-progress.md`，其中最新一行即当前进度；报告快照由 `scripts/check-doc-snapshot-freshness.py` 守着。
>
> **口径说明**：§2 的测试/断言/路由数字由 `python3 scripts/check-doc-consistency.py` 与四份验收文档强制同值，可直接信任；§1 的代码规模是**一次性全量扫描**的结果，复核时请用命令重算（`git ls-files '*.kt' '*.java'` 后按 `src/test` 分组统计），不要直接引用本表旧值。
> 本文只记录有代码/测试证据的结果；**不代表** Phase 2–4 已全部完成。

## 1. 代码规模（`.kt` / `.java`，排除 build/reference）

> **这张表不再写死数字。** 原因是它**每提交都变**：把它纳入机器对账后，我改 15 行生产代码
> 就会让闸门变红，于是每次提交都得手改一次表格——**那是摩擦，不是价值**。
> 规模数字统一由下面的命令产出；真正需要"被守着"的是 `rescue-final-report.md` §G 的
> Net LOC（锚定快照 HEAD，已由机器对账）。
>
> **实测（本轮）**：生产 `3,582` 文件 / `310,318` 行；测试 `2,082` 文件 / `323,929` 行；合计 `5,664` 文件 / `634,247` 行。

- 以上为最近一次全量扫描（**重算命令**如下，不要直接引用旧值）：`git ls-files '*.kt' '*.java'`，排除 `/build/` 与 `reference/`，逐文件计数。**重算命令**：
  ```bash
  python3 - <<'PY'
  import subprocess
  files = [f for f in subprocess.check_output(['git','ls-files','*.kt','*.java'], text=True).split('\n')
           if f and '/build/' not in f and not f.startswith('reference/')]
  prod = test = 0
  for f in files:
      n = sum(1 for _ in open(f, encoding='utf-8', errors='ignore'))
      # **必须把 androidTest 也算测试**：此前只判 '/src/test/'，于是 58 个
      # androidTest 文件的 1.3 万行被算进了"生产"，谁按这条命令重算都会对不上表。
      if '/src/test/' in f or '/androidTest/' in f: test += n
      else: prod += n
  print(prod, test, prod + test)
  PY
  ```

- 相对基线 `802e09dc0`：`3,334 files changed, +27,768 / -379,713`（净删约 35.2 万行，主要来自删除同义反复 FuzzTest、死代码与僵尸栈；新增代码集中在 OIDC、频道 @username/阅读数、presence-exceptions、主题包/预览等用户愿景功能）。
- 截至 `3fcf98a35` 共 128 个提交（`802e09dc0..3fcf98a35`）；之后的复核整改提交见 `docs/rescue-progress.md`。

## 2. 怎么验（本文件**不抄写结果数字**）

> **为什么不抄**：同一组数字写在多份文档里，就一定会出现"两份文档两个数"（复核曾据此指出口径冲突）。
> 结果数字统一维护在 **`docs/rescue-final-report.md` §G**，并由 `scripts/check-doc-consistency.py`
> 在五份验收文档之间强制同值。要最新数值，跑下面的命令或看那张表。

| 范围 | 命令 |
|---|---|
| 全量 14 阶段（推荐） | `bash scripts/verify-all.sh`（设备/容器相关的阶段没条件时自动 SKIP） |
| 快检 20 项不变量 | `bash scripts/verify-fast.sh` |
| 服务端两桶 | `cd server && ../gradlew test testSharedJvm` |
| 真实 PostgreSQL | `POSTGRES_TEST_DATABASE_URL="jdbc:postgresql://127.0.0.1:5432/maodouchat_test?user=$(whoami)" cd server && ../gradlew postgresIntegrationTest` |
| 真实 Redis | `bash scripts/redis-integration.sh` |
| 客户端各模块 | `./gradlew :core:test :domain:core:test :feature:matrix:test :app:testDebugUnitTest` |
| 字符串 parity | `python3 scripts/check-string-parity.py` |
| 模块数 | `./gradlew -q projects` |

## 3. 已落地的主要改动

### 3.1 P0 / 正确性 / 安全

- Signal v2：FutureEpoch 未来群 epoch 重试、HoL 按 `(owner,device,conv,sender,senderDevice)` 分区、SenderKey 重试清除条件、blocked peer 查询下沉、群设备快照字段补全。
- 快速连发：`pendingSendCount` + `beginSend()/endSend()`，发送异常/取消/已取消 scope 恰好释放一次，附件/位置/语音统一计数。
- 离线优先：会话列表本地缓存先上屏（过滤已删、同步 secretChatIds）；聊天详情本地缓存聊天头+最近消息先上屏，首帧即执行回执/阅后即焚武装（恰好一次），远端返回不翻回 `hasMoreOlderMessages`。
- 隐私：last seen 模糊档位（RECENTLY/WITHIN_WEEK/WITHIN_MONTH/LONG_AGO）+ 互惠降级 + target 自身隐私门禁；presence-exceptions 例外名单（ALLOW/DENY，DENY 优先）+ 迁移 v13。
- 服务端：删除僵尸 FcmPush 栈（-1074L）、`/v1/mcp` 限流、Bot 只读 surface 限流 120/min、WS 空闲 watchdog 30s→5min（到期瞬间精确复检/过期 5s 重试）、`RuntimeConfigService.shutdown()` 可重启、`refreshScope` 不再泄漏。
- 审核：`content_moderation_enabled` 统一总开关（默认 true；关键词规则 + AI 分类总闸）。
- 主题包：`maodou-theme/1` 导出/导入/分享；64KB 上限、严格色值校验、JSON 嵌套深度 ≤64、UTF-8 BOM 兼容、`#80000000` 哨兵修复。
- 测试瘦身：两批共删 923 个 Oracle/FuzzTest 类，保留 47 个安全/解析守卫并恢复 4 个被误删的有效安全测试。

### 3.2 新功能（用户愿景）

- 频道公开 `@username`：迁移 v12、`GET /api/public/channel/{username}`、`POST /api/channels/{username}/join`、`PUT /api/chats/{chatId}/username`；客户端 `PublicChannelScreen` + `/ch/{username}` / `maodouchat://ch` 深链。
- 在线状态例外名单：`presence_exceptions` 表、`GET/PUT /api/privacy/presence-exceptions`、客户端 DTO/API/Repository 接线。
- 主题包（见上）。

### 3.3 体验 / 性能

- Compose：`inlineMarkdown` remember、媒体气泡 `AsyncImage` + ImageRequest remember + 按像素解码、语音气泡局部订阅、组合期 IO 移出。
- 会话列表/聊天详情离线优先（见上）。
- 设置首页去重 12+ 条假别名入口（-155L）。
- 消息快速连发 + 附件/位置/语音统一 pending 计数。

## 4. 仍未完成 / 已知缺口

### 4.1 用户愿景未完成项

- **第三方授权登录（OAuth2/OIDC）**：服务端闭环 + Android 登录入口 + 安全中心解绑 UI 已落地，并完成安全复核修复、字面量私网拦截 + DNS 解析结果拦截（JDK transport）、JWKS force 刷新 30s 冷却、TOTP fail-closed、**可选自动注册**与**可选已验证邮箱自动关联**、Android pendingAttempt 跨进程持久化（`1f2eb9980` / `80c699c02` / `858470c11` / `6ecc7db5d` / `6c7c9bfcb` / `ebe545506` / `ad5ace9da` / `8e4ba8df2` / `8b6329af8` / `e1a43e819` / `186530c9a` / `3fcf98a35` / `d3f950517` / `290a62300`）；自动关联默认关闭；真机浏览器→App 端到端仍未实测。
- **Bot Inline Query**：**服务端最小实现已落地**（`ea208adf7`：用户发起 `POST /api/chats/{chatId}/inline-query` → bot `getUpdates` 消费 `inline_query` update → `POST /api/bot/answerInlineQuery` → 用户 `GET /api/chats/{chatId}/inline-query/{id}` 拉取 PENDING/READY；结果存有界内存注册表 TTL 120s/4096 条、无 DB 迁移；新增 13 条测试）。**仍未做**：跨实例共享存储（现为单实例内存态）；客户端入口见下一条（**已打通**）。
- **Bot Inline Query（客户端）**：**已打通**（`6921dd9c9`：附件菜单入口 + 查询弹窗 + 300ms 防抖 + PENDING 轮询 10×300ms + 六态 + 重试，点击结果复用既有发送链路；新增 8 条测试、中英字符串各 +17）。**offset 翻页已落地**：`POST /api/chats/{chatId}/inline-query` 接受 `offset`（原样带给 bot 的 `inline_query.offset`），`answerInlineQuery` 接受 `nextOffset`（≤64 字符），READY 响应带回 `nextOffset`；客户端 `loadMore()` 用上一页 `nextOffset` 再查一页、按 id 去重追加，对话框底部出现「加载更多」。**仍未做**：输入框内 `@bot query` 行内触发、非文本结果、真机 UI 冒烟。
- **Bot WebApp / initData**：服务端签发+校验闭环已落地（`ff8c8be31`）；**Mini App 入口 URL 已补**（`PUT /api/bots/{botId}/webapp-url` 设置 `bot_apps.web_app_url`（v22 迁移），`POST /api/bots/{botId}/webapp-session` 响应带出 `webAppUrl`）；**Mini App 客户端 WebView 容器已落地**：`BotMiniAppScreen`（`AndroidView + WebView`）+ `BotMiniAppPolicy`（`initData` 放 fragment、只认 https 入口、未配置入口与失败分开提示）+ 开发者中心 bot 卡片「打开小程序」入口（仅 `webAppUrl` 非空时显示）；容器内导航只放行同 host https，并带**页面 → 宿主的最小 `postMessage` bridge**（`MiniAppBridgePolicy`：只认 `close`/`setTitle`，调用前校验顶层文档仍在入口 host）。
- **频道**：阅读数服务端 + 客户端数据层 + 气泡展示与可见上报已做（`7c36e5b97` / `155d942f2` / `b2c4eee1e`）；讨论群**绑定（v19）+ 评论 POST/GET（v20）均已落地**（`4d858e31b`、`849c211e2`）；**评论相关客户端已全部落地**：评论面板/CRUD、编辑时间与「已编辑」、**评论数角标**（服务端 `total` + 客户端 plurals）、**新评论通知**（`CHANNEL_COMMENT` 用户事件，服务端写 + 客户端消费）、**面板实时刷新**（静默刷新+去重合并）。**讨论群镜像（B8）已完成**（`7d78816d4`：改为**客户端手动「分享到讨论群」**——拉绑定 → policy 判可见 → 门面 `SendMessageCommand` 发送 → Toast；手动路径不适用管理员门）。**@提及与服务端裁定的「管理员可删他人评论」也已落地**（`4fa6d295d` / `3f99fe3de`：`core` 的 `MentionScanner` 单一实现 + `CHANNEL_COMMENT` 通知 + 客户端主题色高亮；列表返回 `canDelete`，编辑仍限作者）。**频道署名偏好已升级为跨设备同步**（`911fab15f`：迁移 v29 per-user/per-channel 表、GET/PUT 路由、OWNER/ADMIN 写权限、乐观版本冲突、`CHANNEL_PUBLISHER_SETTINGS` 用户事件、客户端离线优先与账号隔离）。**频道统计已完成服务端权威聚合**（`9fdc37967`：`GET /api/channels/{chatId}/stats?timezone=...` 复用既有表零迁移，按时区聚合订阅/管理员/讨论群绑定、总帖与 7/14/30 天发文、14 天活跃、阅读总量/均值/峰值/Reach、Top 5；只读传输元数据与阅读记录，不读 E2EE 密文/正文、评论、个人 Star 或反应，客户端服务端优先并按错误码降级本地）。**公开频道目录治理也已闭环**（`9cfe33f93`：`/api/public/channels` 分页检索、管理员 PUBLIC/HIDDEN/BANNED、停权/封禁/注销联动、`/ch/{username}` 与 `/channels` 匿名轻量 HTML、ETag/CSP/限流/缓存与隐私边界）。**仍待做**：>5000 订阅的广播扩展与跨实例公开内容投递。
- **主题**：主题包与实时聊天预览已做（`e75fd82d5` / `b8fef9d4f`）；完整 `.attheme` 键覆盖率/外观偏好备份仍待做。
- **自包含单产物**：`cd server && ../gradlew jpackageImage` 产出 236MB app-image（内置 JRE），`bash scripts/smoke-app-image.sh` 实测四行 PASS（详见 `docs/single-artifact.md`）；**单文件自解压分发已实现**：`bash scripts/package-single-file.sh` → `dist/maodouchat-server-<ver>-<os>.run`（约 114MB，存根 + 内嵌 tar.gz），`bash scripts/smoke-single-file.sh` 五步全过（打包 → 自解压 → 启动 → `/health/ready` 200 → 校验 `features`；另含并发首次展开断言）。**真 native 单二进制（GraalVM native-image）仍未做**（本机未安装）。
- **单机超轻量部署**：`deploy/docker-compose.selfhost.yml` 已是 3 容器无 Redis；**`lite` 单容器档已落地**（`ebe74c2e0`：`SERVER_PROFILE=lite` + `LITE_EMBEDDED_H2=true` 显式 opt-in 放行嵌入式 H2 文件库，`deploy/docker-compose.lite.yml` 仅 1 个 server 容器、无 Caddy/PostgreSQL/Redis；实测 `/health/ready` 200、`/admin/*` 与 `/api/bot/*` 在 lite 档 404）。**仍未做**：真正单二进制（native image）打包、SQLite 方言支持（当前用 H2 文件库）、多节点/高可用。
- ~~在线状态例外名单 Android 设置 UI~~：已落地（`45497226e`，隐私弹窗内二级弹窗，好友三态 默认/总是共享/永不共享）。
- **「想曰」式水印消息加密**：图片/密聊整页 DWT+SVD 盲水印已有；**消息级双模水印协议 `mw/1` 已实现**（`2473547e3`：可逆载荷 + 不可见溯源标记、零宽字符承载、HMAC 认证、严格 base32、13 测试），已**迁到共享模块 `core/platform`**（`3595ea3a3`：server 经 `sourceSets` 复用同一份源码 + `typealias` 转发），**接入客户端发送链路**（`db0c9d88c`：网关带默认值的可选策略、仅出站 body 嵌水印而本地展示保持原文、Keystore 存本机密钥、失败不阻塞发送），并**提供用户可见开关**（`e98fb224f`：设置页通用区开关、默认关闭、按账号隔离、惰性建 Keystore 避免主线程 IO）。**接收侧徽标已接 UI 并分三档**（`6e33ff715`：已签名/仅密钥校验/签名异常，含详情弹窗与公钥指纹）；**非对称签名 B5 全链路已闭环**（`00759dd42`→`89311d531`→`73072d7c2`→`5e20f2ec1`→`f3b5d20ef`→`6e33ff715`）。**仍未做**：TOFU 首次信任的**带外核对流程**、Bot/系统消息链路、水印偏好在云端偏好同步中未携带、真机一致性验证。<br>（**已做**、此前误列为未做：**签名密钥轮换**——`WatermarkKeyStore.rotateActiveKey` / `revokeKey` + 已撤销列表 FIFO 淘汰，`WatermarkKeyRotationTest` 5 条覆盖"轮换后旧水印仍可验、撤销活跃键即轮换+擦除+验签失败"。）
- **去中心化联邦**：发现层（WebFinger + AP actor + outbox/followers）已落地（`f36225424`）；**ActivityPub S2S 投递已完成**（26 片：验签/Digest/时钟/重放跨实例落库/取钥/Follow·Accept·Undo 双向/队列+worker+HTTP/启动装配，含双实例回路测试），由 `FEDERATION_INBOUND_ENABLED` 单开关控制（默认关闭）。**已补**：频道侧「关注对端」入口（`POST /api/channels/{chatId}/federation-follow`）+ **客户端 UI**（`ChannelFederationScreen`，频道主从群编辑页「联邦关注」进入；`ChannelFederationPolicy` 解析/校验）；Matrix S2S 已在真 Synapse 上跑通（`scripts/matrix-homeserver-e2e.sh`，7 用例 / 0 失败 / 2 跳过，跳过为上游 FFI 缺口）；**跨实例身份映射（双向）**：入站 `federation_followers`（Follow 落库 / Undo 解绑 / AP followers 集合读表 + 分页 / `GET .../federation-followers`）+ 出站 `federation_following`（`PENDING`/`ACCEPTED`，出站 Follow 记 PENDING、入站 Accept 置 ACCEPTED、`GET .../federation-following`）。**仍未做**：跨用户 master-key 固定 / 房内验证（被同一 FFI 缺口阻塞）；把订阅关系用于**主动推送**（需先决定"公开频道是否额外存服务端明文"，属产品决策）。
- **离线 STT / 群 Topics / Stories / SFU**：群聊 Topics 已端到端闭环（v24 元数据/归属 + V2 话题内直发 + v25 话题级未读/已读与跨设备同步 + 话题感知通知/点击深链定位）；文字、图片、语音与视频 Stories 已端到端闭环（v23 三表 + v26 图片存储/鉴权/清理 + v27 查看者/表情回应 + v30 语音 + 复用列的视频流式上传/校验/播放/缓存/清理 + 举报/管理员删除/作者限制/审计）；聊天记录已补齐步骤验证的本地安全导出与 SAF 保存入口；仍缺离线 STT、SFU 大群会议与自动化内容审核策略。
- **通用插件体系**：已有**声明式**切片并接入**第一条生产链路**（`d3590c933` 纯数据清单 + 加载器 + 主题槽位快照回滚 + 装饰规则 API，显式禁止 script/code/eval/wasm/dex 键，不加载任何第三方原生代码；`9e50194a0` 装饰徽标已在聊天气泡下方渲染，ViewModel 后台增量缓存、组合期零匹配）。**签名校验已落地**（`5a3ecc0f1`：可选 `signature` 字段 + ECDSA P-256 验签 + TOFU 公钥固定；换 key / 降级为未签名均拒绝安装）；**跨设备密钥分发已落地**（`570403ee9`：`kw/1` 帧随 E2EE 正文首次分发、接收侧对端命名空间 TOFU 存 key 并重算徽标）。**仍未做**：密钥轮换/撤销、非文本消息（图片/语音/文件等）的 `textContains` 匹配、引用块/会话列表/搜索结果等其它展示位的徽标、徽标点击交互、独立插件管理页、远程商店、可扩展扩展点类型（**WASM 沙箱仍待设计**，B6）。

### 4.2 核心蓝图 Phase 2–4 未完成

- Phase 2 部分：`SERVER_PROFILE=lite|full` 已落地（`bb49e5589`）；**模块合并**已连续落地（core 6→3 `27f8bc355`、domain 5→1 `c0c5ea8fb`、core model+platform→1 `620dcf89a`、`:core:testing` 并入 `:core`），settings 由 12 模块降为 **4**（`:app` `:core` `:domain:core` `:feature:matrix`），**包名全部不变**；**Bot 路由表驱动**已落地 **38 个表文件**（`/api/bot/*` **运行时 247 条**，`ApiRouteSurfaceSnapshot` 冻结基线）（批次 1–41：探针/旗标 60、Hint Spec 34、展示提示 12、只读 GET 探针 12→14、消息发送变体 3、简单发送 3、骰子 2、媒体发送 7、成员移除 2、群资料写 2、投票关闭 2、widgets/status 9、cards 10、其余 service 消息 6、成员升降权 2、转发/复制 2、置顶 3、群头像 2；另 `getFeatureMatrix` 61 开关 / `getPublicStatus` 62 开关并入既有 FLAG_PROJECTION 表；累计删 80+ 个同构/手写文件，**运行时路由快照始终零变化**，源码字面量基线 **331→244** 同步维护）；**Admin 批量处置三条线全部表驱动**（设置 `5c5846155` 5 条、清除 `cef68976d` 8 条、定时 `0c3ded90e` 7 条；共删 9 个同构文件，audit/detail/副作用/响应键逐条不变，路由集合零变化）；**`plugins` 真实子包已落地**（`f850f2f87`，bot 227 + admin 86 = **313 个文件全部 R100 纯重命名**搬入 routes/parse/assembly/table/support，零内容/零 import/零 package 改动）；**WebRTCManager 三块拆分已落地**（`fcd7e07d8`，1189 → 395 行薄门面 + Media/Peer/GroupCall 三控制器，公开 API 零变化）；**手写 AppGraph / AccountSessionComponent 已落地**（`9a3051647`，`MaodouchatApp` 663 → 360 行 + bootstrap 协调器/后台维护，62 个公开成员签名零增删）；**ChatDetailViewModel 三 Store 拆分已落地**（`e4e60ddeb`，631 → 566 行，此后随功能演进到 **610 行**（当前实测），AI/已读/实时位置三块同包扩展属性，调用方零改动）。**仍未做**：`bot/routes/` 下仍有 **2 个**非同构路由文件（实测；多数已只是薄装配或单路由）——它们形状各异，继续表驱动的边际收益很低（详见 roadmap §A1 现状更新）；`package` 声明收敛：**`bot/parse` 已完成**（`8dfe13a89`，87 文件真实 package），`bot/table` 实测「30 文件 vs 333 个外部引用 + 385 处测试 import」且测试侧雪崩（4478 条 unresolved）已回滚并**暂缓**（见 roadmap A2 复盘）。
- Phase 4 统一事件流协议：**服务端**（`bd1be1a7b`，`user_events` 单份指针 + `user_sync_points` 水位 + `/api/v2/sync(/ack)`；`b07617aaa` 生产 `CONVERSATION`（18 个落库点，群哨兵 O(1)）与 `PRESENCE`（状态翻转 + 30s 节流）；`693600135` 生产 Bot/系统服务消息事件（私聊按已过滤可投递收件人、群写 1 条哨兵、重放幂等、EVENT 类变更不写指针)；`39502c0d2` 实时唤醒帧携带 per-user 最新 pts（失败降级不影响发送)；`02f01a3df` `user_events` 保留窗口清理作业（默认 30 天、分批删除、6 小时周期 + 租约)；`7f669f8e8` 群共享事件按入群时间截断（新成员看不到入群前指针、仍可见自己的入群事件)）、**客户端契约与协调器**（`a564f47f9`）、**客户端接线**（`10d94b665`，`user_events` 收敛 stage 失败隔离；MESSAGE/GROUP_MESSAGE 只唤醒既有 inbox 密文通道、不解密不写库；账号隔离游标 + `stop()` 清理）均已落地。**Phase 4 服务端/客户端协议内核已闭环**，并已用 **`scripts/sync-http-e2e.sh` 实网验证 51 条断言全 PASS**（真服务端+真 HTTP+真 WS+真 libsignal；含多设备游标、群 O(1) 扇出、群接收侧解密、同账号双设备同群；当前 HEAD 复跑仍 51/0）。**仍未做**：真机（Android 设备）端到端。`user_events` 缺 `created_at` 索引的性能债**已清偿**（`5696fe646` 迁移 v18 补 `(created_at, id)` 索引，真实 PG16 实测保留窗口清理 `Seq Scan`→`Index Only Scan`、buffers 855→3、2.809ms→0.006ms）；存量 `chat_participants.joined_at` 默认值取表对象初始化时刻，历史行可能不准（仍未处理）。
- `Maodouchat_Matrix` 分支收尾：**phase 1–2 已合入 main**（`0b9ee36a9` merge commit），**phase 3 内容亦已合入 main**（`1ffc99193`：跨时间线搜索、HTTP 回退历史分页、AI 动作、通知策略对齐、`MatrixHostSettings`、中英字符串各 125 条、`docs/matrix-phase3` 证据）。**逐文件校验**：分支相对 `742c70c2c` 的 phase-3 提交触及的全部文件，main 现已与分支逐字一致。`:feature:matrix` **81 tests / 0 fail**（1 opt-in skip：`MatrixLiveHomeserverTest` 需真实 homeserver）、`:feature:matrix:compileDebugAndroidTestKotlin` 通过。（当前实测：`:app:testDebugUnitTest` **6786 tests / 0 fail / 1 skipped**、字符串 parity **3592**。）**注意**：已用真实 `git merge --no-ff origin/Maodouchat_Matrix` 完成合并（`3ff1aeca8`，3 处冲突取我方已合并模块版本，**合并树与 main 零内容差异**），`git merge-base --is-ancestor origin/Maodouchat_Matrix HEAD` 现为 **true（exit 0）**；真机端到端仍未验证。

### 4.3 已知风险/待后续

- 频道 `channel_username` 迁移索引名与 Exposed 新库 DDL 命名可能不一致（无功能影响）。
- 真实 PostgreSQL 16.16 上 `postgresIntegrationTest` 已跑通 **23 suites / 61 tests**（**含 v17 迁移矩阵复验**：空库→最新版本 17、旧库只补缺失版本、并发只记一次；另有升级数据保留/旧库升级/恢复升级）；**5000 人频道 `EXPLAIN (ANALYZE, BUFFERS)` 已验证**：点查路径命中 `pk_chat_participants`/`idx_chat_participants_user_id`（0.002–0.039ms、无 Seq Scan），并含对照组确保断言可失败）；**仍缺**：Redis 集成测试（本机无 redis-server/Docker）、真机 OIDC 浏览器→App 端到端、sync 端到端实网联调。
- `presence_exceptions` 新增 DENY 未实时向被隐藏方广播撤回状态（下次查询/状态变更生效）。
- 隐私 `showOnline=false` 为显式全局总闸，ALLOW 例外不能覆盖它；`onlineVisibility=nobody` 已与总闸解耦（`12c83a3aa`），`nobody + ALLOW` 可达。
- ~~`chat_participants.joined_at` 陈旧默认值~~：已修复（`2e8066db1`，去默认值 + 契约测试；遗漏赋值会 NOT NULL 失败而不是写入进程启动时刻）。
- 聊天详情离线首帧若已执行回执，同一轮 `loadChat` 远端返回更高 `memberRevision`/新边界时不重复发送（交由状态观察/下次打开）。
- `secretSurfaceReadRateLimiter` 为进程级单例，测试同 JVM 复用 bot id 可能串台（与既有 hint 限流模式一致）。

## 5. 建议的下一批切片（按价值）

1. ~~在线状态例外名单 Android 设置 UI~~（已完成 `45497226e`）。
2. 频道阅读数 + 讨论群绑定（服务端计数/权限/广播）。
3. OAuth2/OIDC 通用第三方登录（服务端 state+PKCE/回调+绑定表，客户端按 capabilities 显示）。
4. 服务端表驱动收敛 Bot/Admin 路由（Phase 2 核心）。
5. Phase 4 统一事件流协议内核（单同步游标）。
6. 最后处理 `Maodouchat_Matrix` 分支。
