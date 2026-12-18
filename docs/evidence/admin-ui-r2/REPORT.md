# Maodouchat 管理控制台 UI 打磨（第二轮）

## 测量方式

- 真实 Ktor server：`JAVA_HOME=$(/usr/libexec/java_home -v 21) DATABASE_URL='jdbc:h2:mem:adminui5;DB_CLOSE_DELAY=-1' DATABASE_DRIVER=org.h2.Driver SEED_DEMO_USERS=true MASTER_ADMINS=u1 JWT_SECRET=... PORT=18080 ../gradlew run --offline --max-workers=2`
- 浏览器：本机 Chromium 159（Playwright，headless），不是 `file://` 打桩。
- 登录：`alex@example.com / password123`（开发种子用户 u1，`.env.example` 的 `MASTER_ADMINS=u1`）。
- 页面：`#/dashboard`、`#/users`、`#/content/posts`、`#/system/device`，每页在 390/768/1440 三档宽度、浅色/深色两套主题下截图并测量。
- 截图：`before/`（改动前）、`after/`（改动后），同名文件一一对应；原始数据在 `before/measure.json`、`after/measure.json`。
- 测量脚本：`tools/measure_admin.py`。

## 实测数字

| 指标 | 改动前 | 改动后 |
|---|---|---|
| `documentElement.scrollWidth`（390/768/1440） | 390 / 768 / 1440 | 390 / 768 / 1440 |
| 超出视口右缘的元素数（全部 24 个页面组合） | 0 | 0 |
| 用户表内容宽 @390 | 560px（容器 328px，横向滚动） | 328px（卡片行，`display:grid`） |
| 用户表内容宽 @768 | 706px | 706px |
| 用户表内容宽 @1440 | 1126px | 1126px |
| 浅色 `.page-head-copy p` 对比度 | 2.83:1 | 4.77:1 |
| 浅色 `.table th` 对比度 | 2.93:1 | 4.94:1 |
| 浅色 `.card-sub` / `.kpi-label` / `.kpi-sub` / `.muted` / `.nav-group-label` | 3.09:1 | 5.20:1 |
| 深色最低对比度 | 5.05:1（`--text-3` 对 `#141922`） | 7.01:1 |
| 键盘 Tab 焦点 | 输入框为 `3px none`（无 outline）；按钮为 26% 透明强调色 | 输入框/按钮均为 `3px solid` 正文色（浅色 17.7:1、深色 16.4:1） |
| 侧栏抽屉（390/768） | 打开 left=0、Esc 关闭 | 打开 left=0、Esc 关闭 |
| 空态 / 加载态 / 错误态 | 三者均有；空态/错误态在 390px 下有内边距挤压 | 三者均有；390px 卡片行内空态满宽、错误横幅按钮整行 |

对比度用 WCAG 相对亮度公式计算；背景取元素实际命中的最近不透明祖先背景。

## 改动

- `admin.css`
  - 浅色 `--text-3: #8b93a3 → #656d7d`；深色 `--text-3: #7f8a9d → #9aa4b5`，使所有弱化文字在卡片/表头/侧栏三种底色上都 ≥4.5:1。
  - `:focus-visible` 改为 3px 正文色实线；移除 `input:focus` 的 `outline:none` 覆盖。
  - `@media (max-width:720px)`：表格从横向滚动改为带字段名的卡片行，`th` 视觉隐藏但保留语义；操作按钮整行等分；空态/错误态占满卡片；修正后置的 `min-width:560px` 覆盖。
  - 桌面表头增加 `th-status/th-actions/th-message` 列宽约束，避免状态/操作列被长内容挤动。
  - 错误图标显式 `color: var(--danger)`，暗色下不再隐入红底。
- `admin.js` / `admin-ops.js`
  - 表格渲染器支持 `['状态','th-status']` 形式的表头类，并自动给每个 `td` 写入 `data-label`（`colspan` 空态行留空），供窄屏卡片行显示字段名。

## 未做

- 未改任何服务端 Kotlin 逻辑、接口路径或响应结构；仅修改 `server/src/main/resources/admin/` 静态资源。
- 未改 `app/lint-baseline.xml` 与 `ClientArchitectureTest.frozenHotspotLineCaps`。

## 文件

- `before/`：24 张三档宽度 × 深浅色页面截图 + `state-{loading,error,empty}.png` + `sidebar-{390,768}.png` + `focus/*.png`
- `after/`：同上
- `before/measure.json`、`after/measure.json`：逐页面原始测量（宽度、溢出、表格、对比度、焦点、三态）
