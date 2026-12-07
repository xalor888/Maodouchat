# 渲染性能基线（Ralph 循环第 2 轮）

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
