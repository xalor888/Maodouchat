# 会话列表 UI 重做（对标 Murexide / Telegram）

分支：`xalor888/md-chatlist-ui`，base `origin/main` @ `b6ed2296b`。

## 行几何（实测）

| 项目 | 改前 | 改后 | Murexide |
|---|---:|---:|---:|
| 行高 | 74dp（56 + 9×2） | **70dp** | 52dp 头像 + ListItem 约 72dp |
| 头像 | 56dp | 56dp | 52dp |
| 左/右内边距 | 11 / 15dp | 11 / 15dp | 16 / 16dp |
| 头像-文字间距 | 16dp | 16dp | 8dp |
| 标题 | 17sp SemiBold | **17sp Medium / Bold（未读）** | titleMedium |
| 预览 | 16sp，2 行 | **16sp，1 行** | bodyMedium，1 行 |
| 时间戳 | 12sp | 12sp | bodySmall 12sp |
| 未读徽标 | 13sp Bold 胶囊 | 13sp Bold 胶囊 | Badge |
| 分隔线缩进 | 83dp | 83dp | 无显式分隔线 |

## 状态

- 普通：Surface 背景、标题 Medium。
- 未读：标题 Bold + 主色徽标；时间戳变主色。
- 置顶：`secondaryContainer` 38% 背景 + 14dp 图钉。
- 静音：14dp 静音图标 + **10dp 灰色圆点**（不再显示具体未读数）。
- 草稿：草稿优先于普通预览，前缀与正文使用主题主色，并带编辑图标。

## 分组标题

`buildChatListSections` 将列表分为：置顶 / 今天 / 昨天 / 本周 / 更早。`LazyColumn.stickyHeader` 使用
`GlassSurface`（现有 Liquid Glass 组件；无 backdrop 时回退 `surfaceContainerLow`），标题条 32dp，
上下留白 8/4dp。

## 动效

- 按下反馈：`graphicsLayer` 直接读 `collectIsPressedAsState`，删除逐 item `animate*AsState`。
- 删除：继续使用现有 `SwipeableChatItem` / SwipeToDismiss。
- 入场/滚动：保留 `Modifier.animateItem` placement，不新增逐 item 动画。

## 空态 / 骨架

- 首屏加载：现有 `ShimmerChatRow` 骨架，不再转圈。
- 空态：空列表给「添加联系人 / 去发现 / 扫一扫」可点入口（`EmptyChatState.onExplore`）。

## 测试

- `ChatListRowVisualStateTest`：未读加粗、置顶背景与选中优先级、静音灰点无计数、草稿主题色、分隔线 83dp、五组标题条件。
- `ChatListItemParityGeometryTest`：行高 70dp、头像 56dp、标题左 83dp、图钉 14dp、字号口径。
- `rg` 硬编码 dp：chatlist **14 → 14**（新增 0）；`ChatListComponents.kt` 行数 249 → 239（棘轮收紧）。

## 截图

- 改前：`before/01-normal.png`、`02-unread.png`、`03-pinned.png`、`04-muted-draft.png`
- 改后：`after/01-normal.png`、`02-unread.png`、`03-pinned.png`、`04-muted-draft.png`

设备阻塞：物理机 `68d27120` 在 MIUI 上 `INSTALL_FAILED_USER_RESTRICTED`（应用被系统移除后无法重装）；
模拟器 `emulator-5558` 安装后 ANR（`Maodouchat isn't responding`）。以上 8 张为 Robolectric NATIVE
真实 Compose 绘制，未声称设备侧已验证。
