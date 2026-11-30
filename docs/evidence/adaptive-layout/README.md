# 平板 / 横屏自适应设备证据（#2329 合并后复核）

被测 commit：`origin/main` = **`101073635`**（= #2329 合并后的 main，含 #2334 / #2336 / #2337）。
被测 APK：由该 commit 本地 `./gradlew --offline :app:assembleDebug` 构建后安装。

| 项 | 值 |
|----|----|
| 设备 | Android 模拟器 `emulator-5554`（AVD `test`），手势导航，系统语言 en-US |
| 物理屏 | 1080×2424 @ 420dpi（411×924dp） |
| 采集窗口 | 20:30–21:35（`/tmp/md/emu_lock.sh` 心跳锁，21:20 已 release） |
| 账号 | `adaptive@media.test`（采集窗口内共享开发服务端被其他 worker 重启过，旧测试账号失效，故现场注册本账号；因此会话列表多为「No chats yet」空态，属环境所致，与布局无关） |
| 采集手法 | `wm size` / `wm density` 模拟各档位 + `cmd uimode night` 切深浅；每张截图前做 **a11y 树校验 + 像素校验**（剔除启动页 splash 与空白帧），避免把启动页误当证据 |

## 1. 宽度分级对照表

| 档位 | dp 宽度 | 设备模拟（截图分辨率 → dp） | 导航形态 | 内容形态 | 证据 |
|------|---------|------------------------------|----------|----------|------|
| **Compact** | < 600 | 1080×2424 @420 → 411×924dp | 底部 `FloatingBottomTabs`（含角标 / 长按快捷菜单） | 单栏 | `01` `02` |
| **Medium** | 600–839 | 1200×1920 @320 → 600×960dp | 左侧 `NavigationRail`，**仅图标**（紧凑形态） | 单栏（不做双栏） | `03` `04` |
| **Expanded** | ≥ 840 | 2560×1600 @320 → 1280×800dp<br>1800×2560 @320 → 900×1280dp | 左侧 `NavigationRail`，**图标 + 文字标签** | **双栏**：左 = Tab 内容，右 = 会话详情 | `05` `06` `10` |
| 手机横屏（降级 Compact） | 宽度 ≥840 但**高度 < 480dp** → 降级 | 2424×1080 @420 → 924×411dp | 底部 `FloatingBottomTabs` | 单栏（**不启用双栏**） | `11` |

分级由 `ui/layout/WindowWidthClass.kt` 的纯函数分类器实现，边界单测覆盖 599 / 600 / 839 / 840
（`WindowWidthClassTest`），未引入 `material3-window-size-class` 依赖。

## 2. 接线前后对照（#2329 之前 → 之后）

| 维度 | 合并前 main | 合并后 main |
|------|-------------|-------------|
| 四个主 Tab（会话 / 通讯录 / 发现 / 设置）导航 | 全部是手机底栏，宽屏被拉宽成「糊版式」 | Compact 底栏 / Medium 紧凑 rail / Expanded 带标签 rail，四档全部接线 |
| 平板会话详情 | 只有聊天详情这一条路有双栏（`AdaptiveLayout` + `ChatDetailListPaneRoute`） | 主容器统一双栏：`AdaptiveShell` + `TwoPaneDetailHost`，右栏无选中会话时显示空态占位 |
| 宽屏实现套数 | 两套并存（主容器一套、聊天详情一套） | 合并为一套，`ChatDetailListPaneRoute` 并入主容器 |
| 分隔条比例 | `listPaneFraction` 被冻结，拖拽时用分隔条自身 4dp 宽度当分母 → 拖 1px 就顶到边界 | 比例实时更新，分隔条数学抽成纯函数 `fractionAfterDrag()`（抽纯函数 + 单测） |
| 宽度分级切换 | — | 不重建 NavHost：`detailNavController` / `rememberPagerState` / `saveableStateHolder` 均在稳定位置，旋转屏幕不丢聊天位置 |

## 3. 截图与行为结论

| 文件 | 场景 | 行为结论 |
|------|------|----------|
| `01-chats-light-compact.png` | Compact · 浅色 | 手机形态保持底部 dock + 单栏，会话列表正常（一条 `mochiB` 会话），未被平板布局影响 ✅ |
| `02-chats-dark-compact.png` | Compact · 深色 | 深色下 dock 胶囊与角标对比度正常，单栏不变 ✅ |
| `03-chats-light-medium.png` | Medium · 浅色 | 底部 dock 已换成**左侧紧凑 rail（仅图标）**，内容仍是单栏，未误进双栏 ✅ |
| `04-chats-dark-medium.png` | Medium · 深色 | 深色下紧凑 rail 正常；顶部「Real-time connection unavailable」横幅来自采集窗口内服务端被重启，与布局无关 ⚠️（环境） |
| `05-chats-light-expanded.png` | Expanded · 浅色 | **带文字标签的 rail + 双栏**；右栏为空态占位「No conversation selected / Select a conversation to start chatting」✅ |
| `06-chats-dark-expanded.png` | Expanded · 深色 | 深色下带标签 rail + 双栏空态同样正确 ✅ |
| `07-chats-expanded-chat-detail.png` | Expanded · 点开会话 | 左栏列表、右侧嵌套 NavHost 渲染会话详情，两栏并存 ✅ |
| `08-chats-expanded-divider-dragged.png` | Expanded · 拖分隔条 | 拖动后**左栏确实变宽**（比例实时更新），右栏内容随之收窄——验证分隔条比例修复生效 ✅ |
| `09-chats-expanded-contacts.png` | Expanded · rail 切通讯录 | 通过 rail 切到通讯录页，四个主 Tab 全部接线到宽屏左栏 ✅ |
| `10-tablet-portrait-expanded.png` | Expanded · 平板竖屏 900dp | 竖屏平板同样带标签 rail + 双栏（900dp ≥ 840 档）✅ |
| `11-phone-landscape-compact.png` | 手机横屏 924×411dp | 宽度虽 >840，但高度 <480dp → **降级 Compact**：仍是单栏 + 底部 dock，**没有误启双栏** ✅ |
| `12-phone-landscape-chat-detail-no-ime.png` | 手机横屏 · 会话详情（无键盘） | 横屏会话详情顶栏 / 横幅 / 消息区 / 输入栏全部正常，输入栏贴底且在系统手势条之上 ✅ |
| `13-phone-landscape-ime-composer-hidden-defect.png` | 手机横屏 · 键盘弹出 | **缺陷证据**：键盘弹出后输入栏（Message 输入框 + 附件/表情/按住说话）**完全不可见**，只剩顶栏与横幅 ⚠️（见第 4 节） |
| `14-phone-portrait-ime-composer-visible.png` | 手机竖屏 · 键盘弹出 | 对照组：竖屏下输入栏正常位于键盘上方，说明横屏问题与 IME inset 计算相关 ✅ |

## 4. 实测发现的缺陷

### 缺陷 A（新增 · **跨边界 · 本 PR 未修**）：手机横屏 + 键盘弹出时，输入栏被键盘完全遮住

**复现**：手机横屏（2424×1080 @420 → 924×411dp）→ 会话列表点开会话 → 点输入框唤起键盘。

**现象**：键盘弹出后，输入栏整块消失（只剩会话顶栏与安全横幅）。此时**无法在横屏下打字**。
竖屏同样操作则完全正常（`14`），所以是横屏专属问题。

**证据**：`13`（横屏+键盘，输入栏消失） vs `12`（横屏无键盘，输入栏正常） vs `14`（竖屏+键盘，输入栏正常）。

**根因（实测推演）**：

1. `ChatDetailContentPane.kt:127` 的根 Column 是 `Modifier.fillMaxSize().padding(paddingValues).imePadding()`，
   整个聊天详情（含输入栏）整体被 IME inset 压缩。
2. 横屏下高度预算不够：屏幕 1080px − 状态栏 137px − 顶栏 163px − 键盘 662px ≈ **仅剩 118px**。
   实测 a11y 树印证了这一点——顶部安全横幅被压到只剩 8px 高，`weight(1f)` 的消息区被压到 0dp，
   而输入栏的布局矩形落在 334–460px，**下沿 460px 已越过 Column 底边 418px（即键盘窗口上沿）**。
3. 输入栏整棵子树（输入框、附件、表情、按住说话）位于 `layerBackdrop` 采样层内部
   （见 `ChatDetailComposer.kt:173` 起的注释），该玻璃层在高度被压到极限时没有拿到有效绘制区域，
   于是整块输入栏**未被绘制**（不是被键盘简单盖住——键盘上沿 420px 以上仍能看到壁纸与横幅，却没有输入栏像素）。
4. 竖屏高度充裕（可用高度 900+dp），玻璃层拿到正常绘制区域，所以看不出问题。

**是否本次 PR 引入**：**否**。#2329 之前 main 的 `MainContainerRoute` 对聊天点击无条件走
`navController.navigate(Routes.chatDetail(chatId))`（同一顶层路由、同一 `ChatDetailContentPane`），
手机横屏走的也是这条路径，因此这是 main 上的**既有缺陷**，不是自适应改造带来的回归。

**建议修法**（属聊天详情簇，本簇边界外，未实施）：把 IME inset 从「压缩整个聊天详情」改成
「只顶起输入区、消息列表用 `imeNestedScroll()` 滚到键盘后面」（Telegram 行为），即
`ChatDetailContentPane` 里外层去掉 `imePadding()`，给输入区单独套一层 `imePadding()`，
同时给 `ChatTimelinePane` 加 `imeNestedScroll()` 保证最后一条消息能滚到键盘上方；
并在横屏下压缩顶栏高度（当前横屏顶栏 ~62dp）。**请协调者派单给聊天详情簇，本 PR 不越界修改。**

### 缺陷 B（已知 · 归 W22 · 本 PR 未修）

| 位置 | 现象 |
|------|------|
| `ui/screen/chatlist/ChatListContent.kt:310` | 宽屏模式多出 128dp 底部留白 |
| `ui/screen/chatlist/ChatListFab.kt:47` | 宽屏下 FAB 距底 64dp 悬浮 |

根因线索：Compact 档给底部 dock 留位，宽屏换成 rail 后没有归零。两处均在 W22 的
`ui/screen/chatlist/**` 边界内，**由 W22 搭车修，本 PR 不碰**。

## 5. 已知限制

1. 采集窗口内共享开发服务端被其他 worker 重启过：旧测试账号失效（`401`）、期间出现一次
   「Real-time connection unavailable」横幅与一次系统 ANR 弹窗。会话列表内容因此在
   「No chats yet」空态与「一条 mochiB 会话」之间浮动，**不影响任何布局结论**（布局证据取自
   rail 形态、双栏结构、空态占位、分隔条拖拽与横屏降级）。
2. 采集期间设备与其他 worker 共用、负载偏高，冷启动后系统 splash 会**盖在已渲染的应用窗口之上**
   约 10–15s（a11y 树已经能看到聊天列表，但屏幕上还是 logo）。因此每张截图都做了
   「a11y 树含 Chats/Contacts/Settings」+「像素非 splash + 非空白（ink 比例 > 1.2%）」双校验。
3. 深浅色 × 三档共 6 张主证据，另附 Expanded 竖屏、横屏会话详情、IME 对照等 8 张。

## 6. 复核命令与结果（被测 commit `101073635`）

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
./gradlew --offline :app:assembleDebug              # ✅
./gradlew --offline :app:testDebugUnitTest          # ✅
./gradlew --offline :app:compileDebugAndroidTestKotlin  # ✅
./gradlew --offline :app:lintDebug                  # ✅
python3 /tmp/md/check_caps.py <worktree>            # ✅ entries=54 mismatches=0
scripts/check-string-parity.py                      # ✅ zh=2676 en=2676
```

宽度分级相关单测：`WindowWidthClassTest`（599/600/839/840 + 手机横屏降级）、
`AdaptiveLayoutStateTest`、`AdaptiveShellLayoutTest`、`AdaptiveLayoutStructureTest`。
