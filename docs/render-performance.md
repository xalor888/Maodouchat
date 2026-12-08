# 渲染性能基线（Ralph 循环，持续追加）

工作分支：`xalor888/md-render-loop`（PR #2430）。本文件只记录**实测**数字，
没有实测的一律标「未落地」并写原因。

## 1. 嵌套 Backdrop 栈溢出（已修复）

真实拓扑：`MainContainerRoute` 把整个 pager 录进 `liquidBackdrop` 采样层，设置页
`GlassScaffold` 又在里面建第二层 `contentBackdrop`。页内玻璃从 `LocalLiquidGlassBackdrop`
拿到的仍是**外层 pager 的** backdrop，而它已经画在内层 GraphicsLayer 里——内层采样外层
祖先 = 绘制链自引用，`RenderNode::prepareTreeImpl` 一路递归到 `StackOverflowError`。

旧修法只有一个 boolean（`LocalBackdropLayerScope`），挡得住「层内采自己」，挡不住
「内层采外层祖先」：内层标 true 就全部降级（丢玻璃），不标就全部放行（栈溢出）。

修法（commit `5aacaf6d7`）：新增 `LocalSampledBackdropAncestors`，每个采样层通过
`ProvideSampledBackdropScope` / `BackdropSampleLayer` 登记自己；`shouldSkipBackdropSampling`
只在「backdrop 就是某个祖先层」时降级，兄弟层仍采样。

| 项 | 值 |
|---|---|
| 递归点 | `LayerBackdrop.drawBackdrop` → `drawLayer(graphicsLayer)` 采样祖先层 |
| 测试名 | `BackdropNestingTest.pageLayerWithNestedGlassScaffoldDoesNotOverflow` |
| | `BackdropNestingTest.threeNestedLayersRenderWithoutOverflow` |
| 嵌套层数上限 | 无硬上限；任意深度只要每层登记祖先就安全（测试覆盖到 3 层） |
| RED 证据 | 停用祖先检查后：2 例 `StackOverflowError` + 1 例断言失败 |
| GREEN 证据 | 恢复后 5 例全过（另含兄弟层仍采样、祖先深度逐层 +1、旧 boolean 仍生效） |
| 每层帧耗时 | 未单独测（Robolectric 无真实 RenderThread；真机只验了不崩与 pid 稳定） |

真机/模拟器验证（`emulator-5558`，debug APK）：
- 冷启动 → Chats/Contacts/Explore/Settings 四 Tab → 会话详情，`pidof` 稳定，
  logcat `StackOverflow`/`FATAL EXCEPTION` 命中 0 次。
- 设置页（嵌套 `GlassScaffold`）与聊天详情（搜索/多选/输入区）均正常渲染。

## 2. Compose 编译器指标（已落地）

`app/build.gradle.kts` 增加 `composeCompiler { metricsDestination/reportsDestination }`，
只在 `-Pmaodou.composeMetrics=true` 时开启（不拖慢日常/CI）。汇总脚本：
`scripts/compose-metrics.sh`。

实测（`app` 模块 debug，2026-12-07）：

| 指标 | 数值 |
|---|---|
| 总 composable | 3728 |
| 可跳过（skippable） | 2450（65.7%） |
| **不可跳过** | **1278（34.3%）** |
| 可重启（restartable） | 3587（96.2%） |
| 不可重启 | 141 |
| restart groups | 3587 / 6899 |
| 参数：稳定 / 不稳定 / 未知 | 64956 / 620 / 682 |
| 类：显式 @Immutable/@Stable | 11 |
| 类：推断稳定 / 不稳定 / 不确定 | 411 / 161 / 59 |

其他模块（core/domain）不含 Compose 代码，指标为 0，故上表即全仓数据。

## 3. Baseline Profile（未落地）

**结论：本轮没有产出 baseline profile。** 不是「已实现」。

尝试过的路子：

1. `androidx.baselineprofile` Gradle 插件 —— **拉不到**。该插件只发布在 Gradle Plugin
   Portal 镜像（`https://dl.google.com/dl/android/maven2/androidx/baselineprofile/...`
   返回 404），本仓库只配置了 `google()`/`mavenCentral()`，直接解析失败。
2. 手写 `com.android.test` 模块 + `BaselineProfileRule`（`targetProjectPath=:app`）——
   模块能配置、能编译，但在 `connectedBenchmarkAndroidTest` 阶段跑满 5 分钟仍无
   `*-baseline-prof.txt` 产出；期间模拟器 system server 被其它进程挤掉
   （`UiAutomation DeadObjectException`）。
3. 按协调者建议改放 `app/src/androidTest`，用 `AndroidBenchmarkRunner` +
   `BaselineProfileRule` 跑单类 —— 用例 **passed**（`tests=1 failures=0`，耗时 577s），
   但 `additional_test_output` 目录为空，没有 profile 文件。

根因：当前被测包是 **debug 变体（`debuggable=true`）**。ART 只为
`profileable`/release 包记录 profile，debug 包 `extractProfile` 拿到的规则集为空，
所以用例能「跑完不报错」却没有产物。这不是构建配置问题，是构建变体问题。

**要做成需要：**
- 一个 `debuggable=false` 且 `profileable` 的 release/benchmark 变体；
- 稳定不被打断的设备（真机 `68d27120` 优先；共享 `emulator-5558` 会被其它 worker 抢占）；
- 采集到 `*-baseline-prof.txt` 后放到 `app/src/main/baseline-prof.txt`，并加
  `androidx.profileinstaller:profileinstaller` 依赖，AGP 才会把它编进
  `assets/dexopt/baseline.prof`（本轮已实测：release APK 带该文件时能正确产出，
  见下方基线）。

### 无 profile 冷启动基线（`emulator-5558`，debug APK，`am start -W`）

`adb install -r -d` 后连续 5 次 `force-stop` → 冷启动：

| run | TotalTime |
|---|---|
| 1 | 3041 ms |
| 2 | 3149 ms |
| 3 | 3467 ms |
| 4 | 3470 ms |
| 5 | 5942 ms |

**中位数 3467 ms**，最小 3041 ms，最大 5942 ms（最大那次是模拟器 load 抖动）。
这组数字只作为「未装 profile」的对照，**不能**用来声称 baseline profile 的收益——
因为没有装 profile 的对照组。

> 注：`connectedDebugAndroidTest` 跑完会卸载 `com.maodouchat`，每次量冷启动前都要
> `adb install -r -d`。

## 4. 第 3 轮：Lazy 列表 key/contentType 与派生量修复

本轮按「一项一个 commit」修了 3 处（全部带 RED → GREEN 回归测试）：

| commit | 问题 | 修复 | 回归测试 |
|---|---|---|---|
| `3b0aa82c8` | Agent 流式 token 每帧重过滤整段 transcript、重算每项 `hashCode` | 只订阅 `streamingActive` 布尔派生量；过滤走 `remember`+`derivedStateOf`；补 `contentType`；`streaming/thinking` 行加显式 key | `AgentTranscriptRenderTest`（改前 `:54` 断言失败） |
| `52e5efc82` | 假聊天列表用 `hashCode()` 当 key：两条同文消息 key 冲突会崩，且内容一变就换身份 | `FakeMessage` 加稳定 `id`，key 用 id；补 `contentType` | `FakeChatMessageKeyTest`（改前 2 例失败） |
| `3a01a1ed0` | 会话内联搜索的 3 段 `filter` 写在 `LazyColumn` 内容 lambda 里，滚动每帧重跑 | 提为 `buildChatSearchSections` + `rememberChatSearchSections` | `ChatSearchSectionsCostTest`（改前 `:48` 断言失败） |

`MaodouAgentScreen` 121 → 111 行（transcript 列表抽到 `AgentTranscriptList`），
两处棘轮上限同步收紧；`FakeChatScreen` 426 → 395 行（脚本抽到 `FakeChatScript`）。

### 帧统计：本轮**无法**给出可信的前后对比

按任务书要求用 `dumpsys gfxinfo` 量了 chatlist 滚动（`emulator-5558`，debug APK，
13 个会话，同一份服务端数据），改前/改后交替各跑两次（每次 10 次 400ms 快滑）：

| run | 构建 | Total frames | Janky | P50 | P90 | P99 |
|---|---|---|---|---|---|---|
| BASE_A | 改前 `2d409423c` | 196 | 193 (98.47%) | 125 ms | 150 ms | 150 ms |
| FIX_A | 本轮 HEAD | 178 | 178 (100.00%) | 150 ms | 150 ms | 250 ms |
| BASE_B | 改前 `2d409423c` | 190 | 188 (98.95%) | 129 ms | 150 ms | 150 ms |
| FIX_B | 本轮 HEAD | 182 | 178 (97.80%) | 150 ms | 150 ms | 250 ms |

**结论：这组数字不能用来声称收益或回退。** 原因是测量环境本身已饱和：

- 模拟器渲染后端是 **SwiftShader 软件 GL**（`Android Emulator OpenGL ES Translator …
  SwiftShader driver-5.0.0`），不是 GPU 加速；
- 宿主机 load average 在测量期间是 **5～9**（另有两个 worker 在跑 Gradle/server 测试）；
- 对照实验：**设置页**（静态列表，几乎无列表逻辑）同样 99.43% janky
  （175 帧 / 174 janky，P50 117 ms）。一个几乎不干活的页面都全红，
  说明这套仪器此刻**没有分辨力**，任何「改后更差」的读数都是环境噪声。

因此本轮 3 项的收益证据只用**可断言的行为**（实例同一性 / key 唯一性），
不引用帧数。要在本机拿到可信帧统计，需要：宿主负载降下来、模拟器换硬件加速
（`-gpu host`），或改在真机 `68d27120` 上量——这三条本轮都不具备。

## 5. 第 4 轮：把度量修可信，再修重组与分配

### 5.1 度量一：换到硬件 GPU 的模拟器实例

第 3 轮结论「帧统计没有分辨力」的前提是 `emulator-5558` 用 `-gpu swiftshader_indirect`
启动的。本轮实测确认：

- AVD `test` 的 `config.ini` 里本来就是 `hw.gpu.mode=host`，但运行中的进程命令行是
  `-gpu swiftshader_indirect`，**命令行覆盖了 AVD 配置**；
- 于是启动了一个**只读副本**实例（`emulator -avd test -read-only -port 5556 -gpu host`，
  AVD 目录拷到 `/tmp/avdhost`，不碰共享的 `emulator-5558`）。

验证（不是推断，是 `dumpsys SurfaceFlinger` 原文）：

| 实例 | GLES 后端 |
|---|---|
| `emulator-5558`（第 3 轮） | `Android Emulator OpenGL ES Translator (ANGLE (Google, Vulkan 1.3.0 (SwiftShader Device…)))` |
| `emulator-5556`（本轮） | `Google (Apple), Android Emulator OpenGL ES Translator (Apple M5), OpenGL ES 3.0 (4.1 Metal - 91.7)` |

### 5.2 度量二：GPU 无关的重组计数器

`dumpsys gfxinfo` 即使换了硬件 GL，仍然受宿主机负载支配（本轮负载 4~9）。
所以本轮把「重组少了多少」的结论建立在 Compose 自己的计数上：

`app/src/test/java/com/maodouchat/perf/RecompositionCounter.kt` 通过
`Recomposer.observe(CompositionRegistrationObserver)` → `CompositionObserver`
统计三个量：

| 量 | 含义 |
|---|---|
| `scopeEnters` | `onScopeEnter` 次数 = 实际重新进入的 `RecomposeScope`（真的重跑了的 composable 数） |
| `invalidations` | `onScopeInvalidated` 次数（含被跳过、没重跑的） |
| `compositions` | `onBeginComposition` 次数 |

这个指标不经过 RenderThread，宿主机负载再高也不影响读数。`RecompositionCounterTest`
先证明计数器本身可信：

- 空闲（无状态变化）**必须为 0**（实测 0，说明没有动画/时钟噪声混入）；
- 写 1 次状态必须进入 ≥1 个 scope；
- 写 5 次的读数必须大于写 1 次（单调、有分辨力）。

### 5.3 设备级 A/B（`emulator-5556`，硬件 GL，debug APK，12 个会话）

同一台设备交替安装 `0db63572d`（BASE）与本轮 HEAD（FIX），每轮冷启动后做同样的
6 组上下快滑，`dumpsys gfxinfo` 读数：

| run | 构建 | Total frames | Janky | P50 | P90 |
|---|---|---|---|---|---|
| 1 | BASE | 141 | 2.13% | 29 ms | 38 ms |
| 1 | FIX | 148 | 4.73% | 24 ms | 42 ms |
| 2 | BASE | 148 | 2.03% | 29 ms | 38 ms |
| 2 | FIX | 142 | 1.41% | 19 ms | 32 ms |
| 3 | BASE | 126 | 1.59% | 29 ms | 32 ms |
| 3 | FIX | 143 | 0.70% | 19 ms | 32 ms |

读数怎么解读（不夸大）：

- **P50 一致地下降**：BASE 三轮都是 29 ms，FIX 是 24 / 19 / 19 ms。中位帧耗时
  下降约 10 ms（−34%），这是三轮里唯一稳定一致的信号。
- **P90 只有后两轮更好**（38→32 ms），第一轮反而是 42 ms；janky 百分比在三轮里
  互有胜负（2.13→4.73、2.03→1.41、1.59→0.70）。这两项**不能**用来声称改善，
  宿主机负载波动仍是主导。
- 因此本轮的**主证据是重组/分配的行为断言**（下面各项的 RED→GREEN），
  帧统计只作为「方向一致」的旁证，且只引用 P50。

### 5.4 第 4 轮修的项目（一项一个 commit）

| commit | 问题 | 修复 | 回归测试（改前 RED） |
|---|---|---|---|
| `cb56fbdd5` | 帧统计在软件 GL 下无分辨力 | 硬件 GPU 实例 + `RecompositionCounter`（GPU 无关） | `RecompositionCounterTest` |
| `8de7294af` | `rememberFormattedChatTime` 名不副实：每次重组新建 2~4 个 `Calendar` + `SimpleDateFormat` | 按 `(ts, locale, label)` remember | `ChatListTimeFormatCostTest` |
| `5d8ae0fa9` | `resolveBubbleShape` 每次调用新建 `RoundedCornerShape`+`CornerSize`，同一气泡一次组合调 1~3 次 | 按 `(shapes, isOwnMessage, isGroupEdge)` remember | `BubbleShapeReuseTest` |
| `74faccfa9` | 语音气泡 Modifier 链里现建 `Brush.linearGradient`（含颜色 List + HSV 换算） | `rememberBubbleBackgroundBrush`；表面 Modifier 抽出（474→459 行） | `VoiceBubbleBrushReuseTest` |
| `76089fc51` | 普通文本正文每次重组重建 `AnnotatedString` 与 span 列表 | `rememberInlineTimestampedText` | `RichTextAnnotatedStringReuseTest` |
| `95b3ae8ff` | 会话行标题/预览每次重组新建 `AnnotatedString`；`highlightedText` 的 `buildAnnotatedString` 每次都重跑 | `rememberChatListRowText` + 高亮结果 remember | `ChatListRowTextReuseTest` |
| `9297b81a6` | `state.chats.count { it.archived }` 写在 `LazyColumn` 内容 lambda 里，每次列表重组全量扫一遍 | 缓存为 `ChatListUiState.archivedChatCount` | `ChatListArchivedCountCostTest` |
| `f4c6051d1` | 首字母头像每行每次重组新建渐变 `Brush` | `AvatarGradientBrushes` 预建常量 | `AvatarGradientBrushTest` |
| `8672fe0ae` | 上一项把 `240.dp` 搬进棘轮计数范围、Modifier 工厂不是扩展 | 收进 `MaodouDesign.Size.voiceBubbleWidth`；改成 `Modifier` 扩展 | 两个 token 棘轮 + 活跃 lint 守卫 |

「一项一个 commit」的代价如实记录：`74faccfa9` 那次把 `MediaVoiceBubble` 从 473 涨到
474 行，`ClientArchitectureTest` 的热点上限当场变红（`hotspot caps have zero slack`），
于是把表面 Modifier 抽成 `rememberVoiceBubbleSurface`，降到 459 行并把上限 473 → 459。
`95b3ae8ff` 同理让 `ChatListComponents` 少 1 行，上限 250 → 249 收紧。

### 5.5 `derivedStateOf` / `snapshotFlow` 审计结论（未改动）

按任务书第 3 项逐处核对，结论是**当前用法都正确，本轮不改**：

| 位置 | 写法 | 判定 |
|---|---|---|
| `GlassPrimitives.kt:174` `collapseFraction` | `derivedStateOf { listState.firstVisibleItemIndex / firstVisibleItemScrollOffset … }` | 正确：读的是派生量，只有塌陷进度变化时才重组顶栏 |
| `ChatDetailScrollState.kt:14` `isNearBottom` | `derivedStateOf { firstVisibleItemIndex <= 1 }` | 正确 |
| `ChatDetailScrollState.kt:24` `shouldLoadOlderMessages` | `derivedStateOf { layoutInfo… }` | 正确 |
| `ExploreFeedScreen.kt:134/166` | `snapshotFlow { layoutInfo… }.distinctUntilChanged()`、`snapshotFlow { firstVisibleItemIndex }.distinctUntilChanged()` | 正确：在协程里读，不进组合；`distinctUntilChanged` 防重复派发 |
| `ExploreMomentsScreen.kt:128` | 同上 | 正确 |
| `MainTabPager.kt:70` | `snapshotFlow { pagerState.settledPage }` | 正确 |
| `ChatListContent.kt:315` | `LaunchedEffect(listState.isScrollInProgress)` | 正确：单一布尔，不是每像素变化的量 |

**仍然存在、但本轮没动的**：`GlassTopBar` 在**组合体里**读 `collapseFraction`
（`lerp(idleColor, scrolledColor, collapseFraction)` 与 `blurRadius * collapseFraction`），
滚动塌陷时每一像素都会重组整个顶栏（含标题与 actions）。正确做法是把颜色/模糊读
下沉到 `drawBehind`/`graphicsLayer` 的 lambda 里，并把「是否展开」的分支收成
`derivedStateOf` 布尔。这需要改 `liquidGlass` 的参数传递，且会动到已通过
`BackdropNestingTest` 的玻璃链路，风险高于本轮其它项——**留待下一轮单独做**。

## 6. 第 5 轮：`derivedStateOf` 在 Compose 1.11 失效，顶栏下沉到 draw

### 6.1 先纠正第 4 轮的一条结论

第 4 轮 §5.5 写「`derivedStateOf` 读派生量，只有结果变化时读者才重组」。**这条在本仓
的 compose-runtime 1.11.1 上不成立。** 用 `RecompositionCounter` 做了最小对照
（Robolectric，一个 `ScrollState` 从 30 跳到 31，写 1 次状态）：

| 读法（都在组合体里读） | scope 进入 | 说明 |
|---|---|---|
| `val v by remember { derivedStateOf { scrollState.value > 10 } }` | **1** | 布尔值没变，仍然重组 |
| `val v by remember { derivedStateOf(structuralEqualityPolicy()) { … } }` | **1** | 显式相等策略也无效 |
| `val v by remember { derivedStateOf { scrollState.value / 56 } }` | **1** | 结果没变，仍然重组 |
| `snapshotFlow { … }.distinctUntilChanged()` 写普通 `mutableStateOf` | **0** | ✅ |
| `derivedStateOf` 只在 `drawBehind` 的 lambda 里读 | **0** | ✅ |
| `graphicsLayer { alpha = derived.value }`（layer 块里读） | **0** | ✅ |

根因在运行时实现：1.11 的 `derivedStateOf(calculation)` 默认 `policy = null`，
文档原文「Derived states without mutation policy trigger updates on each dependency
change」；而 `SnapshotStateObserver.recordInvalidation` 拿到依赖变更后，还会对
「读这个派生量」的 scope 直接 `invalidated.add(scope)`。实测表明显式传
`structuralEqualityPolicy()` 也挡不住（同一路径）。

**所以本仓在组合体里读 `derivedStateOf` 的地方都是逐次失效的**。目前全仓只有 5 处
（`rg derivedStateOf`）：`GlassTopBar`（本轮改掉）、`CareDetailScrollState` 2 处、
`MaodouAgentScreen`（本轮改掉）、`LiquidNavigation`（读点都在 `graphicsLayer` /
gesture 回调里，不在组合体，无问题）、`AgentMessageKeys`（`remember(messages)` 键控，
只在消息列表变化时重建，语义正确）。

### 6.2 GlassTopBar：塌陷进度下沉到 draw（commit `9b4dff1d8`）

改法：

1. `collapseFraction` 只作为 `State<Float>` 存在，**任何组合体读点都删掉**：
   背景色 `lerp(idle, scrolled, f)`、模糊半径 `10dp * scale * f`、大标题 alpha、
   分隔线 alpha，全部在 `drawBehind` / `drawBackdrop(effects/onDrawSurface)` /
   `graphicsLayer` 的 lambda 里读；
2. 四个结构分支（收起标题 / 大标题 / 分隔线 / 玻璃态）由
   `snapshotFlow { topBarChrome(f, …) }.distinctUntilChanged()` 折算成一个
   `TopBarChrome` 数据类，写进普通 `mutableStateOf`——值不变不写、不重组；
3. 展开块底部 padding 从「12dp × 展开度」改成固定 `Spacing.sm`。收起时块 alpha≈0.02
   才被移除，肉眼看不到这 12dp 的差别；换来的好处是顶栏高度不再逐像素变化，
   `GlassScaffold` 的 `onSizeChanged` 也就不再每次塌陷都引发一串重组。

`GlassTopBar` 整块搬进 `ui/theme/GlassTopBar.kt`（306 行，未进前 20 不纳管），
`GlassPrimitives.kt` 452 → 226（棘轮两处同步收紧）；窗口后移后
`SignalProtocol.kt`（419）滑进前 20，按判据纳管。

回归测试 `GlassTopBarRecompositionTest`（5 例）：

| 用例 | 改前 | 改后 |
|---|---|---|
| 滚动 30px→40px（同一塌陷区间）scope 进入 | **8** | **0** |
| 同上，无 backdrop 的降级路径 | **8** | **0** |
| 完整塌陷（8 档 × 7px）的组合次数 | **8** | **2**（只在 0.05/0.98 两个阈值处） |
| 收起后只剩一个 "Chats" 文本节点 | 通过 | 通过 |
| 真接入：顶栏 + 200 行 `LazyColumn`（`listState` 路径），`scrollBy(1f)` 两次 | 未单独量 | **0 / 0** |

### 6.3 三条可量化基线（commit `fe3d117d2`）

`app/src/test/java/com/maodouchat/perf/RecompositionBaselineTest.kt`，Robolectric
mdpi 320×470dp，真实 composable：

| 路径 | 操作 | scope 进入 | compositions |
|---|---|---|---|
| 会话列表（50 条 `ChatListItem`） | `scrollToItem` 跳 10 行 | **158** | 6 |
| 聊天详情（50 条 `ChatDetailTimelineItem`） | `scrollToItem` 跳 10 行 | **227** | 7 |
| 输入框（`ChatDetailComposerInput`） | 输入 5 个字符 | **76** | 5 |

两次跳 10 行读数完全相同（158/158、227/227），说明这个指标可重复。输入成本在
「空列表」与「50 行列表」下都是 76——**与可见气泡数无关**，这是第 1 轮「5→0」
的持续回归口径。76 次里约 15 次/字符，绝大部分是 `BasicTextField` 自身的内部 scope
（非本仓代码）；本仓自己的输入框外壳 + 行只有个位数。

上限直接取实测值（158/227/76），只允许变小。

### 6.4 Agent 流式 token 不再整屏重组（commit `3f8203e53`）

第 4 轮把「是否在流式」写成 `derivedStateOf { streamingText.isNotBlank() }`，以为
只订阅布尔；按 §6.1 它每个 token 都会失效一次。改成 `snapshotFlow` + 普通 state 后：

| 指标（10 个 token） | 改前 | 改后 |
|---|---|---|
| compositions | **20**（整屏 + 气泡各一次） | **11**（只剩气泡自己） |
| scope 进入 | 127 | 118 |

剩下的 118（≈11.8/token）是流式气泡自己的文本重建与重排，降不下去。

### 6.5 任务书第 3 项逐条审计（含未改动项）

| 目标 | 审计结论 | 处理 |
|---|---|---|
| `Modifier.animateItem`（会话列表/详情/搜索/联系人 6 处） | 只在**数据增删/重排**时触发 placement 动画；滚动本身不启动动画，无每帧成本 | 不改 |
| `Modifier.animateContentSize`（`AiTaskRowCluster:121`、`ExploreNearbyScreen:169`） | 两处都是单行开关/任务行，不在 `LazyColumn` 的滚动路径上，且只在内容尺寸变化时跑布局动画 | 不改 |
| `rememberAsyncImagePainter` 每帧重建 | 全仓**没有**直接调用；图片走 Coil `AsyncImage`（内部按 model remember painter）与 1 处 `SubcomposeAsyncImage`（`MediaImageVideoBubbles:180`，需要 loading/success 子组合，换掉会改行为） | 不改，记录 |
| `LocalConfiguration` / `LocalDensity` 热点读取 | 5 处 `LocalConfiguration` 只读 `locales[0]`（配置变化才变）；`LocalDensity` 读点在组合体但 density 不随滚动变化；`LiquidNavigation` 的 `panelOffset` 只在 `graphicsLayer`/gesture 回调里读 | 不改 |
| `Modifier.clickable` lambda 每次重组新建 | 行内 `clickable/combinedClickable` 的 lambda 随行重组重建，但行本身可跳过；没有「每帧新建」的路径 | 不改 |
| `ChatDetailScrollState.isNearBottom`（组合体读派生布尔） | 按 §6.1 每跨一个 item 都会让读它的 `ChatDetailTimelineSection` / `ChatDetailScrollEffects` 失效一次。改成 flow 需要给 FAB 初值补一帧（打开会话会看到一次淡入），风险大于收益 | **保留，标记为需单独一轮** |
| 流式光标闪烁（`AgentStreamingBubble` 的 `animateFloat` 在组合体里读 alpha） | 静态审计：600ms 无限动画，每帧都会重建 `AnnotatedString` 并重排文本。但 Robolectric 的测试策略会关掉无限动画（实测推进 320ms 时钟 scope 进入 = 0），JVM 无法量化；改法（`TextLayoutResult.getCursorRect` + `drawBehind` 画光标）需要设备目检 | **未改，需单独一轮 + 设备验证** |

### 6.6 本轮没做的事（如实记录）

- **没有做设备 A/B**：本轮结论全部来自 GPU 无关的重组计数，与第 4 轮「帧统计只引用
  P50」的口径一致；未起 `emulator-5556`，也没有新的 `dumpsys gfxinfo` 数字。
- **没装 baseline profile**（同上轮：需要 `debuggable=false` 的 profileable 变体）。
- 顶栏视觉等价性只有静态推导（同样的 `drawBackdrop` 参数 + 同样的 lerp 颜色），
  **没有截图对比**。

## 7. 第 6 轮：设备 A/B 补齐 + 两个滚动信号下沉 + 流式光标下沉

### 7.1 设备与数据条件（`emulator-5556`，Metal）

- 共享 `emulator-5558` 是同一 AVD 的非只读实例，无法再起第二个同名 AVD；按第 4 轮做法
  用 AVD 副本（`ANDROID_AVD_HOME=/tmp/avdhost`，APFS clone）加 `-read-only -port 5556 -gpu host`。
- 后端确认不是推断——`dumpsys SurfaceFlinger`：`Google (Apple), Android Emulator OpenGL ES
  Translator (Apple M5), OpenGL ES 3.0 (4.1 Metal - 91.7)`。`emulator-5558` 未触碰。
- 共享服务 `10.0.0.145:8080` 上的会话已过期，且本机没有可用账号密码；为了拿到真实会话，
  在 18081 起了一个**本机临时服务**（H2 临时库 + `DEV_LOG_CODES=true`），注册
  `perf@example.com` 后从日志取验证码、在 App 内登录，然后把模拟器网络关掉（`svc wifi/data
  disable`），保证同步不会覆盖本地播种数据。
- 数据：临时 androidTest 播种器写 12 个群聊 + 第一个群 60 条消息（**播种器已删除，未提交**）。
  12 条会话、每条约两行预览、无附件，与第 4 轮的 12 会话口径一致。

### 7.2 冷启动（`am start -W`，`force-stop` 后 5 次，单位 ms）

| 构建 | 5 次 | 中位 |
|---|---|---|
| BASE `25fab9000`（origin/main） | 1749 / 1958 / 1750 / 2368 / 2874 | **1958** |
| FIX `6beea349d` + 本轮 | 1485 / 1410 / 1390 / 1584 / 1855 | **1485** |

**这组数字不作为回归证据**：两组不是同一时段测的（先 FIX 后 BASE，中间有 6 次 APK 安装），
debug 包冷启动受 ART profile/宿主负载支配；它只回答任务书要求的「5 次取中位数」，
不回答「本轮改快了多少」。

### 7.3 滚动帧统计（每轮 `dumpsys gfxinfo reset` → 6 次上下快滑，3 轮交替）

会话列表：

| 轮 | 构建 | Total frames | Janky | P50 | P90 |
|---|---|---|---|---|---|
| 1 | BASE | 203 | 1.48% | 19 ms | 32 ms |
| 2 | BASE | 204 | 1.96% | 20 ms | 32 ms |
| 3 | BASE | 209 | 1.91% | 21 ms | 36 ms |
| 1 | FIX | 203 | 2.46% | 19 ms | 32 ms |
| 2 | FIX | 208 | 0.96% | 21 ms | 38 ms |
| 3 | FIX | 208 | 1.44% | 21 ms | 32 ms |

聊天详情：

| 轮 | 构建 | Total frames | Janky | P50 | P90 |
|---|---|---|---|---|---|
| 1 | BASE | 257 | 1.17% | 21 ms | 23 ms |
| 2 | BASE | 256 | 1.17% | 17 ms | 23 ms |
| 3 | BASE | 259 | 0.77% | 17 ms | 18 ms |
| 1 | FIX | 253 | 1.98% | 17 ms | 19 ms |
| 2 | FIX | 260 | 1.15% | 21 ms | 24 ms |
| 3 | FIX | 255 | 1.18% | 17 ms | 18 ms |

**结论：没有可分辨的差异。** 两边 P50 在 17–21 ms 交错，janky% 与 P90 由当轮宿主负载
支配（同一构建三轮之间就能差出一倍）。这符合预期：本轮两处改的是**重组次数**，
滚动帧耗时在这条路径上已经由第 4/5 轮的 draw 下沉吃掉了。主证据仍是 §7.5/§7.6 的
`RecompositionCounter`。

### 7.4 截图（`docs/screenshots/render-r6/`）

| 页面 | BASE | FIX | 逐像素差（阈值 8/255） |
|---|---|---|---|
| 设置 | `settings-base.png` | `settings-fix.png` | 0.026%（只有状态栏时钟） |
| 会话列表 | `chatlist-base.png` | `chatlist-fix.png` | 10.1% |
| 聊天详情 | `chatdetail-base.png` | `chatdetail-fix.png` | 19.3% |

会话列表/聊天详情的差异**不是 UI 变更**：FIX 那两张是在打开 Perf Group 1 之前截的
（未读徽标 1/2/…），BASE 那两张是在打开之后截的（该行已读、角标消失）。设置页两张
状态完全一致，这才是「本轮没有视觉改动」的对照。

### 7.5 `isNearBottom` / `shouldLoadOlderMessages` 下沉（commit 见 PR）

改法：`derivedStateOf` → `snapshotFlow { … }.distinctUntilChanged()` + 普通 `mutableStateOf`，
在 `ChatDetailScrollEffects` 里用一个 `LaunchedEffect` 同时驱动两个流；初值在构造时同步算好
（打开会话不会少一帧）；`onLatestMessage` / `clearPendingOnNearBottom` 的**决策**改成
`listState` 现算，避免 flow 收集比这一帧晚一步造成「刚上滑就收到新消息」误判贴底。

`ChatDetailScrollSignalRecompositionTest`（Robolectric，只统计两个探针 scope，排除
LazyColumn 新行组合的噪声）——从 index 5 连滚到 6/7/8，两个信号都不翻转：

| 读法 | scope 进入 |
|---|---|
| 改前（组合体里读 `derivedStateOf`） | **2** |
| 改后（snapshotFlow + 普通 state） | **0** |
| 对照组（测试内等价副本，组合体里读 `derivedStateOf`） | invalidations **> 0** |

对照组是为了证明「0 不是计数器失灵」；另一条用例断言真的越过 index 1 边界时探针必须重组，
保证信号不是死的。

### 7.6 流式光标下沉到 draw（commit 见 PR）

改法：气泡文本从 `AnnotatedString`（末尾 span 一个 `▍`、alpha 走无限动画）改成纯 `String`；
光标在 `Modifier.drawWithContent` 里按 `TextLayoutResult.getCursorRect(text.length)` 画一个
`2dp × caret.height` 的竖条，动画值只在 draw lambda 里读——每帧只重画，不重建文本、不重排。

`AgentStreamingCursorDrawTest`（无限动画在 ComposeTestRule 下会被取消，所以用「手动写
alpha 30 次」复刻帧写入）：

| 写法 | 30 次 alpha 写入的 scope 进入 |
|---|---|
| 旧：alpha 在组合体里拼进 `AnnotatedString` | **≥ 30**（实测 87） |
| 新：alpha 只在 `drawWithContent` 里读 | **0** |

另加生产结构守卫：`AgentStreamingBubble("streaming answer")` 的语义文本节点必须**恰好**
等于传入文本（旧写法会带 `▍`，`onNodeWithText` 精确匹配会失败）。

**设备目检未做**：本机临时服务没有 AI 后端，拿不到真实的流式响应；光标位置由 caret 矩形
推导（文本末尾），不涉及布局语义变化。这一项如实标「未目检」。

### 7.7 全仓 `derivedStateOf` 复审（本轮后）

`rg 'derivedStateOf' app/src/main/java` 只剩 4 处，逐处确认读点：

| 位置 | 读点 | 判定 |
|---|---|---|
| `GlassTopBar.kt:101` | `drawBackdrop` / `drawBehind` / `graphicsLayer` 的 lambda | ✅ 不进组合 |
| `LiquidNavigation.kt:111` | `graphicsLayer`、`drawBackdrop`、手势回调 | ✅ 不进组合 |
| `AgentMessageKeys.kt:38` | `remember(messages)` 键控；依赖是 transcript 列表，流式 token 写的是 `streamingText`，不会触发 | ✅ 语义正确 |
| ~~`ChatDetailScrollState`~~ | 本轮改为 `snapshotFlow` | ✅ 已消除 |

结论：**组合体里读 `derivedStateOf` 的路径已经清零**；`ChatDetailScrollState` 是最后一处
（第 4/5 轮记为「需单独一轮」的那处）。

## 8. 第 7 轮：可执行回归基线 + 底栏/pager 两处下沉 + 光标设备目检

### 8.1 一条命令的基线（`scripts/measure-render.sh`）

```sh
./scripts/measure-render.sh --device emulator-5556 --device-tests
```

- JVM 部分（GPU 无关）：`RenderBaselineReportTest` / `BottomNavSwitchRecompositionTest` /
  `TabPagerPrecomposeTest`，数字写 `app/build/reports/render/jvm-baseline.tsv`。
- 设备部分：`am start -W` ×5 取中位 + `RenderFirstFrameDeviceTest`（首帧墙钟 + FrameMetrics）
  + `RenderScrollJankDeviceTest`（手势期间的帧耗时）+ `StreamingCursorDeviceTest`（像素差），
  数字写 App 外部目录 `device-baseline.tsv` 后由脚本拉回。
- 合并结果打印到 stdout，并写 `build/reports/render/report.md`。

脚本默认拒绝 `68d27120`（真机）与 `emulator-5558`（共享实例），必须显式 `--device` 指定。

### 8.2 第 7 轮基线（`emulator-5556` Metal，60Hz，debug APK，2026-12-07）

设备口径：冷启动 5 次取中位；首帧 = `setContent → waitForIdle` 墙钟 + 首帧
`FrameMetrics.TOTAL_DURATION`；滚动 = 两次全屏上滑（约 20 行）期间的帧耗时，预热 1s 后采样。

| 指标 | 值 | 方式 |
|---|---|---|
| 冷启动（5 次中位） | **956 ms**（本轮四次中位测量 956–2442，单次最快 948，见 8.5） | `am start -W` |
| 会话列表首帧 | 114 ms 墙钟 / 88.9 ms GPU（同日波动 89–134） | device |
| 会话列表滚动 20 行 | P50 **17.4 ms** / P90 **23.1 ms** / P99 117.0 ms；>33ms 帧 11.1% | device |
| 会话列表滚动 20 行重组 | **524** scope / 20 组合 | JVM |
| 聊天详情打开 50 条首帧 | 217 ms 墙钟 / 117.0 ms GPU（同日波动 117–134） | device |
| 聊天详情滚动 20 行 | P50 **17.3 ms** / P90 **69.2 ms** / P99 100.3 ms；>33ms 帧 16.7% | device |
| 聊天详情滚动 20 行重组 | **650** scope / 20 组合 | JVM |
| 输入框每字符重组 | **14.2** scope（5 字符 71 次） | JVM |
| 对照：裸 `BasicTextField` | 55 scope / 5 字符（地板 11/字符） | JVM |
| 切底部 tab（底栏 + 整页） | **157** scope（改前 262） | JVM |
| 切底部 tab（仅底栏） | **21** scope（改前 126） | JVM |
| 打开设置页首帧 | 180 ms 墙钟 / 117.0 ms GPU（同日波动 117–151） | device |
| pager 首帧组合（预组合 3 页窗口） | 718 scope / 29 组合 | JVM |
| pager 首帧组合（预组合 1 页窗口） | **364** scope / 15 组合 | JVM |
| 流式光标两帧像素差 | 348 px，包围盒 **5 × 57 px** | device |

读数怎么解读（不夸大）：

- 本机 60Hz 模拟器的帧 `TOTAL_DURATION` P50 本身就在 17–21 ms（合成器固定晚一个 vsync），
  用 16.67 ms 判 jank 会把每一帧都算掉帧；表里用 **>33ms（两个 vsync）** 作为掉帧代理。
- 聊天详情的 P90（67.2 ms）明显高于会话列表（21.7 ms），是本轮表里最差的滚动项；
  但采样只有 24 帧，单次 P90 的置信度有限，作为回归只看「同机同口径的趋势」。
- 首帧墙钟受测试进程类加载影响；`RenderFirstFrameDeviceTest` 有独立的 `t00_warmup`
  先付掉进程冷启动成本，表里是预热后的数字。

### 8.3 修复一：底栏选中色不再逐帧重组（commit 见 PR）

**问题**：`AnimatedBottomNav` / `LiquidBottomTabs` 把 `animateColorAsState` 的值在组合体里读
（图标 tint、标签 color）。弹簧每推进一帧就重组一次导航项：只切底栏（内容页为空）实测
**126 次 scope 进入 / 8 次组合**，贴底路径更差（274 / 20）。

**修法**：选中色瞬切（与 Telegram 底栏一致），删除 4 个 tab 的颜色补间。

`BottomNavSwitchRecompositionTest`（Robolectric，动画开启）：

| 路径 | 改前 | 改后 |
|---|---|---|
| 贴底底栏切 tab | enters **274** / compositions 20 | enters **22** / compositions 2 |
| 玻璃底栏兜底路径切 tab | enters **126** / compositions 8 | enters **21** / compositions 1 |
| 底栏 + 整页切换（报告口径） | 262 | **157** |

静态外观不变（同一目标色，仅去掉过渡），这也让底栏与 Telegram 的瞬切手感一致。

### 8.4 修复二：主 pager 只预组合相邻 1 页（commit 见 PR）

**问题**：`HorizontalPager(beyondViewportPageCount = 3)` 在 4 个 tab 的场景下等于**首帧组合
全部 4 页**。仓里 4 个 tab 都是完整页面（会话列表 / 联系人 / 发现 / 设置）。

**修法**：窗口收到 1（`MainTabPagerPolicy.BEYOND_VIEWPORT_PAGES`），相邻页仍预组合，
远处 tab 滑入视口时按需组合；`TabPagerPrecomposeTest.farTabComposesOnDemandWhenScrolledIntoView`
钉住「滑到第 4 页必须组合出来」。

| 指标（4 页 × 20 行 harness） | 预组合 3 | 预组合 1 |
|---|---|---|
| 首帧 scope 进入 | **718** | **364**（−49%） |
| 首帧组合次数 | 29 | 15 |

设备冷启动 A/B（交替安装，5 次中位）：`am start -W` 2442 → 1882 ms；`StartupTracer.firstFrame`
1520 → 1346 ms。**但这组数字不作为收益证据**：本轮同一构建在一天内的冷启动中位从
962 ms 波动到 2442 ms（见 8.5），ART/JIT 与宿主负载完全盖过了改动量。主证据是上面
GPU 无关的组合量 −49%，设备数字只说明「没有变慢」。

### 8.5 冷启动在本机为什么只能当参考

同一台 `emulator-5556`、同一个 APK，本轮先后测到：

| 时间点 | 5 次中位 |
|---|---|
| 刚装完、会话过期弹窗 | 2286 ms |
| 第一轮 A/B（FIX） | 1882 ms |
| 第一轮 A/B（BASE） | 2442 ms |
| 脚本全流程（已多次启动） | **962 ms** |

debug 包的 ART profile / JIT 状态、宿主负载、弹窗与网络超时都会改变结果。**回归门禁用
JVM 组合计数，不用冷启动毫秒**；冷启动只记录，不设阈值。

### 8.6 流式光标的设备目检（第 6 轮欠账，已补）

`StreamingCursorDeviceTest` 在真实 RenderThread 上渲染 `AgentStreamingBubble`，关掉自动时钟，
分别截取光标最暗（t=0）与最亮（t=600ms）两帧，逐像素比较：

| 项 | 实测 |
|---|---|
| 差异像素 | 348 px |
| 差异包围盒 | x 668–673、y 74–131（**5 × 57 px**） |
| 文本其他区域 | **逐像素完全相同** |

5 px 正好是 `2dp` 光标在 420dpi 下的宽度。结合第 6 轮的 `AgentStreamingCursorDrawTest`
（30 次 alpha 写入 scope 进入 = 0），结论成立：**光标闪烁只重画光标列，不重建文本、不重排整行**。

截图：`docs/screenshots/render-r7/streaming-cursor-dim.png` 与
`streaming-cursor-bright.png`。

### 8.7 本轮没做的事（如实记录）

- **聊天详情首帧 / 滚动 P90 没有安全修法**：逐行成本来自一行里的头像、发送者名、气泡文本
  排版、时间/状态/已读/响应等真实子组件（滚动 20 行 650 个 scope ≈ 32.5/行），不是某一处
  重复读状态；要降只能改行结构，超出「一项一个 commit」的可验证范围。
- **输入框 14.2/字符**：对照裸 `BasicTextField` 是 11/字符，差额主要是「上层 hoist 的 value
  状态也会重组一次」这一 Compose 语义，不是外壳读值；尝试把外壳的读点收进子组件后
  实测 71→70，无收益，已回退。
- **滑动回复的逐帧重组**：静态审计显示 `displayedSwipeOffset` 在组合期被读，但
  Robolectric 的手势注入把整段拖动压进一帧（实测只有 1 次组合），**无法在 JVM 得到可信 RED**；
  本轮不改，记为「需设备侧计数器才能验收」。
- 底栏同款问题还在 `NavigationRailBar`（宽屏）与 `CapsuleTabBar`：不在本轮测的路径上，未动。

## 9. 第 8 轮：逐行成本归因 + 滑动回复下沉 + Rail/Capsule 瞬切

### 9.1 聊天详情「逐行成本」拆解：结论是**每行太重**，不是窗口化，也不是状态读点

先按任务书的三条假设逐条证伪，再动手。

**① 不是「行数太多没做窗口化」。**
`ChatDetailTimelineSection` 的 `LazyColumn` 已经是默认窗口（`beyondBoundsItemCount = 0`），
一次 400ms 全屏上滑只组合 2–3 个新行；调大 `beyondBoundsItemCount` 只会让**同一帧**
组合更多行，把长帧做得更长。`contentPadding` 也无关（列表用 `Modifier.padding` 收窄，
不参与 item 组合）。

**② 不是「滚动时 state 读取位置不对」。**
行内没有任何 `LazyListState` 读点；`listState` 只在 section 顶层与滚动按钮里用。
唯一在布局期写的是 `onGloballyPositioned` → `ChatDetailBubbleBoundsState`，那是一个
**非快照**的普通 `MutableMap`（文件里已有注释说明），写入不触发重组。

**③ 是「每行太重」。** 两层证据：

(a) **GPU 无关的冷组合 scope**（`ChatDetailRowCompositionBudgetTest`，新增）：

| 层 | 冷组合 scope |
|---|---|
| 裸 `Text` | 4 |
| `MessageBubble` | 17 |
| `ChatMessageRow` | 24 |
| `ChatDetailTimelineItem`（含 LazyColumn 容器） | 58 |

滚动 20 行 = 650 scope / 20 行 ≈ **32.5/行**，与「整行 58 − 容器 ~25」对得上：
新行落进视口时，确实是整行从零组合出来的。

(b) **设备侧分层**（新增 `RenderRowLayersDeviceTest`，同机 3 次重复）：

| 行内容 | 帧数 | P50 | P90 | Max |
|---|---|---|---|---|
| 纯 `Text` | 48 | 17–19 ms | 17–21 ms | 34–45 ms |
| 只 `MessageBubble` | 27 | 17–20 ms | 34–44 ms | 117 ms |
| 完整 `ChatDetailTimelineItem` | 23–25 | 17–21 ms | 67–85 ms | 150–185 ms |

**但这台宿主的 P90 不能直接当「每行 CPU」用。** 把长帧按 FrameMetrics 拆开：

| 帧 | TOTAL | UNKNOWN_DELAY | input | anim | layout | draw | gpu |
|---|---|---|---|---|---|---|---|
| 长帧 1 | 183 ms | **158** | 0 | 0 | 0 | 4 | 19 |
| 长帧 2 | 150 ms | **138** | 0 | 0 | 0 | 3 | 7 |
| 长帧 3 | 101 ms | **84** | 0 | 0 | 0 | 3 | 13 |

长帧里 85–90% 是 `UNKNOWN_DELAY_DURATION`（主线程根本没被调度到这一帧），
layout/measure/input/draw 全是 0。这台机器同时在跑其它工作区，模拟器被宿主争抢，
所以设备 P90 只能同机同口径看趋势，不能跨时段对比，更不适合做回归门禁。

**④ 单行内部最贵的是什么（计时探针，28 次组合）。**

`TextBubble` 组合体里有一段 170 行的群玩文案解析（`run { … }`，约 156 次
`GroupPlayPolicy.parseXxx`），每条**普通文本消息**都要跑完：28 次组合合计 **8.3 ms**
（≈296 µs/行），而它对普通消息恒为 `null`。这是行内唯一一处「纯浪费」的 CPU。

修法（commit `09c43af8`）：

- 整段链原样搬进 `MessagePlayLabel`，入口加**首字符闸门**：所有玩法前缀都以大写
  ASCII 或 `~` 开头（`MessagePlayLabelTest` 用反射断言 100+ 个 `*_PREFIX` 全部能过闸门），
  普通中文/小写文本直接短路。实测闸门后 **71 ns/次**（≈4000×）。
- `TextMessageBubble` 672 → 501 行，热点上限同步收紧（两份 map）。

**为什么没有「拆成更细的 composable」**：冷组合本来就是 32.5 scope/行，拆细只会把
scope 数做大；「拆细让 Compose 跳过」只对**重组**有效，且前提是参数稳定。而这一行的
气泡参数里带着每次重组新构造的 `Modifier` 链（`graphicsLayer`/`clickable` 的 lambda
捕获行内状态，`Modifier` 按引用比较），所以行内状态一变，整颗气泡（17 scope）必然重跑
——实测「只切选中态」一次就进 18 个 scope。这是真正的结构性问题，方案见 9.4，本轮
没有盲改。

### 9.2 滑动回复：回弹 30 帧 78 → 0 次重组

第 7 轮拿不到 RED 的原因确认了：`swipeLeft()` 把整段拖动压进一帧。换手动时钟
（`mainClock.autoAdvance = false`，注入一次未过阈值的短拖，再逐帧推进 30 × 16 ms），
弹簧回弹期间的重组次数是稳定可测的。

| 写法 | 30 帧回弹 scope 进入 |
|---|---|
| 旧：组合期读 `displayedSwipeOffset`（算 replyProgress / 喂 scale 目标 / 读图标底色） | **78** |
| 新：所有读点下沉到 `graphicsLayer` / `drawBehind` | **0** |

具体改动：`displayedSwipeOffset` 只保留 `State`；位移从 `Modifier.offset`（布局阶段）
改为同一个 `graphicsLayer` 的 `translationX`；回复图标收进 `SwipeReplyIndicator`，
alpha/scale 在 `graphicsLayer`、圆形底在 `drawBehind` 现算，删掉第二个 animatable；
指示器只在「这一行真的被拖过」之后才组合，没拖过的行不为它付冷组合预算
（单行预算仍是 24 scope / 滚动 20 行仍是 650，棘轮不松动）。

手势语义有回归测试守着：未过阈值 0 次回复、过 96px 恰好 1 次回复。

### 9.3 宽屏导航 / 胶囊 tab：同款颜色动画，294 → 18、92 → 12

| 组件 | 改前 | 改后 |
|---|---|---|
| `NavigationRailBar` 切 tab | **294** scope / 21 组合 | **18** / 1 |
| `CapsuleTabBar` 切 tab | **92** scope / 12 组合 | **12** / 2 |

两者都是 `animateColorAsState` 的返回值在组合期被读（图标 tint / 标签色）。与第 7 轮
底栏同款修法：选中色瞬切。`CapsuleTabBar` 的滑块位移补间保留——`indicatorOffset` 只在
`offset {}` 的布局 lambda 里读，不进组合。

### 9.4 下一轮的结构方案（本轮只写方案，不盲改）

**目标**：让「行内状态变化（选中/搜索高亮/滑动）不重跑气泡」。

**做法**：把气泡的三层“行级装饰”从 `MessageBubble` 的 modifier 链里拆出去：
1. 滑动位移 → 外层 `Box` 的 `graphicsLayer`（已在本轮完成）；
2. 选中/搜索高亮的底色与缩放 → 气泡**下面**的同尺寸 `Box`（`matchParentSize` + `drawBehind`）；
3. 气泡拿到的 modifier 变成常量（`Modifier`），参数只剩 `message` 与稳定回调。

**预期收益**：行内状态变化时气泡子树（17 scope）可跳过，单次选中/高亮切换从 18 → 3–4。
**风险**：`matchParentSize` 的描边/圆角必须与气泡 shape 完全对齐，否则选中态会露出 1px
错位；`captureBubbleBounds` 的落点也会随包裹层级变化，需要重新校验粒子动效坐标。
因此需要单独一轮 + 设备截图对比，不并入本轮。

### 9.5 第 8 轮完整基线（`measure-render.sh --device emulator-5556 --device-tests`）

| 指标 | 第 7 轮 | 第 8 轮 | 说明 |
|---|---|---|---|
| 冷启动（5 次中位） | 956 ms | 1523 ms | 同机不同时段，宿主争抢；**不作门禁** |
| 会话列表首帧（墙钟/GPU） | 114 / 88.9 | 180 / 150.5 | 同上 |
| 聊天详情首帧（墙钟/GPU） | 217 / 117.0 | 294 / 200.5 | 同上 |
| 会话列表滚动 P50/P90/P99 | 17.4 / 23.1 / 117.0 | 17.0 / 19.7 / 123.5 | 同口径趋势 |
| 聊天详情滚动 P50/P90/P99 | 17.3 / 69.2 / 100.3 | 17.3 / 68.3 / 106.3 | 长帧仍是 UNKNOWN_DELAY |
| 会话列表滚动 20 行重组 | 524 | 524 | GPU 无关，未变 |
| 聊天详情滚动 20 行重组 | 650 | 650 | 同上 |
| 输入每字符重组 | 14.2 | 14.2 | 同上 |
| 切底栏（含整页） | 157 | 157 | 同上 |
| pager 首帧（预组合 1 页） | 364 | 364 | 同上 |
| 流式光标两帧像素差 | 348 px | 348 px | 同上 |
| 行层冷组合（Text/Bubble/Row/整行） | — | 4 / 17 / 24 / 58 | 本轮新增 |
| 滑动回复回弹 30 帧 | — | **0**（改前 78） | 本轮新增 |
| 宽屏导航切 tab | — | **18**（改前 294） | 本轮新增 |
| 胶囊 tab 切换 | — | **12**（改前 92） | 本轮新增 |
| 设备分层 P90（Text/Bubble/整行） | — | 22.5 / 37.1 / 84.4 ms | 本轮新增，仅同机趋势 |

**怎么读**：GPU 无关的组合计数全部持平或下降（新指标见上三行），设备毫秒数整体比
第 7 轮差，但同一天的 FrameMetrics 显示长帧是宿主调度造成的 `UNKNOWN_DELAY`，
不是 layout/draw 变慢——这一轮不把设备毫秒当归因证据。

## 10. 第 9 轮：行级装饰从气泡 modifier 拆出（§9.4 落地）

### 10.1 结论先写

| 指标（JVM，GPU 无关） | 第 8 轮 | 本轮 | 说明 |
|---|---|---|---|
| 切一行**选中态**（单行 harness） | 20（正文 17 全跑） | **7** | 正文深层（TextBubble 及以下 16 scope）**0 次** |
| 切一行**搜索高亮** | 248 | **7** | 旧写法在组合期读动画值，每帧重组一次 |
| 时间线 3 行切一行选中 | 105 | **39** | 3 行各 7 + LazyColumn 开销 |
| 单行冷组合 | 24 | 24 | 没有加 scope（装饰层内联、无新 composable） |
| 滑动回复 30 帧回弹 | 0 | 0 | 未回退 |
| 选中行旧/新截图逐像素差 | — | **0 px**（720×1280） | 见 10.4 |

剩下的 7 个 scope（生产口径 6，测试 harness 多一个 setContent lambda）：
`ChatMessageRow` / `AnimatedVisibility` / content lambda / `MessageBubble`（只重跑分发）/
`MessageActionRow` + harness。**没有到 §9.4 预估的 3–4**，原因见 10.5，是编译器行为，
不是没做完。

### 10.2 改法（一项 = 一个 commit）

1. **装饰层从气泡 modifier 里拆出去**（`app/src/main/java/.../ChatMessageRow.kt`）：
   选中 / 搜索高亮的底色不再写成 `MessageBubble(modifier = …background(color, pill)…)`，
   而是行内一层 `Box(Modifier.fillMaxWidth().graphicsLayer{…}.drawBehind{…})` 包住气泡；
   气泡自己拿到的 modifier 用 `remember(message.id, selectionMode, gestureEligible, …)`
   钉成常量（pointerInput / semantics / combinedClickable / padding），与选中态无关。
2. **搜索高亮动画读点下沉到 draw**：`animateFloatAsState` 每次重组都返回**新的** `State`
   包装对象，捕获它的 lambda 因此永远重建；改成 `Animatable` + `LaunchedEffect(state.isSearchHit)`
   ，`.value` 只在 `drawBehind` / `graphicsLayer` 里读。
3. **行入场过渡 remember**：`motion.listItemEnter() + scaleIn(...)` 每次重组都新建
   （`slideInVertically` 的 offset lambda 每次换身份），`AnimatedVisibility` 永远不能跳过、
   还会重启 transition；`remember(motion)` 之后不再重启。
4. **删掉 content lambda 里的 `return@AnimatedVisibility`**：实测 early return 会让
   `AnimatedVisibility` 的整棵内容子树不可跳过（NUDGE 分支改成 if/else）。
5. `SwipeReplyIndicator` 抽到同包 `SwipeReplyIndicator.kt`（纯搬移），
   `ChatMessageRow.kt` 436 → 389 行，不挤进「前 20 大文件」的纳管阈值（419）。

### 10.3 对齐：`DesignShapes.pill` 是 18dp，不是半圆

第一版把半径写成 `size.height / 2f`（想当然「pill = 半圆」），像素对比立刻炸出
**2935 px 差异**（包围盒 (0,0,720,132)，最差通道 51/255）：改成
`CornerRadius(MaodouDesign.Radius.pill.toPx())` 之后旧/新**逐像素完全相同**。

`MaodouDesign.DesignShapes.pill = RoundedCornerShape(Radius.pill)`，`Radius.pill = 18.dp`。

### 10.4 截图对比（不是推断）

旧实现（HEAD 的 `background(color, pill)`）与新实现各渲染一次同样的行
（720×1280，选中态，含「等待对方设备」状态行），逐像素比对：

| 项 | 结果 |
|---|---|
| 差异像素 | **0 / 921600** |
| 差异包围盒 | **无**（`ImageChops.difference().getbbox() == None`） |

同一份比对留在仓库里作回归门禁：`ChatDetailRowDecorationPixelTest`（Robolectric
NATIVE 图形模式，把 ComposeView 画进 Bitmap——`captureToImage()` 在 Robolectric 下
走 `WindowCapture.forceRedraw` 会超时）：

| 用例 | 断言 |
|---|---|
| `unselectedRowDrawsNoDecorationInLeftMargin` | 未选中时气泡行区间左侧留白逐像素纯白 |
| `selectedRowUsesPrimaryAtTwentyPercentAcrossFullWidth` | 底色 = `Primary @ 20%` 叠白（±2/255），横向铺满左侧留白 |
| `decorationKeepsPillCorners` | 首/末行左缘在 18dp 圆角外（不是满色） |
| `decorationStopsAtBubbleBottom` | 装饰层不越过气泡下边界，状态行区域保持纯白 |

### 10.5 为什么停在 7：`AnimatedVisibility` 的 content lambda 不能记忆化

本轮用 `CompositionObserver.onScopeEnter` 抓调用栈逐条定位，实测（都是最小复现）：

| content lambda 的形态 | 能否整棵跳过 |
|---|---|
| 捕获值身份不变、体内无分支 | ✅ |
| 捕获一个**会变**的实例（如重建后的 `ChatMessageRowState`） | ❌ 整棵子树重跑 |
| 体内有 `return@AnimatedVisibility`（early return） | ❌ |
| 体内有 `if/else`、`if` 条件分组（哪怕条件恒假） | ❌ |
| 28 个稳定捕获（`String`） | ✅ |
| 捕获 `remember { @Composable { … } }` 的单个 lambda | ✅（但该 lambda 自己多占 1 个冷组合 scope） |

所以要把气泡分发壳也降到 0，只能把内容挪进「单次调用的子 composable」——那会给单行
冷组合预算 +1（24 → 25），而**预算是只许收紧的棘轮**，本轮主动放弃并把这一层记在这里。
`MessageRowBody` 的非重启版本（`@NonRestartableComposable`）试过，冷组合确实不涨，
但只把「正在被重跑的 content lambda」里的 first-level 调用从 2 个降到 0 需要它同时被记忆化，
两者不可兼得（实测数据：加子 composable = 冷组合 25 / 选中 6；不加 = 24 / 7）。

### 10.6 `measure-render.sh` 现在记录宿主负载

设备毫秒在共享宿主上没有分辨力（§9.1：长帧 85–90% 是 `UNKNOWN_DELAY`）。脚本现在：

- 测量开始/结束各记一次 1 分钟 load average 与核数，写 `build/reports/render/load.txt`；
- 报告顶部输出「测量可信度」：每核 load < 0.7 = 可信，< 1.0 = 边缘，≥ 1.0 = **不可信**
  （设备毫秒只作参考，回归只看 JVM scope 计数）；
- JVM 部分新增 `ChatDetailRowSelectionRecompositionTest` 的四行指标。

本轮实跑（同时有三个 worker 在跑构建）：10 核、load1 7.63 → 0.763/核 → 判定「边缘」，
再次印证了设备毫秒不能当门禁。

### 10.7 下一轮候选（按实测大小排）

1. **`ChatDetailTimelineRowInputs` 变更让所有可见行重组**：选中一行 = 3 行各 7 个 scope
   （39）。如果 `inputs` 能按 equals 跳过（或把 `selectedMessageIds` 用 `State` 传给行），
   这个数字会掉到 7 左右。这是本轮表格里最明显的「一行操作、多行买单」。
2. **每行冷组合 58（滚动 20 行 650）**：行内真实子组件（头像、发送者名、时间/状态/已读/响应）
   是主要成本，属结构性重排，风险高于收益，需要单独一轮。
3. pager 首帧 364、会话列表滚动 524 均未变化，维持第 8 轮基线。

## 11. 第 10 轮：选中一行不再让所有可见行重组（§10.7-1 落地）

### 11.1 结论先写

| 指标（JVM，GPU 无关） | 第 9 轮 | 本轮 | 说明 |
|---|---|---|---|
| 时间线 3 行，选中从 msg-0 移到 msg-1 | **39** | **11** | 只有新旧两行重组 |
| 时间线 3 行，空选 → 选中一行 | 18 | **7** | 只有这一行重组 |
| 时间线 8 行，同一次选中切换 | 48 | **16** | **不随可见行数增长** |
| 单行切选中态（装饰层） | 7 | 6 | 附带收益：已读脚注不再无条件组合 |
| 单行切搜索高亮 | 7 | 6 | 同上 |

### 11.2 根因：选择集在 **item lambda** 里被读

`ChatDetailTimelineRowInputs.from(...)` 在 `itemsIndexed` 的 item lambda 里构造，其中
`selectedMessageIds = drafts.selectedMessageIds` 是一次组合期状态读取。选中集一变：

1. 每个**可见** item 的 lambda 都被标脏；
2. 每个 item 重建一份 `inputs`（值不相等：选中集字段变了）；
3. `ChatDetailTimelineItem` → `ChatMessageRow` → 装饰层整条链重跑。

所以「选中一行」= 可见行数 × 7。

### 11.3 改法（一项 = 一个 commit）

1. `ChatDetailDraftState` 新增只读句柄 `val selection: State<Set<String>>`（`selectedMessageIds`
   保留为读写属性，内部走同一个 `mutableStateOf`）——句柄**身份跨重组不变**。
2. 选中集从 `ChatDetailTimelineRowInputs` 删除（字段 + `from(...)` 参数一并删）。
   item lambda 只传句柄，**不读值**。
3. 行内按 id 建派生状态：
   `val isSelected by remember(message.id, selection) { derivedStateOf { message.id in selection.value } }`。
   `derivedStateOf` 只在**本行**结果为真/假翻转时让读者失效，因此只有新旧两行进入重组。
4. 点击回调读 `selection.value`（点击时机，不在组合期，不产生订阅）。

### 11.4 门禁（3 条）

| 用例 | 断言 |
|---|---|
| `timelineSelectionMoveRecomposesOnlyOldAndNewRow` | 3 行、移动选中 ≤ 18（实测 11；改前 39） |
| `timelineFirstSelectionRecomposesOnlyTheSelectedRow` | 3 行、空选→选中 1 行 ≤ 8（实测 7；改前 18） |
| `timelineSelectionCostDoesNotScaleWithVisibleRows` | 8 行、同一次移动 ≤ 18（实测 16；改前 48） |

RED 证据（把行内改回「组合期读整个选择集」，即第 9 轮行为）：3 行空选→选中 1 行 **18**、
8 行移动 **48**，两条断言都失败；恢复 `derivedStateOf` 后 7 / 16 通过。

## 12. 每行冷组合 58 → 55：逐 scope 拆解

### 12.1 口径先说清

- **58** 是「一行**首次进入动画**时」的整行冷组合（测试用 `key(n)` 强制全新组合，第 0 行
  `animateEntry = true`）。
- **650** 是「逐行滚动 20 行」的累计：每滑进一行约 **32.5** 个 scope，不是 58 × 20。
  两者差在：入场动画（`AnimatedVisibility` 6 + `Transition.animateTo` 3）只在第一行付，
  滚动进来的行 `animateEntry = false`。

### 12.2 57 个 scope 的构成（`CompositionObserver.onScopeEnter` 抓调用栈归属）

| 归属 | 个数 | 说明 |
|---|---|---|
| `ChatMessageRow`（含其内联 Box/Column/Row 的 restart 组 + content lambda） | 11 | 行结构本身 |
| `AnimatedVisibility` 内部（`AnimatedEnterExitImpl` 等） | 6 | 只有入场动画那一行付 |
| `Transition.animateTo` | 3 | 同上，入场动画驱动 |
| `LazySaveableStateHolder.SaveableStateProvider` | 4 | LazyColumn 每项包装，框架固定成本 |
| `LazySaveableStateHolderProvider` | 3 | 同上（列表级，一次） |
| `LazyLayoutPinnableItem` | 3 | 框架固定成本 |
| `MessageBubble` / `Avatar` / `RichTextContent` | 3 / 3 / 3 | 气泡三层 |
| `LazyLayoutMeasureScopeImpl.compose` + `SkippableItem` | 2 + 2 | 框架固定成本 |
| `LazyColumn` / `LazyList` / `LazyLayout` | 1 × 3 | 容器 |
| `LazyListItemProviderImpl.Item` / `Item$lambda` | 1 + 1 | 框架固定成本 |
| `ChatDetailTimelineItem` / `TextBubble` / `LinkPreviewSlot` | 各 1 | 行入口 + 正文 |

**结论**：一行 ≈ 24 个「我们自己的」scope + ≈ 30 个 LazyColumn 框架 scope。框架部分
（SaveableState/ PinnableItem / Item / SkippableItem）无法从业务代码里省。

### 12.3 本轮能省的三处：条件调用

`DisappearCountdownLabel`、`ReactionSummaryRow`、`MessageActionRow` 都在函数体第一行
early-return，但**调用本身就是一个冷组合 scope**——普通消息行也照付。

| 调用点 | 改法 | 收益 |
|---|---|---|
| `TextMessageBubble` 阅后即焚倒计时 | `if (hasDisappearCountdown(message.expiresAt))` | −1 / 行 |
| `TextMessageBubble` 表情回应 | `if (message.reactions.isNotEmpty())` | −1 / 行 |
| `ChatMessageRow` 已读/状态脚注 | `if (shouldShowMessageActionRow(isOwn, groupReadCount))` | −1 / 行 |

判定抽成 `hasDisappearCountdown()` / `shouldShowMessageActionRow()`，函数体内仍用同一判定，
避免两处漂移。实测：

| 指标 | 改前 | 改后 |
|---|---|---|
| 滚动 20 行重组 | 650 | **600** |
| 整行冷组合（含 LazyColumn） | 58 | **55** |
| `MessageBubble` 冷组合 | 17 | **15** |
| `ChatMessageRow` 冷组合 | 24 | **21** |

### 12.4 没做的（以及原因）

- `AnimatedVisibility` 的 9 个 scope（6 + 3）只影响首行入场动画。要拆掉得把入场动画改成
  `graphicsLayer` + `Animatable`，并把气泡内容提出成子 composable——按第 9 轮实测，
  单次调用子 composable 会给冷组合 **+1**，收益 9 − 1 但需要重做动画与删除动画
  （`shrinkVertically` 是布局阶段），风险高于本轮收益，留待单独一轮。
- 框架固定成本（SaveableStateProvider 4 + PinnableItem 3 + Item/lambda 2 + SkippableItem 1
  + MeasureScope 1 ≈ 11/行）无法在业务侧消除。

## 13. pager 首帧 364 / 会话列表 524 的口径

### 13.1 524 不是首屏

`chatlist_scroll_20_rows = 524`：**20 次逐行 `scrollToItem`** 的累计 scope 进入，
每次滑进一行 ≈ 26 个。首屏（Robolectric 320×470dp，6 行可见）是 **167**。

### 13.2 364 是「两页会话列表首帧」

同一 harness（4 页 × 20 会话）实测：

| beyondViewportPageCount | scope | 构成 |
|---|---|---|
| 3 | 718 | 4 页 × 167 + pager 开销 |
| 1 | 364 | 2 页 × 167 + pager 开销 |
| 0 | 187 | 1 页 × 167 + pager 开销 |

即 364 ≈ 当前页 + 相邻页两份「会话列表首帧」。每页 167 里框架占 100 左右
（SaveableStateProvider/PinnableItem/Item/SkippableItem），业务行 6 ×（ChatListItem 7 +
Avatar 3 + UnreadBadge 4）。

### 13.3 改法：相邻页延到下一帧（§10.7-3 落地）

`MainTabPagerPolicy.BEYOND_VIEWPORT_PAGES` 保持 1（策略门禁不变），新增
`rememberDeferredBeyondViewportPages()`：首帧返回 0，`withFrameNanos` 之后的下一帧返回 1。

- 首帧组合：**364 → 187**（−49%）；
- 首帧已组合的相邻页数：**0**；
- 用 `withFrameNanos` 而不是普通 `LaunchedEffect`：后者可能在首帧绘制前就被
  Recomposer 应用，等于没延后。
- 相邻页在首帧没有可见像素，用户不可能在一帧内滑过去；第 2 帧就位。

门禁：

| 用例 | 断言 |
|---|---|
| `deferredWindowComposesNeighbourOnlyAfterFirstFrame` | 第 1 帧 `page-1` 不存在、`page-0` 存在；第 2 帧 `page-1` 存在 |
| `pagerInitialBeyondZero` | 首帧成本 ≤ 187（实测 187） |
| `productionPolicyOnlyPrecomposesOneNeighbour` | 策略常量仍为 1 |

### 13.4 没有可再延后的项

`ChatListUnreadBadge`（4 scope）已按 `hasUnread` 条件调用；`ContactItem`/`ChatListItem` 的
3 个 scope 是 `Avatar` 本体；`rememberFormattedChatTime` 早已是 `remember` 缓存的计算，
不是组合。把 `asState`/`produceState` 套到首帧会多一层 scope 且没有可延后的真实副作用。

## 14. 第 10 轮完整基线（`measure-render.sh`，宿主 0.20–0.26 load/核 → 可信）

| 指标 | 第 9 轮 | 第 10 轮 | 说明 |
|---|---|---|---|
| 会话列表滚动 20 行重组 | 524 | 524 | 未动 |
| 聊天详情滚动 20 行重组 | 650 | **600** | §12.3 三处条件调用 |
| 输入框每字符重组 | 14.2 | 14.2 | 未动 |
| 切底栏（含整页） | 157 | 157 | 未动 |
| 切底栏：仅底栏 | 21 | 21 | 未动 |
| 首帧 pager（预组合 3 页） | 718 | 718 | 策略常量对照 |
| 首帧 pager（预组合 1 页） | 364 | 364 | 改前口径 |
| **首帧 pager（相邻页延后一帧）** | — | **187** | 本轮新增，生产实际路径 |
| 首帧已组合的相邻页数 | — | **0** | 本轮新增 |
| 行层：裸 Text | 4 | 4 | 未动 |
| 行层：MessageBubble | 17 | **15** | §12.3 |
| 行层：ChatMessageRow | 24 | **21** | §12.3 |
| 行层：整行（含 LazyColumn） | 58 | **55** | §12.3 |
| 滑动回复回弹 30 帧 | 0 | 0 | 未回退 |
| 宽屏导航切 tab | 18 | 18 | 未动 |
| 胶囊 tab 切换 | 12 | 12 | 未动 |
| 切一行选中态 | 7 | **6** | §11 + §12.3 |
| 切一行搜索高亮 | 7 | **6** | 同上 |
| 对照：行正文变化 | 19 | 16 | 随气泡冷组合下降 |
| 时间线 3 行切一行选中 | 39 | **11** | §11 |
| **时间线 3 行空选→选中一行** | — | **7** | 本轮新增 |
| **时间线 8 行切一行选中** | — | **16** | 本轮新增（不随行数增长） |
| **联系人：单行冷组合** | — | **31** | 本轮新增页面 |
| **联系人：滚动 20 行** | — | **401** | 本轮新增页面 |

### 14.1 联系人页为什么用行级指标

`ContactsMainListArea` 需要整块 `ContactsUiState` + 20 多个回调，直接组合整个页面会把
「首帧」和「测试脚手架」混在一起。行级口径与聊天详情一致（`ContactItem` 就是真实行组件），
`31` 里 ≈ 11 是 LazyColumn 框架、20 是行本体（`Row` + `Avatar` + 两行 `Text` +
按压动画 2 个 scope）。

## 15. 第 11 轮：入场/删除动画不再用 `AnimatedVisibility`、四页基线补齐

### 15.1 结论先写

| 指标（JVM，GPU 无关） | 第 10 轮 | 本轮 | 说明 |
|---|---|---|---|
| 整行冷组合（含 LazyColumn） | 55 | **33** | §15.2 + §15.4 |
| `ChatMessageRow` 冷组合 | 21 | **15** | 同上 |
| `MessageBubble` 冷组合 | 15 | **14** | §15.4 无 URL 正文不组合预览槽 |
| 逐行滚动 20 行（聊天详情） | 600 | **480** | 每行 −6 |
| 切一行选中态（装饰层） | 7 | **4** | 顺带：行外壳少 2 个 scope |
| 时间线 3 行移动选中 | 11 | **7** | 同上 |
| 时间线 8 行同一次移动 | 16 | **12** | 仍不随行数增长 |
| 时间线 3 行空选→选中 | 7 | **5** | 同上 |
| 设置页：单行 / 滚动 20 行 | — | **36 / 540** | §15.5 新增 |
| 发现页：单行 / 滚动 20 行 | — | **76 / 1340** | 初量 79 / 1400，§15.6 优化后 |
| 群详情：单行 / 滚动 20 行 | — | **32 / 421** | §15.5 新增 |
| 通话记录：单行 / 滚动 20 行 | — | **35 / 475** | §15.5 新增 |

### 15.2 入场动画那 9 个 scope 到底是什么（实测是 17 个）

第 10 轮记账写着「`AnimatedVisibility` 6 + `Transition.animateTo` 3」——那只是
两项能直接归属的部分，没有写清它们**每个可见行都要付**。本轮用
`CompositionObserver.onScopeEnter` 抓调用栈逐条归属，冷组合一行（`animateEntry = true`）
里属于动画包装的共 **17** 个：

| scope（调用栈归属） | 个数 | 说明 |
|---|---|---|
| `AnimatedEnterExitImpl:717` | 5 | 每个可见行都进：`Layout` + `AnimatedVisibilityScope` 提供者 |
| `AnimatedEnterExitImpl:762` | 4 | content lambda 包装层 |
| `AnimatedVisibilityImpl:679` | 2 | `updateTransition` 宿主 |
| `AnimatedVisibility:132/133/134` | 3 | 入口 + 过渡规格（另一个实例在 content lambda 里） |
| `Transition.animateTo$animation_core` | 3 | 过渡动画（enter 的 fade/slide 共用一条 + exit） |

冷组合一行 55 → 34（−21）= 上面的 17 + 4 个「content lambda 被重新 invoke 导致的
行体二次进入」（旧栈里能看到 `ChatMessageRow:100 < ChatMessageRow$lambda$12`）。

关键实测：**`animateEntry = false` 的行同样是 55 个 scope**（与动画行相同）。
也就是说，那 17 个里除 `Transition.animateTo` 的 3 个以外，其余是「行内有个
`AnimatedVisibility` 就付」的固定成本——滚动进来的行一行不落地在付。

### 15.3 改法：两条 `Animatable`，读数全在绘制/测量阶段

`ChatMessageRow` 里把 `AnimatedVisibility` 换成：

- 入场：`Animatable(0f → 1f)`，`graphicsLayer { alpha = p; translationY = (1−p)·h/8; scale = 0.97 + 0.03p }`
  （等价于原来的 `fadeIn` + `slideInVertically(h/8)` + `scaleIn(0.97)`）；
- 删除：`Animatable(0f → 1f)`，`alpha = 1−p` 且在 `Modifier.layout` 的**测量阶段**
  按 `p` 收高度（等价于 `fadeOut` + `shrinkVertically`），粒子动效照旧接棒。

两处读数都在绘制/测量阶段，组合期一次不读 `.value`，所以动画推进不产生任何重组。
**没有引入子 composable**——第 10 轮预算的「单行冷组合 +1」并没有发生（内容不再
放在会被重新 invoke 的 content lambda 里，也就不需要往外提）。

删除动画不丢，用 `MessageRowAnimationTest` 证明（Robolectric NATIVE，真实绘制）：

| 用例 | 断言 | RED（把 `animateTo` 换成 `snapTo`） |
|---|---|---|
| `entryAnimationStillFadesTheRowIn` | 入场中途整层更浅（最深像素 62 → 中途更浅） | 「入场没有淡入」失败 |
| `removalAnimationShrinksTheRowBeforeItDisappears` | 高度逐帧 196→142→5→0，中途更浅 | 「没有逐帧收缩，高度序列 [196,0,0,…]」失败 |
| `removalFlagResetRestoresTheRow` | 删除标记回落高度恢复 | 仍通过（复位路径） |

### 15.4 为什么用「总账」而不是「单行」

判据是**逐行滚动 20 行的累计**，理由是那 17 个里 14 个是行内固定成本：

| 口径 | 第 10 轮 | 本轮 | 差额 |
|---|---|---|---|
| 单行冷组合（含容器） | 55 | 33 | −22 |
| 逐行滚动 20 行 | 600 | 480 | −120 |

两者不是同一个比例（−22 vs −6/行）：单行冷组合还包含只付一次的容器 scope，而滚动
才是用户真正会看到的成本。按「总账」记账，等价于承认「一行不播入场动画也照样付
包装成本」这个事实——这正是本轮收益的来源；如果只看单行，会低估 20 行里的重复项。

反驳「单行更小就够了」的另一个证据：**入场动画行的 17 个 scope 与不播动画的行同价**，
所以任何「只在播动画时付」的设计都必须先把包装从每个行里拿掉——也就是本轮做的事。
第 10 轮预估的「+1 冷组合」是为了把内容提出 content lambda；改用 `Animatable` 后
内容仍在行体内联，**连那 +1 都没付**。

### 15.5 气泡 15 / 行 21 的逐 scope 拆解（本轮之后 14 / 15）

`MessageBubble`（冷组合 14，含 2 个测试壳 scope，即生产 12）：

| scope | 个数 | 归属 |
|---|---|---|
| `MessageBubble` 函数体 | 1 | 分发壳 |
| `MessageBubble` when 分支组 | 2 | 类型分发 |
| `TextBubble` 函数体 | 1 | 文本气泡 |
| 发送者名 `Text` | 2 | 仅群聊且 `showSenderName` |
| `Avatar` | 1 | 仅对方消息且 `showAvatar` |
| `Avatar` 首字母 `Text` | 2 | 头像本体 |
| `RichTextContent` 函数体 | 1 | 正文 |
| 正文 `Text` | 2 | 正文本体（M3 `Text` + `BasicText`） |
| `LinkPreviewSlot` | 0（原 1） | 第 11 轮改条件调用 |

`ChatMessageRow`（冷组合 15）= 行体 1 + 气泡 12 + 测试壳 2。
第 10 轮的 21 里，另外 5 个是 `AnimatedVisibility` 包装（见 §15.2），本轮已去掉。

**还能不能合并**：能合并的只有「同一个调用点里的多个 `Text`」，每次合并省 2 个
scope。本轮找到并做掉的唯一一处是链接预览槽（条件调用，省 1）。其余候选都不可取：

- 把 `TextBubble` / `RichTextContent` 的第二次 `Text`（内嵌时间戳）并进正文：两者
  字号不同（12sp vs 正文），需要 AnnotatedString span——**这正是现在的实现**，
  已经是 1 个 `Text` 了，没有第二个可省；
- 合并 `TextBubble` 与 `RichTextContent`（内联掉它的 restart scope）：会让
  「翻译文案变化」也重跑整段正文，牺牲跳过粒度，等于用一个 scope 换真实重组量；
- `Avatar` 的在线点、`MessageActionRow`、`DisappearCountdownLabel` 早已是条件调用。

### 15.6 四页新基线，以及发现页为什么最差

`measure-render.sh` 现在跑 8 页，行级口径与联系人页一致（真实行组件 + LazyColumn 容器）：

| 页面 | 行组件 | 单行冷组合 | 滚动 20 行 | 每行 |
|---|---|---|---|---|
| 会话列表 | `ChatListItem` | — | 524 | 26 |
| 聊天详情 | `ChatDetailTimelineItem` | 33 | 480 | 24 |
| 联系人 | `ContactItem` | 31 | 401 | 20 |
| 设置页 | `SettingsItem` | 36 | 540 | 27 |
| 发现页 | `PostCard` | 76 | 1340 | 67 |
| 群详情 | `MemberRow` | 32 | 421 | 21 |
| 通话记录 | `CallHistoryRow` | 35 | 475 | 24 |

发现页是唯一「一个卡片 ≈ 3 条消息」的页面。逐 scope 归属（冷组合 59，不含 LazyColumn
容器 20，已去掉测试壳 3）：

| scope | 个数 | 归属 |
|---|---|---|
| `MaodouButton`（`Text` 样式 → M3 `TextButton`） | 10 | 评论按钮 |
| 两个 `IconButton`（分享 / 复制） | ≈9 | 底部操作行 |
| `AnimatedLikeButton` | 7 | 点赞（3 条 `animateFloatAsState` + 行体） |
| 时间行 `Text` | 2（原 6） | 本轮合并 |
| 作者块（`Avatar` 3 + 名字/状态/时间 5） | 8 | 头部 |
| 正文 `Text` | 2 | 卡片正文 |
| 其余（`Surface` / `Column` / 图片网格空分支 / 菜单） | ≈21 | 结构 |

本轮只做两处低风险改动（省 3/行）：

1. 「相对时间 · 已编辑 · 可见性」3 个 `Text`（样式颜色完全相同）→ 1 句
   `AnnotatedString`，分隔符用全 App 一致的「 · 」；
2. 收起的 `DropdownMenu` 也占一个冷组合 scope（它内部第一段才是 `expanded=false`
   早退）→ `if (menuExpanded)` 懒组合。

行为门禁 `ExplorePostCardBehaviorTest`：合并后仍是**一个**带「·」的节点且含可见性
文案、没有独立可见性节点；菜单未展开时不组合菜单项、点「更多」后照常弹出。
RED：两处改动退回后，`explore_row_cold` / `explore_scroll_20_rows` 两条上限与
「时间行合并」断言同时变红。

### 15.7 没做的、以及为什么

- **`MaodouButton` 的 10 个 scope（占卡片 17%）**：它是 M3 `TextButton` 的
  Mochi 包装，换成裸 `Row` + `clickable` 会丢 M3 的 ripple / 文本样式 / 最小触控
  语义，属于「为了 17% 换一个视觉与可达性回归」，本轮不动。
- **设置页的三层包装**（`SettingsItem` → `MaodouListRow` → `MochiListRow`，36 冷
  组合里 ≈3 是包装层）：要收只能改 Mochi 设计系统本身，超出渲染轮的范围。
- **链接预览的整卡渲染测试**：Robolectric 里没有登录态（`LinkPreviewPreferences`
  需要 `TokenManager` 的 userId）且预览需要网络缓存，本轮只做了谓词单测
  （`hasLinkPreviewCandidate`）+ 冷组合上限，没有做「卡片真的画出来」的语义断言。
- **设备毫秒**：本轮所有结论都来自 JVM scope 计数，没有跑 `gfxinfo`（宿主
  load 全程 5–12，设备毫秒在这个负载下没有分辨力，见 §4/§9.1）。

### 15.8 本轮最终实跑（`measure-render.sh`，宿主 0.59 /核 → 判定「可信」）

8 页回归表全部出自同一次运行（2026-12-08，10 核，load1 5.91 → 5.71）：

| 指标 | 值 |
|---|---|
| 会话列表滚动 20 行重组 | 524 |
| 聊天详情滚动 20 行重组 | 480 |
| 输入框每字符重组 | 14.2 |
| 切底栏（含整页）/ 仅底栏 | 157 / 21 |
| 首帧 pager（3 页 / 1 页 / 相邻页延后） | 718 / 364 / 187 |
| 行层：裸 Text / `MessageBubble` / `ChatMessageRow` / 整行 | 4 / 14 / 15 / 33 |
| 切一行选中态 / 搜索高亮 / 正文变化对照 | 4 / 4 / 13 |
| 时间线 3 行移动 / 3 行空选→选中 / 8 行移动 | 7 / 5 / 12 |
| 联系人：单行 / 滚动 20 行 | 31 / 401 |
| 设置页：单行 / 滚动 20 行 | 36 / 540 |
| 发现页：单行 / 滚动 20 行 | 76 / 1340 |
| 群详情：单行 / 滚动 20 行 | 32 / 421 |
| 通话记录：单行 / 滚动 20 行 | 35 / 475 |

设备侧（`gfxinfo` / 冷启动）本轮**没有测**，原因见 §15.7 最后一条。

## 16. 第 12 轮：设计系统层的 MaodouButton、发现页图标按钮、链接预览整卡测试

### 16.1 结论先写

| 指标（JVM，GPU 无关） | 第 11 轮 | 本轮 | 变化 |
|---|---|---|---|
| `MaodouButton` 自己的额外 scope（减裸 `Text`） | 10 | **4** | −6（−60%） |
| 发现页：单卡冷组合 | 76 | **62** | −14（−18%） |
| 发现页：滚动 20 行 | 1340 | **1060** | −280（−21%） |
| 发现页：每行 | 67 | **53** | −14 |
| 其余 7 页 | 见 §15.6 | 未变 | — |

发现页仍是全仓最差的一页，但「一个卡片 ≈ 3 条消息」的比例从 3.4 降到 2.6。

### 16.2 `MaodouButton` 的 10 个 scope 到底花在哪（实测逐 scope 归属）

用 `CompositionObserver.onScopeEnter` 抓调用栈，`MaodouButton(Text) { Text("评论 12") }`
冷组合一共 13 个 scope（含测试根 scope 1 个），其中按钮子树 12 个、裸 `Text` 子树 4 个，
所以「按钮自己的额外成本」= **10**，与 §15.6 的记账一致：

| scope（调用栈归属） | 个数 | 说明 |
|---|---|---|
| `MaodouMochiControlsKt:57` | 1 | `MaodouButton` 函数体 |
| `ButtonKt:430` | 1 | `TextButton`（只是转发给 `Button`） |
| `ButtonKt:122` | 1 | `Button` 本体（再转给 `Surface`） |
| `CompositionLocalKt:406` + `:408` | 2 | `Surface` 里的 `CompositionLocalProvider` 两层重载 |
| `SurfaceKt$Surface$2:236` | 1 | `Surface` 的 content lambda |
| `ProvideContentColorTextStyleKt:39` | 1 | `ProvideContentColorTextStyle` |
| `CompositionLocalKt:406` + `:408` | 2 | 它内部的 provider 两层重载 |
| `ButtonKt$Button$2$1:1121` | 1 | `Row` 的 content lambda |

也就是说：**10 个里只有 2 个是「我们的包装」，另外 8 个是 M3 三层按钮的内部结构**。
上一轮猜的「每层包了一个 Box/Row」只对了一半——真正的重复是
`TextButton → Button` 的一跳和两次 `CompositionLocalProvider` 的两层重载。

### 16.3 改法：自绘 `Box`，与 M3 的 `Surface + ProvideContentColorTextStyle` 等价

`MaodouMochiControls.kt` 里改成一条 `Box`：

```
Box(modifier.defaultMinSize(38dp).semantics{role}.minimumInteractiveComponentSize()
      .border?(outline).background(container).clip(capsule)
      .clickable(interactionSource, ripple(), enabled),
    propagateMinConstraints = true) {
    CompositionLocalProvider(LocalContentColor, LocalAbsoluteTonalElevation, LocalTextStyle) {
        Row(defaultMinSize(58,40).padding(contentPadding), Center, CenterVertically, content)
    }
}
```

逐项对齐（都能在 `material3-1.4.0-sources.jar` 里对上）：

| M3 原行为 | 本实现 |
|---|---|
| `ButtonColors.containerColor(enabled)`（1.4 已 internal）| `if (enabled) containerColor else disabledContainerColor`（其实现就是这一行）|
| `ProvideContentColorTextStyle` 的 `LocalTextStyle.current.merge(labelLarge)` | 同一句 `merge`（**不是**直接 provide `labelLarge`）|
| `Surface` 的 `LocalContentColor` / `LocalAbsoluteTonalElevation` | 同上，一次 provider |
| `Surface` 的 `border → background → clip` 顺序 | 同序 |
| `Row(defaultMinSize(58,40).padding(contentPadding))` | 同 |
| `Surface` 的 `childSemantics()` / `isContainer` | 未保留（内部 API；无语义属性，只影响遍历分组）|
| `ButtonElevation` 的 hover 阴影（1dp） | **未保留**（1.4 已 internal；触屏没有 hover，Focus/Pressed/Disabled 都是 0dp）|

### 16.4 像素证据：7 种样式逐像素一致

`MaodouButtonRenderTest` 把旧的 M3 调用链原样留在测试里当参考实现，同一个 `Box` 原点、
同一份内容、逐帧切换「旧 / 新」各画一次再比对（这样抗锯齿不会有 1 LSB 的差异）：

| 用例 | 结果 |
|---|---|
| Filled / Tonal / Outlined / Text / Destructive（enabled） | 0 像素差异 |
| Filled / Text（disabled） | 0 像素差异 |
| `ProvideTextStyle(红色 bodyLarge)` 下的 Text 样式 | 0 像素差异（证明是 merge 不是覆盖）|

守卫有牙：把 Outlined 的 `1.dp` 边框临时改成 `2.dp`，同一用例立刻报 **1422 个像素不一致**
（`首个差异 (22,12) ref=#ffffffff new=#fffefefe`），改回后归零。

### 16.5 设置页的三层包装：实测只有 1 个 scope，其余在 Mochi 库里

用同一套计数器量了「一层层剥」：

| 组合 | 冷组合 scope（含 LazyColumn item 脚手架） |
|---|---|
| `MochiListRow(title, onClick)`（库里的行，无内容） | 27 |
| `MaodouListRow(title, onClick)` | 32（**+5**）|
| `MaodouListRow(title, leadingIcon)` | 37（+5 是图标底 `MaodouLeadingIconTile`）|
| `SettingsItem(...)` | 38（**+1**）|

抓栈后 `MaodouListRow` 自己只占 1 个 scope（`MaodouMochiListKt:141`），另外 4 个来自它
调用的 `MaodouListDefaults.colors()` / 图标底等 composable。试过两条路都不成立：

- `inline fun MaodouListRow`：被编译器拒绝（4 个可空 `@Composable` lambda 形参必须 `noinline`）；
  加 `noinline` 后能编过，但只省 **1** 个 scope（32 → 31），换来全仓调用点内联膨胀，不值得。
- 把 `colors: MochiListColors = MaodouListDefaults.colors()` 改成可空默认值：**0 收益**（仍 32）。

所以「设置页三层 Mochi 包装」真正能动的只有 `SettingsItem` 那 1 个（36 → 35，滚动 540 → 520），
其余 27 是 `io.github.feice11:mochi-compose:0.3.0` 的二进制行内部成本——不是本仓能改的，
也不是「每层一个 Box」那种结构。本轮不动，留作设计系统升级（换 Mochi 版本）时的核对项。

### 16.6 发现页：`IconButton` 是第二个大头（每行 −8）

`§15.6` 记的「两个 `IconButton` ≈9」其实偏小：单个 M3 `IconButton` 实测 **9 个 scope**
（`IconButton` → private `IconButtonImpl` 两层 + content lambda），自绘 `Box` 版是 **5**。

新增 `Modifier.maodouIconButton(onClick)`：`minimumInteractiveComponentSize()` + `size(40dp)`
+ `clip(circle)` + `clickable(ripple, role=Button)`，内容由调用方写进
`Box(contentAlignment = Center)`。做成 `Modifier` 而不是 composable，是因为多一层
composable 就多一个 scope，等于把省下的还回去。

| 项 | 改前 | 改后 |
|---|---|---|
| 单个图标按钮 | 9 | 5 |
| 发现页单卡 | 70 | 62 |
| 发现页滚动 20 行 | 1220 | 1060 |

证据：
- 整卡 PNG 前后逐像素对比 **0 / 921600** 差异（720×1280，同一 post、同一字宽，文件大小也相同）；
- `ExplorePostCardBehaviorTest` 新增「分享回调 / 复制写入剪贴板」两条，证明换成 `Modifier` 后
  点击仍然到得了回调（`更多` 菜单原有的懒组合用例继续通过）。

### 16.7 链接预览的整卡测试（补第 11 轮欠的）

`LinkPreviewSlotRenderTest`（Robolectric NATIVE）用三件假东西把整张卡画出来：

| 假件 | 做法 |
|---|---|
| 登录态 | `CurrentSession.override = { SessionSnapshot("test-token", "test-user-1") }` |
| 预览数据 | `LinkPreviewRepository.seedForTest(url, preview)`（走同一个 `sanitizeUrl`，不发网络）|
| 图片 | `Coil.setImageLoader(...)`，`Interceptor` 返回红色 drawable 并记录请求 URL |

一条实现改动是必需的：`LinkPreviewPreferences` 原来直接读
`TokenManager.getInstance(ctx).getUserId()`，而沙箱里 `EncryptedSharedPreferences` 读不出来
（`getUserId()` 恒为 null，`isEnabled` 恒 false，卡片永远不渲染）。改成读
`CurrentSession.ownerUserId()`——这正是仓里注释写的「进程内唯一身份读取点」，生产行为不变
（`CurrentSession` 无 override 时仍然回落到 `TokenManager`）。

断言：有 URL 时站点/标题/描述/图片四个节点都在、且假加载器真的收到了图片 URL；无 URL 时不出卡；
账号级开关关掉后即使有 URL 也不出卡。守卫有牙：把 `enabled = userEnabled && …` 改成忽略用户开关，
第 3 条立刻变红。

### 16.8 通话记录（35 / 475）：量到的是地板，没有再压

逐 scope 抓栈（`CallHistoryRow` 一行 + LazyColumn item）：

| 部分 | scope |
|---|---|
| LazyColumn item / 测试脚手架 | 9 |
| `CallHistoryRow` 函数体 | 1 |
| 三个 `Icon`（呼入呼出 / 视频 / 回拨） | 3 × 3 = 9 |
| 两个 `Text`（名字 / 状态行） | 2 × 2 = 4 |
| `Column` + `Row` 结构 | 其余 |

每个 `Icon` 固定 3 个 scope（`Icon` → `rememberVectorPainter` → `Icon(painter)` + `Box`），
这就是 9 个。试着把「图标圆底 `Box { Icon }`」收成一个
`Icon(modifier.size(40).background(...).padding((40-20)/2))`：**scope 数 35 → 35，一个没少**
（`Box` 与它的内容 lambda 本来就不单独成 scope），像素 0 差异。既然数量没变，这个改动没有
留在代码里——本轮不给「看起来更扁平」但不能被指标证明的改动记账。

要再往下压只能绕过 M3 `Icon`（自己把 vector 画进 Canvas），代价是 tint / `contentDescription`
/ RTL 全部重写，属于「换一个语义实现」而不是渲染优化，不做。

### 16.9 本轮最终实跑

`./run-tests.sh --jvm` + `./gradlew checkArchitecture` + `:app:testDebugUnitTest` + `:app:lintDebug`
四项在 3 个提交上分别通过（`:app:testDebugUnitTest` 全量约 11 分钟）。行级数字全部来自
`PageBaselinesTest` / `MaodouButtonRenderTest` 的同一次 JVM 运行，没有引用宿主负载下的设备毫秒。

| 指标 | 值 |
|---|---|
| `MaodouButton` 额外 scope | 4 |
| 发现页：单卡 / 滚动 20 行 | 62 / 1060 |
| 设置页：单行 / 滚动 20 行 | 36 / 540（未变，见 §16.5）|
| 通话记录：单行 / 滚动 20 行 | 35 / 475（未变，见 §16.8）|
| 群详情：单行 / 滚动 20 行 | 32 / 421（未变）|
| 联系人：单行 / 滚动 20 行 | 31 / 401（未变）|
| 聊天详情：单行 / 滚动 20 行 | 33 / 480（未变）|
| 会话列表滚动 20 行 | 524（未变）|

## 17. 第 13 轮：8 页排序、前 3 名的地板证据、对象分配维度

本轮做三件事：把 8 页基线排成一张表找出前 3 名；对前 3 名做逐 scope 抓栈判断还有没有空间；
新增「滚动 20 行分配多少字节」这个维度，并把业务侧能省的对象逐一实测。

### 17.1 8 页基线，按「每行 scope」排序

单行口径见 §15.6（真实行组件 + LazyColumn 容器）；「每行」= 滚动 20 行 ÷ 20。

| # | 页面 | 行组件 | 单行冷组合 | 滚动 20 行 | 每行 |
|---|---|---|---|---|---|
| 1 | 发现页 | `PostCard` | 62 | 1060 | **53.0** |
| 2 | 设置页 | `SettingsItem` | 36 | 540 | **27.0** |
| 3 | 会话列表 | `ChatListItem` | — | 524 | **26.2** |
| 4 | 聊天详情 | `ChatDetailTimelineItem` | 33 | 480 | 24.0 |
| 5 | 通话记录 | `CallHistoryRow` | 35 | 475 | 23.8 |
| 6 | 群详情 | `MemberRow` | 32 | 421 | 21.1 |
| 7 | 联系人 | `ContactItem` | 31 | 401 | 20.1 |

（第 13 轮实跑与 §16.9 一致：`PageBaselinesTest` + `RenderBaselineReportTest` 同一次 JVM 运行。）

### 17.2 第 1 名：发现页 52 个 scope 的逐条归属（本轮实跑抓栈）

`CompositionObserver.onScopeEnter` 里取 `Throwable().stackTrace`，归因到「第一个
App / M3 / Foundation / Mochi 帧」。冷组合一张卡（含 LazyColumn item 脚手架）共 52 个 scope：

| scope | 个数 | 归属 |
|---|---|---|
| `TextKt.Text` + `BasicTextKt.BasicText`（6 个 Text × 2） | 12 | 名字 / 在线 / 状态·时间 / 正文 / 点赞数 / 评论数 |
| `IconKt.Icon` 两个重载（5 个图标 × 2） | 10 | 更多 / 点赞 / 评论 / 分享 / 复制 |
| `Box` | 5 | 菜单锚点、两个图标按钮的居中 Box、头像 Box 等 |
| LazyColumn item 脚手架（`LazyListItemProviderImpl` / `PinnableItem` / `SaveableStateProvider` 等） | 9 | 不属于卡片 |
| `MaodouButton`（外层 + 内容 lambda） | 4 | 评论按钮（第 12 轮 10→4） |
| `Surface`（外层 + 内容） | 3 | 卡片 / 按钮 |
| `IconButtonImpl`（外层 + 内容） | 3 | 更多（第 12 轮 9→5，另一个是 `IconButton` 包装） |
| `Avatar` / `AnimatedLikeButton` / `PostCard` 本体 | 3 | 各 1 |

### 17.3 前 3 名还有没有空间：逐项判据

- **发现页（53.0/行）**：卡片本体 43 个 scope 里，**12 个是 Text、10 个是 Icon**——这两类
  已是「一个 `Text` 2 个 scope、一个 M3 `Icon` 2 个 scope」的硬底（§15.5 / §16.8）。
  剩下能动的只有结构节点：`Box` 5 个是 `DropdownMenu` 锚点与 `contentAlignment` 必需，
  `Surface` / `IconButton` / `MaodouButton` 都在 M3/Mochi 内部。**判地板。**
- **设置页（27.0/行）**：第 12 轮已实测三层包装（`SettingsItem` → `MaodouListRow` →
  Mochi `ListRow`）里自己只占 1 个 scope，其余在 Mochi 库内（§16.5）。**判地板。**
- **会话列表（26.2/行）**：一行 = 头像 3 + 标题/预览/时间/未读 4×2 + 状态图标 2 + 容器。
  `rememberFormattedChatTime` 早已缓存（§14），没有可合并的同样式相邻 Text。**判地板。**

结论：前三名都到了「零件本身」的下限，继续压只能改 M3/Mochi 实现或减少信息密度，
不属于渲染轮的范围。

### 17.4 新维度：滚动 20 行的对象分配

#### 17.4.1 方法：为什么不是 `dumpHprofData` / Studio tracker / JFR

- `Debug.dumpHprofData` 给的是**存活对象快照**，不是「这段时间一共分配了多少」；滚动刚结束
  时大量临时对象已被 GC，数字只反映「刚好还没死」的那一小撮。
- Android Studio 的 allocation tracker 不可脚本化，没法进 CI/回归表。
- JFR 的 `jdk.ObjectAllocationInNewTLAB` 在本仓库的 JDK 21 上**栈深度只有 5 帧**
  （`stackdepth=128` 也不生效），拿不到 App 帧，只能看到 Robolectric 引导期的分配。

因此改用 HotSpot 的线程级精确计数：`com.sun.management.ThreadMXBean.getCurrentThreadAllocatedBytes()`。
Robolectric 的组合/布局都在测试线程上跑，两次读数之差就是**这段窗口里真实分配的堆字节数**
（精确值，不是采样）。单测编译在 android.jar 上，`java.lang.management` 不可见，按名字反射取。

口径：先滚 20 行预热（把字体、图片加载器、懒加载的一次性成本摊掉），再连测 3 个 20 行窗口
取中位数。同机重复跑：同一版本两次运行的差 <0.05%，窗口间差 <1%（第一个窗口偏高，含残余一次性成本）。

#### 17.4.2 三页基线（本轮实测，改前）

| 页面 | 单行 | 滚动 20 行 | 3 个窗口样本（B/行） |
|---|---|---|---|
| 发现页 | 318.6 KB | **3.97 MB** | 253011 / 208288 / 206526 |
| 会话列表 | — | **6.11 MB** | 320316 / 320532 / 319781 |
| 聊天详情 | — | **3.21 MB** | 168534 / 168489 / 167812 |
| 发现页「纯重组 20 卡」（内容不变，只换 `testTag` 让 body 重跑） | 88.7 KB | 1.69 MB | 88721 / 88718 / 88718 |

#### 17.4.3 单卡 318 KB 花在哪：组件预算

同一次 JVM 运行，20 个实例冷组合取平均：

| 组件 | 分配 |
|---|---|
| `Text`（bodyLarge，一行正文） | 16.3 KB |
| `Text`（labelSmall，时间行） | 15.4 KB |
| M3 `Icon`（16dp） | 12.8 KB |
| `Avatar`（MD，首字母渐变） | 49.3 KB |
| `AnimatedLikeButton` | 67.0 KB（其中 3 个 `animateFloatAsState` ≈ 12 KB，`noMotion` 下 48.7 KB） |
| `DateUtils.getRelativeTimeSpanString(...).toString()` | 945 B |
| `buildAnnotatedString`（5 段） | 360 B |
| `ExploreFeedPolicy.formatCount(1234)`（内部 `String.format`） | 824 B |
| `"赞" + " " + count` 拼接 | 880 B |
| `BorderStroke(...)` | 56 B |

一张卡 7 个 Text、5 个 Icon、1 个头像、1 个点赞按钮——**业务自己 new 的对象只有
≈3.9 KB/卡（1.2%）**，其余是 Compose 运行时、文本排版（每段一次 `Paragraph`）与节点构建。

#### 17.4.4 试过的省法：A/B 结果（不采纳）

按「把每次重组都要 new 的 4 类对象缓存起来」改了一版（`remember` 键 = 内容快照，
相对时间按分钟粒度刷新），实测：

| 指标 | 改前 | 改后 | 结论 |
|---|---|---|---|
| 发现页滚动 20 行 | 208,288 B/行 | 220,736 B/行 | +6.0%，方向相反 |
| 发现页单卡冷组合 | 318,646 B | 339,835 B | +6.7% |
| 发现页纯重组 20 卡 | 88,718 B/卡 | 91,095 B/卡 | +2.7% |

`remember` 自身很便宜（隔离探针：`Text` + 5 键 `remember` 只比内联多 224 B），但整体是**净负**，
机制未查清（怀疑与 content lambda 的捕获集合变化打断了 `Surface` 的跳过有关，未验证）。
按「实测没收益就不合」的纪律，这版**没有进仓库**。

#### 17.4.5 结论与下一步的唯一杠杆

分配这个维度上，**业务侧已经到地板**：可省的 4 类对象合计 3.9 KB/卡，把它全删掉也只占
滚动路径的 1.2%、重组路径的 4.4%，而实测连这个都测不出来（改动方向还是反的）。
要再往下压只有一个杠杆：**减少 Text / 图标节点数量**（= 同时减 scope），而不是缓存对象——
那属于「减信息密度」或「绕开 M3 组件」，本仓库不做。

#### 17.4.6 平台差异声明

以上字节数是**宿主 JVM（Robolectric + Skia + JDK 21）**的分配量，不是 ART 设备堆。
对象种类与组合逻辑一一对应，所以**同一台机上的前后对比可信**；绝对值不要当设备
`dumpsys meminfo` 的增量读（ART 的 `Paragraph`、字体缓存实现与宿主不同，量级通常更小）。
本轮没有在真机/模拟器上做 ART side 的分配测量（`Debug` 的全局分配计数在 ART 上是空实现，
Studio tracker 不可脚本化，perfetto heapprofd 需要 `trace_processor` 才能出表，本机没有装）。

### 17.5 新守卫：`AllocationBaselineTest`

`app/src/test/java/com/maodouchat/perf/AllocationBaselineTest.kt` 记录 5 个指标：

| 指标 | 单独跑本类（中位数） | 全量 `:app:testDebugUnitTest` 里 | 上限 |
|---|---|---|---|
| `explore_cold_20_cards_alloc` | 318,646 B/卡 | — | 1,200,000 |
| `explore_scroll_20_rows_alloc` | 208,288 B/行 | **353,119 B/行** | 1,000,000 |
| `explore_recompose_20_cards_alloc` | 88,718 B/卡 | — | 500,000 |
| `chatlist_scroll_20_rows_alloc` | 320,316 B/行 | — | 1,200,000 |
| `chatdetail_scroll_20_rows_alloc` | 168,489 B/行 | — | 900,000 |

上限只抓「数量级」回归（≈观测值 ×3），不是逐项棘轮。原因是实测发现**同一份代码的分配字节数
会随测试套件上下文变化**：发现页滚动单独跑本类是 208,288 B/行，放进全量
`:app:testDebugUnitTest`（前面已跑过几十个测试类）同一指标变成 353,119 B/行，+70%；
全部 5 个指标都被抬高 1.1–1.7 倍（会话列表 320→401 KB，聊天详情 168→275 KB，单卡 319→491 KB）。
字节数对宿主 JVM、字体/排版缓存状态、TLAB 划分都敏感，跨机器更不可比。需要精确前后对比时
单独跑本类（`--tests com.maodouchat.perf.AllocationBaselineTest`）；逐项收紧的棘轮仍是 scope 表。

### 17.6 本轮最终实跑

| 项 | 结果 |
|---|---|
| `:app:testDebugUnitTest --tests AllocationBaselineTest` | 5/5 通过（capped） |
| `PageBaselinesTest` / `RenderBaselineReportTest` 8 页 scope 表 | 与 §16.9 一致，无变化 |
| 生产代码 | **零改动**（唯一尝试的缓存版实测净负，已回退）|

## 18. 测量可信度：Robolectric 默认模式量不了文本行高（第 22 轮）

### 18.1 现象

同一通知设置行（带开关 + 单行副标题）：

- 设备 `emulator`（1080×2424 / 420dpi）：`188px ÷ 2.625` = **71.62dp**；
- Robolectric `w411dp-h891dp-xxhdpi` + 默认图形模式：**57.33dp**。

差 14.29dp。第 22 轮逐层测量后确认，这不是取整，也不是少了某个 modifier，而是
**Robolectric 默认的 LEGACY 图形模式没有真实字体度量**。

### 18.2 根因证据

LEGACY 模式下直接构造 `android.graphics.Paint`：

| `textSize` | `fontMetrics.ascent / descent` | `measureText("Message sounds")` | `measureText("消息提示音")` |
| --- | --- | --- | --- |
| 14sp | 0 / 0 | 14 | 5 |
| 16sp | 0 / 0 | 14 | 5 |
| 20sp | 0 / 0 | 14 | 5 |
| 42sp | 0 / 0 | 14 | 5 |
| 52sp | 0 / 0 | 14 | 5 |

`@GraphicsMode(NATIVE)` 下同一组尺寸的字体盒高为 16.41 / 18.75 / 60.94，
宽度为 105 / 120 / 396，随字号线性增长。换到 Compose 层，LEGACY 的任意文本节点
都退化成 **35px 高、约 5px 宽**的盒（`onNodeWithText(...).getUnclippedBoundsInRoot()`
在 14sp 与 52sp 上给出相同的 5×35px）。

所以 57.33dp = `2 × 35px ÷ 3.0`（xxhdpi）+ `4dp` 副标题间距 + `30dp` Mochi 上下内边距；
NATIVE + 420dpi 下同一行 = **71.61905dp**，与设备 71.62dp 差 0.001。

### 18.3 规则（从第 22 轮起生效）

1. **依赖文本行高的几何守卫必须用 `@GraphicsMode(GraphicsMode.Mode.NATIVE)`**，
   且 `@Config` 的 `qualifiers` 用设备同密度（本仓库设备口径 `w411dp-h891dp-420dpi`）。
   不加 NATIVE 的文本行高测量视为无效，不得作为 parity 证据。
2. **`jvm-anchor` 标注**：只有 JVM 锚点、没有设备实测的几何项，测试名或 KDoc 必须写
   `jvm-anchor`，文档里也不得写「与设备一致」。
3. **字体的脚本差异**：NATIVE + 420dpi 对 Latin 文案可复现设备值；CJK 文案在 JVM 上
   回退到 Noto Sans CJK，行盒比同字号的 JVM 英文高（20sp 时 66px vs 英文 52px）。
   设备侧本轮只采到英文文案，没有 CJK 设备值，所以 CJK 量出来的 81.52dp 不能当设备值。
   设置页的设备基线一律用英文默认文案。
4. **文本撑开的行高只能以设备为准的场合**：若某行由多行 CJK 文本撑开，JVM 数值只能当
   回归锚（relative anchor），不能声称绝对 dp 与设备一致。

### 18.4 已修正的守卫

| 测试 | 改前 | 改后 |
| --- | --- | --- |
| `SettingsSecondaryRowGeometryTest` | `xxhdpi` + LEGACY；通知行 57.33 / 62dp；`≤64dp` 上限 | NATIVE + `420dpi`；通知行 **71.619 / 91.810 / 71.619dp**，±0.2dp 钉死 |
| `SettingsRowTextMetricsDiagnosticTest` | 不存在 | 4 条：NATIVE Paint 随字号、LEGACY Paint 恒 0、英文通知行 71.61905、LEGACY 随密度退化 |
| 联系人 / 通话 / 会话三条设备实测守卫 | `xxhdpi` + LEGACY | 本轮在 NATIVE + 420dpi 下**原断言全部通过**，未改数值（证明它们不是假一致） |

### 18.5 未完成

账号安全 `InfoRow` 的 50dp 设备复核未完成（`emulator-5556` 因 AVD 单实例锁无法启动，
共享 `emulator-5558` 上装的是第 19 轮 50dp 提交之前的旧 APK）。该项仍标
`jvm-anchor`，NATIVE/420dpi 实测 49.904755dp，待设备复核后再升级为 A 级证据。

### 18.6 CI 预算：Android job 的 35 分钟上限只够 1m33s 余量（第 22 轮实测）

第 22 轮的 `9bcf38435` 推送后，Android job 两次 attempt 都在 **35m15s** 被
`timeout-minutes: 35`（`.github/workflows/ci.yml`，原第 142 行）掐掉，看起来像代码红，
其实**所有测试、lint、assemble 都是 success**，被掐的是最后一步 `Verify release APK dry-run`。

| attempt | job 墙钟 | Compile and test Android | Lint | Assemble debug | Verify release APK dry-run | 结论 |
| --- | --- | --- | --- | --- | --- | --- |
| 成功（run 48120830716） | 33m27s | 20m06s | 3m38s | 51s | 6m50s | success，余量仅 **1m33s** |
| 失败 1（run 48127789136 attempt 1） | 35m15s | 22m12s | 4m39s | 1m07s | 跑到 4m18s 被掐 | cancelled |
| 失败 2（同上 attempt 2） | 35m15s | 22m16s | 4m59s | 1m10s | 跑到 4m34s 被掐 | cancelled |

> run 48120830716 的 head 是 `94a6006e4`；两次失败重跑是**只改文档**的 `9bcf38435`。
> 两次的区别只有文档，所以耗时差是 runner 负载波动，不是代码变慢。

前两条与 `Android Instrumented`（45 分钟）之间的差异只是预算，不是代码。按「最慢 Compile
22m16s + Release 冷构建 8m + 其余 4m ≈ 34m」估算，45 分钟留约 3m 余量；第 22 轮已把
`android` job 提到 45 分钟，并在 workflow 注释里写明上述实测构成与余量来源。

**改后验证**（两次都 success，说明 35 分钟不够、45 分钟够）：

| run | head | Android job 墙钟 | Compile | Verify release | 45 分钟余量 |
| --- | --- | --- | --- | --- | --- |
| 48144091944 | `c9fd578aa` | **37m32s** | 21m46s | 8m02s | 7m28s |
| 48151728942 | `6fa04bfba` | **29m28s** | 18m09s | 5m52s | 15m32s |

同一份代码的墙钟在 **29m28s–37m32s** 之间波动：37m32s 那次在旧上限下必红，
29m28s 那次也只比旧上限快 5m32s（而 Release 步骤本身就要 5m52s 以上）。
也就是说 35 分钟对这份代码没有稳定余量，问题在预算而不是代码。
