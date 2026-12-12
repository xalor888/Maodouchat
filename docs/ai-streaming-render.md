# AI 流式输出与会话列表渲染基线（第 21 轮）

本记录对应第 21 轮对 AI 对话页流式输出热路径的量化、重构与守卫验证，以及补齐此前因工作树缺少 `scripts/measure-render.sh` 而未落盘的 AI 会话列表滚动基线。

## 1. 改前现状与问题链路

在修改前，AI 流式回答每收到一个 `AgentTurnEvent.TextDelta`（模型常见 20–60 tokens/s）都会走完下面整条链路：

1. **服务侧 O(n²) 字符串拼接与逐 token 写状态**
   - `app/src/main/java/com/maodouchat/ai/agent/MaodouAgentService.kt`：
     `is AgentTurnEvent.TextDelta -> streamingText.value += event.text`
   - 每次增量都在主线程拷贝整段已生成文本生成新 `String`（长回答时字符拷贝成本为 O(n²)），并且立即触发一次 Compose `MutableState` 写入。
2. **Screen 顶层订阅并在 ContentPane 外层消费**
   - `app/src/main/java/com/maodouchat/ui/screen/ai/MaodouAgentScreen.kt` 在顶层读取 `MaodouAgentService.streamingText.value`，并同时传入 `LaunchedEffect(messages.size, streamingText)` 与 `AgentContentPane(..., streamingText = streamingText, ...)`。
   - `app/src/main/java/com/maodouchat/ui/screen/ai/MaodouAgentContentPane.kt` 在 `AgentContentPane` 外层作用域中直接用 `streamingText.isBlank()` 判断空态、用 `streamingText.isNotBlank()` 决定是否挂载 `AgentStreamingBubble(streamingText)`。
3. **后果**
   - 流式期间每秒 20–60 次触发 `MaodouAgentScreen` 与 `AgentContentPane` 外层作用域整块重组（含 `AgentTopBar` 参数传递、空态判断与 `LazyColumn` 容器），而不是只更新流式气泡内部的文本节点。

## 2. 改法设计

### 2.1 服务侧：`AgentStreamingBuffer` 增量缓冲 + 32ms 帧节流

新增 `app/src/main/java/com/maodouchat/ai/agent/AgentStreamingBuffer.kt`（通过可注入时钟 `nowMs` 与帧调度器 `StreamingFlushScheduler` 解耦测试与主线程 `Handler`）：

- **内部 `StringBuilder` 累积**：`append(delta)` 直接追加进内部 `StringBuilder`，消除长回答逐增量 `String` 拼接的 O(n²) 拷贝。
- **首块直出 + 32ms 窗口合并 + 尾缘兜底刷新**：
  - 流式首块（或距离上次发布已 `>= 32ms`）立即发布到 `streamingText.value`，保证首字无延迟。
  - 32ms 窗口内的后续增量只更新 `StringBuilder` 并标记 `dirty = true`，仅注册**一个**尾缘延迟回调（`delay = 32ms - elapsed`）；窗口内多条 delta 合并为最后一次快照。
- **独立 `hasStreaming` 布尔状态**：在 `AgentStreamingBuffer` 与 `MaodouAgentService` 中维护 `hasStreaming: MutableState<Boolean>`，仅在 `snapshot.isNotBlank()` 发生 `false ↔ true` 跃迁时写入一次，供空态判断与列表占位使用。
- **立即清理/结算**：`AssistantFinal`、`cancelTurn()`、`switchSession()` 调用 `clear()`，立即取消挂起回调、清空 `StringBuilder`、把 `streamingText` 与 `hasStreaming` 复位，防止旧会话或已取消轮次的延迟刷新回写；`NeedsApproval` / `Failed` 调用 `flush()` 保证已收到的增量不丢失。
- **公开 API 兼容**：`MaodouAgentService.streamingText` 保持 `MutableState<String>` 类型与原有外部读写语义不变。

### 2.2 UI 侧：只让流式气泡文本订阅 `State<String>`

- `MaodouAgentScreen.kt` 改为只读取 `MaodouAgentService.hasStreaming.value`，`LaunchedEffect(messages.size, hasStreaming)` 仅在消息条数或流式状态出现/消失时滚动到底部；将 `hasStreaming` 与 `MaodouAgentService.streamingText`（`State<String>` 引用，不拆 `.value`）传给 `AgentContentPane`。
- `MaodouAgentContentPane.kt` 接收 `hasStreaming: Boolean` 与 `streamingText: State<String>`，空态与占位判断只读 `hasStreaming`，**不使用 `derivedStateOf`**（规避本仓 compose-runtime 1.11.1 已知问题）。
- `MaodouAgentBubbles.kt` 中 `AgentStreamingBubble(textState: State<String>)` 将 `textState.value` 的读取下沉到私有子组合函数 `AgentStreamingBubbleText`，确保只有流式气泡文本节点在刷新，外层 `AgentContentPane` 与消息列表不重组；保留 `AgentStreamingBubble(text: String)` 重载兼容既有测试调用。

## 3. 测量方法与基线数字（JVM / Robolectric 实测）

- **测试环境**：Robolectric（SDK 34，设备限定符 `w411dp-h891dp-xxhdpi`）+ `createAndroidComposeRule<ComponentActivity>()`；使用无新依赖的 `RecompositionCounter`（`app/src/test/java/com/maodouchat/ui/screen/ai/RecompositionCounter.kt`）统计 Composable 作用域进入/提交次数，服务侧使用 `FakeClockAndPump` 注入虚拟时钟与帧泵（不依赖真实 `Thread.sleep`）。
- **测试文件**：
  - 服务侧：`app/src/test/java/com/maodouchat/ai/agent/AgentStreamingBufferTest.kt`
  - UI 与基线：`app/src/test/java/com/maodouchat/ui/screen/ai/AgentStreamingRecompositionTest.kt`

### 3.1 核心基线数字（改前 vs 改后）

| 测量项 | 口径 | 改前 | 改后 |
| --- | --- | --- | --- |
| 单条气泡冷组合 | `AgentMessageRow` 首次组合作用域进入/提交次数 | `1` 次进入 / `1` 次提交 | `1` 次进入 / `1` 次提交 |
| 滚动 20 条消息累计 | `w411dp-h891dp-xxhdpi` 下 20 条消息从 `index=0` 滚到底部（`firstVisible: 0 → 10`） | 首屏可见 `10` 条，累计 item 组合 `13 → 20` 次，`AgentContentPane` 外层重组 `0` 次 | 同左（`13 → 20` 次，`AgentContentPane` 外层重组 `0` 次，未发现回归） |
| 200 个 `TextDelta`（各 2 字符）流式期间 | `AgentContentPane` 外层作用域重组次数（20 条消息 + 流式气泡） | `200` 次（`totalEntries=201`） | `0` 次（`Screen` 外层亦为 `0` 次；全量 402 字完整显示） |
| 200 个 `TextDelta` 服务侧发布（2ms/delta，400ms） | `streamingText` 状态写次数与 `hasStreaming` 写次数 | `200` 次 | `≤ 14` 次（`hasStreaming` 仅写 `1` 次） |
| 同帧突发 200 个 `TextDelta` | 同一时间戳连推 200 次 + 推进 1 个 32ms 帧 | `200` 次 | `2` 次（首条 1 次 + 尾缘合并 1 次） |
| 流式期间每秒重组次数（50 tokens/s，20ms/token） | `AgentContentPane` 外层 / 文本订阅节点每秒进入次数 | 外层 `50` 次/s（无节流+传 String） | 外层 `0` 次/s；气泡文本订阅 `25` 次/s（≤ 32ms 上限） |

### 3.2 回退证明（实测均转红）

- **UI 回退**：把 `MaodouAgentContentPane.kt` 改回在外层读取 `streamingText.value` 并向 `AgentStreamingBubble` 传 `String`（保持服务侧 32ms 节流不变）：
  - `streaming200DeltasMustNotRecomposeContentPaneOuterScope` 失败：`流式期间 ContentPane 外层重组次数必须为 0 expected:<0> but was:<100>`；
  - `measureStreaming50TokensPerSecondRate` 失败：`expected:<0> but was:<25>`。
- **服务侧回退**：将 `AgentStreamingBuffer.DEFAULT_PUBLISH_INTERVAL_MS` 设为 `0L` 关闭节流：
  - `throttles200DeltasAndPreservesCompleteConcatenatedText` 失败：`发布次数应受帧间隔上限约束，实际=200`。

## 4. 节流窗口选择与架构取舍

### 4.1 为什么选 32ms 节流窗口

- 模型输出通常在 20–60 tokens/s（每 16–50ms 一个增量）。
- 选 **32ms**（位于 16–32ms 区间上限，约 60Hz 屏幕下每 2 帧刷新一次，~31 fps）：
  - 高速吐字（例如 50–60 tokens/s）时能稳定把 2–3 个增量合并成一次快照提交，显著压低文本排版与 `buildAnnotatedString` 重建频率；
  - 配合首块立即发布，用户在首字出现上零感知延迟，流式过程最多 32ms 滞后，不影响「逐字流式感」。

### 4.2 为什么不把 `streamingText` 合进 `messages`

- `MaodouAgentService.messages` 是 `SnapshotStateList<AgentChatMessage>`，`LazyColumn` 通过 `agentMessageKey(index, message)`（`index to message.hashCode()`）为每条已定稿消息维持稳定槽位。
- 如果把持续增长的 `streamingText` 合进 `messages` 作为最后一项，每次增量都需要构造新 `AgentChatMessage` 替换尾部元素——`message.hashCode()` 随之每次变化，相当于每帧让列表末尾的 item key 失效重建，甚至引发不必要的列表 diff 与滚动抖动。
- 将 `streamingText` 保留为独立 `State<String>` 并只在气泡内部读取、同时用独立布尔 `hasStreaming` 驱动尾部槽位显隐，既能让历史 `messages` 零改动、零重排，又能将流式重组严格隔离在 `AgentStreamingBubbleText` 内部。

### 4.3 已知取舍

- **大块单次增量不拆块**：如果上游模型 SDK 一次性返回整句或整段大块文本，节流器保持原样整块发布，不会额外做假「逐字打字机」拆字。
- **流式气泡内部闪烁光标**：`AgentStreamingBubble` 内的 `rememberInfiniteTransition` 仍按帧驱动 `cursorAlpha`；由于 `AgentContentPane` 外层和消息列表已不再订阅 `streamingText`，该动画与本轮优化正交，保持原有行为未动。
- **测试边界**：本轮基线均为 JVM / Robolectric 口径实测，未在共享模拟器 `emulator-5558` 上跑真机渲染帧耗时；消息列表稳定性与其它 UI 未在本轮修改。
