# 毛豆聊天管理控制台

管理后台位于 `server/src/main/resources/admin/`，由 Ktor 直接以静态资源提供：

- 页面入口：`GET /admin`
- 静态资源：`/admin-assets/*`（生产 Caddy 路径）与 `/admin/assets/*`（直连 Ktor）
- 前端形态：纯 HTML / CSS / JavaScript，无构建步骤、无外部 CDN、无外部字体或图标库
- 样式语言：浅色底、大圆角卡片、细边框、克制的品牌色、等宽数字、清晰层级
- 明暗：默认跟随 `prefers-color-scheme`，同时保留 `admin-theme.js` 的手动主题切换与本地覆盖

本次重写只改管理后台静态资源、本文档与 `docs/evidence/admin-console/` 截图；没有修改任何 Kotlin、路由、请求体或接口路径。

## 页面结构

### 外壳

- 左侧固定侧边栏，按八个分组组织：概览 / 用户 / 群组 / 内容审核 / 举报 / AI / 运营 / 系统
- 桌面端侧边栏可滚动；当前页自动滚入视野
- 移动端（≤ 960px）侧边栏折叠为抽屉，顶栏菜单按钮打开，遮罩或 ESC 关闭
- 顶栏：页面标题、环境标识（本地 / 线上 + 服务端版本）、当前管理员账号、外观设置、明暗切换、刷新
- 会话：管理会话 token 只存页面内存，不写 localStorage / sessionStorage；5 分钟倒计时到期强制重新登录
- 路由：`#/<page>` 或 `#/<page>/<sub>`，刷新和浏览器前进/后退保持当前页

### 登录

- 邮箱 + 密码登录，账号启用 TOTP 时追加动态验证码
- 两步：`POST /api/auth/login` 获取普通 access token，再用口令 + TOTP 调 `POST /api/admin/session` 换取 5 分钟管理会话
- 登录失败直接显示后端 `error` / `code`，不使用 `alert`

### 概览

- KPI 卡：总用户、日活、消息总数、待审举报、动态、附件存储、风控规则、当前在线
- 7 日趋势：新增用户 / 消息量 / 动态量，`<canvas>` 手绘折线 + 面积 + hover 提示，无图表库
- 最近审计：最近 7 条管理动作
- 通道与安全：OpenAI / TURN / SMTP / JWT、AI 入口、机器人平台、密封发送者、维护模式
- 系统健康：运行时间、JVM 内存、线程、AI 调用、风控事件、推送令牌、点赞、已注销用户
- 快捷动作：广播给在线用户（WebSocket，只推当前在线会话）

### 用户

- 搜索用户名 / 邮箱；状态 chip：全部（不含已注销）/ 正常 / 已封禁 / 在线 / 已注销
- 分页列表、空态、加载骨架、错误条（可重试）
- 行内操作：详情、封禁/解封、禁动态、禁言、停用
- 详情抽屉：账号状态、活动统计、注销保留说明、审核员角色、强制下线、会话与设备、关闭 TOTP
- 用户标签：标签列表、风控摘要、创建 / 编辑风控级别 / 删除、查看标签用户、添加 / 移除用户

### 群组

- `groupOnly=true` 群聊列表，搜索群名、分页、解散群聊、导出群聊 CSV

### 内容审核

- 子页：动态 / 评论 / 群聊 / 消息检索
- 动态：搜索、状态 chip（已发布 / 已暂扣 / 已删除）、分页、删除
- 评论：搜索、分页、删除
- 群聊：搜索、分页、解散、导出
- 消息检索：关键词 / 会话 ID / 发送者 ID，固定 50 条并明确提示截断
- 风控中心：待处理事件、封禁 7 天、禁言 1 天、删动态 / 评论、已处理；规则新增 / 编辑 / 启停 / 删除

### 举报

- 状态 chip：待处理 / 已处置 / 已驳回 / 全部
- 行内选择处置动作（仅关闭、删除内容、禁发消息 24h、禁发动态 7d、停用 24h）并执行
- 驳回时填写原因；所有失败显示后端 message / error code

### AI

- AI 使用审计：按用户 ID 筛选，展示模型、状态、输入字符、估算 tokens、上下文、耗时、错误
- AI 设置：客户端 AI 入口、AI 审帖、上游重试、每日 token 预算；展示 OpenAI 通道状态

### 运营

- 活跃排行：消息 / 动态 / 存储 / 群活跃 Top 20；近 7 日活跃用户、消息、附件、举报、AI 调用 Canvas 趋势
- 公告广播：搜索、状态 chip、分页、新建（可存草稿）、发布、取消、删除草稿、已读统计
- 限流仪表盘：1h / 24h / 7d、放行 / 拒绝 / 峰值 / 实时 IP 桶、拒绝趋势、立即采样

### 系统

- 运营开关：9 张常用开关卡 + 维护提示 / 全局横幅文案保存
- 高级运行时设置：全部运行时 key，分组折叠、搜索过滤、保存全部
- 机器人：列表、启停、最近 80 条指令日志
- 密钥与通道：只展示是否配置与掩码
- 设备一致性：设备事件序列、STALE / DUPLICATE / OUT_OF_ORDER 异常
- 存储用量：总存储、用户配额、接近配额、分类明细
- 推送令牌：按用户 ID 搜索、分页
- 水印取证：上传图片提取 DCT-QIM 水印、算法自检
- 数据导出：用户与身份 / 社交与内容 / 审核与运营 / 运行时四组 CSV / JSON
- 操作审计：搜索、动作 chip、分页、CSV 导出

## 接口清单

所有路径均来自现有 `server/src/main/kotlin/**/plugins/**`，本次 UI 重写未改动任何路径、方法或请求体。

### 登录与会话

| 方法 | 路径 |
| --- | --- |
| POST | `/api/auth/login` |
| POST | `/api/admin/session` |

### 概览与观测

| 方法 | 路径 |
| --- | --- |
| GET | `/api/admin/dashboard` |
| GET | `/api/admin/system-stats` |
| GET | `/api/admin/trends` |
| GET | `/api/admin/rich-trends` |
| GET | `/api/admin/ops-snapshot` |
| GET | `/api/admin/security-snapshot` |
| GET | `/api/admin/channel-health` |
| GET | `/api/admin/audit-logs` |
| GET | `/api/admin/audit-logs/export` |
| GET | `/api/server/info`（品牌 / 版本，公开） |

### 用户与标签

| 方法 | 路径 |
| --- | --- |
| GET | `/api/admin/users` |
| GET | `/api/admin/users/{id}/detail` |
| DELETE | `/api/admin/users/{id}` |
| PUT | `/api/admin/users/{id}/status` |
| PUT | `/api/admin/users/{id}/post-restriction` |
| PUT | `/api/admin/users/{id}/message-restriction` |
| PUT | `/api/admin/users/{id}/moderator` |
| POST | `/api/admin/users/{id}/force-logout` |
| GET | `/api/admin/users/{id}/sessions` |
| POST | `/api/admin/users/{id}/sessions/revoke` |
| POST | `/api/admin/users/{id}/disable-totp` |
| GET | `/api/admin/disposition-templates` |
| GET | `/api/admin/users-export` |
| GET | `/api/admin/user-tags` |
| POST | `/api/admin/user-tags` |
| PUT | `/api/admin/user-tags/{id}` |
| DELETE | `/api/admin/user-tags/{id}` |
| GET | `/api/admin/user-tags/{id}/users` |
| POST | `/api/admin/users/{userId}/tags` |
| DELETE | `/api/admin/users/{userId}/tags/{tagId}` |
| GET | `/api/admin/tags/risk-summary` |

### 群组、内容与审核

| 方法 | 路径 |
| --- | --- |
| GET | `/api/admin/chats?groupOnly=true` |
| DELETE | `/api/admin/chats/{id}` |
| GET | `/api/admin/chats-export` |
| GET | `/api/admin/posts` |
| DELETE | `/api/admin/posts/{id}` |
| GET | `/api/admin/comments` |
| DELETE | `/api/admin/comments/{id}` |
| GET | `/api/admin/messages/search` |
| GET | `/api/admin/moderation-rules` |
| POST | `/api/admin/moderation-rules` |
| PUT | `/api/admin/moderation-rules/{id}` |
| DELETE | `/api/admin/moderation-rules/{id}` |
| GET | `/api/admin/risk-events` |
| PUT | `/api/admin/risk-events/{id}/resolve` |
| GET | `/api/admin/reports` |
| POST | `/api/admin/reports/{reportId}/action` |
| PUT | `/api/admin/reports/{reportId}/status` |

### AI、运营与系统

| 方法 | 路径 |
| --- | --- |
| GET | `/api/admin/ai-usage` |
| GET | `/api/admin/settings` |
| PUT | `/api/admin/settings` |
| GET | `/api/admin/ranking` |
| GET | `/api/admin/online` |
| GET | `/api/admin/announcements` |
| POST | `/api/admin/announcements` |
| POST | `/api/admin/announcements/{id}/publish` |
| POST | `/api/admin/announcements/{id}/cancel` |
| DELETE | `/api/admin/announcements/{id}` |
| GET | `/api/admin/announcements/{id}/stats` |
| POST | `/api/admin/broadcast` |
| GET | `/api/admin/rate-limit/dashboard` |
| POST | `/api/admin/rate-limit/sample` |
| GET | `/api/admin/bots` |
| PUT | `/api/admin/bots/{botId}/enabled` |
| GET | `/api/admin/bots/{botId}/command-logs` |
| GET | `/api/admin/storage` |
| GET | `/api/admin/push-tokens` |
| GET | `/api/admin/device-consistency/summary` |
| GET | `/api/admin/device-consistency/events` |
| POST | `/api/admin/watermark/extract` |
| GET | `/api/admin/watermark/self-test` |

### 导出

`/api/admin/` 下保留并接入：`users-export`、`identity-users-export`、`totp-users-export`、`privacy-flags-export`、`online-presence-export`、`sessions-summary-export`、`push-tokens-export`、`chats-export`、`chat-settings-export`、`disappearing-chats-export`、`muted-chats-export`、`pinned-messages-export`、`polls-export`、`poll-votes-export`、`friends-export`、`blocks-export`、`group-invites-export`、`reports-export`、`reports-meta-export`、`risk-events-export`、`restricted-users-export`、`moderation-audit-export`、`message-stats-export`、`bot-command-stats-export`、`bots-export`、`ai-usage-export`、`ai-feature-flags-export`、`online-export`、`runtime-export`、`audit-logs/export`。

## 本地启动

开发默认使用 H2 内存库，数据在进程重启后清空。建议使用隔离端口与临时存储目录，避免和共享 8080 环境冲突。

```sh
export JAVA_HOME=/Users/xalor/Library/Java/JavaVirtualMachines/jbr-21.0.11-1/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"
export JWT_SECRET='admin-ui-local-verify-secret-0123456789abcdef'
export MASTER_ADMINS='u1'
export SEED_DEMO_USERS='true'
export PORT='18080'
export HOST='127.0.0.1'
export STORAGE_DIR='/tmp/maodouchat-admin-ui-storage'
mkdir -p "$STORAGE_DIR"

./gradlew -p server run --max-workers=2
```

打开 `http://127.0.0.1:18080/admin`，使用演示主管理员：

```text
邮箱：alex@example.com
密码：password123
```

`MASTER_ADMINS` 配的是用户 ID，不是邮箱。真实部署请把 `u1` 换成实际的 master 用户 ID，并使用持久化 PostgreSQL；生产环境不要开启 `SEED_DEMO_USERS`。

## 验证

四门验证均在 2026-12-14 的本机隔离环境执行：

1. `./gradlew -p server compileKotlin --max-workers=2`：`BUILD SUCCESSFUL`
2. `./gradlew -p server test --tests "*Admin*" --max-workers=2`：105 个测试全部通过（0 failed）
3. 本地 H2 服务 + Playwright（Chromium headless）真实页面截图；无模拟图
4. 1280 / 768 / 390 三档宽度逐页断言 `scrollWidth <= clientWidth`：9 个主页面 × 3 档 = 27 次全部 PASS；页面无横向滚动

补充：

- 浏览器控制台 `error` 数量为 0，`pageerror` 数量为 0
- 390×844 抽屉打开断言 PASS
- `prefers-color-scheme: dark` 下 `data-theme=dark`，深色截图已留档
- 仓库原有 `scripts/admin-e2e.mjs` 浏览器 E2E 通过：`Admin browser E2E passed`
- 同一次 Playwright 运行还覆盖了登录、侧边栏分组、公告创建入口、举报筛选、风控筛选、系统设置、AI 审计、审计导出等关键选择器
- 错误态注入：拦截用户列表为 500 `{"error":"数据库连接失败","code":"DB_DOWN"}`，页面显示 `数据库连接失败` + `HTTP 500 · DB_DOWN` + 重试按钮；解除拦截后点击重试恢复 13 行数据（`error-state.png`）
- 主题开关往返 `light → dark → light` PASS；390×844 直连 `#/users` 登录后 `scrollY=0`、无横向滚动、抽屉保持关闭

## 截图索引

截图目录：`docs/evidence/admin-console/`。全部来自真实 Ktor 页面（本地 H2 + 种子演示数据）。

### 必需页面

| 文件 | 页面 |
| --- | --- |
| `dashboard.png` | 概览（KPI、7 日趋势、最近审计、通道与安全、系统健康） |
| `users.png` | 用户 |
| `chats.png` | 群组 |
| `content-moderation.png` | 内容审核（动态子页） |
| `reports.png` | 举报 |
| `ai-usage.png` | AI 使用审计 |
| `ranking.png` | 运营 / 活跃排行 |
| `system.png` | 系统 / 运营开关 |
| `mobile-390x844.png` | 移动端 390×844 概览 |

### 补充页面

| 文件 | 页面 |
| --- | --- |
| `00-login.png` | 登录页（1280×900） |
| `announcements.png` | 公告广播（ACTIVE / DRAFT / SCHEDULED / CANCELLED） |
| `rate-limit.png` | 限流仪表盘 |
| `user-tags.png` | 用户标签 |
| `device.png` | 设备一致性 |
| `storage.png` | 存储用量 |
| `watermark.png` | 水印取证 |
| `bots.png` | 机器人 |
| `channels.png` | 密钥与通道 |
| `exports.png` | 数据导出 |
| `audit.png` | 操作审计 |
| `online.png` | 在线用户 |
| `mobile-drawer-390x844.png` | 移动端导航抽屉 |
| `mobile-users-390x844.png` | 移动端用户页（直连 `#/users`） |
| `error-state.png` | 可读错误条 + 重试按钮（注入 500，含后端 message / code） |
| `dashboard-dark.png` | 深色模式概览（`prefers-color-scheme: dark`） |

## 兼容性约定

- `admin-branding.js`：仍读取 `/api/server/info`，写入 `#login-brand-name`、`#admin-server-name` 与 `document.title`
- `admin-theme.js`：仍使用 `admin-theme` / `admin-accent` / `admin-radius` / `admin-density` / `admin-fontscale` 五个 localStorage key，并保留 `data-theme` / `data-accent` / `data-radius` / `data-density` / `data-fontscale` 属性
- 主题默认值改为跟随系统（无本地覆盖时），手动切换后仍以本地值为准
- 导航在 HTML 中保留 `dashboard / users / online / ranking / content / moderation / risk / announcements / system / diagnostics / audit` 这组 canonical tab；运行时按八个分组重排，但每个 `data-tab` 仍只出现一次
- 旧 E2E 依赖的 `#search-btn-<kind>`、`#filter-reports`、`#filter-risk-events`、`#b6-ann-create`、`#ops-copy-save`、`#settings-save`、`#ai-usage-search`、`#audit-export`、`details.settings-advanced`、`#content .stat-card` 均保留
