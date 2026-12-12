# AI 最终回答流式（第 26 轮）

第 26 轮修复「流式增量从未接到 UI」：`AgentSessionEngine` 以前每轮都给 `complete(..., null)`，
`AgentTurnEvent.TextDelta` 一次都不会发出，`AgentStreamingBuffer` 与 UI 的 `State<String>`
细粒度订阅虽然存在，但生产链路上收不到增量。

## 1. 复核与根因

- `AgentSessionEngine.runTurn` 每轮的 `complete(provider, working, openaiToolsJson(), null)`：`onDelta` 恒为 `null`。
- `OpenAiCompatChatClient.complete` 用 `AgentChatStreamPolicy.shouldStream(provider.stream, onDelta != null, tools)`
  决定是否请求 SSE；`onDelta == null` 时请求体 `stream=false`。
- 因此最终回答一直整段返回；`TextDelta`、32ms 帧节流与气泡内文本订阅在生产路径上都没有数据。

## 2. SSE 与 tool_calls 的评估

`LocalAiSseCodec.parseSseChat` 只解析 `choices[0].delta.content` 与 `reasoning_content`
（以及少量文本回落形状），**不解析 `delta.tool_calls`**，也不会把流式工具调用拼回
`AgentToolCall`。所以在同一流里混发 content 与 tool_call 时，工具调用会丢；
本轮保留 `AgentChatStreamPolicy.shouldStream` 的 `tools.isNullOrEmpty()` 互斥条件，
没有放宽。

## 3. 改法

- `runTurn(..., streamFinalAnswer: Boolean = true)`：所有候选轮仍按原样传完整工具表、整段返回，
  保证多轮工具链（含审批、未知工具回写、rewrite_text）行为不变。
- 模型返回整段文本（决定直接回答）后，再发一次**不带工具**的请求来产出最终答案：
  `complete(provider, working, null, onDelta)`；增量经 `FlowCollector` 转发为
  `AgentTurnEvent.TextDelta`，最终以 `AssistantFinal` 收尾。
- 最终流请求失败时回落到前一次已经拿到的整段文本，不把可用答案变成失败；
  取消异常继续上抛，不吞掉用户「停止」。
- `streamFinalAnswer = false` 或 provider 关闭流式时完全跳过第二次请求，保持旧的单请求行为。

## 4. 可见行为

- 工具轮（第一轮与后续工具候选轮）：整个模型响应一次性返回；这是 `parseSseChat` 尚不支持
  `tool_calls` 的直接结果，不是 UI 丢增量。
- 最终回答：多轮工具之后与纯文本回答都会收到真实增量（`AgentSessionEngineTest` 两条 RED→GREEN）。
- 代价：每次文本回答多一次模型请求；首轮必须带工具才能让模型有工具可用，而 SSE 不能与工具同流。

## 5. 接回 UI 与缓冲清理

- `MaodouAgentService` 的 `AgentTurnEvent.TextDelta` → `streamingBuffer.append` → `streamingText`
  保持原链路；本轮新增服务端测试证明最终回答的 `onDelta` 真的能在 `AssistantFinal` 之前
  把文本写入 `streamingText`，终稿后复位为空。
- 每个 `runEngine` 开头清空 `streamingBuffer`；`ToolFinished` 入队前也清空，
  避免上一轮/上一工具轮的半截文本被 `NeedsApproval.flush()` 发布到下一轮界面。

## 6. 守卫与回退

- RED（修前）：
  - `AgentSessionEngineTest.tool rounds then final answer emits text deltas`：`expected: <1> but was: <0>`；
  - `AgentSessionEngineTest.plain text answer emits text deltas`：`expected: <[你, 好]> but was: <[]>`。
- 回退：把最终回答的 `onDelta` 改回 `null`，第一条必红（0 个 `TextDelta`）。
- 互斥守卫：`stream policy still vetoes tools in the first round` 断言
  `shouldStream(true, true, tools)` 仍为 false；若去掉 `tools.isNullOrEmpty()` 条件它会红。
- 服务端守卫：`MaodouAgentSessionEventPersistTest.stream deltas reach streaming text before the final answer`
  与 `previous partial streaming text is cleared before a new turn`。
