# 通讯录 UI 重做（对标 Murexide）证据

分支：`xalor888/md-contacts-explore-ui`。APK：`app/build/outputs/apk/debug/app-debug.apk`
（commit `adc10f3bc`，sha256 `9e0ec8ba22610508…`）。

## 行几何（实测）

| 项目 | 改前 | 改后 | Murexide |
|---|---:|---:|---:|
| 行高 | 56dp | **68dp** | 72dp（16+12 内边距 + 48 头像） |
| 头像 | 44dp | **48dp** | 48dp |
| 左右内边距 | 14dp | **16dp** | 16dp |
| 头像-文字间距 | 14dp | **12dp** | 16dp（文本列 76dp，与分隔线对齐） |
| 主标题 | 15sp Bold | **16sp SemiBold** | titleMedium 16sp |
| 副标题 | 13sp | 13sp | bodySmall 13sp |
| 分隔线缩进 | 84dp（16+68 卡片内） | **76dp**（16+48+12） | 文本列对齐 |
| 右侧快捷图标 | 无 | **2 × 48dp 触控 / 20dp 图标** | — |
| 字母分组条 | 56dp / 22sp Bold | 56dp / 22sp Bold | TG `LetterSectionCell` |

## 状态

- 顶部：折叠搜索入口（点击展开为 `SearchBar`）、好友请求数字徽标卡片、「我的二维码」入口卡片、紧凑三入口（新建群聊 / 添加联系人 / 扫一扫）。
- 列表：A–Z 与 # 吸顶标题（stickyHeader），右侧字母索引条拖动反馈；定位按「顶部 2 固定块 + 请求区块」修正。
- 加载：68dp 行骨架（48dp 圆 + 两条文案条），单动画读在 `graphicsLayer`。
- 空态：搜索添加 / 扫一扫；失败：内联 `ContactsErrorState` + 重试（同时保留既有错误对话框的重试入口）。
- 长按操作弹层与新建群/频道成员多选保持原逻辑。

## 截图

### 设备（emulator-5558，2 张）

- `device-after/01-contacts-list.png`：真实设备（1080×2424，420dpi），Alex 账号，8 位好友 + 1 条好友请求（李四）。可见搜索入口、好友请求徽标 1、我的二维码卡片、快捷三入口、字母分组、行右侧发消息/通话图标。
- `device-after/02-contacts-search-expanded.png`：点击搜索入口展开后的 `SearchBar` 焦点态。

设备事实：`emulator-5558`（AVD `test`，API 36 headless，`wm size reset` / `wm density reset` → 1080×2424 / 420）。
APK 安装命令 `adb -s emulator-5558 install -r app/build/outputs/apk/debug/app-debug.apk`；
截图命令 `adb -s emulator-5558 exec-out screencap -p > <file>`。
服务端：本机 `PORT=18081`（H2 内存库，`SEED_DEMO_USERS=true`）+ 宿主 `8080 → 18081` 转发；通过 REST 种子 8 位好友、1 条待处理好友请求。

### 设备阻塞与 Robolectric 兜底（3 张）

在准备剩余截图时，宿主 load 持续 50–70（多 worker 并行构建），模拟器 `system_server` 崩溃重启
（`dumpsys window` 报 `DEAD_OBJECT`，重启后 `mCurrentFocus=null` 且无法拉起 Launcher/App）。
按约束未自行重启模拟器（launchctl 托管），剩余截图改交 Robolectric NATIVE 真实 Compose 绘制：

| 文件 | 内容 |
|---|---|
| `after/01-contacts-list.png` | 字母条 + 联系人行（含发消息/通话图标） |
| `after/02-contacts-top-entries.png` | 搜索入口 + 好友请求徽标 3 + 我的二维码卡片 + 三入口 |
| `after/03-contacts-error-state.png` | 加载失败内联错误 + 重试 |

## 测试

- `ContactsRedesignTest`：字母吸顶出现条件与贴顶、搜索展开、好友请求徽标与点击、二维码卡片点击、错误重试、加载骨架。
- `ContactRowGeometryTest`：68dp 行高 / 48dp 头像（16,10）/ 文本列 76dp / 分隔线 76dp / 快捷图标可点。
- `ContactsTypographyTest`：16sp SemiBold / 13sp / 22sp，640dp 首屏 8 行。
- `ContactsTokenLiteralRatchetTest`：contacts 硬编码 dp 5 → 2 收紧。
- `ContactsExploreScreenshotEvidenceTest`：本目录 after 截图生成。
