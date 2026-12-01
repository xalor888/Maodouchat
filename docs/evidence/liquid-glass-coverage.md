# Liquid Glass 覆盖审计：四大主屏 + 聊天详情 + 设置

审计基线：`origin/main` = `c05f7197f3270a613dd8ecf9cad4a225645cd177`
（2026-12-01，worktree `liquid-glass-chrome`，分支 `feat/liquid-glass-chrome`）。

## 结论：无需代码改动

本任务范围内的浮层 chrome **已经全部处于正确的绘制分支**：

- 能拿到真实采样层、并且位于采样层外的 chrome（手机 dock、折叠顶栏、设置顶栏、
  聊天详情顶栏、长按快捷菜单、发现页搜索框）走的是真实 Kyant `drawBackdrop`
  玻璃（`glassSurface` / `liquidGlass` / 组件内 `drawBackdrop`）；
- 面本身就在 `Modifier.layerBackdrop(...)` 采样层里的 chrome（会话/通讯录/发现页
  内部的顶栏、SearchBar、批量条、聊天详情正文里的搜索条/多选条/横幅/回底 FAB）
  一律由 `LocalBackdropLayerScope` 标记并退化成**同 tint 的纯色表面**——这是
  规格第 3 条要求的降级，不是漏补；
- Dialog、DropdownMenu、ModalBottomSheet 是独立 Popup/Window 面，没有页面
  backdrop 可用，保留 M3 surface 是正确选择。

因此本轮 **0 个生产代码改动**：共 3 个交付项——1 份本证据文档 + `BackdropScopeTest`
从 3 例扩到 5 例（补 fallback 颜色与非 null backdrop 两条断言）。刻意不做“把纯色
改成玻璃”的表面动作：层内对同一 backdrop 再 `drawBackdrop` 会复现 #2294 引入的
自引用递归（`RenderNode::prepareTreeImpl` 512 帧后冷启动 SIGSEGV），把层内项
改成玻璃是明确的功能回归。

## 1. 采样层拓扑

| 区域 | 采样层创建点 | 录进层的内容 | 层内标记 | 层外可用 chrome |
|---|---|---|---|---|
| 主壳（手机） | `ui/navigation/MainContainerRoute.kt:202` `rememberLayerBackdrop()`；`:208` 提供 `LocalLiquidGlassBackdrop` | `:251` `Modifier.layerBackdrop(liquidBackdrop)` 包住整个 `MainTabPager` | `ui/navigation/MainTabPager.kt:84` `LocalBackdropLayerScope provides true`（每页一个） | `:289-310` 悬浮 dock（`BottomNavBar` → `LiquidBottomTabs`）；`:271-287` 长按快捷菜单 `TabQuickMenuOverlay` |
| 主壳（宽屏） | 同上 | `:337-339` `MainTabPager` 自己带 `layerBackdrop(liquidBackdrop)` | 同上（`MainTabPager.kt:84`） | `AdaptiveShell` 的左侧 `NavigationRailBar`（普通 M3 rail，见决策 5） |
| 聊天详情 | `ui/screen/chatdetail/ChatDetailContentPane.kt:100` `rememberChatDetailLiquidBackdrop()`；`:101` 提供 | `:156` 正文 `Box` 上的 `layerBackdrop(chatLiquidBackdrop)` | 该 `Box` 内所有内容（横幅、搜索、多选、时间线、回底 FAB） | Scaffold `topBar` 的 `FloatingGlassTopBar`（`:132` 调用点；实现在 `ui/component/FloatingGlassTopBar.kt:97-110`） |
| 设置 | `ui/theme/GlassPrimitives.kt:435` `rememberLayerBackdrop`（`GlassScaffold`） | `:458` 只录 `content(contentPadding)` | 未显式标记（内容里没有可采样的 chrome，见决策 4） | `:468-469` 之后的 `topBar` / `bottomBar` / FAB / snackbar（`SettingsScreen.kt:118-131`） |
| 独立窗面 | 不参与 | Dialog / DropdownMenu / ModalBottomSheet 各自独立 `Window` | — | 保留 M3 surface |

关键不变式：`ui/theme/BackdropScope.kt:39` 读 `LocalBackdropLayerScope`；
`glassSurface` 在 `backdrop == null || insideLayer` 时只做 `clip(shape).background(fallbackTint)`，
只有层外且有 backdrop 才 `drawBackdrop`。层内视觉与层外玻璃的 tint 完全一致，
差别只有模糊。

## 2. 五区域浮层 chrome 盘点（改前 = 改后）

图例：**Glass** = 真实 backdrop 采样；**Tint** = 同 tint 纯色（层内/无 backdrop 的
规格降级）；**M3** = 独立 Popup/Window 面的 Material 3 surface。

### 2.1 会话列表

| 文件:行号 | 组件 | 当前实现 | 是否在采样层内 | 有 `glassSurface` / `drawBackdrop`？ | 决策 |
|---|---|---|---|---|---|
| `chatlist/ChatListScaffoldChrome.kt:137-141` | 折叠大标题顶栏 `CollapsingGlassLargeTopBar` | Glass（滚动后 `glassSurface`，静止时透明底） | 是（pager 页内） | 有，`ui/component/FloatingGlassTopBar.kt:198`；层内自动降级 | Tint：保持现状，不嵌套采样 |
| `chatlist/ChatListScaffoldChrome.kt:78-120` | 多选态 `TopAppBar` | M3 `surfaceContainerHigh` | 是 | 无 | Tint：按设计保持清晰选择栏（注释见 `:51-53`） |
| `chatlist/ChatListContent.kt:153-170` | SearchBar | `useGlass=false`，纯 `surfaceContainerHigh` | 是 | 有（`SearchBar.kt:101`），但 `useGlass=false` 使 `backdrop=null` | Tint：列表内搜索不抢视觉层级，保持现状 |
| `chatlist/ChatListBatchBar.kt:84,103-117,129-135` | 批量操作条 | 有 backdrop 时 `glassSurface`；否则 Surface | 是 | 有，`:111`；层内自动降级 | Tint：层内不可能真采样，保留现有玻璃代码供层外复用 |
| `chatlist/MainNavQuickMenu.kt:105,128-147` | dock 长按快捷菜单 `TabQuickMenuOverlay` | Glass（`glassSurface` + 半透明 Surface） | **否**（在 `MainContainerRoute.kt:271-287` 的 pager 层外） | 有，`:130` | **Glass：正确，不改** |
| `chatlist/ChatListFab.kt:48-103` | 新建 FAB / 下拉菜单 | 玻璃模式下**不创建** FAB，入口在顶栏 `+`；`DropdownMenu` 为 M3 | 宽屏在层外 / 页内在层内 | FAB 无；菜单 M3 | 无独立 FAB：设计如此（`:48` `if (!liquidGlass ...)`） |
| `explore/ExploreFeedHeader.kt:52-63` | sticky 搜索/筛选头 | Glass（`glassSurface`） | 是（发现页在 pager 内） | 有，层内降级为 Tint | Tint：保持现状 |
| `chatlist/ChatListScreen.kt:165,218-221` | SnackbarHost / `MaodouToastHost` | M3 snackbar / 反色 toast | 是 | 无 | Tint：瞬时反馈用反色面，不玻璃化是正确的可读性选择 |
| `chatlist/ChatListContent.kt:124-144` | 实时连接横幅 | `secondaryContainer` 纯色条 | 是 | 无 | Tint：状态提示需要实底保证对比度 |
| `chatlist/ChatListAnnouncementBanner.kt:37` | 高优先级公告 | `MaodouDialog`（独立 Window） | 否 | 无 | M3：不可跳过的确认弹窗，实底更稳 |
| `chatlist/ChatListScreenDialogs.kt:67` | 会话长按菜单 | `DropdownMenu` | 否 | 无 | M3：Popup 独立面 |

### 2.2 通讯录

| 文件:行号 | 组件 | 当前实现 | 是否在采样层内 | 有 `glassSurface` / `drawBackdrop`？ | 决策 |
|---|---|---|---|---|---|
| `contacts/ContactsListScreen.kt:198-214` | 折叠大标题顶栏 | Glass（滚动后采样） | 是 | 有（复用 `FloatingGlassTopBar.kt:198`），层内降级 | Tint：保持现状 |
| `contacts/ContactsListScreen.kt:218-224` | SearchBar | 默认 `useGlass=false` → 纯 `surfaceContainerHigh` | 是 | 代码路径有，参数关闭 | Tint：保持现状 |
| `contacts/ContactsAlphabetScroller.kt:92-99` | 字母索引条 | `surfaceContainerLow` + 0.92 alpha 实底 | 是 | 无 | Tint：窄条上文字密度高，实底保证可读 |
| `contacts/ContactsAlphabetScroller.kt:106-120` | 字母气泡 | `primary` 实心圆 | 是 | 无 | Tint：同 tint 不需要采样 |
| `contacts/ContactsMainContent.kt:278-289` | 联系人行卡片 | `surfaceContainerLow` Surface | 是 | 无 | Tint：这是列表内容面，不是浮层 chrome |
| `contacts/ContactsDialogs.kt:50` 等 | 新建/邀请等 Dialog | `MaodouDialog` | 否 | 无 | M3：独立 Window |

通讯录页没有独立 FAB：新建入口在顶栏 action（`:204-212`）；批量和快捷菜单
复用主壳 dock/快捷菜单，不另建。

### 2.3 发现

| 文件:行号 | 组件 | 当前实现 | 是否在采样层内 | 有 `glassSurface` / `drawBackdrop`？ | 决策 |
|---|---|---|---|---|---|
| `explore/ExploreFeedScreen.kt:181-196` | 折叠大标题顶栏 | Glass（滚动后采样） | 是 | 有（`FloatingGlassTopBar.kt:198`），层内降级 | Tint：保持现状 |
| `explore/ExploreFeedHeader.kt:52-63` | sticky header 底板（搜索 + 筛选） | Glass（`glassSurface`，`fallbackTint` 0.96） | 是 | 有，`:54`；层内自动降级 | Tint：保持现状；层外若复用仍可采样 |
| `explore/ExploreFeedHeader.kt:72-79` | SearchBar | `useGlass=true` | 是 | 有（`SearchBar.kt:101`），层内降级 | Tint：层内降级符合规格 |
| `explore/ExploreFeedScreen.kt:202-212` | 回顶 `SmallFloatingActionButton` | `primaryContainer` 实心 | 是 | 无 | Tint：小型动作按钮实底足够，采样成本不划算 |
| `explore/ExploreFeedScreen.kt:198-200` | `MaodouToastHost` | 反色 toast | 是 | 无 | Tint：瞬时反馈 |
| `explore/ExploreCommentsDialog.kt:118-121` | 评论 `ModalBottomSheet` | M3 `surface` | 否 | 无 | M3：独立 Window，页面 backdrop 不可用 |
| `explore/ExplorePostCards.kt:164` | 帖子操作 `DropdownMenu` | M3 | 否 | 无 | M3 |
| `explore/ExploreFeedDialogs.kt:74,84` | 举报/确认 Dialog | `MaodouDialog` | 否 | 无 | M3 |

### 2.4 聊天详情

| 文件:行号 | 组件 | 当前实现 | 是否在采样层内 | 有 `glassSurface` / `drawBackdrop`？ | 决策 |
|---|---|---|---|---|---|
| `chatdetail/ChatDetailTopBar.kt:76-77` → `FloatingGlassTopBar.kt:97-110` | 三块悬浮顶栏（返回/标题/操作） | Glass（组件内直接 `drawBackdrop`） | **否**（Scaffold `topBar`，层外） | 有，`:102` | **Glass：正确，不改**（公共 API 冻结） |
| `chatdetail/ChatSearchBar.kt:80-82` | 会话内搜索条 | `surface` 实底 | 是 | 无 | Tint：层内实底，避免文字被壁纸吃掉 |
| `chatdetail/ChatSelectionToolbar.kt:44-48` | 多选工具条 | `surfaceVariant` 0.55 alpha | 是 | 无 | Tint：层内 |
| `chatdetail/ChatDetailPinnedBanner.kt:58` / `ChatDetailAnnouncementBanners.kt:54` / `ChatDetailPrivacyBanners.kt:93` | 置顶/群公告/消失消息横幅 | `primary` 7-10% tint 的实底条 | 是 | 无 | Tint：信息条不是浮层 chrome，保持轻量 |
| `chatdetail/ChatDetailTimelineSection.kt:148-164` | 回底 FAB | `surface` 实心 + elevation | 是 | 无 | Tint：层内采样会自引用，实底是规格要求的降级 |
| `chatdetail/ChatDetailComposer.kt:178-188` | 输入栏 | **故意不透明** `surface`（注释在 `:180-182`） | 是 | 无 | Tint：注释明确“对同一层 drawBackdrop 会 SIGSEGV”，保持不透明 |
| `chatdetail/ChatDetailSnackbarHost.kt:13-19` | SnackbarHost | M3 snackbar | 是 | 无 | Tint：瞬时反馈 |
| `chatdetail/ChatDetailMessageActionsSheet.kt:67` | 消息操作 `ModalBottomSheet` | M3 默认 surface | 否 | 无 | M3 |
| `chatdetail/ChatDetailReadReceiptsSheet.kt:97` | 已读详情 sheet | M3 默认 surface | 否 | 无 | M3 |
| `chatdetail/ChatDetailScheduleComponents.kt:163` | 定时消息列表 sheet | M3 默认 surface | 否 | 无 | M3 |
| `chatdetail/ChatDetailContactCards.kt:90` | 联系人卡片 sheet | M3 默认 surface | 否 | 无 | M3 |
| `chatdetail/ChatDetailAiEntryMenu.kt:61` / `ChatDetailTopBar.kt:205` | 溢出/AI 菜单 | `DropdownMenu` | 否 | 无 | M3 |
| 全部 `MaodouDialog(...)`（`ChatDetailDialogs.kt:28` 等） | 确认/输入 Dialog | `AlertDialog` 统一容器（`ui/component/mochi/MaodouMochiFeedback.kt:103-116`） | 否 | 无 | M3：独立 Window |

### 2.5 设置

| 文件:行号 | 组件 | 当前实现 | 是否在采样层内 | 有 `glassSurface` / `drawBackdrop`？ | 决策 |
|---|---|---|---|---|---|
| `settings/SettingsScreen.kt:118-125` → `GlassPrimitives.kt:221,273-283` | 折叠 `GlassTopBar` | Glass（滚动后 `liquidGlass`；静止透明底） | **否**（`GlassScaffold` 的 `topBar` 槽在内容层外） | 有，`GlassPrimitives.kt:276` | **Glass：正确，不改** |
| `settings/SettingsScreen.kt:126-130` | Snackbar | M3 snackbar，位于层外槽 | 否 | 无 | Tint：内容外槽但保留 M3，见决策 2 |
| `settings/SettingsScreen.kt:149` 起的 ProfileCard / 设置行 | 主列表卡片 | `surfaceContainer*` Surface | 是（`content` 被录层） | 无 | Tint：内容面不是 chrome |
| `settings/ThemeColorPickerDialog.kt:76-80` | 取色 `ModalBottomSheet` | M3 `surfaceContainerLow` | 否 | 无 | M3 |
| `settings/SettingsThemeRows.kt:258`、`SettingsPasswordDialogs.kt:52` 等 | 设置 Dialog | `MaodouDialog` | 否 | 无 | M3 |
| `settings/SettingsTotpDialog.kt:74` | TOTP `AlertDialog` | M3 | 否 | 无 | M3 |
| 二级设置页 `SettingsGeneral.kt:103`、`SettingsNotification.kt:101`、`SettingsAccountSecurityScreen.kt:86`、`SettingsServer.kt:89`、`SettingsAiPrivacy.kt:107`、`SettingsModeration.kt:68`、`SettingsReports.kt:70`、`SettingsBlockedUsersScreen.kt:80`、`AboutScreen.kt:102`、`ThemeEditorScreen.kt:121`、`ThemeWorkbenchScreen.kt:88` | `GlassScaffold` + `GlassTopBar` | Glass 顶栏，内容录层 | topBar 层外，内容层内 | 有 | **Glass：正确，不改** |

设置域还有两个非 Tab 的普通 `Scaffold` 页（`WatermarkForensicScreen.kt:136`、
`DeveloperBotsScreen.kt:103`）。它们不是“设置主 Tab 的浮在内容上的 chrome”，
而是独立工具页；本轮范围不扩展过去（见决策 3）。

## 3. `glassSurface` 调用点（全仓 7 处，定义除外）

| # | 文件:行号 | 用途 | 是否在采样层内 |
|---|---|---|---|
| 1 | `ui/component/SearchBar.kt:101` | 通用搜索框（`useGlass` 时） | 调用方决定；发现页层内、其他多关闭 |
| 2 | `ui/component/CapsuleTabBar.kt:70` | 胶囊 Tab 条 | 视调用方；本轮五屏未用 |
| 3 | `ui/component/FloatingGlassTopBar.kt:198` | `CollapsingGlassLargeTopBar` 滚动玻璃 | 会话/通讯录/发现在 pager 内（自动降级） |
| 4 | `ui/screen/chatlist/ChatListBatchBar.kt:111` | 批量操作条 | 是（自动降级） |
| 5 | `ui/screen/chatlist/MainNavQuickMenu.kt:130` | dock 长按快捷菜单 | **否（真实玻璃）** |
| 6 | `ui/screen/explore/ExploreFeedHeader.kt:54` | 发现页 sticky header | 是（自动降级） |
| 7 | `ui/screen/chatdetail/ChatDetailGlassBars.kt:76` | 聊天浮层 helper（`.liquidGlass`，同样走层外/层内分支） | 调用方决定；输入栏已刻意不用 |

另有组件内直接 `drawBackdrop`：`ui/component/FloatingGlassTopBar.kt:102`（聊天详情
顶栏三块）与 `ui/theme/liquidglass/LiquidNavigation.kt:158,230,273`（dock 胶囊/
滑块，各自有独立 `tabsBackdrop` 采样源）。这些都在采样层外，保持现状。

## 4. 为什么这些项不改

1. **层内不能有第二层 blur。** `layerBackdrop` 在绘制时把子树录进 `GraphicsLayer`，
   层内再对同一层 `drawBackdrop` 会自引用递归；`BackdropScope.kt:19-25` 与
   `BackdropScopeTest` 已把这条不变式钉死。规格第 3 条明确要求“层内纯 tint、
   不再请求 blur”。
2. **层内玻璃代码已经在了。** 批量条、发现 sticky header、通用 SearchBar、
   折叠顶栏都保留 `glassSurface` 分支与一致 tint；层内分支只是不采样。把
   `glassSurface` 删掉换成手写 `background` 反而会让未来层外复用丢玻璃。
3. **真正浮在采样层之上的 chrome 已经玻璃。** 手机 dock、宽屏 rail 之外的
   长按菜单、聊天详情顶栏、设置顶栏都有真实采样；没有“明显该玻璃却纯色”的漏项。
4. **独立 Popup 面没有页面 backdrop。** Dialog/DropdownMenu/ModalBottomSheet
   是独立 `Window`；强行传页面 backdrop 既坐标不成立，也会破坏 scrim 与
   dismiss 语义，保留 M3 surface 是正确实现。
5. **不为了“看起来改了”而扩面。** 输入栏、回底 FAB、批量条已由历史修复
   （#2302 / #2369）明确固定在层内纯 tint；重开这些点等于复发已修 bug。

## 5. 性能与降级说明

- 采样层数量：主壳 1 个（`liquidBackdrop`）+ 聊天详情 1 个（`chatLiquidBackdrop`）
  + 设置 1 个（`GlassScaffold` 的 `contentBackdrop`）+ dock 内部的 `tabsBackdrop`
  + 聊天顶栏复用同一 `chatLiquidBackdrop`。没有任何页面为单个控件新建采样层。
- 层外采样次数与玻璃控件数同阶（dock 胶囊、聊天顶栏 3 块、设置顶栏 1 块、
  长按菜单 1 块），都在静态位置，不随列表滚动逐帧新增。
- 层内一律 `clip + background(fallbackTint)`，不触发 `RenderEffect` / RuntimeShader；
  低端机与不支持 RenderEffect 的设备天然走同一条纯色路径。
- `glassSurface` 的 fallback tint 与玻璃 tint 一致（`SearchBar`、批量条、
  发现 header 都显式传 `fallbackTint`），降级不闪色。
- 本轮 0 个生产代码改动，因此不引入新的 dp 字面量、不改变任何棘轮值。

## 6. 验证

全部在 worktree `/Users/xalor/orca/workspaces/Maodouchat/liquid-glass-chrome`、
JDK 21、`--offline`、`--max-workers=2`、Kotlin daemon `-Xmx2048m` 下执行。

| 项 | 命令 | 结果 |
|---|---|---|
| 四件套 | `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:lintDebug` | **BUILD SUCCESSFUL**（7m22s，93 tasks：4 executed / 89 up-to-date；含最终测试改动）；lint 21 warnings，无 error；baseline 中 25 条已消失（baseline 未改） |
| 架构专项 | `:app:testDebugUnitTest --tests '*ClientArchitectureTest'` | **BUILD SUCCESSFUL**（5s，54 tasks up-to-date） |
| 行数棘轮 | `python3 /tmp/md/check_caps.py .` | `entries=54 mismatches=0` |
| 字符串 parity | `scripts/check-string-parity.py` | `zh=2681 en=2681 only_zh=0 only_en=0`（基线实跑） |
| 玻璃回归 | `ui/theme/BackdropScopeTest`（5 例，Robolectric + NATIVE graphics） | 随 `testDebugUnitTest` 全绿：层外/层内均可渲染；null backdrop 绘制 fallback；`emptyBackdrop()` 非 null 分支不崩 |

未跑 `connectedAndroidTest`（按任务约束），未执行 `gradlew --stop`。

## 7. 决策记录

1. **本轮按 docs-only 交付。** 审计没有发现“位于采样层外、本可采样、却仍是纯色”
   的浮层 chrome；强行改代码只会制造回归，因此用证据文档固化现状与理由。
2. **Snackbar/Toast 不玻璃化。** 它们在采样层外槽位也保持 M3 反色面：瞬时反馈
   需要最高对比度，玻璃模糊会削弱可读性；且不属于本规格列出的“明显该玻璃”项。
3. **设置域工具页不扩展。** `WatermarkForensicScreen` / `DeveloperBotsScreen` 是
   独立工具页，不是设置主 Tab 的浮层 chrome；本轮不把它们纳入 `GlassScaffold`
   改造，避免超范围。
4. **设置内容不标 `LocalBackdropLayerScope`。** `GlassScaffold` 的 `content`
   里没有会采样 backdrop 的 chrome（主列表是内容面、卡片是 Surface）；显式标记
   会把未来内容里的合法玻璃一起降级，属于负优化。
5. **宽屏 `NavigationRailBar` 保持 M3 实底。** 它不在 `layerBackdrop` 子树内，
   但 rail 是结构导航而非浮层 chrome；玻璃化需要新建第二条采样源，收益低、
   性能成本高，且不属于规格列出的九类浮层。
6. **`chatFloatingGlassSurface` 保留不用。** 聊天正文所有浮层都在层内，helper
   当前无调用点；删除它是无关清理，保留可为层外未来复用，本轮不动。
7. **扩展既有测试，不新建文件。** 规格要求“至少一个断言关键 chrome 在
   backdrop 为 null 时走 fallback、非 null 时不崩”；既有 `BackdropScopeTest`
   已覆盖层内/层外渲染，但只断言“可见”，没有断言 fallback 颜色确实被绘制。
   本轮在同一个类里补 `nullBackdropDrawsFallbackTint` 像素断言与
   `nonNullBackdropStillRenders`（`emptyBackdrop()`）用例，共 5 例。
