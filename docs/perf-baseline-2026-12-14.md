# 动画/按压性能基线（2026-12-14）

本轮目标：量化「按起来一卡一卡」的动画路径，先测后改。所有数字都来自实际运行，
没有实测的项会标「未拿到」并写清原因。

> 范围说明：本分支 rebase 到 `5c8c2d576` 时发现 main 已合入渲染循环的底栏 tint、
> 搜索高亮、聊天详情滚动信号三项修复；本 PR **不重复改**这三处，只保留本轮新增的
> 骨架屏与输入中动画下沉，以及按压/重组回归门禁。下文把三项列为「main 已修，非本 PR 收益」。

## 1. 度量口径

### 1.1 JVM：重组次数（主证据）

`app/src/test/java/com/maodouchat/perf/RecompositionCounter.kt`（main 已合入，本分支直接复用）
直接读 Compose 的 `CompositionObserver`：

- `scopeEnters`：真正重新进入的 `RecomposeScope` 数；
- `invalidations`：被标脏的 scope 数（含被跳过、没重跑的）；
- `compositions`：开始的组合次数。

口径固定为 Robolectric `w411dp-h891dp-xxhdpi`、`mainClock.autoAdvance = false`、
手动推进 30 帧。这个指标不经过 GPU/RenderThread，可重复，不受宿主负载支配。

### 1.2 设备：`dumpsys gfxinfo`

按任务书要求在 `emulator-5558`（AVD `test`，**SwiftShader 软件 GL**）上量了会话列表滚动：
`gfxinfo reset` → 6 次 400~1000px 快滑 → `gfxinfo`。APK 分别是 `origin/main`（BASE）与本分支（FIX），
同一份 12 会话数据、同一台实例、交替安装。

**这台实例没有分辨力**：SwiftShader + 高宿主负载下，BASE/FIX 都是 ~100% janky
（见表 2），且 `GPU HISTOGRAM` 出现 4950ms 的哨兵桶。因此本轮的收益**不以 janky% 作为证据**，
下表只如实记录读数，避免把噪声写成收益。

真机 `68d27120`：已打开 MIUI「USB 安装」并成功安装 BASE APK，但登录过程中设备前台被
另一进程（`com.kuaiduizuoye.scan`）反复抢走，无法完成稳定的 A/B 交互序列；**真机 janky 数字
本轮未拿到**，不编造。

## 2. 基线表与优化后对比（本 PR 的改动）

场景全部是同口径 30 帧窗口，单位都是 `scopeEnters`。上限已写进对应回归测试，只允许变小。

| # | 场景 | 路径 | 改前 | 改后 | 方法 |
|---|---|---|---|---|---|
| 1 | 会话列表骨架 8 行（无限闪烁） | 列表加载/滚动 | **1624** | **0** | alpha 从组合体下沉到 `graphicsLayer` |
| 2 | 通讯录骨架 10 行（无限闪烁） | 列表加载/滚动 | **1450** | **0** | 同上 |
| 3 | 聊天页「对方正在输入」气泡 | 输入路径 | **145** | **0** | phase 只在 `graphicsLayer` 里读 |
| 4 | 聊天顶栏「正在输入」内联三点 | 输入路径 | **145** | **0** | 同上 |
| 5 | 会话行按住/松手弹簧 | 按压反馈 | 6 / 12 | **0**（pressed 那次除外） | 已有实现已是 layer-only，补回归门禁 |

原始探针输出（改前）：

```
PROBE shimmer8x30 scopeEnters=1624 invalidations=232 compositions=29
PROBE shimmerContacts10x30 scopeEnters=1450 invalidations=290 compositions=29
PROBE typingPresence30 scopeEnters=145 invalidations=29 compositions=29
PROBE inlineTyping30 scopeEnters=145 invalidations=29 compositions=29
```

对应回归测试：

- `ShimmerChatRowAnimationTest` / `ShimmerContactRowAnimationTest`
- `TypingPresenceAnimationTest` / `InlineTypingDotsAnimationTest`
- `ChatListPressAnimationTest`

每处实现都做过临时回退：回退后测试红在改前值（1624/1450/145/145），恢复后绿。

## 3. main 已修、本 PR 不重复的三项（仅记录发现过程）

rebase 前的旧基线上这三项仍存在，本分支先做了修复；rebase 到 `5c8c2d576` 时发现 main
已经合入同类修复，于是把这几个 commit 丢掉，避免重复。旧读数只作为本轮诊断记录：

| 场景 | 旧基线读数 | main 的处理 |
|---|---|---|
| 底栏切 tab（选中色弹簧） | 272（20 次组合） | 改成选中色瞬切 + 按压反馈（main 已合入） |
| 会话内搜索命中高亮 | 200（27 次组合） | scale/底色改 draw 阶段（main 已合入） |
| 聊天详情跨 3 行滚动 | 3（每跨一行一次） | `derivedStateOf` → `snapshotFlow`（main 已合入） |

因此这三项**不计入本 PR 的收益表**。

## 4. 设备帧统计（如实记录，不作为收益证据）

`emulator-5558`（SwiftShader），同一 12 会话列表，6 次快滑，3 轮交替：

| 轮次 | 构建 | Total frames | Janky | P50 | P90 | Slow UI thread |
|---|---|---|---|---|---|---|
| 1 | BASE | 60 | 96.67% | 125ms | 200ms | 36 |
| 2 | BASE | 52 | 100.00% | 150ms | 150ms | 31 |
| 3 | BASE | 48 | 100.00% | 150ms | 200ms | 29 |
| 1 | FIX（本分支） | 57 | 100.00% | 125ms | 200ms | 39 |
| 2 | FIX | 44 | 97.73% | 200ms | 200ms | 32 |
| 3 | FIX | 49 | 100.00% | 200ms | 200ms | 32 |

**结论：没有可分辨差异。** 软件 GL 下静态页就接近全红，janky/P50 都由渲染后端和宿主负载支配；
这几组数字不能用来声称「快了」或「慢了」。

尝试过用 instrumentation 场景（8 行骨架 + 输入中三点持续 60s）量同一动画本身：
在 `emulator-5558` 上 `gfxinfo` 读到 `Total frames rendered: 0`——Compose 测试规则会停掉
无限动画，场景不产生连续帧。因此动画路径的设备帧统计**本轮未拿到**。

## 5. 视觉回归

`docs/screenshots/perf-anim-2026-12-14/`：

- `chatlist-base.png`：BASE 会话列表；
- `chatlist-fix.png`：FIX 同一列表（12 会话、同一服务端数据）。

裁掉状态栏（y < 300）后逐像素比较：**0 / 2,293,920 像素差异 > 8/255，最大差 0**。
会话行、文件夹、搜索框、悬浮玻璃底栏均无视觉变化。

## 6. 本 PR 的 commit 与数字

| commit | 场景 | 改前 → 改后 |
|---|---|---|
| `test(perf): 复用重组计数器 + 会话行按压基线` | 度量工具 + 按压门禁 | 记录 6/12，窗口内 0 |
| `perf(chatlist): 骨架会话行闪烁下沉到 layer` | 8 行 × 30 帧 | 1624 → 0 |
| `perf(contacts): 骨架联系人行闪烁下沉到 layer` | 10 行 × 30 帧 | 1450 → 0 |
| `perf(chatdetail): 输入中气泡三点只改 layer` | 30 帧 | 145 → 0 |
| `perf(chatdetail): 顶栏输入中三点只改 layer` | 30 帧 | 145 → 0 |

## 7. 未做/未改（如实记录）

- `GlassTopBar` 仍在组合体里读 `collapseFraction`（`derivedStateOf`）。它影响设置页顶栏，
  但文件行数位于 `ClientArchitectureTest.frozenHotspotLineCaps` 监管内，改动需要拆文件并收紧
  两处上限；本轮聚焦「会话列表/输入/按压」路径，**留待单独一轮**。
- 真机 janky A/B 未完成（设备前台被抢占），没有数字。
- 设备截图只有 BASE/FIX 两张会话列表，聊天详情/输入中状态未截图（没有可复现的远端 typing 数据）。
